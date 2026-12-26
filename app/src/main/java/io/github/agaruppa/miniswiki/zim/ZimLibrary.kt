package io.github.agaruppa.miniswiki.zim

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.kiwix.libzim.Archive
import org.kiwix.libzim.Query
import org.kiwix.libzim.Searcher
import org.kiwix.libzim.SuggestionSearcher
import java.io.File
import java.net.URI

data class ZimBookInfo(
    val id: String,
    val fileName: String,
    val filePath: String,
    val title: String,
    val description: String,
    val language: String,
    val articleCount: Int,
    val sizeBytes: Long,
    val error: String? = null,
) {
    val isRussian: Boolean
        get() {
            val l = language.lowercase()
            return l == "ru" || l == "rus" || l.startsWith("ru-") || l.startsWith("rus")
        }
}

data class ZimSearchHit(
    val bookId: String,
    val bookTitle: String,
    val bookLanguage: String,
    val path: String,
    val title: String,
    val snippet: String,
    val score: Int = 0,
) {
    val isRussian: Boolean
        get() {
            val l = bookLanguage.lowercase()
            return l == "ru" || l == "rus" || l.startsWith("ru-") || l.startsWith("rus")
        }
}

data class ZimArticle(
    val bookId: String,
    val bookTitle: String,
    val bookLanguage: String,
    val path: String,
    val title: String,
    val blocks: List<ArticleBlock>,
) {
    val isRussian: Boolean
        get() {
            val l = bookLanguage.lowercase()
            return l == "ru" || l == "rus" || l.startsWith("ru-") || l.startsWith("rus")
        }
}

/**
 * Потокобезопасный оффлайн-движок работы с ZIM-библиотекой поверх libkiwix/libzim.
 * Читает *.zim напрямую из указанной папки на диске, битые тома пропускает без падения.
 */
