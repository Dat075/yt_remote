package com.yourname.remotecontrol.viewmodel

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yourname.remotecontrol.model.Device
import com.yourname.remotecontrol.service.CommandClient
import com.yourname.remotecontrol.service.RemoteCommand
import com.yourname.remotecontrol.service.RemoteControlService
import com.yourname.remotecontrol.service.YouTubeHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeviceViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val commandClient = CommandClient()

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
        RemoteControlService.ensureStarted(context)

        viewModelScope.launch {
            RemoteControlService.currentState.collect { state ->
                _discoveredDevices.value = state.discoveredDevices
                _isScanning.value = state.isScanning
                _localDevice.value = state.localDevice
                _isWebServerRunning.value = state.isWebServerRunning
                _webServerError.value = state.webServerError
            }
        }

        viewModelScope.launch {
            RemoteControlService.commandEvents.collect { command ->
                when (command) {
                    is RemoteCommand.Paired -> showToast("${command.senderName} đã ghép đôi với bạn!")
                    is RemoteCommand.LoadVideo -> showToast("Đang mở video...")
                }
            }
        }

        viewModelScope.launch {
            RemoteControlService.toastMessages.collect { showToast(it) }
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
        launchCommand(device, "Đã gửi video") { commandClient.loadVideo(it, url) }
    }

    fun sendNext() = launchCommand { commandClient.next(it) }
    fun sendPrevious() = launchCommand { commandClient.previous(it) }
    fun sendPlayPause() = launchCommand { commandClient.playPause(it) }
    fun sendSetVolume(volume: Int) {
        val device = _pairedDevice.value ?: return
        viewModelScope.launch { commandClient.setVolume(device, volume) }
    }
    fun sendOpenApp() = launchCommand(successMessage = "Đã mở app trên máy điều khiển") { commandClient.openApp(it) }
    fun sendLockScreen() = launchCommand(successMessage = "Đã gửi lệnh tắt màn hình") { commandClient.lockScreen(it) }

    private fun launchCommand(
        target: Device? = _pairedDevice.value,
        successMessage: String? = null,
        block: suspend (Device) -> Result<Boolean>
    ) {
        val device = target ?: return
        viewModelScope.launch {
            block(device)
                .onSuccess { if (successMessage != null) showToast(successMessage) }
                .onFailure { showToast("Lỗi: ${it.message}") }
        }
    }

    fun clearToast() { _toastMessage.value = null }
    fun showMessage(message: String) { _toastMessage.value = message }
    private fun showToast(message: String) { _toastMessage.value = message }

    // ==================== Tra cứu tên video ====================

    suspend fun fetchVideoTitle(url: String): String? = withContext(Dispatchers.IO) {
        YouTubeHelper.fetchVideoTitle(url)
    }
}
