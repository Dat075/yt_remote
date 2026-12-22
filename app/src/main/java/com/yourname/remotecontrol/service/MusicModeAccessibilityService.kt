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
         * Kiểm tra nhanh xem người dùng có đang mở app YouTube thường
         * (không phải YouTube Music) ở tiền cảnh hay không.
         */
        fun isRegularYouTubeInForeground(): Boolean {
            val svc = instance ?: return false
            val pkg = try {
                svc.rootInActiveWindow?.packageName?.toString()?.lowercase()
            } catch (_: Exception) {
                null
            } ?: return false
            return pkg == "com.google.android.youtube" ||
                pkg.endsWith(".android.youtube") ||
                (pkg.contains("youtube") && !pkg.contains("music"))
        }

        /**
         * Yêu cầu service tự bấm nút "Nghe nhạc" sau khi YouTube Music mở link.
         * @param delayMs thời gian chờ (từ lúc gọi) trước khi bắt đầu tìm nút.
         */
        fun requestSongModeSwitch(delayMs: Long = 2500L) {
            pendingRequestTime = System.currentTimeMillis()
            Log.d(TAG, "Song-mode request scheduled in ${delayMs}ms, active=${instance != null}")
            val svc = instance ?: run {
                Log.w(TAG, "Service not enabled, cannot auto-switch song mode")
                return
            }
            svc.scheduleAttempt(delayMs)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var retries = 0
    private var clickedOnce = false
    private val attemptRunnable = Runnable { trySwitchToSongMode() }

    private fun scheduleAttempt(delayMs: Long) {
        retries = 0
        clickedOnce = false
        mainHandler.removeCallbacks(attemptRunnable)
        mainHandler.postDelayed(attemptRunnable, delayMs)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "Accessibility service connected")
        // Nếu có request bị giữ trước khi service được bật, thực hiện luôn
        val pending = pendingRequestTime
        if (pending != 0L && System.currentTimeMillis() - pending < 60_000L) {
            scheduleAttempt(2500L)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Không cần xử lý event; chỉ dùng handler + retry loop
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        mainHandler.removeCallbacks(attemptRunnable)
        instance = null
        super.onDestroy()
    }

    private fun resetRequest() {
        pendingRequestTime = 0L
        retries = 0
        clickedOnce = false
        mainHandler.removeCallbacks(attemptRunnable)
    }

    private fun scheduleRetry(delayMs: Long = 1000L, maxRetries: Int = 12): Boolean {
        return if (retries++ < maxRetries) {
            mainHandler.removeCallbacks(attemptRunnable)
            mainHandler.postDelayed(attemptRunnable, delayMs)
            true
        } else {
            resetRequest()
            false
        }
    }

    /**
     * Duyệt cây node hiện tại (chỉ trên app YT Music), kiểm tra trạng thái
     * của nút chuyển Song/Video và chỉ bấm khi đang ở chế độ Video.
     */
    private fun trySwitchToSongMode() {
        val requestTime = pendingRequestTime
        if (requestTime == 0L) return
        if (System.currentTimeMillis() - requestTime > 45_000L) {
            resetRequest()
            return
        }

        val root = rootInActiveWindow
        if (root == null) {
            if (!scheduleRetry(1000L)) {
                Log.d(TAG, "rootInActiveWindow remained null after retries, giving up")
            }
            return
        }

        // Chỉ xử lý khi app hiện tại là YouTube Music
        val pkg = root.packageName?.toString()
        if (pkg !in supportedPackages) {
            if (!scheduleRetry(1000L)) {
                Log.d(TAG, "YT Music/Morphe window not active after retries (last=$pkg), giving up")
            }
            return
        }

        val switchTarget = findSwitchTarget(root)
        if (switchTarget == null) {
            if (!scheduleRetry(1000L)) {
                Log.d(TAG, "Song-mode toggle not found after retries (audio-only track or player minimized)")
            }
            return
        }

        when (switchTarget.mode) {
            PlaybackMode.SONG -> {
                Log.d(TAG, "Already in Song/Music mode (desc=${switchTarget.description}), no click needed")
                resetRequest()
            }
            PlaybackMode.VIDEO -> {
                if (clickedOnce) {
                    // Đã bấm đúng 1 lần mà giao diện vẫn báo VIDEO (desc chưa cập nhật kịp).
                    // TUYỆT ĐỐI không bấm thêm — bấm nữa sẽ đảo ngược chế độ (chuyển qua lại).
                    Log.d(TAG, "Clicked once but still VIDEO (desc=${switchTarget.description}); stop to keep mode stable")
                    resetRequest()
                    return
                }
                val targetNode = switchTarget.clickNode
                val bounds = android.graphics.Rect()
                targetNode.getBoundsInScreen(bounds)
                Log.d(
                    TAG,
                    "Video mode detected (desc=${switchTarget.description}); clicking song target bounds=$bounds"
                )
                val dispatched = if (bounds.width() > 0 && bounds.height() > 0) {
                    clickScreenPoint(bounds.centerX(), bounds.centerY()) ||
                        switchTarget.toggleNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    switchTarget.toggleNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }

                if (dispatched) {
                    // Chỉ bấm MỘT lần mỗi yêu cầu. Lần chạy sau chỉ để xác minh;
                    // nếu vẫn VIDEO thì dừng (không bấm lại) => chế độ cố định.
                    clickedOnce = true
                    mainHandler.removeCallbacks(attemptRunnable)
                    mainHandler.postDelayed(attemptRunnable, 1500L)
                } else if (!scheduleRetry(1200L)) {
                    Log.w(TAG, "Failed to switch to Song mode after retries")
                }
            }
            PlaybackMode.UNKNOWN -> {
                // Nếu chưa xác định rõ trạng thái từ description, tránh bấm nhầm làm đảo ngược chế độ
                if (!clickedOnce) {
                    Log.d(TAG, "Switch toggle found but mode unknown (desc=${switchTarget.description}); retrying")
                    if (!scheduleRetry(1000L)) {
                        Log.d(TAG, "Giving up with unknown switch mode")
                    }
                } else {
                    resetRequest()
                }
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

    private enum class PlaybackMode {
        VIDEO, SONG, UNKNOWN
    }

    private data class SwitchTarget(
        val toggleNode: AccessibilityNodeInfo,
        val clickNode: AccessibilityNodeInfo,
        val mode: PlaybackMode,
        val description: String
    )

    /**
     * Tìm bộ chuyển Nghe nhạc / Xem video của YouTube Music:
     *   - `audio_video_switch_toggle` (clickable=true, bounds=[414,78][666,173] trên 1080x1920):
     *     contentDescription = "Đang phát video" / "Playing video" khi đang phát video,
     *     hoặc "Đang phát bài hát" / "Playing song" khi đang ở chế độ nghe nhạc.
     *   - `song_icon` (icon tai nghe bên trái, bounds=[414,78][540,173]):
     *     vị trí chính xác để bấm chuyển sang chế độ nghe nhạc.
     */
    private fun findSwitchTarget(root: AccessibilityNodeInfo): SwitchTarget? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        var toggleNode: AccessibilityNodeInfo? = null
        var songIconNode: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val id = node.viewIdResourceName ?: ""
            when {
                id.endsWith("audio_video_switch_toggle") -> toggleNode = node
                id.endsWith("song_icon") -> songIconNode = node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }

        if (toggleNode != null) {
            val desc = toggleNode.contentDescription?.toString()?.trim().orEmpty()
            val txt = toggleNode.text?.toString()?.trim().orEmpty()
            val combined = "$desc $txt".trim()
            val mode = detectPlaybackMode(combined)
            val clickNode = songIconNode ?: toggleNode
            return SwitchTarget(
                toggleNode = toggleNode,
                clickNode = clickNode,
                mode = mode,
                description = combined
            )
        }

        // Fallback theo contentDescription / text nếu bản YT Music khác không dùng id trên
        val songKeywords = listOf("đang phát bài hát", "playing song", "playing audio", "audio only")
        val videoKeywords = listOf("đang phát video", "playing video", "switch to song", "switch to audio", "chuyển sang bài hát", "chuyển sang nghe nhạc")

        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isClickable) {
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val txt = node.text?.toString()?.trim().orEmpty()
                val search = "$desc $txt".lowercase()
                when {
                    songKeywords.any { search.contains(it) } -> {
                        return SwitchTarget(node, songIconNode ?: node, PlaybackMode.SONG, "$desc $txt".trim())
                    }
                    videoKeywords.any { search.contains(it) } -> {
                        return SwitchTarget(node, songIconNode ?: node, PlaybackMode.VIDEO, "$desc $txt".trim())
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

    private fun detectPlaybackMode(label: String): PlaybackMode {
        val lower = label.lowercase()
        if (lower.isBlank()) return PlaybackMode.UNKNOWN

        val songIndicators = listOf(
            "đang phát bài hát",
            "đang nghe nhạc",
            "playing song",
            "playing audio",
            "song mode",
            "audio mode",
            "audio only",
            "chuyển sang video",
            "switch to video"
        )
        if (songIndicators.any { lower.contains(it) }) {
            return PlaybackMode.SONG
        }

        val videoIndicators = listOf(
            "đang phát video",
            "playing video",
            "video mode",
            "chuyển sang bài hát",
            "chuyển sang nghe nhạc",
            "switch to song",
            "switch to audio"
        )
        if (videoIndicators.any { lower.contains(it) }) {
            return PlaybackMode.VIDEO
        }

        return PlaybackMode.UNKNOWN
    }
}
