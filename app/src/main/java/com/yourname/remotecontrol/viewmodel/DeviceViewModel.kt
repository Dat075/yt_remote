package com.yourname.remotecontrol.viewmodel

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yourname.remotecontrol.model.Device
import com.yourname.remotecontrol.service.CommandClient
import com.yourname.remotecontrol.service.RemoteCommand
import com.yourname.remotecontrol.service.RemoteControlService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class DeviceViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "DeviceViewModel"
    }

    private val context = application.applicationContext

    // HTTP Client để gửi lệnh đến thiết bị khác
    private val commandClient = CommandClient()

    // HTTP Client để tra cứu tên video (không dùng chung commandClient để tránh timeout)
    private val titleClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    // === UI State ===
    private val _discoveredDevices = MutableStateFlow<List<Device>>(emptyList())
    val discoveredDevices: StateFlow<List<Device>> = _discoveredDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _localDevice = MutableStateFlow<Device?>(null)
    val localDevice: StateFlow<Device?> = _localDevice.asStateFlow()

    private val _isWebServerRunning = MutableStateFlow(false)
    val isWebServerRunning: StateFlow<Boolean> = _isWebServerRunning.asStateFlow()

    private val _webServerError = MutableStateFlow<String?>(null)
    val webServerError: StateFlow<String?> = _webServerError.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _pairedDevice = MutableStateFlow<Device?>(null)
    val pairedDevice: StateFlow<Device?> = _pairedDevice.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    init {
        // Khởi động Foreground Service & Web Remote Server
        RemoteControlService.ensureStarted(context)

        // Lấy state từ service
        viewModelScope.launch {
            RemoteControlService.currentState.collect { state ->
                _discoveredDevices.value = state.discoveredDevices
                _isScanning.value = state.isScanning
                _localDevice.value = state.localDevice
                _isWebServerRunning.value = state.isWebServerRunning
                _webServerError.value = state.webServerError
            }
        }

        // Lắng nghe command events từ service
        viewModelScope.launch {
            RemoteControlService.commandEvents.collect { command ->
                when (command) {
                    is RemoteCommand.Paired -> {
                        showToast("${command.senderName} đã ghép đôi với bạn!")
                    }
                    is RemoteCommand.LoadVideo -> {
                        showToast("Đang mở video...")
                    }
                }
            }
        }

        // Lắng nghe toast từ service
        viewModelScope.launch {
            RemoteControlService.toastMessages.collect { msg ->
                showToast(msg)
            }
        }
    }

    fun toggleScanning() {
        val intent = Intent(context, RemoteControlService::class.java).apply {
            action = RemoteControlService.ACTION_TOGGLE_SCAN
        }
        context.startService(intent)
    }

    // ==================== Ghép đôi ====================

    fun pairWithDevice(device: Device) {
        _pairedDevice.value = device
        viewModelScope.launch {
            val result = commandClient.ping(device)
            _isConnected.value = result.isSuccess
            if (result.isSuccess) {
                showToast("Đã ghép đôi với ${device.name}")
                val myName = _localDevice.value?.name ?: "Thiết bị"
                commandClient.sendPairNotification(device, myName)
            } else {
                showToast("Không thể kết nối với ${device.name}")
            }
        }
    }

    fun unpair() {
        _pairedDevice.value = null
        _isConnected.value = false
    }

    // ==================== Gửi lệnh ====================

    fun sendLoadVideo(url: String) {
        val device = _pairedDevice.value ?: run {
            showToast("Chưa ghép đôi với thiết bị nào")
            return
        }
        viewModelScope.launch {
            commandClient.loadVideo(device, url)
                .onSuccess { showToast("Đã gửi video") }
                .onFailure { showToast("Lỗi: ${it.message}") }
        }
    }

    fun sendNext() {
        val device = _pairedDevice.value ?: return
        viewModelScope.launch { commandClient.next(device).onFailure { showToast("Lỗi: ${it.message}") } }
    }

    fun sendPrevious() {
        val device = _pairedDevice.value ?: return
        viewModelScope.launch { commandClient.previous(device).onFailure { showToast("Lỗi: ${it.message}") } }
    }

    fun sendPlayPause() {
        val device = _pairedDevice.value ?: return
        viewModelScope.launch { commandClient.playPause(device).onFailure { showToast("Lỗi: ${it.message}") } }
    }

    fun sendSetVolume(volume: Int) {
        val device = _pairedDevice.value ?: return
        viewModelScope.launch { commandClient.setVolume(device, volume) }
    }

    fun sendOpenApp() {
        val device = _pairedDevice.value ?: return
        viewModelScope.launch {
            commandClient.openApp(device)
                .onSuccess { showToast("Đã mở app trên máy điều khiển") }
                .onFailure { showToast("Lỗi: ${it.message}") }
        }
    }

    fun sendLockScreen() {
        val device = _pairedDevice.value ?: return
        viewModelScope.launch {
            commandClient.lockScreen(device)
                .onSuccess { showToast("Đã gửi lệnh tắt màn hình") }
                .onFailure { showToast("Lỗi: ${it.message}") }
        }
    }

    fun clearToast() { _toastMessage.value = null }
    fun showMessage(message: String) { _toastMessage.value = message }
    private fun showToast(message: String) { _toastMessage.value = message }

    // ==================== Tra cứu tên video (YouTube oEmbed) ====================

    suspend fun fetchVideoTitle(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val request = Request.Builder()
                .url("https://www.youtube.com/oembed?format=json&url=$encoded")
                .get()
                .build()
            titleClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                JSONObject(body).optString("title").ifBlank { null }
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetchVideoTitle failed: $url", e)
            null
        }
    }
}
