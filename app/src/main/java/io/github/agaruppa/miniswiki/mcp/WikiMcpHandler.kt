package io.github.agaruppa.miniswiki.mcp

import android.content.Context
import android.os.Build
import android.os.Environment
import io.github.agaruppa.miniswiki.BuildConfig
import io.github.agaruppa.miniswiki.data.WikiSettingsStore
import io.github.agaruppa.miniswiki.translate.ModelDownloader
import io.github.agaruppa.miniswiki.translate.OfflineTranslator
import io.github.agaruppa.miniswiki.update.FolderApkUpdater
import io.github.agaruppa.miniswiki.widget.WikiSearchWidgetProvider
import io.github.agaruppa.miniswiki.zim.ArticleBlocks
import io.github.agaruppa.miniswiki.zim.CatalogZimItem
import io.github.agaruppa.miniswiki.zim.ZimCatalogClient
import io.github.agaruppa.miniswiki.zim.ZimDownloadLauncher
import io.github.agaruppa.miniswiki.zim.ZimLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Обработчик протокола MCP (JSON-RPC 2.0, Streamable HTTP) для Minis Wiki.
 * Даёт AI-агентам полный доступ к поиску/чтению ZIM, переводу, загрузке файлов,
 * диагностике, ремонту библиотеки и управлению настройками.
 */
