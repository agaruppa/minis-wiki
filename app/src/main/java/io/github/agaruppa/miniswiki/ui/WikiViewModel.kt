package io.github.agaruppa.miniswiki.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.agaruppa.miniswiki.App
import io.github.agaruppa.miniswiki.data.WikiConfig
import io.github.agaruppa.miniswiki.mcp.WikiMcpService
import io.github.agaruppa.miniswiki.translate.ModelPack
import io.github.agaruppa.miniswiki.translate.TranslationModelInfo
import io.github.agaruppa.miniswiki.update.FolderApkUpdater
import io.github.agaruppa.miniswiki.update.FolderUpdateCandidate
import io.github.agaruppa.miniswiki.widget.WikiSearchWidgetProvider
import io.github.agaruppa.miniswiki.zim.ArticleBlock
import io.github.agaruppa.miniswiki.zim.TextRun
import io.github.agaruppa.miniswiki.zim.ZimArticle
import io.github.agaruppa.miniswiki.zim.ZimBookInfo
import io.github.agaruppa.miniswiki.zim.ZimSearchHit
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ArticleReaderUiState(
    val article: ZimArticle? = null,
    val loading: Boolean = false,
    val showRussian: Boolean = true,
    val translatedTitle: String? = null,
    val translatedBlocks: Map<Int, ArticleBlock> = emptyMap(),
    val translating: Boolean = false,
    val translatedCount: Int = 0,
    val totalTranslatable: Int = 0,
    val modelMissing: Boolean = false,
)

data class WikiUiState(
    val query: String = "",
    val books: List<ZimBookInfo> = emptyList(),
    val selectedBookId: String? = null,
    val loadingBooks: Boolean = false,
    val searching: Boolean = false,
    val hits: List<ZimSearchHit> = emptyList(),
    val translatedHitTitles: Map<String, String> = emptyMap(),
    val translatedHitSnippets: Map<String, String> = emptyMap(),
    val availableModels: List<TranslationModelInfo> = emptyList(),
    val pendingUpdate: FolderUpdateCandidate? = null,
    val updateStatusMessage: String? = null,
    val reader: ArticleReaderUiState = ArticleReaderUiState(),
    val articleBackStack: List<Pair<String, String>> = emptyList(),
)

class WikiViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as App
    private val settings = app.settings
    private val library = app.zimLibrary
    private val translator = app.translator

    val config: StateFlow<WikiConfig> = settings.config.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        WikiConfig(
            zimsDir = settings.defaultZimsDir,
            modelsDir = settings.defaultModelsDir,
            updatesDir = settings.defaultUpdatesDir,
        ),
    )

    val launcherPalette = app.themeRepository.launcherPalette
    val modelDownloadState = app.modelDownloader.state
    val mcpRunningPort = WikiMcpService.runningPort
    val mcpLastError = WikiMcpService.lastError

    private val _ui = MutableStateFlow(WikiUiState())
    val ui: StateFlow<WikiUiState> = _ui.asStateFlow()

    private var searchJob: Job? = null
    private var hitTranslateJob: Job? = null
    private var articleTranslateJob: Job? = null

    init {
        viewModelScope.launch {
            val cfg = settings.config.first()
            reloadBooks(cfg.zimsDir, force = false)
            refreshModels(cfg.modelsDir)
            checkFolderUpdate(cfg.updatesDir, silent = true)
        }
    }

    fun reloadBooks(dirPath: String = config.value.zimsDir, force: Boolean = true) {
        viewModelScope.launch {
            _ui.update { it.copy(loadingBooks = true) }
            val books = library.loadDirectory(dirPath, force = force)
            _ui.update { it.copy(books = books, loadingBooks = false) }
            val okCount = books.count { it.error == null }
            runCatching { WikiSearchWidgetProvider.updateAll(app, okCount) }
        }
    }

    fun refreshModels(dirPath: String = config.value.modelsDir) {
        val models = translator.discoverModels(dirPath)
        _ui.update { it.copy(availableModels = models) }
    }

    fun onQueryChange(newQuery: String) {
        _ui.update { it.copy(query = newQuery) }
        searchJob?.cancel()
        hitTranslateJob?.cancel()
        val trimmed = newQuery.trim()
        if (trimmed.isEmpty()) {
            _ui.update { it.copy(hits = emptyList(), searching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(220)
            executeSearch(trimmed)
        }
    }

    fun submitSearch() {
        val trimmed = _ui.value.query.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        viewModelScope.launch {
            settings.pushRecentQuery(trimmed)
            executeSearch(trimmed)
        }
    }

    fun selectBookFilter(bookId: String?) {
        _ui.update { it.copy(selectedBookId = bookId) }
        val q = _ui.value.query.trim()
        if (q.isNotEmpty()) {
            searchJob?.cancel()
            searchJob = viewModelScope.launch { executeSearch(q) }
        }
    }

    private suspend fun executeSearch(query: String) {
        _ui.update { it.copy(searching = true) }
        val hits = library.search(query, _ui.value.selectedBookId, limit = 30)
        _ui.update {
            it.copy(
                searching = false,
                hits = hits,
                translatedHitTitles = emptyMap(),
                translatedHitSnippets = emptyMap(),
            )
        }
        if (config.value.autoTranslateRu && hits.isNotEmpty()) {
            translateHitsInBackground(hits)
        }
    }

    private fun translateHitsInBackground(hits: List<ZimSearchHit>) {
        hitTranslateJob?.cancel()
        val modelsDir = config.value.modelsDir
        if (translator.discoverModels(modelsDir).isEmpty()) return

        hitTranslateJob = viewModelScope.launch {
            for (hit in hits.take(15)) {
                if (hit.isRussian) continue
                val key = "${hit.bookId}|${hit.path}"
                val trTitle = translator.translateToRussian(hit.title, hit.bookLanguage, modelsDir)
                if (trTitle != null && trTitle != hit.title) {
                    _ui.update { st ->
                        st.copy(translatedHitTitles = st.translatedHitTitles + (key to trTitle))
                    }
                }
                if (hit.snippet.isNotBlank()) {
                    val trSnip = translator.translateToRussian(hit.snippet, hit.bookLanguage, modelsDir)
                    if (trSnip != null && trSnip != hit.snippet) {
                        _ui.update { st ->
                            st.copy(translatedHitSnippets = st.translatedHitSnippets + (key to trSnip))
                        }
                    }
                }
            }
        }
    }

    fun openArticle(bookId: String, path: String, pushCurrentToBackStack: Boolean = false) {
        articleTranslateJob?.cancel()
        val current = _ui.value.reader.article
        val newStack = if (pushCurrentToBackStack && current != null) {
            _ui.value.articleBackStack + (current.bookId to current.path)
        } else {
            _ui.value.articleBackStack
        }
        viewModelScope.launch {
            _ui.update {
                it.copy(
                    articleBackStack = newStack,
                    reader = ArticleReaderUiState(
                        loading = true,
                        showRussian = config.value.autoTranslateRu,
                    ),
                )
            }
            val article = library.readArticle(bookId, path)
            val needTranslation = article != null && !article.isRussian && config.value.autoTranslateRu
            val hasModel = translator.discoverModels(config.value.modelsDir).isNotEmpty()
            _ui.update {
                it.copy(
                    reader = ArticleReaderUiState(
                        article = article,
                        loading = false,
                        showRussian = config.value.autoTranslateRu,
                        modelMissing = needTranslation && !hasModel,
                    ),
                )
            }
            if (article != null && needTranslation && hasModel) {
                startArticleTranslation(article)
            }
        }
    }

    /** Байты произвольной записи ZIM (картинки статьи) для читалки. */
    suspend fun readImageBytes(bookId: String, path: String): ByteArray? =
        library.readEntryBytes(bookId, path)

    fun openRelativeLink(href: String) {
        val cur = _ui.value.reader.article ?: return
        val resolved = library.resolveRelativePath(cur.path, href) ?: return
        openArticle(cur.bookId, resolved, pushCurrentToBackStack = true)
    }

    fun closeArticleOrPop(): Boolean {
        val stack = _ui.value.articleBackStack
        if (stack.isNotEmpty()) {
            val (prevBook, prevPath) = stack.last()
            _ui.update { it.copy(articleBackStack = stack.dropLast(1)) }
            openArticle(prevBook, prevPath, pushCurrentToBackStack = false)
            return true
        }
        if (_ui.value.reader.article != null || _ui.value.reader.loading) {
            articleTranslateJob?.cancel()
            _ui.update { it.copy(reader = ArticleReaderUiState()) }
            return true
        }
        return false
    }

    fun toggleArticleLanguage() {
        val r = _ui.value.reader
        val article = r.article ?: return
        val nextRu = !r.showRussian
        _ui.update { it.copy(reader = it.reader.copy(showRussian = nextRu)) }
        if (nextRu && !article.isRussian && r.translatedBlocks.isEmpty() && !r.translating) {
            val hasModel = translator.discoverModels(config.value.modelsDir).isNotEmpty()
            if (hasModel) {
                startArticleTranslation(article)
            } else {
                _ui.update { it.copy(reader = it.reader.copy(modelMissing = true)) }
            }
        }
    }

    private fun startArticleTranslation(article: ZimArticle) {
        articleTranslateJob?.cancel()
        val modelsDir = config.value.modelsDir
        articleTranslateJob = viewModelScope.launch {
            val indices = article.blocks.indices.filter { idx ->
                blockText(article.blocks[idx]).isNotBlank()
            }
            _ui.update {
                it.copy(
                    reader = it.reader.copy(
                        translating = true,
                        translatedCount = 0,
                        totalTranslatable = indices.size,
                        modelMissing = false,
                    ),
                )
            }

            val trTitle = translator.translateToRussian(article.title, article.bookLanguage, modelsDir)
            if (trTitle != null) {
                _ui.update { it.copy(reader = it.reader.copy(translatedTitle = trTitle)) }
            }

            var done = 0
            for (idx in indices) {
                val origBlock = article.blocks[idx]
                val raw = blockText(origBlock)
                val tr = translator.translateToRussian(raw, article.bookLanguage, modelsDir)
                done++
                if (tr != null) {
                    val trBlock = replaceBlockText(origBlock, tr)
                    _ui.update { st ->
                        st.copy(
                            reader = st.reader.copy(
                                translatedBlocks = st.reader.translatedBlocks + (idx to trBlock),
                                translatedCount = done,
                            ),
                        )
                    }
                } else {
                    _ui.update { st -> st.copy(reader = st.reader.copy(translatedCount = done)) }
                }
            }

            _ui.update { it.copy(reader = it.reader.copy(translating = false)) }
        }
    }

    private fun blockText(block: ArticleBlock): String = when (block) {
        is ArticleBlock.Heading -> block.runs.joinToString("") { it.text }.trim()
        is ArticleBlock.Paragraph -> block.runs.joinToString("") { it.text }.trim()
        is ArticleBlock.Quote -> block.runs.joinToString("") { it.text }.trim()
        is ArticleBlock.ListItem -> block.runs.joinToString("") { it.text }.trim()
        is ArticleBlock.Image -> ""
    }

    private fun replaceBlockText(block: ArticleBlock, text: String): ArticleBlock {
        val runs = listOf(TextRun(text))
        return when (block) {
            is ArticleBlock.Heading -> block.copy(runs = runs)
            is ArticleBlock.Paragraph -> block.copy(runs = runs)
            is ArticleBlock.Quote -> block.copy(runs = runs)
            is ArticleBlock.ListItem -> block.copy(runs = runs)
            is ArticleBlock.Image -> block
        }
    }

    fun checkFolderUpdate(dirPath: String = config.value.updatesDir, silent: Boolean = false) {
        viewModelScope.launch {
            val cand = FolderApkUpdater.findUpdate(app, dirPath)
            _ui.update {
                it.copy(
                    pendingUpdate = cand,
                    updateStatusMessage = when {
                        cand != null -> "Найдено обновление v${cand.versionName} (${cand.file.name})"
                        !silent -> "Новых APK в папке не найдено"
                        else -> it.updateStatusMessage
                    },
                )
            }
        }
    }

    fun setZimsDir(path: String) {
        viewModelScope.launch {
            settings.setZimsDir(path)
            reloadBooks(path, force = true)
        }
    }

    fun setModelsDir(path: String) {
        viewModelScope.launch {
            settings.setModelsDir(path)
            refreshModels(path)
        }
    }

    fun setUpdatesDir(path: String) {
        viewModelScope.launch {
            settings.setUpdatesDir(path)
            checkFolderUpdate(path, silent = false)
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { settings.setThemeMode(mode) }
    }

    fun setFontScale(scale: Float) {
        viewModelScope.launch { settings.setFontScale(scale) }
    }

    fun setAutoTranslateRu(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoTranslateRu(enabled) }
    }

    fun completeOnboarding() {
        viewModelScope.launch { settings.setOnboardingDone(true) }
    }

    fun downloadModelPack(pack: ModelPack) {
        viewModelScope.launch {
            val res = app.modelDownloader.downloadPack(pack)
            if (res.isSuccess) {
                refreshModels(config.value.modelsDir)
            }
        }
    }

    fun clearRecentQueries() {
        viewModelScope.launch { settings.clearRecentQueries() }
    }

    fun clearTranslationCache() {
        viewModelScope.launch { translator.clearCache() }
    }

    fun setMcpEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.ensureMcpToken()
            settings.setMcpEnabled(enabled)
            if (enabled) WikiMcpService.start(app) else WikiMcpService.stop(app)
        }
    }

    fun setMcpPort(port: Int) {
        viewModelScope.launch {
            settings.setMcpPort(port)
            if (config.value.mcpEnabled) WikiMcpService.start(app)
        }
    }

    fun regenerateMcpToken() {
        viewModelScope.launch {
            settings.regenerateMcpToken()
            if (config.value.mcpEnabled) WikiMcpService.start(app)
        }
    }
}
