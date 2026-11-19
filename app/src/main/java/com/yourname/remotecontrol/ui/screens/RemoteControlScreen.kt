package com.yourname.remotecontrol.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yourname.remotecontrol.model.Device
import com.yourname.remotecontrol.ui.theme.*
import com.yourname.remotecontrol.viewmodel.DeviceViewModel

/**
 * Giao diện điều khiển từ xa sau khi đã ghép đôi với thiết bị.
 * Theme: Đen - Tím, chữ trắng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteControlScreen(
    viewModel: DeviceViewModel,
    pairedDevice: Device,
    onDisconnect: () -> Unit
) {
    val isConnected by viewModel.isConnected.collectAsState()
    var youtubeUrl by remember { mutableStateOf("") }
    var videoTitle by remember { mutableStateOf("") }
    var isPlayPauseActive by remember { mutableStateOf(false) }
    var volume by remember { mutableIntStateOf(75) }
    val focusManager = LocalFocusManager.current

    val sendVideo = sendVideo@{
        val url = youtubeUrl.trim()
        if (url.isEmpty()) return@sendVideo
        viewModel.sendLoadVideo(url)
        isPlayPauseActive = true
        focusManager.clearFocus()
    }

    // Tự lấy tên video khi dán link YouTube hợp lệ
    LaunchedEffect(youtubeUrl) {
        videoTitle = ""
        if (youtubeUrl.isNotBlank() && extractVideoId(youtubeUrl) != null) {
            val title = viewModel.fetchVideoTitle(youtubeUrl.trim())
            if (title != null) {
                videoTitle = title
            }
        }
    }

    // Theo dõi trạng thái kết nối
    LaunchedEffect(isConnected) {
        if (!isConnected) {
            onDisconnect()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = pairedDevice.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = WhiteText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${pairedDevice.host}:${pairedDevice.port}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isConnected) ConnectedColor else DisconnectedColor
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onDisconnect) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Ngắt kết nối",
                            tint = WhiteText
                        )
                    }
                },
                actions = {
                    Box(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isConnected) ConnectedColor else DangerColor)
                    )
                    Text(
                        text = if (isConnected) "Đã ghép đôi" else "Mất kết nối",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isConnected) ConnectedColor else DangerColor,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DarkBackground
                )
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // ===== 1. Hai phím chức năng: Tắt màn hình & Home =====
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { viewModel.sendLockScreen() },
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DarkSurfaceVariant,
                        contentColor = WhiteText
                    )
                ) {
                    Icon(
                        Icons.Default.PowerSettingsNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = PurplePrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Tắt màn hình", fontWeight = FontWeight.Medium)
                }

                Button(
                    onClick = { viewModel.sendOpenApp() },
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DarkSurfaceVariant,
                        contentColor = WhiteText
                    )
                ) {
                    Icon(
                        Icons.Default.Home,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = PurplePrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Home", fontWeight = FontWeight.Medium)
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ===== 2. 1 ô điền link YouTube + 1 nút Gửi đến máy phát =====
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                ) {
                    Text(
                        text = "Link YouTube",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = WhiteText
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = youtubeUrl,
                        onValueChange = { youtubeUrl = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("Dán link YouTube tại đây...", color = WhiteTextTertiary)
                        },
                        singleLine = true,
                        trailingIcon = {
                            if (youtubeUrl.isNotEmpty()) {
                                IconButton(onClick = { youtubeUrl = "" }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Xóa",
                                        tint = WhiteTextSecondary
                                    )
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Send
                        ),
                        keyboardActions = KeyboardActions(onSend = { sendVideo() }),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = WhiteText,
                            unfocusedTextColor = WhiteText,
                            cursorColor = PurplePrimary,
                            focusedBorderColor = PurplePrimary,
                            unfocusedBorderColor = DarkSurfaceVariant,
                            focusedContainerColor = DarkSurfaceVariant.copy(alpha = 0.6f),
                            unfocusedContainerColor = DarkSurfaceVariant.copy(alpha = 0.6f),
                            focusedPlaceholderColor = WhiteTextTertiary,
                            unfocusedPlaceholderColor = WhiteTextTertiary
                        )
                    )

                    if (videoTitle.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "🎬 $videoTitle",
                            style = MaterialTheme.typography.labelSmall,
                            color = PurplePrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { sendVideo() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ButtonPurple,
                            contentColor = WhiteText
                        ),
                        enabled = youtubeUrl.isNotBlank()
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Gửi đến máy phát", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // ===== 3. Bảng điều khiển: Trước | Phát / Tạm dừng | Tiếp =====
            Text(
                text = "ĐIỀU KHIỂN PHÁT",
                style = MaterialTheme.typography.labelMedium,
                color = WhiteTextTertiary,
                letterSpacing = 2.sp,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerControlButton(
                    icon = Icons.Default.SkipPrevious,
                    label = "Trước",
                    size = 60.dp,
                    iconSize = 30.dp,
                    color = Brush.linearGradient(listOf(DarkSurfaceVariant, DarkSurface)),
                    onClick = { viewModel.sendPrevious() }
                )

                PlayerControlButton(
                    icon = if (isPlayPauseActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                    label = "Phát / Tạm dừng",
                    size = 76.dp,
                    iconSize = 38.dp,
                    color = Brush.linearGradient(listOf(PurplePrimary, PurpleDark)),
                    onClick = {
                        viewModel.sendPlayPause()
                        isPlayPauseActive = !isPlayPauseActive
                    }
                )

                PlayerControlButton(
                    icon = Icons.Default.SkipNext,
                    label = "Tiếp",
                    size = 60.dp,
                    iconSize = 30.dp,
                    color = Brush.linearGradient(listOf(DarkSurfaceVariant, DarkSurface)),
                    onClick = { viewModel.sendNext() }
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            // ===== 4. Các mức âm lượng: 75 80 85 90 100 =====
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ÂM LƯỢNG",
                    style = MaterialTheme.typography.labelMedium,
                    color = WhiteTextTertiary,
                    letterSpacing = 2.sp
                )
                Spacer(modifier = Modifier.weight(1f))
                Icon(
                    Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    tint = WhiteTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "$volume%",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = PurplePrimary
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val presets = listOf(75, 80, 85, 90, 100)
                presets.forEach { level ->
                    val isSelected = volume == level
                    Button(
                        onClick = {
                            volume = level
                            viewModel.sendSetVolume(level)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isSelected) PurplePrimary else DarkSurfaceVariant,
                            contentColor = if (isSelected) WhiteText else WhiteTextSecondary
                        )
                    ) {
                        Text(
                            text = "$level",
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 15.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // ===== Ngắt ghép đôi =====
            OutlinedButton(
                onClick = onDisconnect,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, DangerColor.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = DangerColor
                )
            ) {
                Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Ngắt ghép đôi", fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun PlayerControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    color: Brush,
    onClick: () -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(200),
        label = "scale"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = WhiteText,
                modifier = Modifier
                    .size(iconSize)
                    .scale(scale)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = WhiteTextSecondary
        )
    }
}

/** Trích video ID từ link YouTube (hỗ trợ youtube.com/watch, youtu.be, shorts, embed) */
private fun extractVideoId(url: String): String? {
    if (url.isBlank()) return null
    val youtuBeRegex = Regex("""youtu\.be/([a-zA-Z0-9_-]{11})""")
    youtuBeRegex.find(url)?.let { return it.groupValues[1] }
    val watchRegex = Regex("""[?&]v=([a-zA-Z0-9_-]{11})""")
    watchRegex.find(url)?.let { return it.groupValues[1] }
    val embedRegex = Regex("""/embed/([a-zA-Z0-9_-]{11})""")
    embedRegex.find(url)?.let { return it.groupValues[1] }
    val shortsRegex = Regex("""/shorts/([a-zA-Z0-9_-]{11})""")
    shortsRegex.find(url)?.let { return it.groupValues[1] }
    val directRegex = Regex("""^([a-zA-Z0-9_-]{11})$""")
    directRegex.find(url.trim())?.let { return it.groupValues[1] }
    return null
}
