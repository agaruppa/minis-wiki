package io.github.agaruppa.miniswiki.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.agaruppa.miniswiki.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class FolderUpdateCandidate(
    val file: File,
    val versionName: String,
    val versionCode: Long,
    val sizeBytes: Long,
)

/**
 * Оффлайн-самообновление приложения из выбранной локальной папки.
 * Ищет *.apk с тем же applicationId и более высоким versionCode.
 */
object FolderApkUpdater {

    suspend fun findUpdate(
        context: Context,
        updatesDirPath: String,
        currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
    ): FolderUpdateCandidate? = withContext(Dispatchers.IO) {
        val dir = File(updatesDirPath)
        if (!dir.exists() || !dir.isDirectory) return@withContext null

        val apks = dir.listFiles { f ->
            f.isFile && f.name.endsWith(".apk", ignoreCase = true) && !f.name.startsWith(".")
        } ?: return@withContext null

        val pm = context.packageManager
        val myPkg = context.packageName
        var best: FolderUpdateCandidate? = null

        for (apk in apks) {
            val info = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apk.absolutePath, 0)
                }
            }.getOrNull() ?: continue

            if (info.packageName != myPkg) continue
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            if (code <= currentVersionCode) continue

            val candidate = FolderUpdateCandidate(
                file = apk,
                versionName = info.versionName ?: code.toString(),
                versionCode = code,
                sizeBytes = apk.length(),
            )
            if (best == null || candidate.versionCode > best.versionCode) {
                best = candidate
            }
        }
        best
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun launchInstall(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
