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
import android.net.Uri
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
import com.google.gson.Gson
import com.google.gson.JsonObject
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Các lệnh điều khiển từ xa phát sự kiện tới UI / ViewModel.
 */
sealed class RemoteCommand {
    /** Thiết bị khác đã ghép đôi với mình */
    data class Paired(val senderName: String) : RemoteCommand()
    /** Load video từ URL */
    data class LoadVideo(val url: String) : RemoteCommand()
}

/**
 * Foreground Service - chạy HTTP server + UDP discovery.
 * Đây là KEY để mở được YouTube từ background trên Android 10+.
 */
data class ServiceState(
    val discoveredDevices: List<Device> = emptyList(),
    val isScanning: Boolean = false,
    val localDevice: Device? = null,
    val isWebServerRunning: Boolean = false,
    val webServerError: String? = null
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

    // HTTP Server
    private var httpServer: NanoHTTPD? = null

    // TCP Server (giống remotephone-main)
    private var tcpServer: ServerSocket? = null
    private var tcpServerJob: Job? = null

    // UDP Discovery
    private var discoveryScope: CoroutineScope? = null
    private val deviceId = UUID.randomUUID().toString()
    private val deviceName = "RemoteControl-${Build.MODEL}"
    private val gson = Gson()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun updateState(update: (ServiceState) -> ServiceState) {
        currentState.value = update(currentState.value)
    }

    private var audioManager: AudioManager? = null
    private val lastSeenMap = ConcurrentHashMap<String, Long>()

    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val oembedClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service onCreate")

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // WakeLock giữ CPU chạy
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RemoteControl::WakeLock").apply { acquire() }
        } catch (e: Exception) {
            Log.e(TAG, "WakeLock error", e)
        }

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Đang chạy", "Đang khởi động Web Remote..."))

        ensureHttpServerRunning()
        startTcpServer()
        startDiscovery()
        startLocalIpMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "STOP" -> stopSelf()
            ACTION_TOGGLE_SCAN -> {
                if (currentState.value.isScanning) stopDiscovery() else startDiscovery()
            }
            ACTION_ENSURE_RUNNING, null -> {
                ensureHttpServerRunning()
                refreshLocalDevice()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.d(TAG, "Service onDestroy")
        stopDiscovery()
        httpServer?.stop()
        tcpServerJob?.cancel()
        try { tcpServer?.close() } catch (_: Exception) {}
        serviceScope.cancel()
        wakeLock?.release()
        super.onDestroy()
    }

    // ==================== Notification ====================

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Remote Control", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Dịch vụ điều khiển từ xa" }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, content: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    // ==================== HTTP Server ====================

    @Volatile
    private var isStartingHttp = false

    @Volatile
    private var activeHttpPort = HTTP_PORT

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
                Log.d(TAG, "HTTP $method $uri from ${session.remoteIpAddress}")

                if (method == Method.OPTIONS) {
                    return withCorsHeaders(
                        newFixedLengthResponse(Response.Status.OK, "text/plain", "")
                    )
                }

                val resp = when {
                    uri == "/" || uri == "/index.html" -> {
                        newFixedLengthResponse(
                            Response.Status.OK,
                            "text/html; charset=utf-8",
                            WebRemotePage.HTML
                        )
                    }
                    uri == "/icon.png" || uri == "/favicon.ico" -> handleIcon()
                    uri == "/ping" -> json(JsonObject().apply {
                        addProperty("status", "ok"); addProperty("device", Build.MODEL)
                    })
                    uri == "/api/status" -> json(JsonObject().apply {
                        addProperty("status", "ok")
                        addProperty("device", Build.MODEL)
                        addProperty("host", getLocalIp() ?: "")
                        addProperty("port", activeHttpPort)
                    })
                    uri == "/api/oembed" -> handleOembed(session)
                    uri == "/api/open-app" -> {
                        mainHandler.post {
                            wakeAndUnlockScreen()
                            openAppWithFullScreenIntent()
                        }
                        json(JsonObject().apply { addProperty("status", "ok") })
                    }
                    uri == "/api/lock-screen" -> {
                        mainHandler.post { lockScreen() }
                        json(JsonObject().apply { addProperty("status", "ok") })
                    }
                    uri == "/pair" -> {
                        val name = session.parameters["name"]?.firstOrNull() ?: "Unknown"
                        mainHandler.post { commandEvents.tryEmit(RemoteCommand.Paired(name)) }
                        json(JsonObject().apply { addProperty("status", "ok"); addProperty("paired", true) })
                    }
                    uri == "/player/load" -> handleLoad(session, method)
                    uri == "/player/play-pause" -> handlePlayPause()
                    uri == "/player/previous" -> handlePrevious()
                    uri == "/player/next" -> handleNext()
                    uri == "/player/volume" -> handleVolume(session, method)
                    else -> json(JsonObject().apply { addProperty("error", "Unknown: $uri") })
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
                    updateState {
                        it.copy(
                            isWebServerRunning = true,
                            webServerError = null
                        )
                    }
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

    private fun withCorsHeaders(response: Response): Response {
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        response.addHeader("Access-Control-Allow-Headers", "Content-Type")
        response.addHeader("Cache-Control", "no-store")
        return response
    }

    // ==================== HTTP Handlers ====================

    private fun handleIcon(): Response {
        return try {
            val bytes = resources.openRawResource(R.drawable.ic_launcher_dog).use { it.readBytes() }
            NanoHTTPD.newFixedLengthResponse(
                Response.Status.OK,
                "image/png",
                ByteArrayInputStream(bytes),
                bytes.size.toLong()
            )
        } catch (e: Exception) {
            NanoHTTPD.newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")
        }
    }

    private fun handleLoad(session: IHTTPSession, method: NanoHTTPD.Method): Response {
        var url = session.parameters["url"]?.firstOrNull() ?: ""
        if (url.isEmpty()) {
            val parsed = parseJsonBody(session, method)
            url = parsed["url"] ?: ""
        }

        if (url.isEmpty()) {
            Log.w(TAG, "handleLoad: no URL found")
            return json(JsonObject().apply { addProperty("error", "Missing url") })
        }

        Log.d(TAG, "handleLoad: opening URL: $url")
        mainHandler.post { openYouTube(url) }
        commandEvents.tryEmit(RemoteCommand.LoadVideo(url))
        return json(JsonObject().apply { addProperty("status", "ok"); addProperty("url", url) })
    }

    private fun handleOembed(session: IHTTPSession): Response {
        val targetUrl = session.parameters["url"]?.firstOrNull()
        if (targetUrl.isNullOrBlank()) {
            return json(JsonObject().apply { addProperty("title", "") })
        }
        return try {
            val encoded = URLEncoder.encode(targetUrl, "UTF-8")
            val req = Request.Builder()
                .url("https://www.youtube.com/oembed?format=json&url=$encoded")
                .get()
                .build()
            oembedClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return json(JsonObject().apply { addProperty("title", "") })
                }
                val body = resp.body?.string() ?: "{}"
                val title = JSONObject(body).optString("title", "")
                json(JsonObject().apply { addProperty("title", title) })
            }
        } catch (e: Exception) {
            Log.w(TAG, "handleOembed failed", e)
            json(JsonObject().apply { addProperty("title", "") })
        }
    }

    private fun handlePlayPause(): Response {
        mainHandler.post { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        return json(JsonObject().apply { addProperty("status", "ok") })
    }

    private fun handlePrevious(): Response {
        mainHandler.post { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        return json(JsonObject().apply { addProperty("status", "ok") })
    }

    private fun handleNext(): Response {
        mainHandler.post { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
        return json(JsonObject().apply { addProperty("status", "ok") })
    }

    private fun handleVolume(session: IHTTPSession, method: NanoHTTPD.Method): Response {
        var volStr = session.parameters["volume"]?.firstOrNull() ?: ""
        if (volStr.isEmpty()) {
            val parsed = parseJsonBody(session, method)
            volStr = parsed["volume"] ?: "50"
        }
        val vol = volStr.toIntOrNull()?.coerceIn(0, 100) ?: 50
        mainHandler.post {
            try {
                val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
                audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, (vol * max / 100), 0)
            } catch (e: Exception) { Log.e(TAG, "Volume err", e) }
        }
        return json(JsonObject().apply { addProperty("status", "ok"); addProperty("volume", vol) })
    }

    // ==================== TCP Command Server (giống remotephone-main) ====================

    private fun startTcpServer() {
        tcpServerJob = serviceScope.launch(Dispatchers.IO) {
            try {
                tcpServer = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(TCP_PORT))
                }
                Log.d(TAG, "TCP server on port $TCP_PORT")

                while (isActive) {
                    val socket = tcpServer?.accept() ?: break
                    socket.tcpNoDelay = true
                    launch {
                        try {
                            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), "UTF-8"))
                            var line: String?
                            while (isActive) {
                                line = reader.readLine() ?: break
                                Log.d(TAG, "TCP recv: $line")
                                try {
                                    val json = JSONObject(line)
                                    val type = json.optString("type", "")
                                    val youtubeUrl = json.optString("youtubeUrl", "")

                                    when (type) {
                                        "YOUTUBE" -> {
                                            if (youtubeUrl.isNotEmpty()) {
                                                mainHandler.post { openYouTube(youtubeUrl) }
                                                commandEvents.tryEmit(RemoteCommand.LoadVideo(youtubeUrl))
                                            }
                                        }
                                        "PAUSE_YOUTUBE", "PLAY_PAUSE" -> {
                                            mainHandler.post {
                                                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                                            }
                                        }
                                        "PREVIOUS" -> {
                                            mainHandler.post {
                                                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                                            }
                                        }
                                        "NEXT" -> {
                                            mainHandler.post {
                                                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                                            }
                                        }
                                        "OPEN_APP" -> {
                                            mainHandler.post {
                                                // Đánh thức màn hình
                                                wakeAndUnlockScreen()
                                                // Dùng full-screen intent notification để mở app
                                                // (cách duy nhất hoạt động 100% trên Android 10+)
                                                openAppWithFullScreenIntent()
                                                Log.d(TAG, "OPEN_APP: Full-screen intent fired")
                                            }
                                        }
                                        "VOLUME" -> {
                                            val vol = json.optInt("volumeValue", 50).coerceIn(0, 100)
                                            mainHandler.post {
                                                try {
                                                    val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
                                                    audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, (vol * max / 100), 0)
                                                } catch (e: Exception) {}
                                            }
                                        }
                                        "LOCK_SCREEN" -> {
                                            mainHandler.post {
                                                lockScreen()
                                                Log.d(TAG, "LOCK_SCREEN: screen lock triggered")
                                            }
                                        }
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
                }
            } catch (e: Exception) {
                Log.e(TAG, "TCP server err: ${e.message}")
            }
        }
    }

    // ==================== YouTube Opening ====================

    /**
     * Mở YouTube bằng app MẶC ĐỊNH của máy (YouTube / ReVanced / trình duyệt...).
     *
     * Cơ chế hoạt động (đã chạy 100% với nút "Màn hình chính"):
     * 1. Service (background) → full-screen intent notification → MainActivity
     * 2. MainActivity.onResume() → Intent ACTION_VIEW = app mặc định
     * Đây là cách DUY NHẤT mở được activity từ background trên Android 10+.
     */
    private fun openYouTube(url: String) {
        try {
            Log.d(TAG, "openYouTube: $url")

            // Đánh thức màn hình
            wakeAndUnlockScreen()

            // Lưu URL chờ mở — MainActivity.onResume() sẽ xử lý (bằng app mặc định)
            com.yourname.remotecontrol.MainActivity.pendingYoutubeUrl = url

            val intent = Intent(this, com.yourname.remotecontrol.MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra("youtube_url", url)
            }

            // Đợi MainActivity render xong (onResume sẽ mở app mặc định) —
            // nếu đang ở nền, dùng quyền overlay để startActivity không bị chặn
            var opened = false

            // Cách 1: startActivity trực tiếp — nếu có quyền SYSTEM_ALERT_WINDOW
            // (Android miễn trừ chặn background activity cho app có quyền overlay)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                Settings.canDrawOverlays(this)
            ) {
                try {
                    startActivity(intent)
                    opened = true
                    Log.d(TAG, "YouTube opening via startActivity (overlay permission)")
                } catch (e: Exception) {
                    Log.w(TAG, "startActivity failed: ${e.message}")
                }
            }

            // Cách 2: full-screen intent notification (mở ≤ API 32 hoặc khi không có overlay)
            if (!opened) {
                try {
                    createYouTubeOpenChannel()
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pi = PendingIntent.getActivity(this, 3002, intent, flags)
                    val notification = NotificationCompat.Builder(this, YOUTUBE_OPEN_CHANNEL)
                        .setSmallIcon(android.R.drawable.ic_media_play)
                        .setContentTitle("YouTube Remote")
                        .setContentText("Đang mở video...")
                        .setPriority(NotificationCompat.PRIORITY_MAX)
                        .setCategory(NotificationCompat.CATEGORY_CALL)
                        .setFullScreenIntent(pi, true)
                        .setAutoCancel(true)
                        .setTimeoutAfter(3000)
                        .build()
                    getSystemService(Context.NOTIFICATION_SERVICE).let { nm ->
                        (nm as NotificationManager).notify(3002, notification)
                    }
                    mainHandler.postDelayed({
                        try {
                            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(3002)
                        } catch (_: Exception) {}
                    }, 3000)
                    Log.d(TAG, "Full-screen intent fired (fallback)")
                } catch (e: Exception) {
                    Log.w(TAG, "Full-screen notification failed: ${e.message}")
                    try { startActivity(intent) } catch (_: Exception) {}
                }
            }

            Log.d(TAG, "openYouTube: opened=$opened")
        } catch (e: Exception) {
            Log.e(TAG, "openYouTube err", e)
        }
    }

    private fun createYouTubeOpenChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.getNotificationChannel(YOUTUBE_OPEN_CHANNEL) == null) {
                    val channel = NotificationChannel(
                        YOUTUBE_OPEN_CHANNEL,
                        "Mở video YouTube",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Thông báo mở video YouTube từ máy điều khiển"
                        setSound(null, null)
                    }
                    nm.createNotificationChannel(channel)
                }
            } catch (e: Exception) {
                Log.w(TAG, "createYouTubeOpenChannel err", e)
            }
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        try {
            val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
            val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
            audioManager?.dispatchMediaKeyEvent(down)
            audioManager?.dispatchMediaKeyEvent(up)
        } catch (e: Exception) { Log.e(TAG, "MediaKey err", e) }
    }

    /**
     * Mở MainActivity bằng full-screen intent notification.
     * Đây là cách DUY NHẤT hoạt động 100% trên Android 10+
     * để đưa app lên foreground từ background service.
     */
    private fun openAppWithFullScreenIntent() {
        try {
            val intent = Intent(this, com.yourname.remotecontrol.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getActivity(this, 2000, intent, flags)

            val openAppNotification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("Màn hình chính")
                .setContentText("Đang mở app...")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .setOngoing(false)
                .build()

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(9999, openAppNotification)

            // Hủy notification sau 2 giây
            mainHandler.postDelayed({
                nm.cancel(9999)
            }, 2000)

            Log.d(TAG, "Full-screen intent notification posted")
        } catch (e: Exception) {
            Log.e(TAG, "openAppWithFullScreenIntent err", e)
            // Fallback: thử dùng startActivity trực tiếp
            try {
                val intent = Intent(this, com.yourname.remotecontrol.MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
            } catch (e2: Exception) {
                Log.e(TAG, "Fallback startActivity also failed", e2)
            }
        }
    }

    /**
     * Đánh thức màn hình để đảm bảo
     * nút "Màn hình app" hoạt động mượt ở mọi giao diện.
     */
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
            Log.d(TAG, "Screen woken for OPEN_APP")
        } catch (e: Exception) {
            Log.e(TAG, "wakeAndUnlockScreen err", e)
        }
    }

    /**
     * Tắt màn hình bằng DevicePolicyManager.lockNow().
     * Yêu cầu app đã được kích hoạt làm Device Admin.
     * Nếu chưa kích hoạt, sẽ mở màn hình cài đặt để người dùng kích hoạt.
     */
    private fun lockScreen() {
        try {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val adminComponent = ComponentName(this, ScreenOffReceiver::class.java)
            if (dpm.isAdminActive(adminComponent)) {
                dpm.lockNow()
                Log.d(TAG, "Screen locked successfully")
            } else {
                Log.w(TAG, "Device admin not active, launching activation screen")
                // Mở màn hình kích hoạt Device Admin
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                    putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "Cần quyền Quản trị thiết bị để tắt màn hình từ xa khi điều khiển.")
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
        updateState { it.copy(isScanning = true) }
        discoveryScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        discoveryScope?.launch { udpListener() }
        discoveryScope?.launch { udpBroadcaster() }
        discoveryScope?.launch { cleanupJob() }

        // Set local device
        val ip = getLocalIp()
        if (ip != null) {
            updateState { it.copy(localDevice = Device(id = deviceId, name = deviceName, host = ip, port = HTTP_PORT, isLocal = true)) }
        }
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
                    val data = String(pkt.data, 0, pkt.length)
                    val senderIp = pkt.address.hostAddress ?: continue
                    val localIp = getLocalIp()
                    if (senderIp == localIp) continue
                    processDiscovery(senderIp, data)
                } catch (e: java.net.SocketTimeoutException) { continue }
                catch (e: Exception) { if (currentState.value.isScanning) Log.e(TAG, "UDP rx err", e) }
            }
            socket.close()
        } catch (e: Exception) { Log.e(TAG, "UDP listener err", e) }
    }

    private suspend fun udpBroadcaster() = withContext(Dispatchers.IO) {
        try {
            val socket = DatagramSocket().apply { broadcast = true }
            while (isActive && currentState.value.isScanning) {
                try {
                    val json = JsonObject().apply {
                        addProperty("deviceId", deviceId)
                        addProperty("deviceName", deviceName)
                        addProperty("port", activeHttpPort)
                    }
                    val data = gson.toJson(json).toByteArray()
                    val pkt = DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT)
                    socket.send(pkt)
                } catch (e: Exception) { /* ignore */ }
                delay(3000)
            }
            socket.close()
        } catch (e: Exception) { Log.e(TAG, "UDP tx err", e) }
    }

    private suspend fun cleanupJob() = withContext(Dispatchers.IO) {
        while (isActive && currentState.value.isScanning) {
            delay(5000)
            val now = System.currentTimeMillis()
            lastSeenMap.entries.removeAll { now - it.value > 10000 }
            updateState { it.copy(discoveredDevices = currentState.value.discoveredDevices.filter { d -> lastSeenMap.containsKey(d.id) }) }
        }
    }

    private fun processDiscovery(senderIp: String, data: String) {
        try {
            val json = gson.fromJson(data, JsonObject::class.java)
            val id = json.get("deviceId")?.asString ?: return
            val name = json.get("deviceName")?.asString ?: "Unknown"
            val port = json.get("port")?.asInt ?: return
            lastSeenMap[id] = System.currentTimeMillis()
            val device = Device(id = id, name = name, host = senderIp, port = port, isLocal = false)
            val list = currentState.value.discoveredDevices.toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) list[idx] = device else { list.add(device); Log.d(TAG, "Found: $name @ $senderIp") }
            updateState { it.copy(discoveredDevices = list) }
        } catch (e: Exception) { Log.e(TAG, "Parse err", e) }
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
            // Ưu tiên 1: Giao diện Wi-Fi (wlan*) hoặc Hotspot (ap*)
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val preferredNames = listOf("wlan", "ap", "swlan", "eth")
            for (prefix in preferredNames) {
                for (ni in interfaces) {
                    if (ni.isLoopback || !ni.isUp) continue
                    if (!ni.name.lowercase().startsWith(prefix)) continue
                    val ip = findPrivateIpv4(ni)
                    if (ip != null) return ip
                }
            }

            // Ưu tiên 2: WifiManager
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

            // Ưu tiên 3: Interface mạng LAN khác (bỏ qua mạng di động rmnet/ccmni và VPN tun/ppp)
            val ignoredPrefixes = listOf("rmnet", "ccmni", "tun", "tap", "ppp", "dummy", "lo")
            for (ni in interfaces) {
                if (ni.isLoopback || !ni.isUp) continue
                val lower = ni.name.lowercase()
                if (ignoredPrefixes.any { lower.startsWith(it) }) continue
                val ip = findPrivateIpv4(ni)
                if (ip != null) return ip
            }
            null
        } catch (e: Exception) {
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

    private fun parseJsonBody(session: IHTTPSession, method: NanoHTTPD.Method): Map<String, String> {
        if (method != NanoHTTPD.Method.POST) return emptyMap()
        return try {
            val params = mutableMapOf<String, String>()
            session.parseBody(params)
            val body = params["postData"] ?: return emptyMap()
            val json = gson.fromJson(body, JsonObject::class.java)
            json.entrySet().associate { it.key to (it.value?.asString ?: "") }
        } catch (e: Exception) { emptyMap() }
    }

    private fun json(obj: JsonObject): NanoHTTPD.Response {
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", gson.toJson(obj))
    }
}