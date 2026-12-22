package com.yourname.remotecontrol.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import com.yourname.remotecontrol.MainActivity
import com.yourname.remotecontrol.R
import com.yourname.remotecontrol.model.Device
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Các lệnh điều khiển từ xa phát sự kiện tới UI / ViewModel.
 */
sealed class RemoteCommand {
    data class Paired(val senderName: String) : RemoteCommand()
    data class LoadVideo(val url: String, val repeatCount: Int = 1) : RemoteCommand()
}

data class ServiceState(
    val discoveredDevices: List<Device> = emptyList(),
    val isScanning: Boolean = false,
    val localDevice: Device? = null,
    val isWebServerRunning: Boolean = false,
    val webServerError: String? = null,
    val repeatCurrent: Int = 0,
    val repeatTotal: Int = 0,
    val playlistTitle: String = "",
    val trackCurrent: Int = 0,
    val trackTotal: Int = 0,
    val currentTrackTitle: String = ""
)

class RemoteControlService : Service() {

    companion object {
        const val TAG = "RemoteControlSvc"
        const val HTTP_PORT = 8765
        const val TCP_PORT = 9091
        const val DISCOVERY_PORT = 8766
        private const val NOTIFICATION_ID = 3001
        private const val CHANNEL_ID = "remote_control_svc"
        private const val YOUTUBE_OPEN_CHANNEL = "youtube_open_video"
        const val MUSIC_PACKAGE_NAME = "app.morphe.android.apps.youtube.music"
        const val GOOGLE_MUSIC_PACKAGE_NAME = "com.google.android.apps.youtube.music"

        const val ACTION_TOGGLE_SCAN = "com.yourname.remotecontrol.TOGGLE_SCAN"
        const val ACTION_ENSURE_RUNNING = "com.yourname.remotecontrol.ENSURE_RUNNING"

        val currentState = MutableStateFlow(ServiceState())
        val commandEvents = MutableSharedFlow<RemoteCommand>(extraBufferCapacity = 64)
        val toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)

