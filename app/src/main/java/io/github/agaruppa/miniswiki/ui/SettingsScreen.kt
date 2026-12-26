package io.github.agaruppa.miniswiki.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.agaruppa.miniswiki.BuildConfig
import io.github.agaruppa.miniswiki.data.WikiConfig
import io.github.agaruppa.miniswiki.translate.ModelDownloadState
import io.github.agaruppa.miniswiki.translate.ModelDownloader
import io.github.agaruppa.miniswiki.translate.ModelPack
import io.github.agaruppa.miniswiki.ui.settings.MinisBottomSheet
import io.github.agaruppa.miniswiki.ui.settings.PickerOptionRow
import io.github.agaruppa.miniswiki.ui.settings.SectionHeader
import io.github.agaruppa.miniswiki.ui.settings.SettingsAction
import io.github.agaruppa.miniswiki.ui.settings.SettingsCategoryRow
import io.github.agaruppa.miniswiki.ui.settings.SettingsFooter
import io.github.agaruppa.miniswiki.ui.settings.SettingsSliderRow
import io.github.agaruppa.miniswiki.ui.settings.SettingsToggle
import io.github.agaruppa.miniswiki.ui.settings.SettingsTopBar
import io.github.agaruppa.miniswiki.update.FolderUpdateCandidate

private enum class WikiSettingsCategory(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
) {
    APPEARANCE(
        title = "Оформление и чтение",
        subtitle = "Тема оформления, размер шрифта",
        icon = Icons.Filled.Edit,
    ),
    LIBRARY(
        title = "Библиотека ZIM",
        subtitle = "Папка архивов, каталог Kiwix, переиндексация",
        icon = Icons.AutoMirrored.Filled.List,
    ),
    TRANSLATION(
        title = "Оффлайн-перевод",
        subtitle = "Автоперевод на русский, модели ONNX / OPUS-MT",
        icon = Icons.Filled.Refresh,
    ),
    MCP(
        title = "MCP-сервер",
        subtitle = "Локальный доступ для AI-агентов, порт и токен",
        icon = Icons.Filled.Share,
    ),
    UPDATES(
        title = "Обновления",
        subtitle = "Самообновление из папки, версия приложения",
        icon = Icons.Filled.Info,
    ),
}

private val WIKI_THEME_MODES = listOf(
    "launcher" to "Как в Minis Launcher",
    "system" to "Системная",
    "light" to "Светлая",
    "dark" to "Тёмная",
)

private fun wikiThemeLabel(mode: String): String =
    WIKI_THEME_MODES.firstOrNull { it.first == mode }?.second ?: "Системная"

