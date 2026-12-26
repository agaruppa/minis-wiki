package io.github.agaruppa.miniswiki.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.agaruppa.miniswiki.zim.CatalogZimItem
import io.github.agaruppa.miniswiki.zim.ZimCatalogClient
import io.github.agaruppa.miniswiki.zim.ZimDownloadLauncher
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val hasMinisDownloader = remember { ZimDownloadLauncher.isMinisDownloaderInstalled(context) }

    var query by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf("rus") }
    var category by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<CatalogZimItem>>(emptyList()) }

    fun loadCatalog() {
        scope.launch {
            loading = true
            error = null
            ZimCatalogClient.fetch(query = query, lang = lang, category = category)
                .onSuccess { items = it }
                .onFailure { error = it.message ?: "Не удалось загрузить каталог" }
            loading = false
        }
    }

    LaunchedEffect(lang, category) {
        loadCatalog()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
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
                title = { Text("Каталог ZIM (Kiwix)") },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Поиск по каталогу (wikipedia, devdocs, ifixit…)") },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Поиск") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { loadCatalog() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val langs = listOf("rus" to "Русский", "eng" to "English", "" to "Все языки")
                items(langs) { (code, label) ->
                    FilterChip(
                        selected = lang == code,
                        onClick = { lang = code },
                        label = { Text(label) },
                    )
                }
                val cats = listOf(
                    "" to "Все темы",
                    "wikipedia" to "Википедия",
                    "stack_exchange" to "StackExchange",
                    "devdocs" to "DevDocs",
                )
                items(cats) { (code, label) ->
                    FilterChip(
                        selected = category == code,
                        onClick = { category = code },
                        label = { Text(label) },
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            when {
                loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }

                error != null -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Ошибка: $error",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { loadCatalog() }) { Text("Повторить") }
                }

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(items, key = { it.id }) { item ->
                        CatalogItemCard(
                            item = item,
                            hasMinisDownloader = hasMinisDownloader,
                            onSendToMinisDownloader = {
                                ZimDownloadLauncher.sendToMinisDownloader(context, item)
                                    .onSuccess {
                                        scope.launch { snackbar.showSnackbar("Открыто в Minis Downloader") }
                                    }
                                    .onFailure { err ->
                                        scope.launch { snackbar.showSnackbar("Ошибка DM: ${err.message}") }
                                    }
                            },
                            onDownloadAndroid = {
                                ZimDownloadLauncher.enqueueAndroidDownload(context, item)
                                    .onSuccess {
                                        scope.launch {
                                            snackbar.showSnackbar("Загрузка начата в Downloads/MinisWiki/${item.fileName}")
                                        }
                                    }
                                    .onFailure { err ->
                                        scope.launch { snackbar.showSnackbar("Ошибка загрузки: ${err.message}") }
                                    }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogItemCard(
    item: CatalogZimItem,
    hasMinisDownloader: Boolean,
    onSendToMinisDownloader: () -> Unit,
    onDownloadAndroid: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatCatalogSize(item.sizeBytes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (item.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = item.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = listOfNotNull(
                    item.language.uppercase().takeIf { it.isNotBlank() },
                    item.flavour.takeIf { it.isNotBlank() },
                    item.fileName,
                ).joinToString(" • "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasMinisDownloader) {
                    Button(onClick = onSendToMinisDownloader) {
                        Text("В Minis Downloader")
                    }
                    OutlinedButton(onClick = onDownloadAndroid) {
                        Text("Android")
                    }
                } else {
                    Button(onClick = onDownloadAndroid) {
                        Text("Скачать (Android)")
                    }
                }
            }
        }
    }
}

private fun formatCatalogSize(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format("%.1f ГБ", mb / 1024.0)
    } else {
        String.format("%.0f МБ", mb)
    }
}
