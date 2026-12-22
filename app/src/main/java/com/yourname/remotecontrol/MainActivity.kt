package com.yourname.remotecontrol

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import com.yourname.remotecontrol.model.Device
import com.yourname.remotecontrol.service.RemoteControlService
import com.yourname.remotecontrol.service.ScreenOffReceiver
import com.yourname.remotecontrol.service.MusicModeAccessibilityService
import com.yourname.remotecontrol.service.YouTubeHelper
import com.yourname.remotecontrol.ui.screens.DeviceListScreen
import com.yourname.remotecontrol.ui.screens.RemoteControlScreen
import com.yourname.remotecontrol.ui.theme.*
import com.yourname.remotecontrol.update.UpdateUiState
import com.yourname.remotecontrol.viewmodel.DeviceViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        private const val PENDING_URL_TTL_MS = 15_000L

        // URL YouTube đang chờ mở - được set bởi Service
        @Volatile
        var pendingYoutubeUrl: String? = null

        // URL YouTube Music đang chờ mở - được set bởi Service
        @Volatile
        var pendingYoutubeMusicUrl: String? = null

        // Thời điểm Service đặt yêu cầu mở URL (dùng để hủy yêu cầu quá hạn)
        @Volatile
        var pendingRequestTimeMs: Long = 0L

        fun setPendingYouTubeUrl(url: String) {
            pendingYoutubeMusicUrl = null
            pendingYoutubeUrl = url
            pendingRequestTimeMs = System.currentTimeMillis()
        }

        fun setPendingYouTubeMusicUrl(url: String) {
            pendingYoutubeUrl = null
            pendingYoutubeMusicUrl = url
            pendingRequestTimeMs = System.currentTimeMillis()
        }

        fun clearPendingUrls() {
            pendingYoutubeUrl = null
            pendingYoutubeMusicUrl = null
            pendingRequestTimeMs = 0L
        }

        /**
         * URL chờ mở chỉ có hiệu lực trong PENDING_URL_TTL_MS (15s).
         * Quá hạn => xóa ngay để tránh "tự mở nhạc" khi không còn yêu cầu
         * (ví dụ: lệnh mở cũ bị fail / thông báo bị bỏ qua từ lâu).
         */
        fun hasValidPendingUrl(): Boolean {
            val t = pendingRequestTimeMs
            if (t == 0L) return false
            if (System.currentTimeMillis() - t > PENDING_URL_TTL_MS) {
                clearPendingUrls()
                return false
            }
            return pendingYoutubeUrl != null || pendingYoutubeMusicUrl != null
        }

        // VideoId của bài đã tự chuyển "Nghe nhạc" gần nhất.
        // Chỉ tự chuyển lại khi mở bài KHÁC (tránh chuyển qua chuyển lại).
        @Volatile
        private var lastSongModeVideoId: String? = null

        /**
         * Chỉ cho phép tự bấm "Nghe nhạc" khi đây là bài KHÁC với bài đã
         * tự chuyển gần nhất. Mở lại cùng link (lặp bài, resume app) sẽ
         * KHÔNG kích hoạt chuyển chế độ => chế độ phát được cố định.
         */
        fun shouldAutoSwitchSongMode(url: String): Boolean {
            val vid = try {
                YouTubeHelper.extractVideoId(url) ?: url
            } catch (_: Exception) {
                url
            }
            if (vid == lastSongModeVideoId) return false
            lastSongModeVideoId = vid
            return true
        }
    }

    private val viewModel: DeviceViewModel by viewModels()

    private var currentScreen by mutableStateOf<Screen>(Screen.DeviceList)
    private var pairedDevice by mutableStateOf<Device?>(null)

    // Xin quyền hiển thị trên ứng dụng khác (SYSTEM_ALERT_WINDOW)
    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isLaunchingExternalFlow = false
        checkOverlayPermission()
    }

    // Xin quyền cài đặt APK từ nguồn không xác định (REQUEST_INSTALL_PACKAGES)
    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isLaunchingExternalFlow = false
        if (viewModel.onInstallPermissionReturned()) {
            isLaunchingExternalFlow = true
        }
    }

    private var isLaunchingExternalFlow = false
    private var showOverlayDialog by mutableStateOf(false)
    private var showAdminDialog by mutableStateOf(false)
    // Prompt bật AccessibilityService (Music Mode Helper)
    private var showAccessbilityPrompt by mutableStateOf(false)
    private var accessibilityPromptShownOnce = false

    sealed class Screen {
        data object DeviceList : Screen()
        data class RemoteControl(val device: Device) : Screen()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Cho phép hiển thị trên màn hình khóa và tự động bật màn hình
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        // Kiểm tra quyền SYSTEM_ALERT_WINDOW
        checkOverlayPermission()

        // Kiểm tra Device Admin (cho chức năng tắt màn hình)
        checkDeviceAdmin()

        // Kiểm tra Music Mode Helper (Accessibility) — chỉ hỏi một lần
        checkAccessibilityHelper()

        lifecycleScope.launch {
            viewModel.pairedDevice.collect { device ->
                if (device != null && viewModel.isConnected.value) {
                    pairedDevice = device
                    currentScreen = Screen.RemoteControl(device)
                }
            }
        }

        setContent {
            RemoteControlTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val updateState by viewModel.updateState.collectAsState()

                    if (showOverlayDialog) {
                        PermissionDialog(
                            title = "Cần quyền hiển thị",
                            message = "Để nút \"Màn hình chính\" hoạt động khi điện thoại đang ở giao diện khác, app cần quyền \"Hiển thị trên ứng dụng khác\".\n\nBạn sẽ được chuyển đến Cài đặt để cấp quyền này.",
                            confirmText = "Mở Cài đặt",
                            onConfirm = {
                                showOverlayDialog = false
                                openOverlaySettings()
                            },
                            onDismiss = { showOverlayDialog = false }
                        )
                    }

                    if (showAdminDialog) {
                        PermissionDialog(
                            title = "Quyền tắt màn hình",
                            message = "Để nút \"Tắt màn hình\" hoạt động, app cần quyền Quản trị thiết bị (Device Admin). Quyền này chỉ dùng để tắt màn hình, không truy cập dữ liệu cá nhân.\n\nBạn sẽ được chuyển đến màn hình kích hoạt.",
                            confirmText = "Kích hoạt",
                            onConfirm = {
                                showAdminDialog = false
                                activateDeviceAdmin()
                            },
                            onDismiss = { showAdminDialog = false }
                        )
                    }

                    if (showAccessbilityPrompt) {
                        PermissionDialog(
                            title = "Tự chuyển chế độ Nghe nhạc",
                            message = "Để app tự động bấm nút \"Nghe nhạc\" (icon tai nghe) của YouTube Music khi mở link, hãy bật thêm 1 quyền \"Trợ năng\" (Accessibility).\n\nQuyền này CHỈ dùng để bấm nút đó, không đọc/gửi dữ liệu gì ra ngoài.",
                            confirmText = "Mở Cài đặt",
                            onConfirm = {
                                showAccessbilityPrompt = false
                                openAccessibilitySettings()
                            },
                            onDismiss = {
                                showAccessbilityPrompt = false
                                accessibilityPromptShownOnce = true
                            }
                        )
                    }

                    if (!showOverlayDialog && !showAdminDialog && !showAccessbilityPrompt &&
                        updateState !is UpdateUiState.Hidden
                    ) {
                        AppUpdateDialog(
                            state = updateState,
                            onConfirmDownload = { info ->
                                viewModel.startUpdateDownload(info)
                            },
                            onOpenInstallPermission = {
                                openInstallPermissionSettings()
                            },
                            onDismiss = {
                                viewModel.dismissUpdateDialog()
                            }
                        )
                    }

                    AnimatedContent(
                        targetState = currentScreen,
                        transitionSpec = {
                            fadeIn() + slideInHorizontally { it / 4 } togetherWith
                                fadeOut() + slideOutHorizontally { -it / 4 }
                        },
                        label = "screen"
                    ) { screen ->
                        when (screen) {
                            is Screen.DeviceList -> {
                                DeviceListScreen(
                                    viewModel = viewModel,
                                    onDevicePaired = { device ->
                                        pairedDevice = device
                                        currentScreen = Screen.RemoteControl(device)
                                    }
                                )
                            }
                            is Screen.RemoteControl -> {
                                RemoteControlScreen(
                                    viewModel = viewModel,
                                    pairedDevice = screen.device,
                                    onDisconnect = {
                                        viewModel.unpair()
                                        pairedDevice = null
                                        currentScreen = Screen.DeviceList
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Chỉ coi là "bounce mở nhạc" nếu URL chờ còn hạn (<= 15s)
        val isYoutubeBounce = intent?.hasExtra("youtube_url") == true || hasValidPendingUrl()
        if (!isYoutubeBounce) {
            viewModel.checkUpdateIfNeeded()
        }
    }

    override fun onResume() {
        super.onResume()
        isLaunchingExternalFlow = false
        // Đảm bảo service & Web Remote server luôn tự kích hoạt khi mở app
        RemoteControlService.ensureStarted(this)

        // Hủy URL quá hạn (15s) — tránh tự mở/phát nhạc khi không có yêu cầu mới
        if (!hasValidPendingUrl()) {
            clearPendingUrls()
        }

        // Kiểm tra URL YouTube / YouTube Music đang chờ từ Service
        val musicUrl = pendingYoutubeMusicUrl
        val url = pendingYoutubeUrl
        if (musicUrl != null) {
            clearPendingUrls()
            Log.d("MainActivity", "Opening pending YouTube Music URL: $musicUrl")
            // Mở YouTube Music sau 500ms để app kịp render
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                openYouTubeMusicApp(musicUrl)
            }, 500)
        } else if (url != null) {
            clearPendingUrls()
            Log.d("MainActivity", "Opening pending YouTube URL: $url")
            // Mở YouTube sau 500ms để app kịp render
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                // Mở bằng app MẶC ĐỊNH của máy (YouTube / ReVanced / trình duyệt...)
                // KHÔNG hardcode gói com.google.android.youtube
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {}
            }, 500)
        }
    }

    /**
     * Mở link bằng app YouTube Music (com.google.android.apps.youtube.music).
     * Nếu máy không cài YouTube Music thì fallback mở link bằng app mặc định.
     *
     * Sau khi mở, gọi MusicModeAccessibilityService.requestSongModeSwitch
     * để tự động bấm nút "Nghe nhạc" (Song mode) nếu service được bật.
     */
    private fun openYouTubeMusicApp(url: String) {
        val packageNames = listOf(
            RemoteControlService.MUSIC_PACKAGE_NAME,
            RemoteControlService.GOOGLE_MUSIC_PACKAGE_NAME
        )
        var openedMusic = false
        for (packageName in packageNames) {
            val musicIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                setPackage(packageName)
            }
            try {
                startActivity(musicIntent)
                openedMusic = true
                break
            } catch (_: Exception) {
                Log.w("MainActivity", "YouTube Music package not found: $packageName")
            }
        }
        if (!openedMusic) {
            // Fallback: mở bằng app mặc định của máy
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Exception) {}
            return
        }
        // Tự chuyển chế độ "Nghe nhạc" CHỈ khi mở bài khác lần trước.
        // Mở lại cùng bài => giữ nguyên chế độ hiện tại, không chuyển qua lại.
        if (shouldAutoSwitchSongMode(url)) {
            try {
                MusicModeAccessibilityService.requestSongModeSwitch(delayMs = 3500L)
                if (!MusicModeAccessibilityService.isEnabled()) {
                    Log.d("MainActivity", "MusicMode a11y not enabled; user should enable it manually")
                    showAccessbilityPrompt = true
                }
            } catch (_: Exception) {}
        } else {
            Log.d("MainActivity", "Same track as before; keep current playback mode (no song-mode switch)")
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isLaunchingExternalFlow) {
            viewModel.onAppBackgrounded()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Khi Service bắn intent mở app, kiểm tra pending URL
        val url = intent.getStringExtra("youtube_url")
        val openAsMusic = intent.getBooleanExtra("open_as_music", false)
        if (url != null) {
            if (openAsMusic) {
                pendingYoutubeMusicUrl = url
            } else {
                pendingYoutubeUrl = url
            }
            // Làm mới thời điểm nhận để URL vừa nhận luôn còn hạn khi onResume chạy
            pendingRequestTimeMs = System.currentTimeMillis()
        }
    }

    private fun checkOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!Settings.canDrawOverlays(this)) {
                showOverlayDialog = true
            }
        }
    }

    /**
     * Kiểm tra AccessibilityService (Music Mode Helper) có được bật không.
     * Nếu chưa và chưa từng được hỏi (hoặc sau 24h), hiện prompt hướng dẫn.
     */
    private fun checkAccessibilityHelper() {
        if (accessibilityPromptShownOnce && MusicModeAccessibilityService.isEnabled()) return
        if (!MusicModeAccessibilityService.isEnabled()) {
            // Chỉ hỏi một lần mỗi phiên app
            showAccessbilityPrompt = true
        }
    }

    /** Mở trang Cài đặt Accessibility cho phép bật service. */
    private fun openAccessibilitySettings() {
        isLaunchingExternalFlow = true
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
        } catch (e: Exception) {
            isLaunchingExternalFlow = false
            Log.e("MainActivity", "openAccessibilitySettings err", e)
        }
    }

    private fun openOverlaySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            isLaunchingExternalFlow = true
            try {
                overlayPermissionLauncher.launch(intent)
            } catch (e: Exception) {
                isLaunchingExternalFlow = false
                Log.e("MainActivity", "openOverlaySettings err", e)
            }
        }
    }

    private fun openInstallPermissionSettings() {
        isLaunchingExternalFlow = true
        try {
            installPermissionLauncher.launch(viewModel.buildInstallPermissionIntent())
        } catch (e: Exception) {
            isLaunchingExternalFlow = false
            Log.e("MainActivity", "openInstallPermissionSettings err", e)
        }
    }

    private fun checkDeviceAdmin() {
        try {
            val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val adminComponent = ComponentName(this, ScreenOffReceiver::class.java)
            if (!dpm.isAdminActive(adminComponent)) {
                showAdminDialog = true
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "checkDeviceAdmin err", e)
        }
    }

    private fun activateDeviceAdmin() {
        try {
            isLaunchingExternalFlow = true
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                    ComponentName(this@MainActivity, ScreenOffReceiver::class.java))
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Cần quyền này để tắt màn hình từ xa khi điều khiển thiết bị.")
            }
            startActivity(intent)
        } catch (e: Exception) {
            isLaunchingExternalFlow = false
            Log.e("MainActivity", "activateDeviceAdmin err", e)
        }
    }
}

