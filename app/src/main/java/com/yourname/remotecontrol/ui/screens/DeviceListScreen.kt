package com.yourname.remotecontrol.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourname.remotecontrol.model.Device
import com.yourname.remotecontrol.ui.components.DeviceItem
import com.yourname.remotecontrol.ui.theme.*
import com.yourname.remotecontrol.viewmodel.DeviceViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceListScreen(
    viewModel: DeviceViewModel,
    onDevicePaired: (Device) -> Unit
) {
    val devices by viewModel.discoveredDevices.collectAsState()
    val isScanning by viewModel.isScanning.collectAsState()
    val localDevice by viewModel.localDevice.collectAsState()
    val isWebServerRunning by viewModel.isWebServerRunning.collectAsState()
    val webServerError by viewModel.webServerError.collectAsState()
    val pairedDevice by viewModel.pairedDevice.collectAsState()
    val isConnected by viewModel.isConnected.collectAsState()
    val toastMessage by viewModel.toastMessage.collectAsState()
    var showDeviceInfo by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            kotlinx.coroutines.delay(2000)
            viewModel.clearToast()
        }
    }

    // Khi ghép đôi thành công, navigate
    LaunchedEffect(pairedDevice, isConnected) {
        if (pairedDevice != null && isConnected) {
            onDevicePaired(pairedDevice!!)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Điều khiển từ xa",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = WhiteText
                        )
                        if (localDevice != null) {
                            Text(
                                text = "Web Remote: http://${localDevice!!.host}:${localDevice!!.port}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PurplePrimary
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showDeviceInfo = true }) {
                        Icon(Icons.Default.Info, contentDescription = "Thông tin", tint = WhiteTextSecondary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { viewModel.toggleScanning() },
                containerColor = if (isScanning) DangerColor else PurplePrimary
            ) {
                Icon(
                    imageVector = if (isScanning) Icons.Default.Stop else Icons.Default.Refresh,
                    contentDescription = if (isScanning) "Dừng quét" else "Quét lại",
                    tint = WhiteText
                )
            }
        },
        containerColor = DarkBackground
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                item(key = "web_remote_card") {
                    WebRemoteStatusCard(
                        localDevice = localDevice,
                        isRunning = isWebServerRunning,
                        error = webServerError,
                        onCopy = { url ->
                            clipboardManager.setText(AnnotatedString(url))
                            viewModel.showMessage("Đã sao chép: $url")
                        }
                    )
                }

                localDevice?.let { local ->
                    item(key = "local_header") {
                        SectionHeader("Thiết bị của bạn")
                    }
                    item(key = "local_device") {
                        DeviceItem(
                            device = local,
                            isSelected = false,
                            isConnected = false,
                            onTap = {},
                            onPair = {}
                        )
                    }
                }

                if (devices.isNotEmpty()) {
                    item(key = "remote_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Thiết bị đã tìm thấy (${devices.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = PurplePrimary
                            )
                            if (isScanning) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = PurplePrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        "Đang quét...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PurplePrimary
                                    )
                                }
                            }
                        }
                    }
                }

                items(items = devices, key = { it.id }) { device ->
                    DeviceItem(
                        device = device,
                        isSelected = pairedDevice?.id == device.id,
                        isConnected = pairedDevice?.id == device.id && isConnected,
                        onTap = { viewModel.pairWithDevice(device) },
                        onPair = { viewModel.pairWithDevice(device) }
                    )
                }

                if (isScanning && devices.isEmpty()) {
                    item(key = "scanning_state") { ScanningState() }
                } else if (!isScanning && devices.isEmpty()) {
                    item(key = "empty_state") {
                        EmptyState(modifier = Modifier.fillMaxWidth())
                    }
                }

                item(key = "bottom_spacer") { Spacer(modifier = Modifier.height(80.dp)) }
            }

            // Toast
            AnimatedVisibility(
                visible = toastMessage != null,
                enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
            ) {
                toastMessage?.let { msg ->
                    Snackbar(modifier = Modifier.padding(16.dp), shape = RoundedCornerShape(12.dp)) {
                        Text(msg)
                    }
                }
            }
        }
    }

    if (showDeviceInfo) {
        DeviceInfoDialog(
            onDismiss = { showDeviceInfo = false },
            localDevice = localDevice,
            deviceCount = devices.size,
            isScanning = isScanning,
            isConnected = isConnected,
            selectedDevice = pairedDevice,
            versionLabel = viewModel.currentVersionLabel
        )
    }
}

