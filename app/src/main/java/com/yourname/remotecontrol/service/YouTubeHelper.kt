package com.yourname.remotecontrol.service

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Helper dùng chung cho tra cứu thông tin video YouTube và tách video ID.
 */
object YouTubeHelper {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val videoIdPatterns = listOf(
        Regex("""youtu\.be/([a-zA-Z0-9_-]{11})"""),
        Regex("""[?&]v=([a-zA-Z0-9_-]{11})"""),
        Regex("""/embed/([a-zA-Z0-9_-]{11})"""),
        Regex("""/shorts/([a-zA-Z0-9_-]{11})"""),
        Regex("""^([a-zA-Z0-9_-]{11})$""")
    )

    private val approxDurationPattern = Regex(""""approxDurationMs"\s*:\s*"(\d+)"""")
    private val lengthSecondsPattern = Regex(""""lengthSeconds"\s*:\s*"(\d+)"""")
    private val timeQueryPattern = Regex("""([?&])t=[^&]*""")

    fun extractVideoId(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        for (pattern in videoIdPatterns) {
            pattern.find(trimmed)?.let { return it.groupValues[1] }
        }
        return null
    }

    fun fetchVideoTitle(url: String): String? {
        return try {
            val encoded = URLEncoder.encode(url.trim(), "UTF-8")
            val req = Request.Builder()
                .url("https://www.youtube.com/oembed?format=json&url=$encoded")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                JSONObject(body).optString("title").ifBlank { null }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lấy thời lượng video YouTube (ms) từ trang watch để hẹn giờ phát lặp lại.
     * Trả về null nếu không xác định được (ví dụ livestream hoặc lỗi mạng).
     */
    fun fetchVideoDurationMs(url: String): Long? {
        val videoId = extractVideoId(url) ?: return null
        return try {
            val req = Request.Builder()
                .url("https://www.youtube.com/watch?v=$videoId")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val html = resp.body?.string().orEmpty()
                val approxMs = approxDurationPattern.find(html)?.groupValues?.get(1)?.toLongOrNull()
                if (approxMs != null && approxMs > 0L) {
                    return approxMs
                }
                val seconds = lengthSecondsPattern.find(html)?.groupValues?.get(1)?.toLongOrNull()
                if (seconds != null && seconds > 0L) {
                    return seconds * 1000L
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Tạo URL bắt đầu từ đầu (t=0s) cho các lượt phát lặp lại để YouTube không phát tiếp từ đoạn cuối.
     */
    fun buildReplayUrl(url: String): String {
        val trimmed = url.trim()
        val videoId = extractVideoId(trimmed)
        if (videoId != null && !trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            return "https://www.youtube.com/watch?v=$videoId&t=0s"
        }
        return if (timeQueryPattern.containsMatchIn(trimmed)) {
            timeQueryPattern.replace(trimmed, "$1t=0s")
        } else if (trimmed.contains("?")) {
            "$trimmed&t=0s"
        } else {
            "$trimmed?t=0s"
        }
    }
}
