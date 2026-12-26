package io.github.agaruppa.miniswiki.zim

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment

/**
 * Передача загрузки ZIM в Minis Downloader (если установлен) или в системный Android DownloadManager.
 */
object ZimDownloadLauncher {

    const val MINIS_DOWNLOADER_PKG = "com.tachibana.downloader"

    fun isMinisDownloaderInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(MINIS_DOWNLOADER_PKG, 0)
        true
    }.getOrDefault(false)

    fun sendToMinisDownloader(context: Context, item: CatalogZimItem): Result<Unit> = runCatching {
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(item.downloadUrl)).apply {
            setPackage(MINIS_DOWNLOADER_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (viewIntent.resolveActivity(context.packageManager) != null) {
            context.startActivity(viewIntent)
            return@runCatching
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, item.downloadUrl)
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            setPackage(MINIS_DOWNLOADER_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(shareIntent)
    }

    fun enqueueAndroidDownload(context: Context, item: CatalogZimItem): Result<Long> = runCatching {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val req = DownloadManager.Request(Uri.parse(item.downloadUrl))
            .setTitle(item.title)
            .setDescription(item.fileName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "MinisWiki/${item.fileName}")
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
        dm.enqueue(req)
    }
}
