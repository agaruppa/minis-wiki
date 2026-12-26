package io.github.agaruppa.miniswiki.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.agaruppa.miniswiki.theme.ThemeRules
import io.github.agaruppa.miniswiki.ui.theme.MinisWikiTheme
import io.github.agaruppa.miniswiki.update.FolderApkUpdater
import io.github.agaruppa.miniswiki.widget.WikiSearchWidgetProvider
import java.io.File

class MainActivity : ComponentActivity() {

    private val vm: WikiViewModel by viewModels()
    private val focusSearchTrigger = mutableIntStateOf(0)
    private var pendingFolderTarget: ((String) -> Unit)? = null

    private val folderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val path = uri?.let { treeUriToFilePath(it) } ?: return@registerForActivityResult
        pendingFolderTarget?.invoke(path)
        pendingFolderTarget = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (intent?.action == WikiSearchWidgetProvider.ACTION_QUICK_SEARCH) {
            focusSearchTrigger.intValue++
        }

        setContent {
            val cfg by vm.config.collectAsStateWithLifecycle()
            val ui by vm.ui.collectAsStateWithLifecycle()
            val launcherPalette by vm.launcherPalette.collectAsStateWithLifecycle()
            val downloadState by vm.modelDownloadState.collectAsStateWithLifecycle()
            val mcpRunningPort by vm.mcpRunningPort.collectAsStateWithLifecycle()
            val mcpLastError by vm.mcpLastError.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val resolvedPalette = remember(cfg.themeMode, launcherPalette, systemDark) {
                ThemeRules.resolve(cfg.themeMode, launcherPalette, systemDark)
            }

            var showSettings by remember { mutableStateOf(false) }
            var showCatalog by remember { mutableStateOf(false) }
            var hasStorageAccess by remember { mutableStateOf(checkAllFilesAccess()) }

            LaunchedEffect(hasStorageAccess) {
                if (hasStorageAccess) {
                    vm.reloadBooks(cfg.zimsDir, force = true)
                    vm.refreshModels(cfg.modelsDir)
                    vm.checkFolderUpdate(cfg.updatesDir, silent = true)
                }
            }

            BackHandler(enabled = showCatalog || showSettings || ui.reader.article != null || ui.reader.loading) {
                when {
                    showCatalog -> showCatalog = false
                    showSettings -> showSettings = false
                    else -> vm.closeArticleOrPop()
                }
            }

            MinisWikiTheme(palette = resolvedPalette) {
                when {
                    showCatalog -> CatalogScreen(
                        onBack = { showCatalog = false },
                    )

                    !cfg.onboardingDone -> OnboardingScreen(
                        config = cfg,
                        ui = ui,
                        downloadState = downloadState,
                        hasStorageAccess = hasStorageAccess,
                        onRequestStorageAccess = { requestAllFilesAccess() },
                        onPickZimsFolder = { pickFolder(vm::setZimsDir) },
                        onZimsDirChange = vm::setZimsDir,
                        onOpenCatalog = { showCatalog = true },
                        onDownloadPack = vm::downloadModelPack,
                        onFinish = { enableAutoTranslate ->
                            vm.setAutoTranslateRu(enableAutoTranslate)
                            vm.completeOnboarding()
                        },
                    )

                    showSettings -> SettingsScreen(
                        config = cfg,
                        ui = ui,
                        downloadState = downloadState,
                        onBack = { showSettings = false },
                        onPickZimsFolder = { pickFolder(vm::setZimsDir) },
                        onZimsDirChange = vm::setZimsDir,
                        onReloadBooks = { vm.reloadBooks(cfg.zimsDir, force = true) },
                        onOpenCatalog = { showCatalog = true },
                        onModelsDirChange = vm::setModelsDir,
                        onRefreshModels = { vm.refreshModels(cfg.modelsDir) },
                        onDownloadPack = vm::downloadModelPack,
                        onAutoTranslateChange = vm::setAutoTranslateRu,
                        onClearTranslationCache = vm::clearTranslationCache,
                        onThemeModeChange = vm::setThemeMode,
                        onFontScaleChange = vm::setFontScale,
                        onPickUpdatesFolder = { pickFolder(vm::setUpdatesDir) },
                        onUpdatesDirChange = vm::setUpdatesDir,
                        onCheckUpdate = { vm.checkFolderUpdate(cfg.updatesDir, silent = false) },
                        onInstallUpdate = { cand -> installApk(cand.file) },
                        mcpRunningPort = mcpRunningPort,
                        mcpLastError = mcpLastError,
                        onMcpEnabledChange = vm::setMcpEnabled,
                        onMcpPortChange = vm::setMcpPort,
                        onRegenerateMcpToken = vm::regenerateMcpToken,
                    )

                    ui.reader.article != null || ui.reader.loading -> ReaderScreen(
                        state = ui.reader,
                        fontScale = cfg.fontScale,
                        onBack = { vm.closeArticleOrPop() },
                        onToggleLanguage = vm::toggleArticleLanguage,
                        onOpenLink = vm::openRelativeLink,
                        onOpenSettings = { showSettings = true },
                        loadImageBytes = vm::readImageBytes,
                    )

                    else -> SearchScreen(
                        config = cfg,
                        ui = ui,
                        hasStorageAccess = hasStorageAccess,
                        focusTrigger = focusSearchTrigger.intValue,
                        onRequestStorageAccess = { requestAllFilesAccess() },
                        onQueryChange = vm::onQueryChange,
                        onSubmitSearch = vm::submitSearch,
                        onSelectBookFilter = vm::selectBookFilter,
                        onOpenHit = { hit -> vm.openArticle(hit.bookId, hit.path) },
                        onOpenSettings = { showSettings = true },
                        onOpenCatalog = { showCatalog = true },
                        onClearRecent = vm::clearRecentQueries,
                        onInstallUpdate = { cand -> installApk(cand.file) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (checkAllFilesAccess()) {
            vm.reloadBooks(force = false)
            vm.refreshModels()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == WikiSearchWidgetProvider.ACTION_QUICK_SEARCH) {
            focusSearchTrigger.intValue++
        }
    }

    private fun pickFolder(onPicked: (String) -> Unit) {
        pendingFolderTarget = onPicked
        folderPicker.launch(null)
    }

    private fun treeUriToFilePath(treeUri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val parts = docId.split(":", limit = 2)
        if (parts.isEmpty()) return null
        val volume = parts[0]
        val rel = parts.getOrNull(1)?.trimStart('/') ?: ""
        return when {
            volume.equals("primary", ignoreCase = true) -> {
                val base = Environment.getExternalStorageDirectory().absolutePath
                if (rel.isEmpty()) base else "$base/$rel"
            }
            volume.equals("home", ignoreCase = true) -> {
                val base = File(Environment.getExternalStorageDirectory(), "Documents").absolutePath
                if (rel.isEmpty()) base else "$base/$rel"
            }
            else -> {
                if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
            }
        }
    }

    private fun checkAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            runCatching { startActivity(intent) }.onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }

    private fun installApk(apkFile: File) {
        if (!FolderApkUpdater.canInstallPackages(this)) {
            FolderApkUpdater.openInstallPermissionSettings(this)
            return
        }
        FolderApkUpdater.launchInstall(this, apkFile)
    }
}
