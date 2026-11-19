package com.yourname.remotecontrol.service

import android.util.Log
import com.yourname.remotecontrol.model.Device
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

class CommandClient {
    companion object {
        private const val TAG = "CommandClient"
        private const val TIMEOUT_SECONDS = 5L
        const val TCP_PORT = 9091
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    // ==================== HTTP (ping, pair) ====================

    suspend fun ping(device: Device): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("${device.baseUrl}/ping").get().build()
            val response = client.newCall(request).execute()
            if (response.isSuccessful) Result.success(true)
            else Result.failure(Exception("Ping failed: ${response.code}"))
        } catch (e: Exception) {
            Log.e(TAG, "Ping error: ${device.name}", e)
            Result.failure(e)
        }
    }

    suspend fun sendPairNotification(device: Device, myName: String): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val url = "${device.baseUrl}/pair?name=${java.net.URLEncoder.encode(myName, "UTF-8")}"
            val request = Request.Builder().url(url).post(emptyBody()).build()
            executeHttp(request, device.name)
        } catch (e: Exception) {
            Log.e(TAG, "pair error: ${device.name}", e)
            Result.failure(e)
        }
    }

    // ==================== TCP Commands (giống remotephone-main) ====================

    /** Load video - gửi qua TCP */
    suspend fun loadVideo(device: Device, url: String): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "YOUTUBE")
            put("youtubeUrl", url)
            put("volumeValue", -1)
        })
    }

    /** Play / Pause toggle */
    suspend fun playPause(device: Device): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "PLAY_PAUSE")
            put("volumeValue", -1)
        })
    }

    /** Previous - gửi lệnh PREVIOUS qua TCP */
    suspend fun previous(device: Device): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "PREVIOUS")
            put("volumeValue", -1)
        })
    }

    /** Next - gửi lệnh NEXT qua TCP */
    suspend fun next(device: Device): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "NEXT")
            put("volumeValue", -1)
        })
    }

    /** Volume */
    suspend fun setVolume(device: Device, volume: Int): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "VOLUME")
            put("volumeValue", volume.coerceIn(0, 100))
        })
    }

    /** Mở màn hình app trên máy được điều khiển */
    suspend fun openApp(device: Device): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "OPEN_APP")
            put("volumeValue", -1)
        })
    }

    /** Tắt màn hình máy được điều khiển */
    suspend fun lockScreen(device: Device): Result<Boolean> = withContext(Dispatchers.IO) {
        sendTcpCommand(device, JSONObject().apply {
            put("type", "LOCK_SCREEN")
            put("volumeValue", -1)
        })
    }

    // ==================== TCP Send ====================

    private fun sendTcpCommand(device: Device, json: JSONObject): Result<Boolean> {
        return try {
            val socket = Socket()
            socket.connect(InetSocketAddress(device.host, TCP_PORT), 2000)
            socket.tcpNoDelay = true
            val writer = PrintWriter(OutputStreamWriter(socket.getOutputStream(), "UTF-8"), true)
            writer.println(json.toString())
            writer.close()
            socket.close()
            Log.d(TAG, "TCP sent to ${device.name}: ${json.toString()}")
            Result.success(true)
        } catch (e: Exception) {
            Log.e(TAG, "TCP error: ${device.name}", e)
            Result.failure(e)
        }
    }

    // ==================== Helpers ====================

    private fun executeHttp(request: Request, deviceName: String): Result<Boolean> {
        val response = client.newCall(request).execute()
        return if (response.isSuccessful) {
            Log.d(TAG, "HTTP success: $deviceName")
            Result.success(true)
        } else {
            Result.failure(Exception("Failed: ${response.code}"))
        }
    }

    private fun emptyBody() = "".toRequestBody(jsonMediaType)
}