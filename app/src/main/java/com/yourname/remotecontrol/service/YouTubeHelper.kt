package com.yourname.remotecontrol.service

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class PlaylistTrack(
    val videoId: String,
    val title: String,
    val durationMs: Long?,
    val durationText: String
)

data class YouTubeLinkInfo(
    val title: String?,
    val isPlaylist: Boolean,
    val playlistId: String?,
    val playlistTitle: String?,
    val tracks: List<PlaylistTrack>
)

/**
 * Helper dùng chung cho tra cứu thông tin video/danh sách kết hợp YouTube và chuẩn hóa URL.
 */
object YouTubeHelper {
    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val videoIdPatterns = listOf(
        Regex("""youtu\.be/([a-zA-Z0-9_-]{11})"""),
        Regex("""[?&]v=([a-zA-Z0-9_-]{11})"""),
        Regex("""/embed/([a-zA-Z0-9_-]{11})"""),
        Regex("""/shorts/([a-zA-Z0-9_-]{11})"""),
        Regex("""^([a-zA-Z0-9_-]{11})$""")
    )

    private val playlistIdQueryPattern = Regex("""[?&]list=([a-zA-Z0-9_-]+)""")
    private val barePlaylistIdPattern = Regex("""^(RD[a-zA-Z0-9_-]{8,}|PL[a-zA-Z0-9_-]{10,}|OLAK5uy_[a-zA-Z0-9_-]+|UU[a-zA-Z0-9_-]{10,}|LL[a-zA-Z0-9_-]*)$""")
    private val youtubeHostWithoutSchemePattern = Regex("""^(www\.|m\.|music\.)?(youtube\.com|youtu\.be)/.+""", RegexOption.IGNORE_CASE)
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

    fun extractPlaylistId(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        playlistIdQueryPattern.find(trimmed)?.let { return it.groupValues[1] }
        barePlaylistIdPattern.find(trimmed)?.let { return it.groupValues[1] }
        return null
    }

    fun isPlaylistOrMix(url: String): Boolean {
        return extractPlaylistId(url) != null || url.contains("start_radio=1", ignoreCase = true)
    }

    /**
     * Chuẩn hóa link YouTube (video đơn, link rút gọn youtu.be, danh sách phát, danh sách kết hợp RD...)
     * mà vẫn giữ nguyên các tham số `list`, `start_radio`, `index`, `t`.
     */
    fun normalizeYouTubeUrl(url: String): String {
        var normalized = url.trim()
        if (normalized.isEmpty()) return normalized

        if (!normalized.startsWith("http://", ignoreCase = true) &&
            !normalized.startsWith("https://", ignoreCase = true)
        ) {
            normalized = when {
                youtubeHostWithoutSchemePattern.matches(normalized) -> "https://$normalized"
                extractVideoId(normalized) != null -> "https://www.youtube.com/watch?v=${extractVideoId(normalized)}"
                barePlaylistIdPattern.matches(normalized) -> {
                    if (normalized.startsWith("RD") && normalized.length >= 13) {
                        val seedId = normalized.substring(2, 13)
                        "https://www.youtube.com/watch?v=$seedId&list=$normalized&start_radio=1"
                    } else {
                        "https://www.youtube.com/playlist?list=$normalized"
                    }
                }
                else -> normalized
            }
        }

        val listId = extractPlaylistId(normalized)
        val videoId = extractVideoId(normalized)

        // Link playlist?list=RD<videoId> không có tham số v= sẽ bị 404 nếu không gắn video gốc
        if (normalized.contains("/playlist", ignoreCase = true) &&
            videoId == null &&
            listId != null &&
            listId.startsWith("RD") &&
            listId.length >= 13
        ) {
            val seedId = listId.substring(2, 13)
            return "https://www.youtube.com/watch?v=$seedId&list=$listId&start_radio=1"
        }

        // Chuẩn hóa link rút gọn youtu.be/<id>?list=... sang watch?v=...&list=... để app YouTube giữ danh sách
        if (normalized.contains("youtu.be/", ignoreCase = true) && videoId != null && listId != null) {
            val hasRadio = normalized.contains("start_radio=1", ignoreCase = true) || listId.startsWith("RD")
            return buildTrackUrl(
                videoId = videoId,
                playlistId = listId,
                startRadio = hasRadio
            )
        }

        return normalized
    }

