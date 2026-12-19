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
import com.yourname.remotecontrol.service.YouTubeLinkInfo
import com.yourname.remotecontrol.update.AppUpdateManager
import com.yourname.remotecontrol.update.UpdateInfo
import com.yourname.remotecontrol.update.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeviceViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val commandClient = CommandClient()
    private val updateManager = AppUpdateManager(context)

    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Hidden)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private var shouldCheckUpdateOnNextStart = true
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null

    val currentVersionLabel: String
        get() {
            val (code, name) = updateManager.getCurrentPackageInfo()
            return "v$name ($code)"
        }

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
                    is RemoteCommand.LoadVideo -> {
                        val msg = if (command.repeatCount > 1) {
                            "Đang mở video (lặp ${command.repeatCount} lần)..."
                        } else {
                            "Đang mở video..."
                        }
                        showToast(msg)
                    }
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

    fun sendLoadVideo(
        url: String,
        repeatCount: Int = 1,
        autoPlaylist: Boolean = true,
        preferMusic: Boolean = false
    ) {
        val device = _pairedDevice.value ?: run {
            showToast("Chưa ghép đôi với thiết bị nào")
            return
        }
        val count = repeatCount.coerceIn(1, 99)

        // Đặc biệt với link YouTube thường: nếu là video đơn (mở được trên YouTube
        // Music) và người dùng bật ưu tiên YouTube Music thì tự chuyển sang link Music
        // và mở app YouTube Music thay vì YouTube.
        var targetUrl = url
        var source = YouTubeHelper.classifySource(url)
        if (preferMusic) {
            source = when (source) {
                YouTubeHelper.VideoSource.YOUTUBE ->
                    if (YouTubeHelper.isMusicCapableVideo(url)) YouTubeHelper.VideoSource.MUSIC
                    else YouTubeHelper.VideoSource.YOUTUBE
                else -> source
            }
            if (source == YouTubeHelper.VideoSource.MUSIC) {
                YouTubeHelper.toMusicUrl(url)?.let { targetUrl = it }
            }
        }

        val isPlaylist = YouTubeHelper.isPlaylistOrMix(targetUrl)
        val musicTag = if (source == YouTubeHelper.VideoSource.MUSIC) " (YouTube Music)" else ""
        val msg = when {
            isPlaylist && count > 1 -> "Đã gửi danh sách (lặp $count lần)$musicTag"
            isPlaylist -> "Đã gửi danh sách kết hợp$musicTag"
            count > 1 -> "Đã gửi video (lặp $count lần)$musicTag"
            else -> "Đã gửi video$musicTag"
        }
        val sourceTag = if (source == YouTubeHelper.VideoSource.MUSIC) "YOUTUBE_MUSIC" else "YOUTUBE"
        launchCommand(device, msg) { commandClient.loadVideo(it, targetUrl, count, autoPlaylist, sourceTag) }
    }

    fun sendCancelRepeat() = launchCommand(successMessage = "Đã dừng phát lặp / danh sách") { commandClient.cancelRepeat(it) }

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

    suspend fun fetchLinkInfo(url: String): YouTubeLinkInfo = withContext(Dispatchers.IO) {
        YouTubeHelper.fetchLinkInfo(url)
    }

    // ==================== Tự động cập nhật APK ====================

    /**
     * Chỉ kiểm tra cập nhật khi mở/mở lại app.
     * Nếu không có bản mới hoặc lỗi mạng thì giữ trạng thái Hidden (không hiện thông báo).
     */
    fun checkUpdateIfNeeded() {
        if (!shouldCheckUpdateOnNextStart) return
        shouldCheckUpdateOnNextStart = false

        if (_updateState.value !is UpdateUiState.Hidden) return

        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            val info = updateManager.checkForUpdate() ?: return@launch
            if (_updateState.value is UpdateUiState.Hidden) {
                val (_, currentName) = updateManager.getCurrentPackageInfo()
                _updateState.value = UpdateUiState.Available(info, currentName)
            }
        }
    }

    fun onAppBackgrounded() {
        shouldCheckUpdateOnNextStart = true
        when (_updateState.value) {
            is UpdateUiState.Available,
            is UpdateUiState.Error -> _updateState.value = UpdateUiState.Hidden
            else -> Unit
        }
    }

    fun startUpdateDownload(info: UpdateInfo) {
        if (_updateState.value is UpdateUiState.Downloading) return
        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _updateState.value = UpdateUiState.Downloading(
                info = info,
                progress = -1,
                downloadedBytes = 0L,
                totalBytes = -1L
            )
            val result = updateManager.downloadApk(info) { progress, downloaded, total ->
                _updateState.value = UpdateUiState.Downloading(
                    info = info,
                    progress = progress,
                    downloadedBytes = downloaded,
                    totalBytes = total
                )
            }
            result.onSuccess { apkFile ->
                if (updateManager.canRequestPackageInstalls()) {
                    installApkFile(info, apkFile)
                } else {
                    _updateState.value = UpdateUiState.NeedInstallPermission(info, apkFile)
                }
            }.onFailure { err ->
                _updateState.value = UpdateUiState.Error(
                    info = info,
                    message = err.message ?: "Không thể tải bản cập nhật"
                )
            }
        }
    }

    fun installApkFile(info: UpdateInfo, apkFile: java.io.File): Boolean {
        val launched = updateManager.launchApkInstaller(apkFile)
        if (launched) {
            _updateState.value = UpdateUiState.Hidden
        } else {
            _updateState.value = UpdateUiState.Error(
                info = info,
                message = "Không thể mở trình cài đặt APK"
            )
        }
        return launched
    }

    fun onInstallPermissionReturned(): Boolean {
        val state = _updateState.value as? UpdateUiState.NeedInstallPermission ?: return false
        if (!updateManager.canRequestPackageInstalls()) return false
        return installApkFile(state.info, state.apkFile)
    }

    fun buildInstallPermissionIntent(): Intent = updateManager.buildInstallPermissionIntent()

    fun dismissUpdateDialog() {
        if (_updateState.value is UpdateUiState.Downloading) return
        _updateState.value = UpdateUiState.Hidden
    }
}
