package com.geminidirect.app.domain

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.geminidirect.app.BuildConfig
import com.geminidirect.app.data.remote.GeminiDirectClient
import com.geminidirect.app.data.remote.ReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

sealed interface UpdateActionResult {
    data object InstallerLaunched : UpdateActionResult
    data object NeedUnknownSourcesPermission : UpdateActionResult
}

object ApkUpdater {

    fun hasNewerVersion(release: ReleaseInfo?): Boolean {
        return release != null && release.versionCode > BuildConfig.VERSION_CODE
    }

    fun resolveDownloadUrl(activeBaseUrl: String, release: ReleaseInfo): String {
        val raw = release.apkUrl.trim()
        return if (raw.startsWith("http://") || raw.startsWith("https://")) {
            raw
        } else {
            "${activeBaseUrl.trimEnd('/')}/${raw.trimStart('/')}"
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    suspend fun downloadAndInstall(
        context: Context,
        client: GeminiDirectClient,
        activeBaseUrl: String,
        release: ReleaseInfo,
        onProgress: (Float) -> Unit
    ): UpdateActionResult {
        if (!canInstallPackages(context)) {
            openInstallPermissionSettings(context)
            return UpdateActionResult.NeedUnknownSourcesPermission
        }

        val url = resolveDownloadUrl(activeBaseUrl, release)
        val outFile = File(File(context.filesDir, "updates"), "update_${release.versionCode}.apk")
        client.downloadFile(url, outFile, onProgress)

        if (release.sha256.isNotBlank()) {
            val actual = computeSha256(outFile)
            require(actual.equals(release.sha256.trim(), ignoreCase = true)) {
                "安装包校验失败（SHA-256 不匹配），已中止安装。"
            }
        }

        launchInstaller(context, outFile)
        return UpdateActionResult.InstallerLaunched
    }

    private suspend fun computeSha256(file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun launchInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
