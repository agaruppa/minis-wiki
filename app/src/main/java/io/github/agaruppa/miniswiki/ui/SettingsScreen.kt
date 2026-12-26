package io.github.agaruppa.miniswiki.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.agaruppa.miniswiki.BuildConfig
import io.github.agaruppa.miniswiki.data.WikiConfig
import io.github.agaruppa.miniswiki.translate.ModelDownloadState
import io.github.agaruppa.miniswiki.translate.ModelDownloader
import io.github.agaruppa.miniswiki.translate.ModelPack
import io.github.agaruppa.miniswiki.update.FolderUpdateCandidate

@OptIn(ExperimentalMaterial3Api::class)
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
    var zimsPath by remember(config.zimsDir) { mutableStateOf(config.zimsDir) }
    var modelsPath by remember(config.modelsDir) { mutableStateOf(config.modelsDir) }
    var updatesPath by remember(config.updatesDir) { mutableStateOf(config.updatesDir) }
    var mcpPortText by remember(config.mcpPort) { mutableStateOf(config.mcpPort.toString()) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = { Text("Настройки") },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SettingsCard(title = "Библиотека Kiwix (ZIM)") {
                    OutlinedTextField(
                        value = zimsPath,
                        onValueChange = { zimsPath = it },
                        label = { Text("Папка с *.zim") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onPickZimsFolder) {
                            Text("Выбрать")
                        }
                        OutlinedButton(onClick = { onZimsDirChange(zimsPath) }) {
                            Text("Сохранить")
                        }
                        OutlinedButton(onClick = onReloadBooks) {
                            Text("ZIM: ${ui.books.count { it.error == null }}")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onOpenCatalog) {
                        Text("Открыть каталог ZIM (скачать)")
                    }
                }
            }

            item {
                SettingsCard(title = "Оффлайн-перевод на русский (ONNX / OPUS-MT)") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Автоперевод всех нерусских статей", modifier = Modifier.weight(1f))
                        Switch(
                            checked = config.autoTranslateRu,
                            onCheckedChange = onAutoTranslateChange,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (ui.availableModels.isEmpty()) {
                            "Модели не установлены. Скачай EN→RU один раз кнопкой ниже — дальше перевод работает 100% оффлайн."
                        } else {
                            "Установлены: " + ui.availableModels.joinToString { "${it.pairId} (${it.sizeMb} МБ)" }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))

                    if (downloadState.downloading) {
                        LinearProgressIndicator(
                            progress = { downloadState.progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Загрузка ${downloadState.pairId}: ${downloadState.currentFile} (${(downloadState.progress * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        downloadState.error?.let { err ->
                            Text(
                                "Ошибка загрузки: $err",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ModelDownloader.AVAILABLE_PACKS.forEach { pack ->
                                val installed = ui.availableModels.any { it.pairId == pack.pairId }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "${pack.title} (~${pack.approxMb} МБ)",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (installed) {
                                        Text(
                                            "Готово",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    } else {
                                        OutlinedButton(onClick = { onDownloadPack(pack) }) {
                                            Text("Скачать")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = modelsPath,
                        onValueChange = { modelsPath = it },
                        label = { Text("Доп. внешняя папка моделей (опционально)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onModelsDirChange(modelsPath) }) {
                            Text("Сохранить")
                        }
                        OutlinedButton(onClick = onRefreshModels) {
                            Text("Обновить")
                        }
                        OutlinedButton(onClick = onClearTranslationCache) {
                            Text("Очистить кэш")
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "Оформление и чтение") {
                    val modes = listOf(
                        "launcher" to "Как в Launcher",
                        "system" to "Системная",
                        "light" to "Светлая",
                        "dark" to "Тёмная",
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        modes.take(2).forEach { (id, label) ->
                            FilterChip(
                                selected = config.themeMode == id,
                                onClick = { onThemeModeChange(id) },
                                label = { Text(label) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        modes.drop(2).forEach { (id, label) ->
                            FilterChip(
                                selected = config.themeMode == id,
                                onClick = { onThemeModeChange(id) },
                                label = { Text(label) },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Размер шрифта: ${(config.fontScale * 100).toInt()}%")
                    Slider(
                        value = config.fontScale,
                        onValueChange = onFontScaleChange,
                        valueRange = 0.8f..1.5f,
                    )
                }
            }

            item {
                SettingsCard(title = "Самообновление из папки") {
                    Text(
                        "Текущая версия: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = updatesPath,
                        onValueChange = { updatesPath = it },
                        label = { Text("Папка с APK") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ui.updateStatusMessage?.let { msg ->
                        Spacer(Modifier.height(6.dp))
                        Text(msg, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onPickUpdatesFolder) {
                            Text("Выбрать")
                        }
                        OutlinedButton(onClick = { onUpdatesDirChange(updatesPath) }) {
                            Text("Сохранить")
                        }
                        OutlinedButton(onClick = onCheckUpdate) {
                            Text("Проверить")
                        }
                    }
                    ui.pendingUpdate?.let { cand ->
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { onInstallUpdate(cand) }) {
                            Text("Установить v${cand.versionName}")
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "MCP-сервер для AI-агентов") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Включить локальный MCP")
                            Text(
                                text = if (mcpRunningPort != null) {
                                    "Работает: http://127.0.0.1:$mcpRunningPort/mcp"
                                } else {
                                    "Остановлен (только 127.0.0.1 + Bearer)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (mcpRunningPort != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.mcpEnabled,
                            onCheckedChange = onMcpEnabledChange,
                        )
                    }
                    mcpLastError?.let { err ->
                        Spacer(Modifier.height(4.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = mcpPortText,
                            onValueChange = { mcpPortText = it.filter(Char::isDigit).take(5) },
                            label = { Text("Порт") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = {
                            mcpPortText.toIntOrNull()?.let(onMcpPortChange)
                        }) {
                            Text("Применить")
                        }
                    }
                    if (config.mcpToken.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Bearer-токен: ${config.mcpToken.take(8)}…${config.mcpToken.takeLast(6)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val snippet = """
                                    {
                                      "url": "http://127.0.0.1:${config.mcpPort}/mcp",
                                      "headers": {
                                        "Authorization": "Bearer ${config.mcpToken}"
                                      }
                                    }
                                """.trimIndent()
                                clipboard.setText(AnnotatedString(snippet))
                            }) {
                                Text("Копировать конфиг")
                            }
                            OutlinedButton(onClick = onRegenerateMcpToken) {
                                Text("Новый токен")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}