class WikiMcpHandler(
    private val context: Context,
    private val settings: WikiSettingsStore,
    private val library: ZimLibrary,
    private val translator: OfflineTranslator,
    private val modelDownloader: ModelDownloader,
) {
    companion object {
        const val PROTOCOL_VERSION = "2024-11-05"

        fun toolDefinitionsJson(): JSONArray {
            val arr = JSONArray()
            fun addTool(name: String, desc: String, props: JSONObject = JSONObject(), required: List<String> = emptyList()) {
                val schema = JSONObject()
                    .put("type", "object")
                    .put("properties", props)
                if (required.isNotEmpty()) {
                    schema.put("required", JSONArray(required))
                }
                arr.put(
                    JSONObject()
                        .put("name", name)
                        .put("description", desc)
                        .put("inputSchema", schema),
                )
            }

            fun prop(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)

            addTool("wiki_status", "Получить статус Minis Wiki: версия, доступ к хранилищу, кол-во ZIM, модели перевода, обновления.")
            addTool("wiki_list_books", "Список всех ZIM-томов в локальной библиотеке (включая повреждённые с текстом ошибки).")
            addTool(
                "wiki_search",
                "Поиск по локальной ZIM-библиотеке.",
                JSONObject()
                    .put("query", prop("string", "Поисковый запрос"))
                    .put("book_id", prop("string", "Опциональный UUID/ID тома для фильтра"))
                    .put("limit", prop("integer", "Максимум результатов (по умолчанию 15, до 50)"))
                    .put("translate_ru", prop("boolean", "Переводить заголовки на русский (если есть модель)")),
                listOf("query"),
            )
            addTool(
                "wiki_read_article",
                "Прочитать статью из локального ZIM по book_id и path.",
                JSONObject()
                    .put("book_id", prop("string", "ID книги из wiki_search / wiki_list_books"))
                    .put("path", prop("string", "Путь статьи внутри ZIM"))
                    .put("max_chars", prop("integer", "Лимит символов текста (по умолчанию 8000)"))
                    .put("translate_ru", prop("boolean", "Перевести на русский оффлайн-моделью")),
                listOf("book_id", "path"),
            )
            addTool(
                "wiki_translate",
                "Перевести произвольный текст на русский оффлайн-моделью OPUS-MT (без LLM).",
                JSONObject()
                    .put("text", prop("string", "Исходный текст"))
                    .put("source_lang", prop("string", "Код исходного языка (en, de, fr, es, uk; по умолчанию en)")),
                listOf("text"),
            )
            addTool(
                "wiki_catalog_search",
                "Поиск ZIM-файлов в онлайн-каталоге Kiwix OPDS.",
                JSONObject()
                    .put("query", prop("string", "Поисковый запрос"))
                    .put("lang", prop("string", "Язык: rus, eng или пусто"))
                    .put("category", prop("string", "Категория: wikipedia, stack_exchange, devdocs и др."))
                    .put("count", prop("integer", "Количество записей (по умолчанию 20)")),
            )
            addTool(
                "wiki_download_zim",
                "Скачать ZIM-файл по прямой ссылке: через Minis Downloader, Android DownloadManager или напрямую в папку ZIM.",
                JSONObject()
                    .put("url", prop("string", "Прямой URL .zim файла"))
                    .put("file_name", prop("string", "Имя файла (опционально, берётся из URL)"))
                    .put("via", prop("string", "Способ: direct (в zimsDir), android (DownloadManager), minis_downloader")),
                listOf("url"),
            )
            addTool(
                "wiki_download_model",
                "Скачать оффлайн-модель перевода OPUS-MT на русский (en-ru, de-ru, fr-ru, es-ru, uk-ru).",
                JSONObject()
                    .put("pair_id", prop("string", "Языковая пара: en-ru, de-ru, fr-ru, es-ru, uk-ru (по умолчанию en-ru)")),
            )
            addTool(
                "wiki_reload_library",
                "Принудительно пересканировать папку ZIM, модели перевода и обновить виджет.",
            )
            addTool(
                "wiki_diagnose",
                "Диагностика проблем Minis Wiki: права доступа, папки, битые ZIM, зависшие .part файлы, свободное место.",
            )
            addTool(
                "wiki_repair",
                "Исправить найденные проблемы: удалить зависшие *.part, перенести битые ZIM в _broken/, очистить кэш переводов и пересканировать.",
                JSONObject()
                    .put("remove_part_files", prop("boolean", "Удалить незавершённые *.part файлы (по умолчанию true)"))
                    .put("quarantine_broken_zims", prop("boolean", "Переместить битые ZIM в подпапку _broken/ (по умолчанию false)"))
                    .put("clear_translation_cache", prop("boolean", "Очистить кэш переводов (по умолчанию false)")),
            )
            addTool("wiki_get_settings", "Прочитать текущие настройки Minis Wiki.")
            addTool(
                "wiki_update_settings",
                "Изменить настройки Minis Wiki (папки ZIM/моделей/обновлений, тема, шрифт, автоперевод) и применить их.",
                JSONObject()
                    .put("zims_dir", prop("string", "Путь к папке с *.zim"))
                    .put("models_dir", prop("string", "Путь к дополнительной папке моделей перевода"))
                    .put("updates_dir", prop("string", "Путь к папке самообновления APK"))
                    .put("theme_mode", prop("string", "Тема: launcher, system, light, dark"))
                    .put("font_scale", prop("number", "Масштаб шрифта 0.8..1.5"))
                    .put("auto_translate_ru", prop("boolean", "Автоперевод нерусских статей на русский"))
                    .put("onboarding_done", prop("boolean", "Завершён ли мастер первого запуска")),
            )
            return arr
        }
    }

    suspend fun handleJsonRpc(rawBody: String): String {
        val req = runCatching { JSONObject(rawBody) }.getOrNull()
            ?: return jsonRpcError(JSONObject.NULL, -32700, "Parse error").toString()

        val id: Any = if (req.has("id")) req.get("id") else JSONObject.NULL
        val method = req.optString("method", "")
        val params = req.optJSONObject("params") ?: JSONObject()

        return when (method) {
            "initialize" -> {
                val result = JSONObject()
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put(
                        "capabilities",
                        JSONObject().put("tools", JSONObject().put("listChanged", false)),
                    )
                    .put(
                        "serverInfo",
                        JSONObject()
                            .put("name", "minis-wiki")
                            .put("version", BuildConfig.VERSION_NAME),
                    )
                jsonRpcResult(id, result).toString()
            }

            "notifications/initialized", "initialized" -> {
                jsonRpcResult(id, JSONObject()).toString()
            }

            "ping" -> jsonRpcResult(id, JSONObject()).toString()

            "tools/list" -> {
                jsonRpcResult(id, JSONObject().put("tools", toolDefinitionsJson())).toString()
            }

            "tools/call" -> {
                val toolName = params.optString("name", "")
                val args = params.optJSONObject("arguments") ?: JSONObject()
                val (payload, isError) = runCatching { executeTool(toolName, args) to false }
                    .getOrElse { err ->
                        JSONObject().put("error", err.message ?: err.javaClass.simpleName) to true
                    }
                val content = JSONArray().put(
                    JSONObject()
                        .put("type", "text")
                        .put("text", payload.toString(2)),
                )
                val result = JSONObject()
                    .put("content", content)
                    .put("isError", isError)
                jsonRpcResult(id, result).toString()
            }

            else -> jsonRpcError(id, -32601, "Method not found: $method").toString()
        }
    }

    private suspend fun executeTool(name: String, args: JSONObject): JSONObject = when (name) {
        "wiki_status" -> {
            val cfg = settings.config.first()
            val books = library.getBooks().ifEmpty { library.loadDirectory(cfg.zimsDir, force = false) }
            val models = translator.discoverModels(cfg.modelsDir)
            val upd = FolderApkUpdater.findUpdate(context, cfg.updatesDir)
            val hasStorage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                true
            }
            JSONObject()
                .put("app", "Minis Wiki")
                .put("package", context.packageName)
                .put("versionName", BuildConfig.VERSION_NAME)
                .put("versionCode", BuildConfig.VERSION_CODE)
                .put("hasAllFilesAccess", hasStorage)
                .put("zimsDir", cfg.zimsDir)
                .put("booksTotal", books.size)
                .put("booksOk", books.count { it.error == null })
                .put("booksBroken", books.count { it.error != null })
                .put("modelsInstalled", JSONArray(models.map { it.pairId }))
                .put("autoTranslateRu", cfg.autoTranslateRu)
                .put("pendingUpdate", upd?.let { "${it.versionName} (${it.file.name})" } ?: JSONObject.NULL)
                .put("mcpPort", cfg.mcpPort)
        }

        "wiki_list_books" -> {
            val cfg = settings.config.first()
            val books = library.getBooks().ifEmpty { library.loadDirectory(cfg.zimsDir, force = false) }
            val arr = JSONArray()
            for (b in books) {
                arr.put(
                    JSONObject()
                        .put("id", b.id)
                        .put("fileName", b.fileName)
                        .put("title", b.title)
                        .put("language", b.language)
                        .put("articleCount", b.articleCount)
                        .put("sizeBytes", b.sizeBytes)
                        .put("error", b.error ?: JSONObject.NULL),
                )
            }
            JSONObject().put("count", books.size).put("books", arr)
        }

        "wiki_search" -> {
            val cfg = settings.config.first()
            val query = args.optString("query", "").trim()
            require(query.isNotEmpty()) { "query is required" }
            val bookId = args.optString("book_id", "").takeIf { it.isNotBlank() }
            val limit = args.optInt("limit", 15).coerceIn(1, 50)
            val translateRu = args.optBoolean("translate_ru", false)

            if (library.getBooks().isEmpty()) {
                library.loadDirectory(cfg.zimsDir, force = false)
            }
            val hits = library.search(query, bookId, limit)
            val arr = JSONArray()
            for (h in hits) {
                val trTitle = if (translateRu && !h.isRussian) {
                    translator.translateToRussian(h.title, h.bookLanguage, cfg.modelsDir)
                } else {
                    null
                }
                arr.put(
                    JSONObject()
                        .put("book_id", h.bookId)
                        .put("book_title", h.bookTitle)
                        .put("language", h.bookLanguage)
                        .put("path", h.path)
                        .put("title", h.title)
                        .put("title_ru", trTitle ?: JSONObject.NULL)
                        .put("snippet", h.snippet)
                        .put("score", h.score),
                )
            }
            JSONObject().put("query", query).put("count", hits.size).put("hits", arr)
        }

        "wiki_read_article" -> {
            val cfg = settings.config.first()
            val bookId = args.optString("book_id", "").trim()
            val path = args.optString("path", "").trim()
            require(bookId.isNotEmpty() && path.isNotEmpty()) { "book_id and path are required" }
            val maxChars = args.optInt("max_chars", 8000).coerceIn(500, 50_000)
            val translateRu = args.optBoolean("translate_ru", false)

            if (library.getBooks().isEmpty()) {
                library.loadDirectory(cfg.zimsDir, force = false)
            }
            val art = library.readArticle(bookId, path) ?: error("Article not found: $bookId/$path")
            var text = ArticleBlocks.plainText(art.blocks)
            if (text.length > maxChars) text = text.take(maxChars) + "\n…[truncated]"
            val translated = if (translateRu && !art.isRussian) {
                translator.translateToRussian(text, art.bookLanguage, cfg.modelsDir)
            } else {
                null
            }
            JSONObject()
                .put("book_id", art.bookId)
                .put("book_title", art.bookTitle)
                .put("language", art.bookLanguage)
                .put("path", art.path)
                .put("title", art.title)
                .put("text", translated ?: text)
                .put("translated_to_ru", translated != null)
        }

        "wiki_translate" -> {
            val cfg = settings.config.first()
            val text = args.optString("text", "").trim()
            require(text.isNotEmpty()) { "text is required" }
            val sourceLang = args.optString("source_lang", "en")
            val tr = translator.translateToRussian(text, sourceLang, cfg.modelsDir)
                ?: error("Offline model not installed. Run wiki_download_model first.")
            JSONObject().put("source_lang", sourceLang).put("translated_ru", tr)
        }

        "wiki_catalog_search" -> {
            val query = args.optString("query", "")
            val lang = args.optString("lang", "")
            val category = args.optString("category", "")
            val count = args.optInt("count", 20).coerceIn(1, 50)
            val list = ZimCatalogClient.fetch(query, lang, category, count).getOrThrow()
            val arr = JSONArray()
            for (item in list) {
                arr.put(
                    JSONObject()
                        .put("title", item.title)
                        .put("summary", item.summary)
                        .put("language", item.language)
                        .put("flavour", item.flavour)
                        .put("category", item.category)
                        .put("sizeBytes", item.sizeBytes)
                        .put("fileName", item.fileName)
                        .put("downloadUrl", item.downloadUrl),
                )
            }
            JSONObject().put("count", list.size).put("items", arr)
        }

        "wiki_download_zim" -> {
            val cfg = settings.config.first()
            val url = args.optString("url", "").trim()
            require(url.startsWith("http://") || url.startsWith("https://")) { "Valid http(s) url is required" }
            val fileName = args.optString("file_name", "").trim()
                .ifBlank { url.substringAfterLast('/').substringBefore('?').ifBlank { "book.zim" } }
            val via = args.optString("via", "direct").lowercase()

            val item = CatalogZimItem(
                id = fileName,
                title = fileName,
                summary = "",
                language = "",
                flavour = "",
                category = "",
                articleCount = 0,
                sizeBytes = 0,
                downloadUrl = url,
                fileName = fileName,
            )

            when (via) {
                "minis_downloader" -> {
                    ZimDownloadLauncher.sendToMinisDownloader(context, item).getOrThrow()
                    JSONObject().put("status", "dispatched").put("via", "minis_downloader").put("fileName", fileName)
                }
                "android" -> {
                    val dlId = ZimDownloadLauncher.enqueueAndroidDownload(context, item).getOrThrow()
                    JSONObject().put("status", "enqueued").put("via", "android").put("downloadId", dlId).put("fileName", fileName)
                }
                else -> {
                    val saved = downloadZimDirect(url, cfg.zimsDir, fileName)
                    val books = library.loadDirectory(cfg.zimsDir, force = true)
                    runCatching { WikiSearchWidgetProvider.updateAll(context, books.count { it.error == null }) }
                    JSONObject()
                        .put("status", "downloaded")
                        .put("via", "direct")
                        .put("path", saved.absolutePath)
                        .put("sizeBytes", saved.length())
                        .put("booksOk", books.count { it.error == null })
                }
            }
        }

        "wiki_download_model" -> {
            val pairId = args.optString("pair_id", "en-ru").lowercase()
            val pack = ModelDownloader.AVAILABLE_PACKS.firstOrNull { it.pairId == pairId }
                ?: error("Unsupported pair_id: $pairId. Available: ${ModelDownloader.AVAILABLE_PACKS.map { it.pairId }}")
            val dir = modelDownloader.downloadPack(pack).getOrThrow()
            JSONObject()
                .put("status", "installed")
                .put("pair_id", pairId)
                .put("dir", dir.absolutePath)
        }

        "wiki_reload_library" -> {
            val cfg = settings.config.first()
            val books = library.loadDirectory(cfg.zimsDir, force = true)
            val ok = books.count { it.error == null }
            runCatching { WikiSearchWidgetProvider.updateAll(context, ok) }
            val models = translator.discoverModels(cfg.modelsDir)
            JSONObject()
                .put("booksTotal", books.size)
                .put("booksOk", ok)
                .put("booksBroken", books.size - ok)
                .put("models", JSONArray(models.map { it.pairId }))
        }

        "wiki_diagnose" -> {
            val cfg = settings.config.first()
            val zimsDir = File(cfg.zimsDir)
            val books = library.loadDirectory(cfg.zimsDir, force = true)
            val broken = books.filter { it.error != null }
            val partFiles = zimsDir.listFiles { f -> f.isFile && f.name.endsWith(".part") }?.map { it.name } ?: emptyList()
            val models = translator.discoverModels(cfg.modelsDir)
            val freeMb = runCatching { zimsDir.usableSpace / (1024 * 1024) }.getOrDefault(-1L)
            val issues = JSONArray()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                issues.put("Missing MANAGE_EXTERNAL_STORAGE permission")
            }
            if (!zimsDir.exists()) issues.put("zimsDir does not exist: ${cfg.zimsDir}")
            if (broken.isNotEmpty()) issues.put("${broken.size} broken ZIM files found")
            if (partFiles.isNotEmpty()) issues.put("${partFiles.size} incomplete .part files found")
            if (cfg.autoTranslateRu && models.isEmpty()) issues.put("autoTranslateRu=true but no ONNX translation model installed")

            JSONObject()
                .put("zimsDirExists", zimsDir.exists())
                .put("freeSpaceMb", freeMb)
                .put("booksOk", books.count { it.error == null })
                .put("brokenZims", JSONArray(broken.map { "${it.fileName}: ${it.error}" }))
                .put("partFiles", JSONArray(partFiles))
                .put("modelsInstalled", JSONArray(models.map { it.pairId }))
                .put("issues", issues)
        }

        "wiki_repair" -> {
            val cfg = settings.config.first()
            val removeParts = args.optBoolean("remove_part_files", true)
            val quarantineBroken = args.optBoolean("quarantine_broken_zims", false)
            val clearCache = args.optBoolean("clear_translation_cache", false)

            val actions = JSONArray()
            val zimsDir = File(cfg.zimsDir)
            if (removeParts && zimsDir.isDirectory) {
                zimsDir.listFiles { f -> f.isFile && f.name.endsWith(".part") }?.forEach { f ->
                    if (f.delete()) actions.put("Deleted ${f.name}")
                }
            }
            if (quarantineBroken && zimsDir.isDirectory) {
                val books = library.loadDirectory(cfg.zimsDir, force = true)
                val brokenDir = File(zimsDir, "_broken").apply { mkdirs() }
                for (b in books.filter { it.error != null }) {
                    val src = File(b.filePath)
                    val dst = File(brokenDir, src.name)
                    if (src.exists() && src.renameTo(dst)) {
                        actions.put("Quarantined ${src.name} -> _broken/${src.name}")
                    }
                }
            }
            if (clearCache) {
                translator.clearCache()
                actions.put("Cleared translation cache")
            }
            val reloaded = library.loadDirectory(cfg.zimsDir, force = true)
            runCatching { WikiSearchWidgetProvider.updateAll(context, reloaded.count { it.error == null }) }
            JSONObject()
                .put("actions", actions)
                .put("booksOk", reloaded.count { it.error == null })
                .put("booksBroken", reloaded.count { it.error != null })
        }

        "wiki_get_settings" -> {
            val cfg = settings.config.first()
            JSONObject()
                .put("zims_dir", cfg.zimsDir)
                .put("models_dir", cfg.modelsDir)
                .put("updates_dir", cfg.updatesDir)
                .put("theme_mode", cfg.themeMode)
                .put("font_scale", cfg.fontScale.toDouble())
                .put("auto_translate_ru", cfg.autoTranslateRu)
                .put("onboarding_done", cfg.onboardingDone)
                .put("mcp_enabled", cfg.mcpEnabled)
                .put("mcp_port", cfg.mcpPort)
        }

        "wiki_update_settings" -> {
            var reloadZims = false
            if (args.has("zims_dir")) {
                settings.setZimsDir(args.getString("zims_dir"))
                reloadZims = true
            }
            if (args.has("models_dir")) settings.setModelsDir(args.getString("models_dir"))
            if (args.has("updates_dir")) settings.setUpdatesDir(args.getString("updates_dir"))
            if (args.has("theme_mode")) settings.setThemeMode(args.getString("theme_mode"))
            if (args.has("font_scale")) settings.setFontScale(args.getDouble("font_scale").toFloat())
            if (args.has("auto_translate_ru")) settings.setAutoTranslateRu(args.getBoolean("auto_translate_ru"))
            if (args.has("onboarding_done")) settings.setOnboardingDone(args.getBoolean("onboarding_done"))

            val cfg = settings.config.first()
            if (reloadZims) {
                val books = library.loadDirectory(cfg.zimsDir, force = true)
                runCatching { WikiSearchWidgetProvider.updateAll(context, books.count { it.error == null }) }
            }
            JSONObject()
                .put("updated", true)
                .put("zims_dir", cfg.zimsDir)
                .put("models_dir", cfg.modelsDir)
                .put("updates_dir", cfg.updatesDir)
                .put("theme_mode", cfg.themeMode)
                .put("font_scale", cfg.fontScale.toDouble())
                .put("auto_translate_ru", cfg.autoTranslateRu)
        }

        else -> error("Unknown tool: $name")
    }

    private suspend fun downloadZimDirect(urlStr: String, zimsDirPath: String, fileName: String): File =
        withContext(Dispatchers.IO) {
            val dir = File(zimsDirPath).apply { mkdirs() }
            val target = File(dir, fileName)
            val part = File(dir, "$fileName.part")
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 60_000
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) error("HTTP $code downloading $urlStr")
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                        }
                        output.flush()
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            target
        }

    private fun jsonRpcResult(id: Any, result: JSONObject): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)

    private fun jsonRpcError(id: Any, code: Int, message: String): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))
}