    fun buildTrackUrl(
        videoId: String,
        playlistId: String? = null,
        indexOneBased: Int? = null,
        startRadio: Boolean = false,
        startFromBeginning: Boolean = false
    ): String {
        val sb = StringBuilder("https://www.youtube.com/watch?v=").append(videoId)
        if (!playlistId.isNullOrBlank()) {
            sb.append("&list=").append(playlistId)
            if (startRadio || playlistId.startsWith("RD")) {
                sb.append("&start_radio=1")
            }
        }
        if (indexOneBased != null && indexOneBased > 0) {
            sb.append("&index=").append(indexOneBased)
        }
        if (startFromBeginning) {
            sb.append("&t=0s")
        }
        return sb.toString()
    }

    /**
     * Chuẩn hóa link YouTube Music: nhận link youtube.com / music.youtube.com / youtu.be,
     * trả về link music.youtube.com hợp lệ (giữ v, list, index, t).
     */
    fun normalizeMusicUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return trimmed
        // Đã là link music.youtube.com thì giữ nguyên
        if (trimmed.contains("music.youtube.com", ignoreCase = true)) return trimmed

        // Có video id -> dựng lại link music.youtube.com/watch?v=... đầy đủ
        if (extractVideoId(trimmed) != null) {
            return toMusicUrl(trimmed) ?: trimmed
        }

