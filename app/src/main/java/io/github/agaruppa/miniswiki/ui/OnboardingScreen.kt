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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.agaruppa.miniswiki.data.WikiConfig
import io.github.agaruppa.miniswiki.translate.ModelDownloadState
import io.github.agaruppa.miniswiki.translate.ModelDownloader
import io.github.agaruppa.miniswiki.translate.ModelPack

@Composable
fun OnboardingScreen(
    config: WikiConfig,
    ui: WikiUiState,
    downloadState: ModelDownloadState,
    hasStorageAccess: Boolean,
    onRequestStorageAccess: () -> Unit,
    onPickZimsFolder: () -> Unit,
    onZimsDirChange: (String) -> Unit,
    onOpenCatalog: () -> Unit,
    onDownloadPack: (ModelPack) -> Unit,
    onFinish: (enableAutoTranslate: Boolean) -> Unit,
) {
    var zimsPath by remember(config.zimsDir) { mutableStateOf(config.zimsDir) }
    val okBooks = ui.books.count { it.error == null }
    val hasEnRu = ui.availableModels.any { it.pairId == "en-ru" }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(innerPadding),
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    "Добро пожаловать в Minis Wiki",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Оффлайн-поиск по локальной базе Kiwix (ZIM) с переводом на русский.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!hasStorageAccess) {
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                "1. Доступ к файлам",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Нужен для чтения *.zim архивов с внутренней памяти или SD-карты.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = onRequestStorageAccess) {
                                Text("Выдать доступ")
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Папка с ZIM-библиотекой",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = zimsPath,
                            onValueChange = { zimsPath = it },
                            label = { Text("Путь к папке с *.zim") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (okBooks > 0) "Найдено томов ZIM: $okBooks"
                            else "В этой папке пока не найдено *.zim (можно выбрать другую)",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (okBooks > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onPickZimsFolder) {
                                Text("Выбрать папку")
                            }
                            OutlinedButton(onClick = { onZimsDirChange(zimsPath) }) {
                                Text("Проверить")
                            }
                            OutlinedButton(onClick = onOpenCatalog) {
                                Text("Каталог")
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Оффлайн-перевод на русский (без LLM)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Модель OPUS-MT EN→RU (~112 МБ) скачивается один раз во внутреннюю память приложения. После этого интернет больше не нужен.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))

                        if (downloadState.downloading) {
                            LinearProgressIndicator(
                                progress = { downloadState.progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Загрузка ${downloadState.currentFile} (${(downloadState.progress * 100).toInt()}%)…",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else if (hasEnRu) {
                            Text(
                                "Модель EN→RU установлена и готова к оффлайн-работе.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                        } else {
                            downloadState.error?.let { err ->
                                Text(
                                    "Ошибка: $err",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            Button(onClick = { onDownloadPack(ModelDownloader.AVAILABLE_PACKS.first()) }) {
                                Text("Скачать модель EN→RU (~112 МБ)")
                            }
                        }
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        onZimsDirChange(zimsPath)
                        onFinish(hasEnRu)
                    },
                    enabled = !downloadState.downloading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hasEnRu) "Начать работу" else "Продолжить без перевода")
                }
            }
        }
    }
}
