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
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val videoIdPatterns = listOf(
        Regex("""youtu\.be/([a-zA-Z0-9_-]{11})"""),
        Regex("""[?&]v=([a-zA-Z0-9_-]{11})"""),
        Regex("""/embed/([a-zA-Z0-9_-]{11})"""),
        Regex("""/shorts/([a-zA-Z0-9_-]{11})"""),
        Regex("""^([a-zA-Z0-9_-]{11})$""")
    )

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
}