@Composable
private fun WebRemoteStatusCard(
    localDevice: Device?,
    isRunning: Boolean,
    error: String?,
    onCopy: (String) -> Unit
) {
    val webUrl = localDevice?.let { "http://${it.host}:${it.port}" }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isRunning && webUrl != null) ConnectedColor.copy(alpha = 0.5f) else PurplePrimary.copy(alpha = 0.4f)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (isRunning && webUrl != null) ConnectedColor else DangerColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        error != null -> "Web Remote lỗi: $error"
                        isRunning && webUrl != null -> "Web Remote trên máy tính đang bật"
                        isRunning -> "Đang chờ kết nối Wi-Fi..."
                        else -> "Đang khởi động Web Remote..."
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = WhiteText
                )
            }

            if (webUrl != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = webUrl,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = PurplePrimary,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = { onCopy(webUrl) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = DarkSurfaceVariant,
                            contentColor = WhiteText
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = "Sao chép",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sao chép", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Mở trình duyệt trên máy tính (chung Wi-Fi) và nhập đúng địa chỉ trên.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WhiteTextSecondary
                )
            } else {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Hãy kết nối điện thoại vào Wi-Fi (hoặc bật điểm phát Wi-Fi) để hiển thị địa chỉ IP nội bộ.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WhiteTextSecondary
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = PurplePrimary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.DevicesOther,
            contentDescription = null,
            modifier = Modifier.size(120.dp),
            tint = WhiteTextTertiary.copy(alpha = 0.3f)
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            "Chưa tìm thấy thiết bị nào",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = WhiteTextSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "Nhấn nút quét bên dưới để tìm các thiết bị\nđang chạy ứng dụng trong cùng mạng WiFi",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = WhiteTextTertiary
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            "Đảm bảo cả hai thiết bị:\n• Cùng mạng WiFi\n• Đã cài đặt ứng dụng\n• Đã bật WiFi",
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = WhiteTextTertiary.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun ScanningState() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(modifier = Modifier.size(48.dp), color = PurplePrimary, strokeWidth = 4.dp)
        Spacer(modifier = Modifier.height(16.dp))
        Text("Đang quét thiết bị...", style = MaterialTheme.typography.titleMedium, color = PurplePrimary)
        Spacer(modifier = Modifier.height(8.dp))
        Text("Đang tìm kiếm các thiết bị trong mạng WiFi", style = MaterialTheme.typography.bodySmall, color = WhiteTextSecondary)
    }
}

@Composable
fun DeviceInfoDialog(
    onDismiss: () -> Unit,
    localDevice: Device?,
    deviceCount: Int,
    isScanning: Boolean,
    isConnected: Boolean,
    selectedDevice: Device?,
    versionLabel: String
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Thông tin kết nối", color = WhiteText) },
        text = {
            Column {
                InfoRow("Phiên bản", versionLabel)
                InfoRow("Thiết bị", localDevice?.name ?: "N/A")
                InfoRow("Địa chỉ IP", localDevice?.host ?: "N/A")
                InfoRow("Cổng", localDevice?.port?.toString() ?: "N/A")
                if (localDevice != null) {
                    InfoRow("Web PC", "http://${localDevice.host}:${localDevice.port}")
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = DarkSurfaceVariant)
                InfoRow("Thiết bị tìm thấy", "$deviceCount")
                InfoRow("Đang quét", if (isScanning) "Có" else "Không")
                InfoRow("Trạng thái", if (isConnected) "Đã ghép đôi" else "Chưa ghép đôi")
                if (selectedDevice != null && !selectedDevice.isLocal) {
                    InfoRow("Đã ghép đôi với", selectedDevice.name)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = DarkSurfaceVariant)
                Text(
                    "Công nghệ: UDP Broadcast + TCP/HTTP\nServer: NanoHTTPD (Web Remote PC)\nPlayer: App YouTube mặc định",
                    style = MaterialTheme.typography.bodySmall,
                    color = WhiteTextTertiary
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
        containerColor = DarkSurface,
        titleContentColor = WhiteText,
        textContentColor = WhiteText
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = WhiteTextSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = WhiteText)
    }
}
