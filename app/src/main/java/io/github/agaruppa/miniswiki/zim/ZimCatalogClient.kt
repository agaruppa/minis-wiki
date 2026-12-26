package io.github.agaruppa.miniswiki.zim

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class CatalogZimItem(
    val id: String,
    val title: String,
    val summary: String,
    val language: String,
    val flavour: String,
    val category: String,
    val articleCount: Long,
    val sizeBytes: Long,
    val downloadUrl: String,
    val fileName: String,
)

/**
 * Лёгкий клиент OPDS v2 каталога Kiwix (`library.kiwix.org/catalog/v2/entries`).
 * Вызывается строго по открытию экрана «Каталог ZIM» — никакого фонового трафика.
 */
object ZimCatalogClient {

    suspend fun fetch(
        query: String = "",
        lang: String = "",
        category: String = "",
        count: Int = 35,
    ): Result<List<CatalogZimItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val params = ArrayList<String>()
            params.add("count=$count")
            if (lang.isNotBlank()) params.add("lang=${enc(lang)}")
            if (category.isNotBlank()) params.add("category=${enc(category)}")
            if (query.isNotBlank()) params.add("q=${enc(query.trim())}")
            val urlStr = "https://library.kiwix.org/catalog/v2/entries?${params.joinToString("&")}"

            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 12_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "MinisWiki/0.1")
            }
            val xml = try {
                val code = conn.responseCode
                if (code !in 200..299) error("HTTP $code от каталога Kiwix")
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
            parseOpdsXml(xml)
        }
    }

    fun parseOpdsXml(xml: String): List<CatalogZimItem> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val out = ArrayList<CatalogZimItem>()
        for (entry in doc.select("entry")) {
            val linkEl = entry.select("link[type=application/x-zim]").firstOrNull()
                ?: entry.select("link[rel*=acquisition]").firstOrNull()
                ?: continue
            val rawHref = linkEl.attr("href").trim().removeSuffix(".meta4")
            if (rawHref.isEmpty()) continue
            val size = linkEl.attr("length").toLongOrNull() ?: 0L
            val fileName = rawHref.substringAfterLast('/').ifBlank { "book.zim" }
            out.add(
                CatalogZimItem(
                    id = entry.selectFirst("id")?.text().orEmpty().ifBlank { fileName },
                    title = entry.selectFirst("title")?.text().orEmpty().ifBlank { fileName },
                    summary = entry.selectFirst("summary")?.text().orEmpty(),
                    language = entry.selectFirst("language")?.text().orEmpty(),
                    flavour = entry.selectFirst("flavour")?.text().orEmpty(),
                    category = entry.selectFirst("category")?.text().orEmpty(),
                    articleCount = entry.selectFirst("articleCount")?.text()?.toLongOrNull() ?: 0L,
                    sizeBytes = size,
                    downloadUrl = rawHref,
                    fileName = fileName,
                ),
            )
        }
        return out
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
}