        fun ensureStarted(context: Context) {
            val intent = Intent(context.applicationContext, RemoteControlService::class.java).apply {
                action = ACTION_ENSURE_RUNNING
            }
            try {
                context.applicationContext.startForegroundService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "ensureStarted failed", e)
            }
        }
    }

    private var httpServer: NanoHTTPD? = null
    private var tcpServer: ServerSocket? = null
    private var tcpServerJob: Job? = null
    private var discoveryScope: CoroutineScope? = null
    private var repeatJob: Job? = null
    @Volatile
    private var repeatSequenceId: Long = 0L

    private val deviceId = UUID.randomUUID().toString()
    private val deviceName = "RemoteControl-${Build.MODEL}"
    private val mainHandler = Handler(Looper.getMainLooper())
    private var audioManager: AudioManager? = null
    private val lastSeenMap = ConcurrentHashMap<String, Long>()
    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val iconBytes: ByteArray? by lazy {
        try {
            resources.openRawResource(R.drawable.ic_launcher_dog).use { it.readBytes() }
        } catch (_: Exception) {
            null
        }
    }

    @Volatile
    private var isStartingHttp = false

    @Volatile
    private var activeHttpPort = HTTP_PORT

    private fun updateState(update: (ServiceState) -> ServiceState) {
        currentState.value = update(currentState.value)
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RemoteControl::WakeLock").apply { acquire() }
        } catch (e: Exception) {
            Log.e(TAG, "WakeLock error", e)
        }

        ensureNotificationChannel(CHANNEL_ID, "Remote Control", NotificationManager.IMPORTANCE_LOW, "Dịch vụ điều khiển từ xa", silent = true)
        startForeground(NOTIFICATION_ID, buildNotification("Đang chạy", "Đang khởi động Web Remote..."))

        ensureHttpServerRunning()
        startTcpServer()
        startDiscovery()
        startLocalIpMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "STOP" -> stopSelf()
            ACTION_TOGGLE_SCAN -> if (currentState.value.isScanning) stopDiscovery() else startDiscovery()
            ACTION_ENSURE_RUNNING, null -> {
                ensureHttpServerRunning()
                refreshLocalDevice()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cancelRepeatPlayback()
        stopDiscovery()
        try { httpServer?.stop() } catch (_: Exception) {}
        tcpServerJob?.cancel()
        try { tcpServer?.close() } catch (_: Exception) {}
        serviceScope.cancel()
        try { wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    // ==================== Notification ====================

    private fun ensureNotificationChannel(
        id: String,
        name: String,
        importance: Int,
        desc: String,
        silent: Boolean = false
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(id) == null) {
                val channel = NotificationChannel(id, name, importance).apply {
                    description = desc
                    if (silent) setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(title: String, content: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    // ==================== HTTP Server ====================

    private fun ensureHttpServerRunning() {
        if (httpServer?.isAlive == true || isStartingHttp) return
        isStartingHttp = true
        serviceScope.launch(Dispatchers.IO) {
            try {
                startHttpServerInternal()
            } finally {
                isStartingHttp = false
            }
        }
    }

    private fun createHttpServer(port: Int): NanoHTTPD {
        val server = object : NanoHTTPD("0.0.0.0", port) {
            override fun serve(session: IHTTPSession): Response {
                val uri = session.uri ?: "/"
                val method = session.method
                if (method == Method.OPTIONS) {
                    return withCorsHeaders(newFixedLengthResponse(Response.Status.OK, "text/plain", ""))
                }

                val resp = when (uri) {
                    "/", "/index.html" -> newFixedLengthResponse(
                        Response.Status.OK,
                        "text/html; charset=utf-8",
                        WebRemotePage.HTML
                    )
                    "/icon.png", "/favicon.ico" -> handleIcon()
                    "/ping" -> json(JSONObject().put("status", "ok").put("device", Build.MODEL))
                    "/api/status" -> {
                        val s = currentState.value
                        json(
                            JSONObject()
                                .put("status", "ok")
                                .put("device", Build.MODEL)
                                .put("host", getLocalIp() ?: "")
                                .put("port", activeHttpPort)
                                .put("repeatCurrent", s.repeatCurrent)
                                .put("repeatTotal", s.repeatTotal)
                                .put("playlistTitle", s.playlistTitle)
                                .put("trackCurrent", s.trackCurrent)
                                .put("trackTotal", s.trackTotal)
                                .put("currentTrackTitle", s.currentTrackTitle)
                        )
                    }
                    "/api/oembed" -> {
                        val target = session.parameters["url"]?.firstOrNull().orEmpty()
                        if (target.isBlank()) {
                            json(JSONObject().put("title", ""))
                        } else {
                            val info = YouTubeHelper.fetchLinkInfo(target)
                            val tracksArr = JSONArray()
                            info.tracks.forEach { t ->
                                tracksArr.put(
                                    JSONObject()
                                        .put("videoId", t.videoId)
                                        .put("title", t.title)
                                        .put("durationText", t.durationText)
                                )
                            }
                            json(
                                JSONObject()
                                    .put("title", info.title.orEmpty())
                                    .put("isPlaylist", info.isPlaylist)
                                    .put("playlistId", info.playlistId.orEmpty())
                                    .put("playlistTitle", info.playlistTitle.orEmpty())
                                    .put("tracks", tracksArr)
                            )
                        }
                    }
                    "/api/open-app" -> {
                        mainHandler.post { openAppHome() }
                        json(JSONObject().put("status", "ok"))
                    }
                    "/api/lock-screen" -> {
                        mainHandler.post { lockScreen() }
                        json(JSONObject().put("status", "ok"))
                    }
                    "/pair" -> {
                        val name = session.parameters["name"]?.firstOrNull() ?: "Unknown"
                        mainHandler.post { commandEvents.tryEmit(RemoteCommand.Paired(name)) }
                        json(JSONObject().put("status", "ok").put("paired", true))
                    }
                    "/player/load" -> handleLoad(session, method)
                    "/player/cancel-repeat" -> {
                        cancelRepeatPlayback()
                        json(JSONObject().put("status", "ok"))
                    }
                    "/player/pause" -> handleMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                    "/player/play-pause" -> handleMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    "/player/previous" -> handleMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    "/player/next" -> handleMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                    "/player/volume" -> handleVolume(session, method)
                    else -> json(JSONObject().put("error", "Unknown: $uri"))
                }
                return withCorsHeaders(resp)
            }
        }
        server.setServerSocketFactory(NanoHTTPD.ServerSocketFactory {
            ServerSocket().apply { reuseAddress = true }
        })
        return server
    }

    private fun startHttpServerInternal() {
        if (httpServer?.isAlive == true) {
            updateState { it.copy(isWebServerRunning = true, webServerError = null) }
            return
        }

        try { httpServer?.stop() } catch (_: Exception) {}
        httpServer = null

        val candidatePorts = listOf(HTTP_PORT, 8768, 8769, 8770, 8888, 0)
        var lastError: Exception? = null

        for (port in candidatePorts) {
            val server = createHttpServer(port)
            try {
                server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                if (server.isAlive) {
                    httpServer = server
                    activeHttpPort = server.listeningPort
                    updateState { it.copy(isWebServerRunning = true, webServerError = null) }
                    refreshLocalDevice()
                    Log.d(TAG, "HTTP server started on 0.0.0.0:$activeHttpPort")
                    return
                }
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Port $port failed: ${e.message}")
                try { server.stop() } catch (_: Exception) {}
            }
        }

        Log.e(TAG, "All HTTP ports failed", lastError)
        updateState {
            it.copy(
                isWebServerRunning = false,
                webServerError = lastError?.message ?: "Không mở được cổng Web Remote"
            )
        }
    }

    private fun withCorsHeaders(response: Response): Response = response.apply {
        addHeader("Access-Control-Allow-Origin", "*")
        addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        addHeader("Access-Control-Allow-Headers", "Content-Type")
        addHeader("Cache-Control", "no-store")
    }

    // ==================== HTTP Handlers ====================

    private fun handleIcon(): Response {
        val bytes = iconBytes ?: return NanoHTTPD.newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")
        return NanoHTTPD.newFixedLengthResponse(
            Response.Status.OK,
            "image/png",
            ByteArrayInputStream(bytes),
            bytes.size.toLong()
        )
    }

    private fun handleLoad(session: IHTTPSession, method: NanoHTTPD.Method): Response {
        val bodyJson = parseJsonBody(session, method)
        val url = session.parameters["url"]?.firstOrNull()
            ?: bodyJson?.optString("url")
            ?: ""
        if (url.isBlank()) {
            return json(JSONObject().put("error", "Missing url"))
        }
        val repeatCount = (
            session.parameters["repeatCount"]?.firstOrNull()?.toIntOrNull()
                ?: session.parameters["repeat"]?.firstOrNull()?.toIntOrNull()
                ?: bodyJson?.optInt("repeatCount", 1)
                ?: 1
        ).coerceIn(1, 99)
        val autoPlaylist = session.parameters["autoPlaylist"]?.firstOrNull()?.toBooleanStrictOrNull()
            ?: bodyJson?.optBoolean("autoPlaylist", true)
            ?: true
        val source = session.parameters["source"]?.firstOrNull()
            ?: bodyJson?.optString("source", "YOUTUBE")
            ?: "YOUTUBE"
        handleYoutubeRequest(url, repeatCount, autoPlaylist, source)
        return json(
            JSONObject()
                .put("status", "ok")
                .put("url", url)
                .put("repeatCount", repeatCount)
                .put("autoPlaylist", autoPlaylist)
                .put("source", source)
        )
    }

    private fun handleMediaKey(keyCode: Int): Response {
        mainHandler.post { dispatchMediaKey(keyCode) }
        return json(JSONObject().put("status", "ok"))
    }

    private fun handleVolume(session: IHTTPSession, method: NanoHTTPD.Method): Response {
        val volStr = session.parameters["volume"]?.firstOrNull()
            ?: parseJsonBody(session, method)?.optString("volume")
            ?: "50"
        val vol = volStr.toIntOrNull()?.coerceIn(0, 100) ?: 50
        mainHandler.post { applyVolume(vol) }
        return json(JSONObject().put("status", "ok").put("volume", vol))
    }

    // ==================== TCP Command Server ====================

    private fun startTcpServer() {
        tcpServerJob = serviceScope.launch(Dispatchers.IO) {
            try {
                tcpServer = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(TCP_PORT))
                }
                while (isActive) {
                    val socket = tcpServer?.accept() ?: break
                    socket.tcpNoDelay = true
                    launch { handleTcpClient(socket) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "TCP server err: ${e.message}")
            }
        }
    }

    private fun handleTcpClient(socket: java.net.Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), "UTF-8"))
            while (serviceScope.isActive) {
                val line = reader.readLine() ?: break
                try {
                    val json = JSONObject(line)
                    when (json.optString("type", "")) {
                        "YOUTUBE" -> {
                            val url = json.optString("youtubeUrl", "")
                            val repeatCount = json.optInt("repeatCount", 1).coerceIn(1, 99)
                            val autoPlaylist = json.optBoolean("autoPlaylist", true)
                            val source = json.optString("source", "YOUTUBE")
                            if (url.isNotEmpty()) {
                                handleYoutubeRequest(url, repeatCount, autoPlaylist, source)
                            }
                        }
                        "CANCEL_REPEAT" -> cancelRepeatPlayback()
                        "PAUSE_ALL" -> mainHandler.post { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE) }
                        "PAUSE_YOUTUBE", "PLAY_PAUSE" -> mainHandler.post { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                        "PREVIOUS" -> mainHandler.post { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                        "NEXT" -> mainHandler.post { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
                        "OPEN_APP" -> mainHandler.post { openAppHome() }
                        "VOLUME" -> {
                            val vol = json.optInt("volumeValue", 50).coerceIn(0, 100)
                            mainHandler.post { applyVolume(vol) }
                        }
                        "LOCK_SCREEN" -> mainHandler.post { lockScreen() }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "TCP parse err: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "TCP client err: ${e.message}")
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    // ==================== Device Actions ====================

    private fun handleYoutubeRequest(
        url: String,
        repeatCount: Int,
        autoPlaylist: Boolean = true,
        source: String = "YOUTUBE"
    ) {
        val count = repeatCount.coerceIn(1, 99)
        cancelRepeatPlayback()

        val openAsMusic = source == "YOUTUBE_MUSIC"
        val initialUrl = if (openAsMusic) YouTubeHelper.normalizeMusicUrl(url) else YouTubeHelper.normalizeYouTubeUrl(url)
        mainHandler.post { if (openAsMusic) openYouTubeMusic(initialUrl) else openYouTube(initialUrl) }
        commandEvents.tryEmit(RemoteCommand.LoadVideo(initialUrl, count))

        val isPlaylist = YouTubeHelper.isPlaylistOrMix(initialUrl)
        if (!isPlaylist && count <= 1) return
        if (isPlaylist && !autoPlaylist && count <= 1) return

        val seqId = ++repeatSequenceId
        repeatJob = serviceScope.launch(Dispatchers.IO) {
            try {
                if (isPlaylist && autoPlaylist) {
                    val linkInfo = YouTubeHelper.fetchLinkInfo(initialUrl)
                    val tracks = linkInfo.tracks
                    if (tracks.isNotEmpty()) {
                        val currentVideoId = YouTubeHelper.extractVideoId(initialUrl)
                        val startIdx = tracks.indexOfFirst { it.videoId == currentVideoId }.let { if (it >= 0) it else 0 }
                        val plTitle = linkInfo.playlistTitle ?: "Danh sách kết hợp"

                        for (round in 1..count) {
                            val fromIdx = if (round == 1) startIdx else 0
                            for (idx in fromIdx until tracks.size) {
                                if (!isActive) return@launch
                                val track = tracks[idx]
                                updateState {
                                    it.copy(
                                        repeatCurrent = if (count > 1) round else 0,
                                        repeatTotal = if (count > 1) count else 0,
                                        playlistTitle = plTitle,
                                        trackCurrent = idx + 1,
                                        trackTotal = tracks.size,
                                        currentTrackTitle = track.title
                                    )
                                }

                                if (!(round == 1 && idx == startIdx)) {
                                    toastMessages.tryEmit("Phát (${idx + 1}/${tracks.size}): ${track.title}")
                                    val builtUrl = YouTubeHelper.buildTrackUrl(
                                        videoId = track.videoId,
                                        playlistId = linkInfo.playlistId,
                                        indexOneBased = idx + 1,
                                        startFromBeginning = true
                                    )
                                    val nextUrl = if (openAsMusic) YouTubeHelper.normalizeMusicUrl(builtUrl) else builtUrl
                                    mainHandler.post {
                                        if (openAsMusic) openYouTubeMusic(nextUrl) else openYouTube(nextUrl)
                                    }
                                }

                                val durationMs = track.durationMs
                                    ?: YouTubeHelper.fetchVideoDurationMs(track.videoId)
                                if (durationMs == null || durationMs <= 0L) {
                                    toastMessages.tryEmit("Không lấy được thời lượng bài, dừng tự chuyển bài")
                                    return@launch
                                }
                                delay(durationMs + 3500L)
                            }
                        }
                        return@launch
                    } else if (count <= 1) {
                        return@launch
                    }
                }

                if (count <= 1) return@launch

                updateState { it.copy(repeatCurrent = 1, repeatTotal = count) }
                val durationMs = YouTubeHelper.fetchVideoDurationMs(initialUrl)
                if (durationMs == null || durationMs <= 0L) {
                    toastMessages.tryEmit("Không lấy được thời lượng clip, chỉ phát 1 lần")
                    return@launch
                }

                // Chờ thời lượng clip + ~3.5s cho độ trễ mở app YouTube và tải video
                val cycleWaitMs = durationMs + 3500L
                val replayUrl = if (openAsMusic) {
                    YouTubeHelper.normalizeMusicUrl(YouTubeHelper.buildReplayUrl(initialUrl))
                } else {
                    YouTubeHelper.buildReplayUrl(initialUrl)
                }

                for (turn in 2..count) {
                    delay(cycleWaitMs)
                    if (!isActive) return@launch
                    updateState { it.copy(repeatCurrent = turn, repeatTotal = count) }
                    toastMessages.tryEmit("Phát lặp lại ($turn/$count)")
                    mainHandler.post {
                        if (openAsMusic) openYouTubeMusic(replayUrl) else openYouTube(replayUrl)
                    }
                }

                // Giữ trạng thái hiển thị đến khi lượt cuối phát xong
                delay(cycleWaitMs)
            } finally {
                if (repeatSequenceId == seqId) {
                    updateState {
                        it.copy(
                            repeatCurrent = 0,
                            repeatTotal = 0,
                            playlistTitle = "",
                            trackCurrent = 0,
                            trackTotal = 0,
                            currentTrackTitle = ""
                        )
                    }
                }
            }
        }
    }

    private fun cancelRepeatPlayback() {
        repeatSequenceId++
        repeatJob?.cancel()
        repeatJob = null
        val s = currentState.value
        if (s.repeatCurrent != 0 || s.repeatTotal != 0 || s.trackTotal != 0 || s.playlistTitle.isNotEmpty()) {
            updateState {
                it.copy(
                    repeatCurrent = 0,
                    repeatTotal = 0,
                    playlistTitle = "",
                    trackCurrent = 0,
                    trackTotal = 0,
                    currentTrackTitle = ""
                )
            }
        }
    }

    private fun openYouTube(url: String) {
        // Dùng helper để ghi nhận thời điểm yêu cầu (URL chỉ còn hạn 15s)
        MainActivity.setPendingYouTubeUrl(url)
        launchMainActivity(
            youtubeUrl = url,
            openAsMusic = false,
            channelId = YOUTUBE_OPEN_CHANNEL,
            channelName = "Mở video YouTube",
            notificationId = 3002,
            title = "YouTube Remote",
            text = "Đang mở video...",
            preferOverlay = true
        )
    }

    private fun openYouTubeMusic(url: String) {
        // Dùng helper để ghi nhận thời điểm yêu cầu (URL chỉ còn hạn 15s)
        MainActivity.setPendingYouTubeMusicUrl(url)
        launchMainActivity(
            youtubeUrl = url,
            openAsMusic = true,
            channelId = YOUTUBE_OPEN_CHANNEL,
            channelName = "Mở video YouTube",
            notificationId = 3002,
            title = "YouTube Remote",
            text = "Đang mở video trên YouTube Music...",
            preferOverlay = true
        )
    }

    private fun openAppHome() {
        launchMainActivity(
            youtubeUrl = null,
            openAsMusic = false,
            channelId = CHANNEL_ID,
            channelName = "Remote Control",
            notificationId = 9999,
            title = "Màn hình chính",
            text = "Đang mở app...",
            preferOverlay = false
        )
    }

    private fun launchMainActivity(
        youtubeUrl: String?,
        openAsMusic: Boolean,
        channelId: String,
        channelName: String,
        notificationId: Int,
        title: String,
        text: String,
        preferOverlay: Boolean
    ) {
        try {
            wakeAndUnlockScreen()
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                if (youtubeUrl != null) putExtra("youtube_url", youtubeUrl)
                if (openAsMusic) putExtra("open_as_music", true)
            }

            if (preferOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
                try {
                    startActivity(intent)
                    return
                } catch (e: Exception) {
                    Log.w(TAG, "startActivity failed: ${e.message}")
                }
            }

            ensureNotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_HIGH, text, silent = true)
            val pi = PendingIntent.getActivity(
                this,
                notificationId,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .setTimeoutAfter(3000)
                .build()

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(notificationId, notification)
            mainHandler.postDelayed({
                try { nm.cancel(notificationId) } catch (_: Exception) {}
            }, 3000)
        } catch (e: Exception) {
            Log.e(TAG, "launchMainActivity err", e)
            try {
                startActivity(Intent(this, MainActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            } catch (_: Exception) {}
        }
    }

    private fun applyVolume(vol: Int) {
        try {
            val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, vol * max / 100, 0)
        } catch (e: Exception) {
            Log.e(TAG, "Volume err", e)
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        try {
            audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } catch (e: Exception) {
            Log.e(TAG, "MediaKey err", e)
        }
    }

    private fun wakeAndUnlockScreen() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "RemoteControl::OpenAppWake"
            )
            wl.acquire(2000)
        } catch (e: Exception) {
            Log.e(TAG, "wakeAndUnlockScreen err", e)
        }
    }

    private fun lockScreen() {
        try {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val adminComponent = ComponentName(this, ScreenOffReceiver::class.java)
            if (dpm.isAdminActive(adminComponent)) {
                dpm.lockNow()
            } else {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                    putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "Cần quyền Quản trị thiết bị để tắt màn hình từ xa khi điều khiển."
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "lockScreen err", e)
        }
    }

    // ==================== UDP Discovery ====================

    private fun startDiscovery() {
        if (currentState.value.isScanning) return
        updateState { it.copy(isScanning = true) }
        discoveryScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        discoveryScope?.launch { udpListener() }
        discoveryScope?.launch { udpBroadcaster() }
        discoveryScope?.launch { cleanupJob() }
        refreshLocalDevice()
    }

    private fun stopDiscovery() {
        updateState { it.copy(isScanning = false) }
        discoveryScope?.cancel()
        discoveryScope = null
    }

    private suspend fun udpListener() = withContext(Dispatchers.IO) {
        try {
            val socket = DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(DISCOVERY_PORT))
                soTimeout = 1000
            }
            val buf = ByteArray(1024)
            while (isActive && currentState.value.isScanning) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    socket.receive(pkt)
                    val senderIp = pkt.address.hostAddress ?: continue
                    if (senderIp == getLocalIp()) continue
                    processDiscovery(senderIp, String(pkt.data, 0, pkt.length))
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (e: Exception) {
                    if (currentState.value.isScanning) Log.e(TAG, "UDP rx err", e)
                }
            }
            socket.close()
        } catch (e: Exception) {
            Log.e(TAG, "UDP listener err", e)
        }
    }

    private suspend fun udpBroadcaster() = withContext(Dispatchers.IO) {
        try {
            val socket = DatagramSocket().apply { broadcast = true }
            while (isActive && currentState.value.isScanning) {
                try {
                    val data = JSONObject()
                        .put("deviceId", deviceId)
                        .put("deviceName", deviceName)
                        .put("port", activeHttpPort)
                        .toString()
                        .toByteArray()
                    val pkt = DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT)
                    socket.send(pkt)
                } catch (_: Exception) {}
                delay(3000)
            }
            socket.close()
        } catch (e: Exception) {
            Log.e(TAG, "UDP tx err", e)
        }
    }

    private suspend fun cleanupJob() = withContext(Dispatchers.IO) {
        while (isActive && currentState.value.isScanning) {
            delay(5000)
            val now = System.currentTimeMillis()
            lastSeenMap.entries.removeAll { now - it.value > 10000 }
            updateState {
                it.copy(discoveredDevices = currentState.value.discoveredDevices.filter { d -> lastSeenMap.containsKey(d.id) })
            }
        }
    }

    private fun processDiscovery(senderIp: String, data: String) {
        try {
            val json = JSONObject(data)
            val id = json.optString("deviceId").ifEmpty { return }
            val name = json.optString("deviceName", "Unknown")
            val port = json.optInt("port", -1).takeIf { it > 0 } ?: return
            lastSeenMap[id] = System.currentTimeMillis()
            val device = Device(id = id, name = name, host = senderIp, port = port, isLocal = false)
            val list = currentState.value.discoveredDevices.toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) list[idx] = device else list.add(device)
            updateState { it.copy(discoveredDevices = list) }
        } catch (e: Exception) {
            Log.e(TAG, "Parse err", e)
        }
    }

    private fun startLocalIpMonitor() {
        serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                if (httpServer?.isAlive != true) {
                    ensureHttpServerRunning()
                }
                refreshLocalDevice()
                delay(3000)
            }
        }
    }

    private fun refreshLocalDevice() {
        val ip = getLocalIp()
        val current = currentState.value.localDevice
        val port = activeHttpPort
        if (ip != null) {
            if (current?.host != ip || current.port != port) {
                updateState {
                    it.copy(localDevice = Device(id = deviceId, name = deviceName, host = ip, port = port, isLocal = true))
                }
                try {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification("Web Remote đang bật", "Mở trên PC: http://$ip:$port"))
                } catch (_: Exception) {}
            }
        } else if (current != null) {
            updateState { it.copy(localDevice = null) }
        }
    }

    private fun getLocalIp(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val preferredPrefixes = listOf("wlan", "ap", "swlan", "eth")
            for (prefix in preferredPrefixes) {
                for (ni in interfaces) {
                    if (ni.isLoopback || !ni.isUp) continue
                    if (!ni.name.lowercase().startsWith(prefix)) continue
                    findPrivateIpv4(ni)?.let { return it }
                }
            }

            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val wifiIp = wifiManager?.connectionInfo?.ipAddress ?: 0
            if (wifiIp != 0) {
                return String.format(
                    "%d.%d.%d.%d",
                    wifiIp and 0xff,
                    wifiIp shr 8 and 0xff,
                    wifiIp shr 16 and 0xff,
                    wifiIp shr 24 and 0xff
                )
            }

            val ignoredPrefixes = listOf("rmnet", "ccmni", "tun", "tap", "ppp", "dummy", "lo")
            for (ni in interfaces) {
                if (ni.isLoopback || !ni.isUp) continue
                val lower = ni.name.lowercase()
                if (ignoredPrefixes.any { lower.startsWith(it) }) continue
                findPrivateIpv4(ni)?.let { return it }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun findPrivateIpv4(ni: NetworkInterface): String? {
        val addrs = ni.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (!addr.isLoopbackAddress && addr.hostAddress?.contains(":") == false) {
                val host = addr.hostAddress ?: continue
                if (host.startsWith("192.168.") || host.startsWith("10.") || isPrivate172(host)) {
                    return host
                }
            }
        }
        return null
    }

    private fun isPrivate172(host: String): Boolean {
        if (!host.startsWith("172.")) return false
        val second = host.split(".").getOrNull(1)?.toIntOrNull() ?: return false
        return second in 16..31
    }

    // ==================== Helpers ====================

    private fun parseJsonBody(session: IHTTPSession, method: NanoHTTPD.Method): JSONObject? {
        if (method != NanoHTTPD.Method.POST) return null
        return try {
            val params = mutableMapOf<String, String>()
            session.parseBody(params)
            val body = params["postData"] ?: return null
            JSONObject(body)
        } catch (_: Exception) {
            null
        }
    }

    private fun json(obj: JSONObject): Response {
        return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "application/json", obj.toString())
    }
}
