package com.yourname.remotecontrol.service

import android.util.Log
import com.yourname.remotecontrol.model.Device
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class CommandClient {
    companion object {
        private const val TAG = "CommandClient"
        private const val TIMEOUT_SECONDS = 5L
        const val TCP_PORT = 9091
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    // ==================== HTTP (ping, pair) ====================

    suspend fun ping(device: Device): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("${device.baseUrl}/ping").get().build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) Result.success(true)
                else Result.failure(Exception("Ping failed: ${response.code}"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ping error: ${device.name}", e)
            Result.failure(e)
        }
    }

    suspend fun sendPairNotification(device: Device, myName: String): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val url = "${device.baseUrl}/pair?name=${URLEncoder.encode(myName, "UTF-8")}"
            val request = Request.Builder().url(url).post("".toRequestBody(null)).build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) Result.success(true)
                else Result.failure(Exception("Failed: ${response.code}"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "pair error: ${device.name}", e)
            Result.failure(e)
        }
    }

    // ==================== TCP Commands ====================

    suspend fun loadVideo(
        device: Device,
        url: String,
        repeatCount: Int = 1,
        autoPlaylist: Boolean = true,
        source: String = "YOUTUBE"
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "YOUTUBE")
            put("youtubeUrl", url)
            put("source", source)
            put("repeatCount", repeatCount.coerceIn(1, 99))
            put("autoPlaylist", autoPlaylist)
            put("volumeValue", -1)
        })
    }

    suspend fun cancelRepeat(device: Device) = sendSimpleCommand(device, "CANCEL_REPEAT")

    suspend fun setVolume(device: Device, volume: Int): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "VOLUME")
            put("volumeValue", volume.coerceIn(0, 100))
        })
    }

    /** Tạm dừng TẤT CẢ (chỉ pause, không bao giờ play ngược lại). */
    suspend fun pauseAll(device: Device) = sendSimpleCommand(device, "PAUSE_ALL")
    suspend fun playPause(device: Device) = sendSimpleCommand(device, "PLAY_PAUSE")
    suspend fun previous(device: Device) = sendSimpleCommand(device, "PREVIOUS")
    suspend fun next(device: Device) = sendSimpleCommand(device, "NEXT")
    suspend fun openApp(device: Device) = sendSimpleCommand(device, "OPEN_APP")
    suspend fun lockScreen(device: Device) = sendSimpleCommand(device, "LOCK_SCREEN")

    private suspend fun sendSimpleCommand(device: Device, type: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            sendTcpCommand(device, JSONObject().apply {
                put("type", type)
                put("volumeValue", -1)
            })
        }

    private fun sendTcpCommand(device: Device, json: JSONObject): Result<Boolean> {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(device.host, TCP_PORT), 2000)
                socket.tcpNoDelay = true
                PrintWriter(OutputStreamWriter(socket.getOutputStream(), "UTF-8"), true).use { writer ->
                    writer.println(json.toString())
                }
            }
            Log.d(TAG, "TCP sent to ${device.name}: $json")
            Result.success(true)
        } catch (e: Exception) {
            Log.e(TAG, "TCP error: ${device.name}", e)
            Result.failure(e)
        }
    }
}
