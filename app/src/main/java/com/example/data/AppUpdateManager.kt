package com.example.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val assetName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val currentVersion: String) : UpdateUiState
    data class Available(val release: ReleaseInfo) : UpdateUiState
    data class Downloading(
        val release: ReleaseInfo,
        val bytesDownloaded: Long,
        val totalBytes: Long,
    ) : UpdateUiState {
        val progressFraction: Float?
            get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
    }
    data class NeedsInstallPermission(val release: ReleaseInfo, val apkFile: File) : UpdateUiState
    data class ReadyToInstall(val release: ReleaseInfo, val apkFile: File) : UpdateUiState
    data class Error(val message: String, val retryRelease: ReleaseInfo? = null) : UpdateUiState
}

class AppUpdateManager(
    private val context: Context,
    private val client: OkHttpClient = defaultClient(),
) {
    private var downloadJob: Job? = null
    private var activeCall: Call? = null

    suspend fun checkForUpdate(currentVersion: String): UpdateUiState = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "TermAI-Remoto-Android/$currentVersion")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateUiState.Error("Não foi possível verificar atualizações (HTTP ${response.code}).")
                }
                val body = response.body?.string().orEmpty()
                val release = parseLatestRelease(body)
                    ?: return@withContext UpdateUiState.UpToDate(currentVersion)
                if (isNewerVersion(release.versionName, currentVersion)) {
                    UpdateUiState.Available(release)
                } else {
                    UpdateUiState.UpToDate(currentVersion)
                }
            }
        } catch (e: Exception) {
            UpdateUiState.Error("Falha ao verificar atualizações: ${e.message ?: "erro de rede"}")
        }
    }

    fun startDownload(
        release: ReleaseInfo,
        scope: CoroutineScope,
        onState: (UpdateUiState) -> Unit,
    ) {
        cancelDownload()
        downloadJob = scope.launch(Dispatchers.IO) {
            val updatesDir = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }
            cleanupDirectoryExcept(updatesDir, keepName = null)

            val safeTag = release.tagName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val finalFile = File(updatesDir, "termai-remoto-$safeTag.apk")
            val partFile = File(updatesDir, "${finalFile.name}.part")

            onState(UpdateUiState.Downloading(release, 0L, release.sizeBytes))

            val request = Request.Builder()
                .url(release.downloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "TermAI-Remoto-Android")
                .build()

            try {
                val call = client.newCall(request)
                activeCall = call
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        partFile.delete()
                        onState(UpdateUiState.Error("Erro ao baixar atualização (HTTP ${response.code}).", release))
                        return@launch
                    }
                    val body = response.body ?: run {
                        partFile.delete()
                        onState(UpdateUiState.Error("Resposta vazia ao baixar atualização.", release))
                        return@launch
                    }
                    val total = body.contentLength().takeIf { it > 0L } ?: release.sizeBytes
                    var downloaded = 0L
                    var lastEmit = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 120L || (total > 0L && downloaded >= total)) {
                                    lastEmit = now
                                    onState(UpdateUiState.Downloading(release, downloaded, total))
                                }
                            }
                            output.flush()
                        }
                    }
                }
                activeCall = null

                if (!isValidDownloadedApk(partFile, release.sizeBytes)) {
                    partFile.delete()
                    onState(UpdateUiState.Error("O APK baixado parece incompleto ou corrompido.", release))
                    return@launch
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.delete()
                    onState(UpdateUiState.Error("Não foi possível salvar o APK baixado.", release))
                    return@launch
                }

                if (canRequestPackageInstalls()) {
                    onState(UpdateUiState.ReadyToInstall(release, finalFile))
                } else {
                    onState(UpdateUiState.NeedsInstallPermission(release, finalFile))
                }
            } catch (_: IOException) {
                partFile.delete()
                if (activeCall?.isCanceled() == true) {
                    onState(UpdateUiState.Idle)
                } else {
                    onState(UpdateUiState.Error("Falha de rede durante o download.", release))
                }
            } catch (e: Exception) {
                partFile.delete()
                onState(UpdateUiState.Error("Erro inesperado no download: ${e.message ?: "desconhecido"}", release))
            } finally {
                activeCall = null
            }
        }
    }

    fun cancelDownload() {
        activeCall?.cancel()
        activeCall = null
        downloadJob?.cancel()
        downloadJob = null
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildUnknownSourcesSettingsIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
    }

    fun launchInstaller(activity: Activity, apkFile: File): Boolean {
        if (!apkFile.exists()) return false
        return try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun cleanupDirectoryExcept(dir: File, keepName: String?) {
        dir.listFiles()?.forEach { file ->
            if (keepName == null || file.name != keepName) {
                file.delete()
            }
        }
    }

    companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/Sjos0/termai-remoto/releases/latest"
        const val DEFAULT_ASSET_NAME = "termai-remoto.apk"
        const val UPDATES_DIR = "updates"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        internal fun parseLatestRelease(
            rawJson: String,
            expectedAssetName: String = DEFAULT_ASSET_NAME,
        ): ReleaseInfo? {
            if (rawJson.isBlank()) return null
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            if (root.optBoolean("draft", false)) return null
            if (root.optBoolean("prerelease", false)) return null

            val tag = root.optString("tag_name").trim()
            if (tag.isBlank()) return null
            val version = tag.removePrefix("v").removePrefix("V").trim()
            if (version.isBlank()) return null

            val assets = root.optJSONArray("assets") ?: return null
            var chosen: JSONObject? = null
            var fallbackApk: JSONObject? = null
            var apkCount = 0

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name").trim()
                val url = asset.optString("browser_download_url").trim()
                if (!url.startsWith("https://")) continue
                if (name.equals(expectedAssetName, ignoreCase = true)) {
                    chosen = asset
                    break
                }
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkCount += 1
                    fallbackApk = asset
                }
            }

            val selected = chosen ?: (if (apkCount == 1) fallbackApk else null) ?: return null
            val downloadUrl = selected.optString("browser_download_url").trim()
            if (!downloadUrl.startsWith("https://")) return null

            return ReleaseInfo(
                tagName = tag,
                versionName = version,
                releaseNotes = root.optString("body").trim().take(600),
                assetName = selected.optString("name").trim(),
                downloadUrl = downloadUrl,
                sizeBytes = selected.optLong("size", 0L).coerceAtLeast(0L),
            )
        }

        internal fun isNewerVersion(remote: String, current: String): Boolean {
            val remoteParts = parseVersion(remote) ?: return false
            val currentParts = parseVersion(current) ?: return false

            for (i in 0 until 3) {
                if (remoteParts.core[i] != currentParts.core[i]) {
                    return remoteParts.core[i] > currentParts.core[i]
                }
            }
            if (remoteParts.isPreRelease != currentParts.isPreRelease) {
                return !remoteParts.isPreRelease
            }
            return remoteParts.preReleaseLabel.compareTo(currentParts.preReleaseLabel, ignoreCase = true) > 0
        }

        internal fun isValidDownloadedApk(file: File, expectedSize: Long): Boolean {
            if (!file.exists() || !file.isFile) return false
            val len = file.length()
            if (len <= 0L) return false
            if (expectedSize > 0L && len != expectedSize) return false
            return true
        }

        private data class ParsedVersion(
            val core: IntArray,
            val isPreRelease: Boolean,
            val preReleaseLabel: String,
        )

        private fun parseVersion(raw: String): ParsedVersion? {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V")
            if (cleaned.isBlank()) return null
            val split = cleaned.split("-", limit = 2)
            val numbers = split[0].split(".")
            if (numbers.isEmpty()) return null
            val core = IntArray(3) { 0 }
            for (i in 0 until minOf(3, numbers.size)) {
                val n = numbers[i].toIntOrNull() ?: return null
                if (n < 0) return null
                core[i] = n
            }
            val pre = if (split.size > 1) split[1].trim() else ""
            return ParsedVersion(core = core, isPreRelease = pre.isNotEmpty(), preReleaseLabel = pre)
        }
    }
}
