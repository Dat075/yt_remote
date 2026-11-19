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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.yourname.remotecontrol.model.Device
import com.yourname.remotecontrol.service.RemoteControlService
import com.yourname.remotecontrol.service.ScreenOffReceiver
import com.yourname.remotecontrol.ui.screens.DeviceListScreen
import com.yourname.remotecontrol.ui.screens.RemoteControlScreen
import com.yourname.remotecontrol.ui.theme.*
import com.yourname.remotecontrol.viewmodel.DeviceViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        // URL YouTube đang chờ mở - được set bởi Service
        @Volatile
        var pendingYoutubeUrl: String? = null
    }

    private val viewModel: DeviceViewModel by viewModels()

    private var currentScreen by mutableStateOf<Screen>(Screen.DeviceList)
    private var pairedDevice by mutableStateOf<Device?>(null)

    // Xin quyền hiển thị trên ứng dụng khác (SYSTEM_ALERT_WINDOW)
    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        checkOverlayPermission()
    }

    private var showOverlayDialog by mutableStateOf(false)
    private var showAdminDialog by mutableStateOf(false)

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
                    // Dialog xin quyền hiển thị trên ứng dụng khác
                    if (showOverlayDialog) {
                        AlertDialog(
                            onDismissRequest = { showOverlayDialog = false },
                            title = {
                                Text("Cần quyền hiển thị", fontWeight = FontWeight.Bold)
                            },
                            text = {
                                Text("Để nút \"Màn hình chính\" hoạt động khi điện thoại đang ở giao diện khác, app cần quyền \"Hiển thị trên ứng dụng khác\".\n\nBạn sẽ được chuyển đến Cài đặt để cấp quyền này.")
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    showOverlayDialog = false
                                    openOverlaySettings()
                                }) {
                                    Text("Mở Cài đặt", color = PurplePrimary)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showOverlayDialog = false }) {
                                    Text("Để sau", color = WhiteTextSecondary)
                                }
                            },
                            containerColor = DarkSurface,
                            titleContentColor = WhiteText,
                            textContentColor = WhiteTextSecondary
                        )
                    }

                    // Dialog xin quyền Device Admin (tắt màn hình)
                    if (showAdminDialog) {
                        AlertDialog(
                            onDismissRequest = { showAdminDialog = false },
                            title = {
                                Text("Quyền tắt màn hình", fontWeight = FontWeight.Bold)
                            },
                            text = {
                                Text("Để nút \"Tắt màn hình\" hoạt động, app cần quyền Quản trị thiết bị (Device Admin). Quyền này chỉ dùng để tắt màn hình, không truy cập dữ liệu cá nhân.\n\nBạn sẽ được chuyển đến màn hình kích hoạt.")
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    showAdminDialog = false
                                    activateDeviceAdmin()
                                }) {
                                    Text("Kích hoạt", color = PurplePrimary)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showAdminDialog = false }) {
                                    Text("Để sau", color = WhiteTextSecondary)
                                }
                            },
                            containerColor = DarkSurface,
                            titleContentColor = WhiteText,
                            textContentColor = WhiteTextSecondary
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

    override fun onResume() {
        super.onResume()
        // Đảm bảo service & Web Remote server luôn tự kích hoạt khi mở app
        RemoteControlService.ensureStarted(this)

        // Kiểm tra URL YouTube đang chờ từ Service
        val url = pendingYoutubeUrl
        if (url != null) {
            pendingYoutubeUrl = null
            Log.d("MainActivity", "Opening pending YouTube URL: $url")
            // Mở YouTube sau 500ms để app kịp render
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                // Mở bằng app MẶC ĐỊNH của máy (YouTube / ReVanced / trình duyệt...)
                // KHÔNG hardcode gói com.google.android.youtube
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                try {
                    startActivity(intent)
                } catch (e: Exception) {
                    val fb = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try { startActivity(fb) } catch (_: Exception) {}
                }
            }, 500)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Khi Service bắn intent mở app, kiểm tra pending URL
        val url = intent.getStringExtra("youtube_url")
        if (url != null) {
            pendingYoutubeUrl = url
        }
    }

    private fun checkOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!Settings.canDrawOverlays(this)) {
                showOverlayDialog = true
            }
        }
    }

    private fun openOverlaySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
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
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                    ComponentName(this@MainActivity, ScreenOffReceiver::class.java))
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Cần quyền này để tắt màn hình từ xa khi điều khiển thiết bị.")
            }
            startActivity(intent)
        } catch (e: Exception) {
            Log.e("MainActivity", "activateDeviceAdmin err", e)
        }
    }
}