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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.agaruppa.miniswiki.ui.zoom.ZoomImageViewer
import io.github.agaruppa.miniswiki.zim.ArticleBlock
import io.github.agaruppa.miniswiki.zim.TextRun

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    state: ArticleReaderUiState,
    fontScale: Float,
    onBack: () -> Unit,
    onToggleLanguage: () -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenSettings: () -> Unit,
    loadImageBytes: suspend (String, String) -> ByteArray?,
) {
    val article = state.article
    val images = remember(article) {
        article?.blocks?.filterIsInstance<ArticleBlock.Image>() ?: emptyList()
    }
    var viewerIndex by remember(article) { mutableStateOf(-1) }

    Box(modifier = Modifier.fillMaxSize()) {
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
                title = {
                    Text(
                        text = article?.bookTitle ?: "Статья",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
                actions = {
                    if (article != null && !article.isRussian) {
                        FilledTonalButton(
                            onClick = onToggleLanguage,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(if (state.showRussian) "RU" else article.bookLanguage.uppercase().ifBlank { "ORIG" })
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (state.loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        if (article == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text("Не удалось открыть статью")
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (state.translating && state.totalTranslatable > 0) {
                val progress = state.translatedCount.toFloat() / state.totalTranslatable.coerceAtLeast(1)
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.modelMissing && state.showRussian) {
                    item {
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Модель оффлайн-перевода (OPUS-MT ONNX) не найдена в папке моделей.",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onOpenSettings) {
                                    Text("Настроить")
                                }
                            }
                        }
                    }
                }

                item {
                    val displayTitle = if (state.showRussian && state.translatedTitle != null) {
                        state.translatedTitle
                    } else {
                        article.title
                    }
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = (24 * fontScale).sp,
                            lineHeight = (30 * fontScale).sp,
                        ),
                        fontWeight = FontWeight.Bold,
                    )
                    if (state.showRussian && state.translatedTitle != null && state.translatedTitle != article.title) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = article.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                itemsIndexed(article.blocks) { idx, origBlock ->
                    val block = if (state.showRussian) {
                        state.translatedBlocks[idx] ?: origBlock
                    } else {
                        origBlock
                    }
                    ArticleBlockView(
                        block = block,
                        bookId = article.bookId,
                        fontScale = fontScale,
                        onOpenLink = onOpenLink,
                        loadImageBytes = loadImageBytes,
                        onOpenImage = { img ->
                            val idx = images.indexOfFirst { it.url == img.url }
                            if (idx >= 0) viewerIndex = idx
                        },
                    )
                }

                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    val viewerImage = images.getOrNull(viewerIndex)
    if (article != null && viewerImage != null) {
        ZoomImageViewer(
            bookId = article.bookId,
            images = images,
            startIndex = viewerIndex,
            loadImageBytes = loadImageBytes,
            onClose = { viewerIndex = -1 },
        )
    }
    }
}

@Composable
private fun ArticleBlockView(
    block: ArticleBlock,
    bookId: String,
    fontScale: Float,
    onOpenLink: (String) -> Unit,
    loadImageBytes: suspend (String, String) -> ByteArray?,
    onOpenImage: (ArticleBlock.Image) -> Unit,
) {
    when (block) {
        is ArticleBlock.Heading -> {
            val size = when (block.level) {
                1 -> 22f
                2 -> 19f
                else -> 17f
            } * fontScale
            RunsText(
                runs = block.runs,
                fontSizeSp = size,
                fontWeight = FontWeight.SemiBold,
                onOpenLink = onOpenLink,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        is ArticleBlock.Paragraph -> {
            RunsText(
                runs = block.runs,
                fontSizeSp = 16f * fontScale,
                onOpenLink = onOpenLink,
            )
        }

        is ArticleBlock.Quote -> {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                RunsText(
                    runs = block.runs,
                    fontSizeSp = 15f * fontScale,
                    italic = true,
                    onOpenLink = onOpenLink,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        is ArticleBlock.ListItem -> {
            val prefix = if (block.ordered && block.number != null) "${block.number}. " else "• "
            val prefixedRuns = listOf(TextRun(prefix, bold = true)) + block.runs
            RunsText(
                runs = prefixedRuns,
                fontSizeSp = 15.5f * fontScale,
                onOpenLink = onOpenLink,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        is ArticleBlock.Image -> ZimImageBlock(
            block = block,
            bookId = bookId,
            loadImageBytes = loadImageBytes,
            onOpen = { onOpenImage(block) },
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun RunsText(
    runs: List<TextRun>,
    fontSizeSp: Float,
    fontWeight: FontWeight = FontWeight.Normal,
    italic: Boolean = false,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onBackground

    val annotated = buildAnnotatedString {
        for (r in runs) {
            val start = length
            withStyle(
                SpanStyle(
                    fontWeight = if (r.bold) FontWeight.Bold else fontWeight,
                    fontStyle = if (r.italic || italic) FontStyle.Italic else FontStyle.Normal,
                    color = if (r.linkUrl != null) linkColor else textColor,
                    textDecoration = if (r.linkUrl != null) TextDecoration.Underline else TextDecoration.None,
                ),
            ) {
                append(r.text)
            }
            if (r.linkUrl != null) {
                addStringAnnotation(tag = "ZIM_LINK", annotation = r.linkUrl, start = start, end = length)
            }
        }
    }

    ClickableText(
        text = annotated,
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyLarge.copy(
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.45f).sp,
            color = textColor,
        ),
        onClick = { offset ->
            annotated.getStringAnnotations(tag = "ZIM_LINK", start = offset, end = offset)
                .firstOrNull()
                ?.let { onOpenLink(it.item) }
        },
    )
}
