package com.hidbridge.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.hidbridge.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app **auto-updater**.
 *
 * On every launch (and on demand from the Connection Hub) the app asks the
 * GitHub Releases API for the newest release of [BuildConfig.GITHUB_REPO].
 * When the tag is newer than [BuildConfig.VERSION_NAME] the user is prompted,
 * the APK is downloaded with progress, and handed to the system installer
 * through the FileProvider — same signature as the installed build (see the
 * release workflow), so it upgrades in place.
 */
class AppUpdater(private val context: Context) {

    companion object {
        private const val TAG = "AppUpdater"
        private const val API =
            "https://api.github.com/repos/%s/releases/latest"
        const val APK_NAME = "app-release.apk"

        /** Compares dotted versions ignoring a leading `v` (v1.2.0 > 1.9.9). */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = candidate.trim().removePrefix("v").removePrefix("V")
                .split('.', '-').map { it.toIntOrNull() ?: 0 }
            val b = current.trim().removePrefix("v").removePrefix("V")
                .split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }

    @Serializable
    data class Asset(val name: String = "", val browser_download_url: String = "")

    @Serializable
    data class Release(
        val tag_name: String = "",
        val name: String = "",
        val body: String = "",
        val published_at: String = "",
        val assets: List<Asset> = emptyList()
    )

    data class UpdateInfo(
        val version: String,
        val notes: String,
        val apkUrl: String
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** Compares against the running version (see companion for the logic). */
    fun isNewer(candidate: String, current: String = BuildConfig.VERSION_NAME): Boolean =
        Companion.isNewer(candidate, current)

    /** Queries GitHub for the latest release; null when up-to-date/offline. */
    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val url = URL(API.format(BuildConfig.GITHUB_REPO))
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "HidBridge-Updater")
            try {
                if (conn.responseCode != 200) {
                    Log.d(TAG, "check HTTP ${conn.responseCode}")
                    return@withContext null
                }
                val body = conn.inputStream.readBytes().toString(Charsets.UTF_8)
                val release = json.decodeFromString(Release.serializer(), body)
                if (!isNewer(release.tag_name)) return@withContext null
                val apk = release.assets.firstOrNull {
                    it.name.endsWith(".apk") || it.browser_download_url.endsWith(".apk")
                } ?: return@withContext null
                UpdateInfo(
                    version = release.tag_name.trim().removePrefix("v"),
                    notes = release.body,
                    apkUrl = apk.browser_download_url
                )
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.d(TAG, "update check failed: ${e.message}")
            null
        }
    }

    /** Downloads the APK, emitting progress 0..100, and returns the file. */
    fun download(apkUrl: String): Flow<Int> = flow {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, APK_NAME)
        val conn = URL(apkUrl).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        try {
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    var done = 0L
                    var lastEmit = 0
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        done += read
                        if (total > 0) {
                            val pct = ((done * 100) / total).toInt()
                            if (pct != lastEmit) {
                                lastEmit = pct
                                emit(pct)
                            }
                        }
                    }
                    emit(100)
                }
            }
        } finally {
            conn.disconnect()
        }
        if (!target.exists() || target.length() == 0L) {
            throw IllegalStateException("download empty")
        }
    }.flowOn(Dispatchers.IO)

    /** True when the user still has to allow installs from this app. */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /** Opens the "install unknown apps" toggle for this package. */
    fun openInstallPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /** Hands the downloaded APK to the system installer. */
    fun install(apkFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun downloadedFile(): File = File(File(context.cacheDir, "updates"), APK_NAME)
}