        // Link chỉ có playlist (playlist?list=...) -> chỉ đổi host
        return trimmed.replace(
            Regex("""^(https?://)(www\.|m\.)?youtube\.com/""", RegexOption.IGNORE_CASE),
            "$1music.youtube.com/"
        )
    }

    fun fetchVideoTitle(url: String): String? {
        return try {
            val normalized = normalizeYouTubeUrl(url)
            val encoded = URLEncoder.encode(normalized, "UTF-8")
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
     * Tra cứu thông tin chi tiết của link YouTube (bao gồm danh sách bài nếu là Mix/Playlist).
     */
    fun fetchLinkInfo(url: String): YouTubeLinkInfo {
        val normalized = normalizeYouTubeUrl(url)
        val playlistId = extractPlaylistId(normalized)
        val videoId = extractVideoId(normalized)
        val isPlaylist = playlistId != null || normalized.contains("start_radio=1", ignoreCase = true)

        if (isPlaylist && videoId != null) {
            val parsed = fetchWatchPlaylistFromHtml(normalized)
            if (parsed != null) {
                return parsed
            }
        }

        val fallbackTitle = fetchVideoTitle(normalized)
        return YouTubeLinkInfo(
            title = fallbackTitle,
            isPlaylist = isPlaylist,
            playlistId = playlistId,
            playlistTitle = if (isPlaylist) fallbackTitle else null,
            tracks = emptyList()
        )
    }

    private fun fetchWatchPlaylistFromHtml(watchUrl: String): YouTubeLinkInfo? {
        return try {
            val req = Request.Builder()
                .url(watchUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept-Language", "vi-VN,vi;q=0.9,en;q=0.8")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val html = resp.body?.string().orEmpty()
                val marker = "var ytInitialData = "
                val startIdx = html.indexOf(marker)
                if (startIdx < 0) return null
                val endIdx = html.indexOf(";</script>", startIdx)
                if (endIdx <= startIdx) return null

                val jsonText = html.substring(startIdx + marker.length, endIdx)
                val root = JSONObject(jsonText)
                val playlistObj = root
                    .optJSONObject("contents")
                    ?.optJSONObject("twoColumnWatchNextResults")
                    ?.optJSONObject("playlist")
                    ?.optJSONObject("playlist")
                    ?: return null

                val playlistTitle = playlistObj.optString("title").ifBlank { null }
                val playlistId = playlistObj.optString("playlistId").ifBlank { extractPlaylistId(watchUrl) }
                val contents = playlistObj.optJSONArray("contents") ?: JSONArray()
                val tracks = ArrayList<PlaylistTrack>(contents.length())

                for (i in 0 until contents.length()) {
                    val renderer = contents.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: continue
                    val trackVideoId = renderer.optString("videoId")
                    if (trackVideoId.isBlank()) continue
                    val titleObj = renderer.optJSONObject("title")
                    val trackTitle = titleObj?.optString("simpleText")?.ifBlank { null }
                        ?: extractRunsText(titleObj)
                        ?: trackVideoId
                    val durationText = renderer.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
                    val durationMs = parseDurationTextToMs(durationText)
                    tracks.add(
                        PlaylistTrack(
                            videoId = trackVideoId,
                            title = trackTitle,
                            durationMs = durationMs,
                            durationText = durationText
                        )
                    )
                }

                val firstOrCurrentTitle = tracks.firstOrNull {
                    it.videoId == extractVideoId(watchUrl)
                }?.title ?: tracks.firstOrNull()?.title

                YouTubeLinkInfo(
                    title = playlistTitle ?: firstOrCurrentTitle,
                    isPlaylist = true,
                    playlistId = playlistId,
                    playlistTitle = playlistTitle,
                    tracks = tracks
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractRunsText(obj: JSONObject?): String? {
        val runs = obj?.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().ifBlank { null }
    }

    fun parseDurationTextToMs(text: String): Long? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !trimmed.contains(":")) return null
        val parts = trimmed.split(":").mapNotNull { it.trim().toLongOrNull() }
        if (parts.isEmpty()) return null
        val seconds = when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> return null
        }
        return if (seconds > 0L) seconds * 1000L else null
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
                .header("User-Agent", DESKTOP_USER_AGENT)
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
        val trimmed = normalizeYouTubeUrl(url)
        return if (timeQueryPattern.containsMatchIn(trimmed)) {
            timeQueryPattern.replace(trimmed, "$1t=0s")
        } else if (trimmed.contains("?")) {
            "$trimmed&t=0s"
        } else {
            "$trimmed?t=0s"
        }
    }

    /**
     * Phân loại link dán vào ô nhập:
     * - [VideoSource.MUSIC] : link YouTube Music (music.youtube.com) hoặc link youtu.be
     *   có tham số app=m (được sinh bởi nút chia sẻ trong app YouTube Music).
     * - [VideoSource.YOUTUBE] : link YouTube thường. Link video đơn có thể mở qua
     *   YouTube Music (xem [isMusicCapableVideo]), còn playlist/mix thì chỉ YouTube.
     * - [VideoSource.UNKNOWN] : không phải link YouTube hợp lệ.
     */
    enum class VideoSource { YOUTUBE, MUSIC, UNKNOWN }

    private val musicHostPattern = Regex("""^https?://(music\.)?youtube\.com/.+$""", RegexOption.IGNORE_CASE)
    private val musicAppParamPattern = Regex("""[?&]app=m(&|$)""", RegexOption.IGNORE_CASE)

    fun isMusicLink(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return musicHostPattern.containsMatchIn(trimmed) || musicAppParamPattern.containsMatchIn(trimmed)
    }

    /**
     * Link video YouTube đơn (không phải playlist/mix) có thể mở được qua
     * YouTube Music. Playlist/mix RD/OL/LL chỉ mở được bằng YouTube thường.
     */
    fun isMusicCapableVideo(url: String): Boolean {
        return extractVideoId(url) != null && !isPlaylistOrMix(url)
    }

    /**
     * Chuyển link video YouTube đơn sang link YouTube Music (music.youtube.com),
     * giữ nguyên các tham số v, list, index, t. Trả về null nếu không thể chuyển
     * (ví dụ link playlist không có video cụ thể).
     */
    fun toMusicUrl(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val videoId = extractVideoId(trimmed) ?: return null

        val sb = StringBuilder("https://music.youtube.com/watch?v=").append(videoId)
        val listId = extractPlaylistId(trimmed)
        if (!listId.isNullOrBlank()) {
            sb.append("&list=").append(listId)
            if (trimmed.contains("start_radio=1", ignoreCase = true) || listId.startsWith("RD")) {
                sb.append("&start_radio=1")
            }
        }
        val indexMatch = Regex("""[?&]index=(\d+)""").find(trimmed)
        indexMatch?.let { sb.append("&index=").append(it.groupValues[1]) }
        val timeMatch = Regex("""[?&]t=([^&]+)""").find(trimmed)
        if (timeMatch != null) {
            sb.append("&t=").append(timeMatch.groupValues[1])
        }
        return sb.toString()
    }

    fun classifySource(url: String): VideoSource {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return VideoSource.UNKNOWN
        return when {
            isMusicLink(trimmed) -> VideoSource.MUSIC
            extractVideoId(trimmed) != null -> VideoSource.YOUTUBE
            isPlaylistOrMix(trimmed) -> VideoSource.YOUTUBE
            else -> VideoSource.UNKNOWN
        }
    }
}