class ZimLibrary(
    /**
     * Загрузчик нативных библиотек libzim. Вызывается до первого `Archive(...)`;
     * подменяется в JVM-тестах.
     */
    private val nativeLoader: () -> Unit = { ZimNativeLibs.ensureLoaded() },
) {

    private val mutex = Mutex()
    private var loadedDir: String = ""
    private val openArchives = LinkedHashMap<String, Archive>()
    private val bookInfos = LinkedHashMap<String, ZimBookInfo>()

    suspend fun loadDirectory(dirPath: String, force: Boolean = false): List<ZimBookInfo> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!force && dirPath == loadedDir && bookInfos.isNotEmpty()) {
                    return@withLock bookInfos.values.toList()
                }
                closeAllLocked()
                loadedDir = dirPath
                // Нативные библиотеки libzim должны быть загружены ДО первого Archive(...),
                // иначе JNI-вызовы падают с UnsatisfiedLinkError. Ошибку не пробрасываем:
                // тогда каждый том попадёт в список с понятным текстом ошибки.
                runCatching { nativeLoader() }
                val dir = File(dirPath)
                if (!dir.exists() || !dir.isDirectory) {
                    return@withLock emptyList()
                }
                val zimFiles = ZimLibraryStatusRules.listZimFiles(dir)

                for (file in zimFiles) {
                    val fallbackId = file.nameWithoutExtension
                    try {
                        val archive = Archive(file.absolutePath)
                        val uuid = runCatching { archive.uuid }.getOrNull().orEmpty().ifBlank { fallbackId }
                        val title = runCatching { archive.getMetadata("Title") }.getOrNull()
                            ?.takeIf { it.isNotBlank() } ?: fallbackId
                        val desc = runCatching { archive.getMetadata("Description") }.getOrNull().orEmpty()
                        val lang = runCatching { archive.mainLanguage }.getOrNull()
                            ?.takeIf { it.isNotBlank() }
                            ?: runCatching { archive.getMetadata("Language") }.getOrNull().orEmpty()
                            ?: "en"
                        val count = runCatching { archive.articleCount }.getOrDefault(0)
                        openArchives[uuid] = archive
                        bookInfos[uuid] = ZimBookInfo(
                            id = uuid,
                            fileName = file.name,
                            filePath = file.absolutePath,
                            title = title,
                            description = desc,
                            language = lang,
                            articleCount = count,
                            sizeBytes = file.length(),
                        )
                    } catch (t: Throwable) {
                        bookInfos[fallbackId] = ZimBookInfo(
                            id = fallbackId,
                            fileName = file.name,
                            filePath = file.absolutePath,
                            title = fallbackId,
                            description = "",
                            language = "",
                            articleCount = 0,
                            sizeBytes = file.length(),
                            error = t.message?.takeIf { it.isNotBlank() }
                                ?: "${t.javaClass.simpleName}: повреждённый или недокачанный ZIM",
                        )
                    }
                }
                bookInfos.values.toList()
            }
        }

    suspend fun getBooks(): List<ZimBookInfo> = mutex.withLock { bookInfos.values.toList() }

    suspend fun search(
        query: String,
        selectedBookId: String? = null,
        limit: Int = 30,
    ): List<ZimSearchHit> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()

        mutex.withLock {
            val targets = if (selectedBookId != null) {
                openArchives[selectedBookId]?.let { listOf(selectedBookId to it) } ?: emptyList()
            } else {
                openArchives.entries.map { it.key to it.value }
            }
            if (targets.isEmpty()) return@withContext emptyList()

            val results = ArrayList<ZimSearchHit>()
            val seen = HashSet<String>()

            // 1. Быстрые подсказки по заголовкам (SuggestionSearcher)
            val perBookSuggest = (limit / targets.size.coerceAtLeast(1)).coerceIn(3, 10)
            for ((bookId, archive) in targets) {
                val info = bookInfos[bookId] ?: continue
                runCatching {
                    val suggester = SuggestionSearcher(archive)
                    try {
                        val s = suggester.suggest(q)
                        try {
                            val it = s.getResults(0, perBookSuggest)
                            try {
                                while (it.hasNext() && results.size < limit) {
                                    val item = it.next()
                                    val path = item.path ?: continue
                                    val key = "$bookId|$path"
                                    if (!seen.add(key)) continue
                                    val snippet = if (item.hasSnippet()) stripHtml(item.snippet.orEmpty()) else ""
                                    results.add(
                                        ZimSearchHit(
                                            bookId = bookId,
                                            bookTitle = info.title,
                                            bookLanguage = info.language,
                                            path = path,
                                            title = item.title?.takeIf { t -> t.isNotBlank() } ?: path,
                                            snippet = snippet,
                                            score = 100,
                                        )
                                    )
                                }
                            } finally {
                                it.dispose()
                            }
                        } finally {
                            s.dispose()
                        }
                    } finally {
                        suggester.dispose()
                    }
                }
            }

            // 2. Полнотекстовый поиск (Searcher) по всем выбранным архивам
            if (results.size < limit) {
                runCatching {
                    val archiveArray = targets.map { it.second }.toTypedArray()
                    val searcher = Searcher(archiveArray)
                    try {
                        val libQuery = Query(q)
                        try {
                            val search = searcher.search(libQuery)
                            try {
                                val it = search.getResults(0, limit)
                                try {
                                    while (it.hasNext() && results.size < limit) {
                                        val entry = it.next()
                                        val zimId = runCatching { it.zimId }.getOrNull().orEmpty()
                                        val idx = runCatching { it.fileIndex }.getOrDefault(-1)
                                        val resolvedBookId = when {
                                            zimId.isNotEmpty() && bookInfos.containsKey(zimId) -> zimId
                                            idx in targets.indices -> targets[idx].first
                                            else -> targets.first().first
                                        }
                                        val info = bookInfos[resolvedBookId] ?: continue
                                        val path = runCatching { it.path }.getOrNull()
                                            ?: runCatching { entry.path }.getOrNull()
                                            ?: continue
                                        val key = "$resolvedBookId|$path"
                                        if (!seen.add(key)) continue
                                        val title = runCatching { it.title }.getOrNull()
                                            ?.takeIf { t -> t.isNotBlank() }
                                            ?: runCatching { entry.title }.getOrNull()
                                            ?: path
                                        val snippet = stripHtml(runCatching { it.snippet }.getOrNull().orEmpty())
                                        val score = runCatching { it.score }.getOrDefault(0)
                                        results.add(
                                            ZimSearchHit(
                                                bookId = resolvedBookId,
                                                bookTitle = info.title,
                                                bookLanguage = info.language,
                                                path = path,
                                                title = title,
                                                snippet = snippet,
                                                score = score,
                                            )
                                        )
                                    }
                                } finally {
                                    it.dispose()
                                }
                            } finally {
                                search.dispose()
                            }
                        } finally {
                            libQuery.dispose()
                        }
                    } finally {
                        searcher.dispose()
                    }
                }
            }

            results
        }
    }

    suspend fun readArticle(bookId: String, rawPath: String): ZimArticle? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val archive = openArchives[bookId] ?: return@withContext null
            val info = bookInfos[bookId] ?: return@withContext null
            val normalizedPath = rawPath.removePrefix("/").substringBefore("#").substringBefore("?")

            val entry = runCatching { archive.getEntryByPath(normalizedPath) }.getOrNull()
                ?: runCatching { archive.getEntryByPath("A/$normalizedPath") }.getOrNull()
                ?: runCatching { archive.getEntryByTitle(normalizedPath.replace('_', ' ')) }.getOrNull()
                ?: return@withContext null

            val item = runCatching { entry.getItem(true) }.getOrNull() ?: return@withContext null
            val blob = runCatching { item.data }.getOrNull() ?: return@withContext null
            val html = try {
                String(blob.data, Charsets.UTF_8)
            } finally {
                blob.dispose()
            }

            val cleanedHtml = cleanWikiHtml(html)
            val articlePath = item.path ?: normalizedPath
            // относительные src картинок резолвим от пути статьи — читалка грузит их по этому пути
            val blocks = ArticleBlocks.fromHtml(cleanedHtml, imageBasePath = articlePath)
            ZimArticle(
                bookId = bookId,
                bookTitle = info.title,
                bookLanguage = info.language,
                path = articlePath,
                title = item.title?.takeIf { it.isNotBlank() } ?: entry.title ?: normalizedPath,
                blocks = blocks,
            )
        }
    }

    /**
     * Читает произвольную бинарную запись архива (картинку, шрифт, вложение) по пути внутри ZIM.
     * Путь — как в архиве (`pdf/book-page-001.jpg`), ведущий `/` и `#`/`?` отбрасываются.
     * Записи больше [MAX_ENTRY_BYTES] и любые ошибки → null (читалка покажет заглушку).
     */
    suspend fun readEntryBytes(bookId: String, rawPath: String): ByteArray? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val archive = openArchives[bookId] ?: return@withContext null
            val normalized = rawPath.removePrefix("/").substringBefore("#").substringBefore("?")
            if (normalized.isBlank()) return@withContext null

            for (candidate in entryPathCandidates(normalized)) {
                val entry = runCatching { archive.getEntryByPath(candidate) }.getOrNull()
                    ?: runCatching { archive.getEntryByPath("A/$candidate") }.getOrNull()
                    ?: continue
                val item = runCatching { entry.getItem(true) }.getOrNull() ?: continue
                val declaredSize = runCatching { item.size }.getOrDefault(0L)
                if (declaredSize > MAX_ENTRY_BYTES) continue
                val blob = runCatching { item.data }.getOrNull() ?: continue
                return@withContext try {
                    val bytes = blob.data
                    if (bytes == null || bytes.isEmpty() || bytes.size > MAX_ENTRY_BYTES) null else bytes
                } catch (t: Throwable) {
                    null
                } finally {
                    runCatching { blob.dispose() }
                }
            }
            null
        }
    }

    /** Варианты пути записи: как есть, percent-декодированный, с `_` вместо пробелов. */
    private fun entryPathCandidates(path: String): List<String> {
        val out = LinkedHashSet<String>()
        out.add(path)
        val decoded = runCatching { java.net.URLDecoder.decode(path, "UTF-8") }.getOrNull()
        if (!decoded.isNullOrBlank()) out.add(decoded)
        out.add(path.replace(' ', '_'))
        if (!decoded.isNullOrBlank()) out.add(decoded.replace(' ', '_'))
        return out.toList()
    }

    fun resolveRelativePath(currentPath: String, href: String): String? {
        val trimmed = href.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("mailto:")) {
            return null
        }
        return runCatching {
            val base = URI("zim://local/${currentPath.removePrefix("/")}")
            base.resolve(trimmed).path.removePrefix("/")
        }.getOrNull()
    }

    private fun cleanWikiHtml(html: String): String {
        val doc = Jsoup.parse(html)
        doc.select("script, style, noscript, nav, footer, .navbox, .mw-editsection, .toc, .hatnote, .reflist, .noprint, .metadata").remove()
        return doc.body().html()
    }

    private fun stripHtml(raw: String): String {
        if (raw.isBlank()) return ""
        return Jsoup.parse(raw).text().replace(Regex("\\s+"), " ").trim()
    }

    private fun closeAllLocked() {
        for (archive in openArchives.values) {
            runCatching { archive.dispose() }
        }
        openArchives.clear()
        bookInfos.clear()
    }

    suspend fun close() {
        mutex.withLock { closeAllLocked() }
    }

    companion object {
        /** Верхний предел размера записи, которую читаем целиком в память (картинки, вложения). */
        const val MAX_ENTRY_BYTES: Int = 20 * 1024 * 1024
    }
}