@Composable
fun SettingsScreen(
    config: WikiConfig,
    ui: WikiUiState,
    downloadState: ModelDownloadState,
    onBack: () -> Unit,
    onPickZimsFolder: () -> Unit,
    onZimsDirChange: (String) -> Unit,
    onReloadBooks: () -> Unit,
    onOpenCatalog: () -> Unit,
    onModelsDirChange: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onDownloadPack: (ModelPack) -> Unit,
    onAutoTranslateChange: (Boolean) -> Unit,
    onClearTranslationCache: () -> Unit,
    onThemeModeChange: (String) -> Unit,
    onFontScaleChange: (Float) -> Unit,
    onPickUpdatesFolder: () -> Unit,
    onUpdatesDirChange: (String) -> Unit,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (FolderUpdateCandidate) -> Unit,
    mcpRunningPort: Int? = null,
    mcpLastError: String? = null,
    onMcpEnabledChange: (Boolean) -> Unit = {},
    onMcpPortChange: (Int) -> Unit = {},
    onRegenerateMcpToken: () -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    var selectedCategory by rememberSaveable { mutableStateOf<WikiSettingsCategory?>(null) }
    BackHandler(enabled = selectedCategory != null) {
        selectedCategory = null
    }

    // Bottom sheets
    var showThemeSheet by remember { mutableStateOf(false) }
    var showZimsPathSheet by remember { mutableStateOf(false) }
    var showModelsPathSheet by remember { mutableStateOf(false) }
    var showUpdatesPathSheet by remember { mutableStateOf(false) }
    var showMcpPortSheet by remember { mutableStateOf(false) }

    val validBooksCount = ui.books.count { it.error == null }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            SettingsTopBar(
                title = selectedCategory?.title ?: "Настройки",
                onBack = {
                    if (selectedCategory != null) {
                        selectedCategory = null
                    } else {
                        onBack()
                    }
                },
                modifier = Modifier.padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
            )

            AnimatedContent(
                targetState = selectedCategory,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                transitionSpec = {
                    val enteringSubScreen = initialState == null && targetState != null
                    val offsetSpec = tween<IntOffset>(durationMillis = 200)
                    val fadeSpec = tween<Float>(durationMillis = 200)
                    if (enteringSubScreen) {
                        (slideInHorizontally(offsetSpec) { it / 4 } + fadeIn(fadeSpec)) togetherWith
                            (slideOutHorizontally(offsetSpec) { -it / 4 } + fadeOut(fadeSpec))
                    } else {
                        (slideInHorizontally(offsetSpec) { -it / 4 } + fadeIn(fadeSpec)) togetherWith
                            (slideOutHorizontally(offsetSpec) { it / 4 } + fadeOut(fadeSpec))
                    }
                },
                label = "wiki_settings_category",
            ) { category ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    when (category) {
                        null -> {
                            WikiSettingsCategory.entries.forEach { cat ->
                                val attention = when (cat) {
                                    WikiSettingsCategory.LIBRARY -> validBooksCount == 0
                                    WikiSettingsCategory.MCP -> mcpLastError != null
                                    WikiSettingsCategory.UPDATES -> ui.pendingUpdate != null
                                    else -> false
                                }
                                SettingsCategoryRow(
                                    icon = cat.icon,
                                    title = cat.title,
                                    subtitle = cat.subtitle,
                                    showAttentionDot = attention,
                                    onClick = { selectedCategory = cat },
                                )
                            }
                            SettingsFooter(
                                appName = "Minis Wiki",
                                versionLabel = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                repoUrl = "https://github.com/agaruppa/minis-wiki",
                            )
                        }

                        WikiSettingsCategory.APPEARANCE -> {
                            SectionHeader("Внешний вид")
                            SettingsAction(
                                title = "Тема оформления",
                                subtitle = wikiThemeLabel(config.themeMode),
                                onClick = { showThemeSheet = true },
                            )
                            Spacer(Modifier.height(12.dp))
                            SectionHeader("Чтение")
                            SettingsSliderRow(
                                title = "Размер шрифта",
                                valueLabel = "${(config.fontScale * 100).toInt()}%",
                                value = config.fontScale,
                                onValueChange = onFontScaleChange,
                                valueRange = 0.8f..1.5f,
                            )
                        }

                        WikiSettingsCategory.LIBRARY -> {
                            SectionHeader("Хранилище ZIM")
                            SettingsAction(
                                title = "Папка с *.zim",
                                subtitle = config.zimsDir.ifBlank { "Не задана" },
                                onClick = { showZimsPathSheet = true },
                            )
                            SettingsAction(
                                title = "Пересканировать библиотеку",
                                subtitle = "Загружено архивов: $validBooksCount",
                                onClick = onReloadBooks,
                            )
                            Spacer(Modifier.height(12.dp))
                            SectionHeader("Каталог")
                            SettingsAction(
                                title = "Открыть каталог ZIM",
                                subtitle = "Скачать оффлайн-архивы Kiwix",
                                onClick = onOpenCatalog,
                            )
                        }

                        WikiSettingsCategory.TRANSLATION -> {
                            SectionHeader("Переводчик (ONNX / OPUS-MT)")
                            SettingsToggle(
                                title = "Автоперевод нерусских статей",
                                subtitle = "100% оффлайн на устройстве, без LLM и интернета",
                                checked = config.autoTranslateRu,
                                onCheckedChange = onAutoTranslateChange,
                            )

                            Spacer(Modifier.height(12.dp))
                            SectionHeader("Языковые модели")
                            if (downloadState.downloading) {
                                Column(Modifier.padding(vertical = 8.dp, horizontal = 4.dp)) {
                                    LinearProgressIndicator(
                                        progress = { downloadState.progress },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Загрузка ${downloadState.pairId}: ${downloadState.currentFile} (${(downloadState.progress * 100).toInt()}%)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            } else {
                                downloadState.error?.let { err ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = "Ошибка загрузки: $err",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.padding(12.dp),
                                        )
                                    }
                                }
                                ModelDownloader.AVAILABLE_PACKS.forEach { pack ->
                                    val installed = ui.availableModels.firstOrNull { it.pairId == pack.pairId }
                                    SettingsAction(
                                        title = pack.title,
                                        subtitle = if (installed != null) {
                                            "Установлена (${installed.sizeMb} МБ)"
                                        } else {
                                            "Нажмите, чтобы скачать (~${pack.approxMb} МБ)"
                                        },
                                        onClick = { if (installed == null) onDownloadPack(pack) },
                                        trailing = {
                                            Text(
                                                text = if (installed != null) "Готово" else "Скачать",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (installed != null) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        },
                                    )
                                }
                            }

                            Spacer(Modifier.height(12.dp))
                            SectionHeader("Дополнительно")
                            SettingsAction(
                                title = "Внешняя папка моделей",
                                subtitle = config.modelsDir.ifBlank { "Не задана (опционально)" },
                                onClick = { showModelsPathSheet = true },
                            )
                            SettingsAction(
                                title = "Обновить список моделей",
                                subtitle = if (ui.availableModels.isEmpty()) {
                                    "Модели не найдены"
                                } else {
                                    "Найдено: " + ui.availableModels.joinToString { it.pairId }
                                },
                                onClick = onRefreshModels,
                            )
                            SettingsAction(
                                title = "Очистить кэш переводов",
                                subtitle = "Удалить сохранённые переводы статей",
                                onClick = onClearTranslationCache,
                            )
                        }

                        WikiSettingsCategory.MCP -> {
                            SectionHeader("Локальный сервер")
                            SettingsToggle(
                                title = "Включить MCP-сервер",
                                subtitle = if (mcpRunningPort != null) {
                                    "Работает: http://127.0.0.1:$mcpRunningPort/mcp"
                                } else {
                                    "Остановлен (только 127.0.0.1 + Bearer)"
                                },
                                subtitleColor = if (mcpRunningPort != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                checked = config.mcpEnabled,
                                onCheckedChange = onMcpEnabledChange,
                            )
                            mcpLastError?.let { err ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                ) {
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }
                            SettingsAction(
                                title = "Порт",
                                subtitle = config.mcpPort.toString(),
                                onClick = { showMcpPortSheet = true },
                            )

                            if (config.mcpToken.isNotBlank()) {
                                Spacer(Modifier.height(12.dp))
                                SectionHeader("Авторизация")
                                val masked = "${config.mcpToken.take(8)}…${config.mcpToken.takeLast(6)}"
                                SettingsAction(
                                    title = "Скопировать JSON-конфиг",
                                    subtitle = "Bearer-токен: $masked",
                                    onClick = {
                                        val snippet = """
                                            {
                                              "url": "http://127.0.0.1:${config.mcpPort}/mcp",
                                              "headers": {
                                                "Authorization": "Bearer ${config.mcpToken}"
                                              }
                                            }
                                        """.trimIndent()
                                        clipboard.setText(AnnotatedString(snippet))
                                    },
                                )
                                SettingsAction(
                                    title = "Сгенерировать новый токен",
                                    subtitle = "Заменить текущий Bearer-токен",
                                    onClick = onRegenerateMcpToken,
                                )
                            }
                        }

                        WikiSettingsCategory.UPDATES -> {
                            SectionHeader("Самообновление из папки")
                            SettingsAction(
                                title = "Папка с APK",
                                subtitle = config.updatesDir.ifBlank { "Не задана" },
                                onClick = { showUpdatesPathSheet = true },
                            )
                            SettingsAction(
                                title = "Проверить обновления",
                                subtitle = ui.updateStatusMessage
                                    ?: "Текущая версия: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                onClick = onCheckUpdate,
                            )
                            ui.pendingUpdate?.let { cand ->
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                                SettingsAction(
                                    title = "Установить обновление v${cand.versionName}",
                                    subtitle = "Нажмите для запуска установки APK",
                                    titleColor = MaterialTheme.colorScheme.primary,
                                    onClick = { onInstallUpdate(cand) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // --- Bottom Sheets ---

    if (showThemeSheet) {
        MinisBottomSheet(
            title = "Тема оформления",
            onDismiss = { showThemeSheet = false },
        ) {
            WIKI_THEME_MODES.forEach { (id, label) ->
                PickerOptionRow(
                    title = label,
                    selected = config.themeMode == id,
                    onClick = {
                        onThemeModeChange(id)
                        showThemeSheet = false
                    },
                )
            }
        }
    }

    if (showZimsPathSheet) {
        var path by remember(config.zimsDir) { mutableStateOf(config.zimsDir) }
        MinisBottomSheet(
            title = "Папка с *.zim",
            subtitle = "Укажите путь вручную или выберите папку через проводник",
            onDismiss = { showZimsPathSheet = false },
        ) {
            OutlinedTextField(
                value = path,
                onValueChange = { path = it },
                label = { Text("Путь к папке") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        showZimsPathSheet = false
                        onPickZimsFolder()
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Выбрать папку") }
                Button(
                    onClick = {
                        onZimsDirChange(path)
                        showZimsPathSheet = false
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Сохранить") }
            }
        }
    }

    if (showModelsPathSheet) {
        var path by remember(config.modelsDir) { mutableStateOf(config.modelsDir) }
        MinisBottomSheet(
            title = "Внешняя папка моделей",
            subtitle = "Дополнительный каталог с ONNX-моделями (опционально)",
            onDismiss = { showModelsPathSheet = false },
        ) {
            OutlinedTextField(
                value = path,
                onValueChange = { path = it },
                label = { Text("Путь к папке моделей") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    onModelsDirChange(path)
                    showModelsPathSheet = false
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Сохранить") }
        }
    }

    if (showUpdatesPathSheet) {
        var path by remember(config.updatesDir) { mutableStateOf(config.updatesDir) }
        MinisBottomSheet(
            title = "Папка с APK",
            subtitle = "Каталог для проверки локальных обновлений Minis Wiki",
            onDismiss = { showUpdatesPathSheet = false },
        ) {
            OutlinedTextField(
                value = path,
                onValueChange = { path = it },
                label = { Text("Путь к папке") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        showUpdatesPathSheet = false
                        onPickUpdatesFolder()
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Выбрать папку") }
                Button(
                    onClick = {
                        onUpdatesDirChange(path)
                        showUpdatesPathSheet = false
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Сохранить") }
            }
        }
    }

    if (showMcpPortSheet) {
        var portText by remember(config.mcpPort) { mutableStateOf(config.mcpPort.toString()) }
        MinisBottomSheet(
            title = "Порт MCP-сервера",
            subtitle = "Диапазон 1024–65535",
            onDismiss = { showMcpPortSheet = false },
        ) {
            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                label = { Text("Порт") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    portText.toIntOrNull()?.let(onMcpPortChange)
                    showMcpPortSheet = false
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Применить") }
        }
    }
}
