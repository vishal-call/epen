package com.epen.tracker.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.epen.tracker.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String,
    val notes: String,
    val isNewer: Boolean
)

@Serializable
private data class VersionManifestJson(
    val versionCode: Int = 0,
    val versionName: String = "",
    val apkUrl: String = "",
    val notes: String = ""
)

@Serializable
private data class GitHubReleaseJson(
    val tag_name: String = "",
    val body: String = "",
    val assets: List<GitHubAssetJson> = emptyList()
)

@Serializable
private data class GitHubAssetJson(
    val name: String = "",
    val browser_download_url: String = ""
)

class AppUpdateManager(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences("epen_update_prefs", Context.MODE_PRIVATE)

    fun getSavedSource(): String =
        prefs.getString("update_source", DEFAULT_GITHUB_REPO) ?: DEFAULT_GITHUB_REPO

    fun saveSource(source: String) {
        prefs.edit().putString("update_source", source.trim()).apply()
    }

    suspend fun checkForUpdate(rawSource: String): Result<AppUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawSource.trim()
            require(trimmed.isNotBlank()) { "Enter GitHub owner/repo or https:// URL" }
            saveSource(trimmed)

            val endpoint = resolveEndpoint(trimmed)
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Epen-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            require(code in 200..299) { "Update server returned HTTP $code" }
            val body = conn.inputStream.bufferedReader().use { it.readText() }

            if (endpoint.contains("api.github.com/repos/")) {
                val release = json.decodeFromString<GitHubReleaseJson>(body)
                val apkAsset = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
                    ?: error("No .apk asset found in latest GitHub release")
                val remoteVer = release.tag_name.trimStart('v', 'V').trim()
                val newer = compareSemVer(remoteVer, BuildConfig.VERSION_NAME) > 0
                AppUpdateInfo(
                    versionName = remoteVer.ifBlank { release.tag_name },
                    versionCode = 0,
                    apkUrl = apkAsset.browser_download_url,
                    notes = release.body.take(240),
                    isNewer = newer
                )
            } else {
                val manifest = json.decodeFromString<VersionManifestJson>(body)
                require(manifest.apkUrl.startsWith("https://")) { "Invalid apkUrl in manifest" }
                val newer = if (manifest.versionCode > 0) {
                    manifest.versionCode > BuildConfig.VERSION_CODE
                } else {
                    compareSemVer(manifest.versionName.trimStart('v', 'V'), BuildConfig.VERSION_NAME) > 0
                }
                AppUpdateInfo(
                    versionName = manifest.versionName.ifBlank { "v${manifest.versionCode}" },
                    versionCode = manifest.versionCode,
                    apkUrl = manifest.apkUrl,
                    notes = manifest.notes.take(240),
                    isNewer = newer
                )
            }
        }
    }

    suspend fun downloadAndInstallApk(apkUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            require(apkUrl.startsWith("https://")) { "Only HTTPS APK downloads are allowed" }
            val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(updateDir, "epen-update.apk")

            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            require(code in 200..299) { "Download failed with HTTP $code" }
            conn.inputStream.use { input ->
                apkFile.outputStream().use { output -> input.copyTo(output) }
            }
            require(apkFile.length() > 100_000L) { "Downloaded APK looks incomplete" }

            withContext(Dispatchers.Main) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !context.packageManager.canRequestPackageInstalls()
                ) {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    context.startActivity(permIntent)
                    false
                } else {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        apkFile
                    )
                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(installIntent)
                    true
                }
            }
        }
    }

    companion object {
        const val DEFAULT_GITHUB_REPO = "vishal-call/epen"

        fun resolveEndpoint(input: String): String {
            val trimmed = input.trim()
            if (trimmed.startsWith("https://")) return trimmed
            val cleanRepo = trimmed.removePrefix("http://").removePrefix("github.com/").trim('/')
            require(cleanRepo.contains("/") && !cleanRepo.contains(" ")) {
                "Use owner/repo (e.g. user/epen) or an https:// URL"
            }
            return "https://api.github.com/repos/$cleanRepo/releases/latest"
        }

        fun compareSemVer(remote: String, local: String): Int {
            val rParts = remote.split(".", "-", "+").mapNotNull { it.toIntOrNull() }
            val lParts = local.split(".", "-", "+").mapNotNull { it.toIntOrNull() }
            val maxLen = maxOf(rParts.size, lParts.size)
            for (i in 0 until maxLen) {
                val r = rParts.getOrElse(i) { 0 }
                val l = lParts.getOrElse(i) { 0 }
                if (r != l) return r.compareTo(l)
            }
            return 0
        }
    }
}
