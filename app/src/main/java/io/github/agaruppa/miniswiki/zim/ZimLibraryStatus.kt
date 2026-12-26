package io.github.agaruppa.miniswiki.zim

import java.io.File

/**
 * Состояние локальной ZIM-библиотеки в выбранной папке.
 * Нужно, чтобы не путать «папка пуста / недоступна» с «тома есть, но ни один не открылся».
 */
sealed interface ZimLibraryStatus {
    /** Все найденные тома открылись. */
    data class Ready(val ok: Int) : ZimLibraryStatus

    /** Часть томов открылась, часть — с ошибкой. */
    data class Partial(val ok: Int, val failed: Int, val sampleError: String?) : ZimLibraryStatus

    /** Тома в папке есть, но ни один не открылся. */
    data class AllFailed(val total: Int, val sampleError: String?) : ZimLibraryStatus

    /** Папка есть, но .zim в ней нет. */
    data object NoZimFiles : ZimLibraryStatus

    /** Папки нет или она недоступна. */
    data object MissingDir : ZimLibraryStatus

    val hasBooks: Boolean
        get() = this is Ready || this is Partial
}

object ZimLibraryStatusRules {

    fun classify(dirPath: String, books: List<ZimBookInfo>): ZimLibraryStatus {
        val ok = books.count { it.error == null }
        val failed = books.size - ok
        if (books.isNotEmpty()) {
            return when {
                failed == 0 -> ZimLibraryStatus.Ready(ok)
                ok > 0 -> ZimLibraryStatus.Partial(ok, failed, sampleError(books))
                else -> ZimLibraryStatus.AllFailed(failed, sampleError(books))
            }
        }
        val dir = File(dirPath)
        if (!dir.isDirectory) return ZimLibraryStatus.MissingDir
        val zimCount = listZimFiles(dir).size
        return if (zimCount == 0) ZimLibraryStatus.NoZimFiles
        else ZimLibraryStatus.AllFailed(zimCount, null)
    }

    fun headline(status: ZimLibraryStatus, dirPath: String): String = when (status) {
        is ZimLibraryStatus.Ready ->
            "Локальная библиотека: открыто ${status.ok} ZIM"

        is ZimLibraryStatus.Partial ->
            "Локальная библиотека: открыто ${status.ok} из ${status.ok + status.failed} ZIM, " +
                "${status.failed} с ошибкой"

        is ZimLibraryStatus.AllFailed -> buildString {
            append("Найдено ZIM-файлов: ${status.total}, но ни один не открылся")
            status.sampleError?.let { append(". Ошибка: $it") }
        }

        ZimLibraryStatus.NoZimFiles -> "ZIM-файлы не найдены в $dirPath"
        ZimLibraryStatus.MissingDir -> "Папка недоступна: $dirPath"
    }

    /** Список .zim в папке — тот же фильтр, что использует [ZimLibrary.loadDirectory]. */
    fun listZimFiles(dir: File): List<File> =
        dir.listFiles { f ->
            f.isFile && f.name.endsWith(".zim", ignoreCase = true) && !f.name.startsWith(".")
        }?.sortedBy { it.name.lowercase() } ?: emptyList()

    private fun sampleError(books: List<ZimBookInfo>): String? =
        books.firstOrNull { it.error != null }?.let { "${it.fileName}: ${it.error}" }
}
