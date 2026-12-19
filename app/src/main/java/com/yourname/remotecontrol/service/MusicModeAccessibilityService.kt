package com.yourname.remotecontrol.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * AccessibilityService (chỉ giám sát app YouTube Music) dùng để tự động bấm
 * nút "Nghe nhạc" (Song mode - icon tai nghe, icon TRÁI trong bộ 2 icon ở giữa
 * thanh trên cùng của màn hình xem) mỗi khi app Remote Control mở link.
 *
 * Cơ chế: khi MainActivity gọi [requestSongModeSwitch], service đặt cờ + handler
 * postDelayed. Sau ~3.5s (thời gian YT Music render xong màn hình xem), service
 * duyệt cây node tìm nút đó và thực thi ACTION_CLICK.
 *
 * Người dùng CẦN bật service này một lần: Settings > Accessibility > Remote Control
 * > Music Mode Helper (hoặc từ prompt trong app). Nếu service chưa bật,
 * app sẽ hiện hướng dẫn và bỏ qua bước này (không ảnh hưởng việc mở video).
 */
class MusicModeAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "MusicModeA11y"
        private const val YT_MUSIC_PKG = "com.google.android.apps.youtube.music"

        @Volatile private var instance: MusicModeAccessibilityService? = null

        /** Cờ: thời gian (ms) của request song-mode gần nhất, 0 nếu không có. */
        @Volatile private var pendingRequestTime: Long = 0L

        /** Kiểm tra service có được bật không (dùng để hiện hướng dẫn trong UI). */
        fun isEnabled(): Boolean = instance != null

        /**
         * Yêu cầu service tự bấm nút "Nghe nhạc" sau khi YouTube Music mở link.
         * @param delayMs thời gian chờ (từ lúc gọi) trước khi bắt đầu tìm nút.
         */
        fun requestSongModeSwitch(delayMs: Long = 3500L) {
            pendingRequestTime = System.currentTimeMillis()
            Log.d(TAG, "Song-mode request scheduled in ${delayMs}ms, active=${instance != null}")
            val svc = instance ?: run {
                Log.w(TAG, "Service not enabled, cannot auto-switch song mode")
                return
            }
            svc.mainHandler.postDelayed({ svc.trySwitchToSongMode() }, delayMs)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var retries = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "Accessibility service connected")
        // Nếu có request bị giữ trước khi service được bật, thực hiện luôn
        val pending = pendingRequestTime
        if (pending != 0L && System.currentTimeMillis() - pending < 60_000L) {
            mainHandler.postDelayed({ trySwitchToSongMode() }, 3500L)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Không cần xử lý event; chỉ dùng handler + onWindowStateChanged
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /**
     * Duyệt cây node hiện tại (chỉ trên app YT Music), tìm nút "Nghe nhạc" và bấm.
     */
    private fun trySwitchToSongMode() {
        val requestTime = pendingRequestTime
        if (requestTime == 0L) return
        if (System.currentTimeMillis() - requestTime > 45_000L) {
            pendingRequestTime = 0L
            retries = 0
            return
        }

        val root = rootInActiveWindow ?: return

        // Chỉ xử lý khi app hiện tại là YouTube Music
        val pkg = root.packageName?.toString()
        if (pkg != YT_MUSIC_PKG) {
            // App chưa render xong / chưa là YT Music, thử lại sau
            if (retries++ < 10) {
                mainHandler.postDelayed({ trySwitchToSongMode() }, 1500L)
            } else {
                pendingRequestTime = 0L
                retries = 0
                Log.d(TAG, "YT Music window not active after retries, giving up")
            }
            return
        }

        val found = findSongModeToggle(root)
        if (found != null) {
            Log.d(TAG, "Found song-mode toggle: text=${found.text} desc=${found.contentDescription}")
            val ok = found.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Log.d(TAG, "Clicked song-mode toggle, result=$ok")
            pendingRequestTime = 0L
            retries = 0
        } else {
            // Chưa thấy nút (có thể app đang ở chế độ nghe nhạc rồi, hoặc nút
            // chưa render). Thử tìm thêm vài lần nữa trong 15s.
            if (retries++ < 8) {
                mainHandler.postDelayed({ trySwitchToSongMode() }, 1500L)
            } else {
                pendingRequestTime = 0L
                retries = 0
                Log.d(TAG, "Song-mode toggle not found after retries (likely already in song mode)")
            }
        }
    }

    /**
     * Tìm nút "Nghe nhạc" trong cây node của YouTube Music.
     *
     * Bộ 2 icon ở giữa thanh trên cùng của YT Music (màn hình xem):
     *   - Icon TRÁI: tai nghe (headphones)  -> "Nghe nhạc" / "Audio" / "Song mode"
     *   - Icon PHẢI: play (video)           -> "Xem clip" / "Video" / "Video mode"
     *
     * Khi app ở chế độ Video (Xem clip), nút trái có contentDescription/text
     * chứa "Audio"/"Song"/"Nghe nhạc"/"Listen" — click nó sẽ chuyển sang
     * chế độ Nghe nhạc.
     */
    private fun findSongModeToggle(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val keywords = listOf(
            "audio", "song", "nghe nhạc", "nghe", "listen", "headphones", "music mode", "audio only"
        )
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isClickable) {
                val desc = node.contentDescription?.toString()?.lowercase() ?: ""
                val txt = node.text?.toString()?.lowercase() ?: ""
                val search = "$desc $txt"
                for (kw in keywords) {
                    if (search.contains(kw)) {
                        return node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }
        return null
    }
}
