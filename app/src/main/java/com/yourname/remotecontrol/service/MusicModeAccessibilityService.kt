package com.yourname.remotecontrol.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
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
        private const val MORPHE_PKG = "app.morphe.android.apps.youtube.music"
        private const val GOOGLE_PKG = "com.google.android.apps.youtube.music"
        private val supportedPackages = setOf(MORPHE_PKG, GOOGLE_PKG)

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
        // Không cần xử lý event; chỉ dùng handler + retry loop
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
        if (pkg !in supportedPackages) {
            if (retries++ < 10) {
                mainHandler.postDelayed({ trySwitchToSongMode() }, 1500L)
            } else {
                pendingRequestTime = 0L
                retries = 0
                Log.d(TAG, "YT Music/Morphe window not active after retries, giving up")
            }
            return
        }

        val found = findSongModeToggle(root)
        if (found != null) {
            val bounds = android.graphics.Rect()
            found.getBoundsInScreen(bounds)
            Log.d(TAG, "Found song-mode toggle: text=${found.text} desc=${found.contentDescription} bounds=$bounds")
            val ok = if (bounds.width() > 0 && bounds.height() > 0) {
                clickScreenPoint(bounds.centerX(), bounds.centerY())
            } else {
                found.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            Log.d(TAG, "Clicked song-mode toggle, result=$ok")
            pendingRequestTime = 0L
            retries = 0
        } else {
            // Fallback theo tọa độ đã đo trên thiết bị 1080x1920: (211,126).
            // Dùng tỷ lệ để tương đối với các độ phân giải khác.
            val metrics = resources.displayMetrics
            val x = (metrics.widthPixels * 211f / 1080f).toInt()
            val y = (metrics.heightPixels * 126f / 1920f).toInt()
            Log.d(TAG, "Song-mode node not found; fallback gesture at $x,$y")
            val ok = clickScreenPoint(x, y)
            if (ok) {
                pendingRequestTime = 0L
                retries = 0
            } else if (retries++ < 8) {
                mainHandler.postDelayed({ trySwitchToSongMode() }, 1500L)
            } else {
                pendingRequestTime = 0L
                retries = 0
                Log.d(TAG, "Fallback coordinate click failed after retries")
            }
        }
    }

    private fun clickScreenPoint(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    Log.d(TAG, "Coordinate gesture completed at $x,$y")
                }
                override fun onCancelled(gestureDescription: GestureDescription) {
                    Log.w(TAG, "Coordinate gesture cancelled at $x,$y")
                }
            },
            null
        )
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
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        // Morphe/YT Music đã xác nhận resource-id này ở UI dump.
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val id = node.viewIdResourceName ?: ""
            if (id.contains("audio_video_switch") || id.contains("switch_pill")) {
                return node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }

        // Fallback theo nội dung hiển thị hoặc description.
        val keywords = listOf(
            "audio", "song", "nghe nhạc", "listen", "headphones", "music mode", "audio only",
            "music", "bài hát", "nghe bài hát"
        )
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isClickable) {
                val desc = node.contentDescription?.toString()?.lowercase() ?: ""
                val txt = node.text?.toString()?.lowercase() ?: ""
                val search = "$desc $txt"
                if (keywords.any { search.contains(it) }) {
                    return node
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
