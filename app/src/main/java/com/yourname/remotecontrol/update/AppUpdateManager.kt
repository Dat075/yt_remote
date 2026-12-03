package com.yourname.remotecontrol.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val changelog: String = ""
)

sealed class UpdateUiState {
    data object Hidden : UpdateUiState()
    data class Available(val info: UpdateInfo, val currentVersionName: String) : UpdateUiState()
    data class Downloading(
        val info: UpdateInfo,
        val progress: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateUiState()
    data class NeedInstallPermission(val info: UpdateInfo, val apkFile: File) : UpdateUiState()
    data class Error(val info: UpdateInfo, val message: String) : UpdateUiState()
}

/**
 * Quản lý kiểm tra phiên bản mới, tải APK từ GitHub raw và mở trình cài đặt nội bộ.
 */
class AppUpdateManager(private val context: Context) {

    companion object {
        private const val TAG = "AppUpdateManager"
        const val VERSION_JSON_URL =
            "https://raw.githubusercontent.com/Dat075/yt_remote/main/update/version.json"
        private const val DEFAULT_APK_URL =
            "https://raw.githubusercontent.com/Dat075/yt_remote/main/update/app-release.apk"
        private const val UPDATES_DIR = "updates"
        private const val APK_FILE_NAME = "app-update.apk"
    }

    private val metadataClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun getCurrentPackageInfo(): Pair<Long, String> {
        return try {
            val info = getPackageInfoCompat()
            info.longVersionCode to (info.versionName ?: "1.0")
        } catch (e: Exception) {
            Log.e(TAG, "Cannot read PackageInfo", e)
            1L to "1.0"
        }
    }

    private fun getPackageInfoCompat(): PackageInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
    }

    /**
     * Kiểm tra phiên bản mới từ GitHub raw.
     * Trả về null nếu không có bản mới hơn hoặc gặp lỗi mạng (im lặng, không làm phiền người dùng).
     */
    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val urlWithBust = appendCacheBust(VERSION_JSON_URL)
            val request = Request.Builder()
                .url(urlWithBust)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-cache, no-store")
                .header("Pragma", "no-cache")
                .get()
                .build()

            metadataClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.d(TAG, "Update check HTTP ${response.code}")
                    return@withContext null
                }
                val body = response.body?.string()?.trim().orEmpty()
                if (body.isEmpty()) return@withContext null

                val json = JSONObject(body)
                val remoteCode = json.optLong("versionCode", -1L)
                val remoteName = json.optString("versionName", "").trim()
                val apkUrl = json.optString("apkUrl", DEFAULT_APK_URL).trim().ifEmpty { DEFAULT_APK_URL }
                val changelog = json.optString("changelog", "").trim()

                if (remoteCode <= 0L || remoteName.isEmpty()) {
                    Log.w(TAG, "Invalid version.json payload")
                    return@withContext null
                }

                val (currentCode, _) = getCurrentPackageInfo()
                if (remoteCode > currentCode) {
                    UpdateInfo(
                        versionCode = remoteCode,
                        versionName = remoteName,
                        apkUrl = apkUrl,
                        changelog = changelog
                    )
                } else {
                    cleanupOldUpdates()
                    null
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Silent update check failed: ${e.message}")
            null
        }
    }

    /**
     * Tải file APK về cache/updates/ và xác thực packageName trước khi cài.
     */
    suspend fun downloadApk(
        info: UpdateInfo,
        onProgress: (progress: Int, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }
        cleanupOldUpdates(updatesDir)

        val partFile = File(updatesDir, "$APK_FILE_NAME.part")
        val targetFile = File(updatesDir, APK_FILE_NAME)

        try {
            val request = Request.Builder()
                .url(appendCacheBust(info.apkUrl))
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-cache")
                .get()
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception("Không tải được APK (HTTP ${response.code})")
                    )
                }
                val body = response.body
                    ?: return@withContext Result.failure(Exception("Phản hồi tải APK trống"))

                val totalBytes = body.contentLength()
                var downloaded = 0L
                var lastNotifyTime = 0L
                var lastProgress = -1

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            val progress = if (totalBytes > 0L) {
                                ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                -1
                            }
                            if (progress != lastProgress && (now - lastNotifyTime >= 80L || progress == 100)) {
                                lastNotifyTime = now
                                lastProgress = progress
                                onProgress(progress, downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                onProgress(if (totalBytes > 0L) 100 else -1, downloaded, totalBytes)
            }

            if (!partFile.exists() || partFile.length() == 0L) {
                partFile.delete()
                return@withContext Result.failure(Exception("File APK tải về bị rỗng"))
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            val archiveInfo = getPackageArchiveInfoCompat(targetFile.absolutePath)
            if (archiveInfo == null || archiveInfo.packageName != context.packageName) {
                targetFile.delete()
                return@withContext Result.failure(
                    Exception("File APK tải về không hợp lệ hoặc sai package")
                )
            }

            Result.success(targetFile)
        } catch (e: Exception) {
            partFile.delete()
            Log.e(TAG, "APK download error", e)
            Result.failure(Exception(e.message ?: "Lỗi tải bản cập nhật"))
        }
    }

    fun canRequestPackageInstalls(): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun buildInstallPermissionIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
    }

    fun launchApkInstaller(apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch APK installer", e)
            false
        }
    }

    private fun getPackageArchiveInfoCompat(apkPath: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkPath, 0)
        }
    }

    private fun cleanupOldUpdates(dir: File = File(context.cacheDir, UPDATES_DIR)) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    private fun appendCacheBust(url: String): String {
        val sep = if (url.contains("?")) "&" else "?"
        return "${url}${sep}t=${System.currentTimeMillis()}"
    }
}