@Composable
private fun PermissionDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = PurplePrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Để sau", color = WhiteTextSecondary)
            }
        },
        containerColor = DarkSurface,
        titleContentColor = WhiteText,
        textContentColor = WhiteTextSecondary
    )
}

@Composable
private fun AppUpdateDialog(
    state: UpdateUiState,
    onConfirmDownload: (com.yourname.remotecontrol.update.UpdateInfo) -> Unit,
    onOpenInstallPermission: () -> Unit,
    onDismiss: () -> Unit
) {
    when (state) {
        is UpdateUiState.Hidden -> Unit
        is UpdateUiState.Available -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Có bản cập nhật mới", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Phiên bản hiện tại: v${state.currentVersionName}")
                        Text(
                            "Phiên bản mới: v${state.info.versionName}",
                            color = PurplePrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (state.info.changelog.isNotBlank()) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = DarkSurfaceVariant
                            )
                            Text(
                                text = state.info.changelog,
                                style = MaterialTheme.typography.bodySmall,
                                color = WhiteTextSecondary
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { onConfirmDownload(state.info) }) {
                        Text("Cập nhật ngay", color = PurplePrimary, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Để sau", color = WhiteTextSecondary)
                    }
                },
                containerColor = DarkSurface,
                titleContentColor = WhiteText,
                textContentColor = WhiteTextSecondary
            )
        }
        is UpdateUiState.Downloading -> {
            AlertDialog(
                onDismissRequest = {},
                properties = DialogProperties(
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false
                ),
                title = { Text("Đang tải bản cập nhật...", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Phiên bản v${state.info.versionName}")
                        if (state.progress >= 0) {
                            LinearProgressIndicator(
                                progress = { state.progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = PurplePrimary,
                                trackColor = DarkSurfaceVariant
                            )
                            Text(
                                text = "${state.progress}% (${formatFileSize(state.downloadedBytes)} / ${formatFileSize(state.totalBytes)})",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = PurplePrimary,
                                trackColor = DarkSurfaceVariant
                            )
                            Text(
                                text = "Đã tải ${formatFileSize(state.downloadedBytes)}...",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {},
                containerColor = DarkSurface,
                titleContentColor = WhiteText,
                textContentColor = WhiteTextSecondary
            )
        }
        is UpdateUiState.NeedInstallPermission -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Cần quyền cài đặt APK", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Đã tải xong bản v${state.info.versionName}. Để tự động mở trình cài đặt, vui lòng bật quyền \"Cho phép từ nguồn này\" trong Cài đặt."
                    )
                },
                confirmButton = {
                    TextButton(onClick = onOpenInstallPermission) {
                        Text("Mở Cài đặt", color = PurplePrimary, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Để sau", color = WhiteTextSecondary)
                    }
                },
                containerColor = DarkSurface,
                titleContentColor = WhiteText,
                textContentColor = WhiteTextSecondary
            )
        }
        is UpdateUiState.Error -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Cập nhật thất bại", fontWeight = FontWeight.Bold) },
                text = { Text(state.message) },
                confirmButton = {
                    TextButton(onClick = { onConfirmDownload(state.info) }) {
                        Text("Thử lại", color = PurplePrimary, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", color = WhiteTextSecondary)
                    }
                },
                containerColor = DarkSurface,
                titleContentColor = WhiteText,
                textContentColor = WhiteTextSecondary
            )
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(java.util.Locale.US, "%.1f MB", mb)
}