package com.yourname.remotecontrol.ui.screens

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yourname.remotecontrol.model.Device
import com.yourname.remotecontrol.service.YouTubeHelper
import com.yourname.remotecontrol.service.YouTubeLinkInfo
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
    var linkInfo by remember { mutableStateOf<YouTubeLinkInfo?>(null) }
    var repeatCount by remember { mutableIntStateOf(1) }
    var autoPlaylist by remember { mutableStateOf(true) }
    var preferMusic by remember { mutableStateOf(true) }
    var activeStoppable by remember { mutableStateOf(false) }
    var isPlayPauseActive by remember { mutableStateOf(false) }
    var volume by remember { mutableIntStateOf(75) }
    val focusManager = LocalFocusManager.current
    val isMixOrPlaylist = remember(youtubeUrl, linkInfo) {
        linkInfo?.isPlaylist == true || YouTubeHelper.isPlaylistOrMix(youtubeUrl)
    }

    val sendVideo = sendVideo@{
        val url = youtubeUrl.trim()
        if (url.isEmpty()) return@sendVideo
        viewModel.sendLoadVideo(url, repeatCount, autoPlaylist, preferMusic)
        activeStoppable = repeatCount > 1 || (YouTubeHelper.isPlaylistOrMix(url) && autoPlaylist)
        isPlayPauseActive = true
        focusManager.clearFocus()
    }

    // Tự lấy tên video / danh sách kết hợp khi dán link YouTube hợp lệ
    LaunchedEffect(youtubeUrl) {
        linkInfo = null
        val trimmed = youtubeUrl.trim()
        if (trimmed.isNotBlank() && (YouTubeHelper.extractVideoId(trimmed) != null || YouTubeHelper.isPlaylistOrMix(trimmed))) {
            linkInfo = viewModel.fetchLinkInfo(trimmed)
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
                QuickActionButton(
                    icon = Icons.Default.PowerSettingsNew,
                    label = "Tắt màn hình",
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.sendLockScreen() }
                )
                QuickActionButton(
                    icon = Icons.Default.Home,
                    label = "Home",
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.sendOpenApp() }
                )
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

                    val displayTitle = linkInfo?.playlistTitle?.takeIf { it.isNotBlank() }
                        ?: linkInfo?.title?.takeIf { it.isNotBlank() }
                    if (displayTitle != null || isMixOrPlaylist) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val trackSuffix = if (linkInfo?.tracks?.isNotEmpty() == true) {
                            " (${linkInfo!!.tracks.size} bài)"
                        } else ""
                        Text(
                            text = if (isMixOrPlaylist) {
                                "🎶 ${displayTitle ?: "Danh sách kết hợp"}$trackSuffix"
                            } else {
                                "🎬 $displayTitle"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = PurplePrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Ưu tiên mở qua YouTube Music khi link video đơn có thể mở được
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(DarkSurfaceVariant.copy(alpha = 0.5f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = if (preferMusic) PurplePrimary else WhiteTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Ưu tiên YouTube Music",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = WhiteText
                                )
                                Text(
                                    text = if (preferMusic) "Video đơn sẽ mở bằng YouTube Music"
                                    else "Mở bằng app YouTube như bình thường",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WhiteTextTertiary
                                )
                            }
                        }
                        Switch(
                            checked = preferMusic,
                            onCheckedChange = { preferMusic = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = WhiteText,
                                checkedTrackColor = PurplePrimary
                            )
                        )
                    }

                    if (isMixOrPlaylist) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(DarkSurfaceVariant.copy(alpha = 0.5f))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Tự chuyển bài theo danh sách",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = WhiteText
                                )
                                Text(
                                    text = if (autoPlaylist) "Tự phát lần lượt các bài trong Mix" else "Mở trực tiếp bằng app YouTube",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WhiteTextTertiary
                                )
                            }
                            Switch(
                                checked = autoPlaylist,
                                onCheckedChange = { autoPlaylist = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = WhiteText,
                                    checkedTrackColor = PurplePrimary
                                )
                            )
                        }

                        val tracks = linkInfo?.tracks.orEmpty()
                        if (tracks.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 170.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(DarkBackground.copy(alpha = 0.65f))
                                    .verticalScroll(rememberScrollState())
                                    .padding(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                tracks.forEachIndexed { idx, track ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                val trackUrl = YouTubeHelper.buildTrackUrl(
                                                    videoId = track.videoId,
                                                    playlistId = linkInfo?.playlistId,
                                                    indexOneBased = idx + 1
                                                )
                                                viewModel.sendLoadVideo(trackUrl, 1, false)
                                                activeStoppable = false
                                                isPlayPauseActive = true
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${idx + 1}.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = WhiteTextTertiary,
                                            modifier = Modifier.width(24.dp)
                                        )
                                        Text(
                                            text = track.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = WhiteText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (track.durationText.isNotBlank()) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = track.durationText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = WhiteTextSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Bộ chọn số lần lặp clip (mặc định 1, nút - / +)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(DarkSurfaceVariant.copy(alpha = 0.5f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Repeat,
                                contentDescription = null,
                                tint = if (repeatCount > 1) PurplePrimary else WhiteTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Số lần lặp",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = WhiteText
                                )
                                Text(
                                    text = if (repeatCount == 1) "Mặc định: phát 1 lần" else "Phát lặp lại $repeatCount lần",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (repeatCount > 1) PurplePrimary else WhiteTextTertiary
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledIconButton(
                                onClick = { if (repeatCount > 1) repeatCount-- },
                                enabled = repeatCount > 1,
                                modifier = Modifier.size(34.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = DarkSurfaceVariant,
                                    contentColor = WhiteText,
                                    disabledContainerColor = DarkSurfaceVariant.copy(alpha = 0.4f),
                                    disabledContentColor = WhiteTextTertiary.copy(alpha = 0.4f)
                                )
                            ) {
                                Icon(
                                    Icons.Default.Remove,
                                    contentDescription = "Giảm số lần lặp",
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            Text(
                                text = "$repeatCount",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (repeatCount > 1) PurplePrimary else WhiteText,
                                modifier = Modifier.widthIn(min = 26.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )

                            FilledIconButton(
                                onClick = { if (repeatCount < 99) repeatCount++ },
                                enabled = repeatCount < 99,
                                modifier = Modifier.size(34.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = DarkSurfaceVariant,
                                    contentColor = WhiteText
                                )
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = "Tăng số lần lặp",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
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
                        Text(
                            text = if (repeatCount > 1) "Gửi đến máy phát (lặp $repeatCount lần)" else "Gửi đến máy phát",
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (activeStoppable) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                viewModel.sendCancelRepeat()
                                activeStoppable = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, DangerColor.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerColor)
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Dừng lặp / danh sách", style = MaterialTheme.typography.labelLarge)
                        }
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
private fun QuickActionButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = DarkSurfaceVariant,
            contentColor = WhiteText
        )
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = PurplePrimary)
        Spacer(modifier = Modifier.width(8.dp))
        Text(label, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PlayerControlButton(
    icon: ImageVector,
    label: String,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    color: Brush,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = WhiteText,
                modifier = Modifier.size(iconSize)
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
