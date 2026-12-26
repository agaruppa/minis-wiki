package io.github.agaruppa.miniswiki

import io.github.agaruppa.miniswiki.mcp.WikiMcpHandler
import io.github.agaruppa.miniswiki.translate.UnigramTokenizer
import io.github.agaruppa.miniswiki.zim.ArticleBlock
import io.github.agaruppa.miniswiki.zim.ArticleBlocks
import io.github.agaruppa.miniswiki.zim.ZimCatalogClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MinisWikiCoreTest {

    @Test
    fun mcpToolSchema_exposesAllCoreTools() {
        val tools = WikiMcpHandler.toolDefinitionsJson()
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.toSet()
        assertTrue("wiki_search" in names)
        assertTrue("wiki_read_article" in names)
        assertTrue("wiki_download_zim" in names)
        assertTrue("wiki_download_model" in names)
        assertTrue("wiki_diagnose" in names)
        assertTrue("wiki_repair" in names)
        assertTrue("wiki_update_settings" in names)
    }

    @Test
    fun opdsParser_extractsZimEntryAndLink() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>urn:uuid:123</id>
                <title>Википедия</title>
                <summary>офлайн версия</summary>
                <language>rus</language>
                <flavour>mini</flavour>
                <category>wikipedia</category>
                <articleCount>1000</articleCount>
                <link rel="http://opds-spec.org/acquisition/open-access"
                      type="application/x-zim"
                      href="https://lb.download.kiwix.org/zim/wikipedia/wikipedia_ru_all_mini_2026-10.zim.meta4"
                      length="500000000" />
              </entry>
            </feed>
        """.trimIndent()
        val items = ZimCatalogClient.parseOpdsXml(xml)
        assertEquals(1, items.size)
        assertEquals("Википедия", items[0].title)
        assertEquals("https://lb.download.kiwix.org/zim/wikipedia/wikipedia_ru_all_mini_2026-10.zim", items[0].downloadUrl)
        assertEquals("wikipedia_ru_all_mini_2026-10.zim", items[0].fileName)
        assertEquals(500_000_000L, items[0].sizeBytes)
    }

    @Test
    fun unigramTokenizer_roundTripViterbi() {
        val tok = UnigramTokenizer.fromVocabForTest(
            vocab = listOf(
                "</s>" to 0f,
                "<unk>" to 0f,
                "▁flat" to -2.0f,
                "▁roof" to -2.1f,
                "▁" to -5.0f,
                "f" to -6.0f,
                "l" to -6.0f,
                "a" to -6.0f,
                "t" to -6.0f,
                "r" to -6.0f,
                "o" to -6.0f,
                "<pad>" to 0f,
            ),
            eosId = 0,
            unkId = 1,
            padId = 11,
        )
        val ids = tok.encode("flat roof")
        assertEquals(listOf(2, 3, 0), ids.toList())
        assertEquals("flat roof", tok.decode(ids))
    }

    @Test
    fun articleBlocks_parsesHeadingsParagraphsAndLinks() {
        val html = "<h1>Flat Roof</h1><p>Use <a href=\"TPO\">TPO membrane</a> for seams.</p><ul><li>Step 1</li></ul>"
        val blocks = ArticleBlocks.fromHtml(html)
        assertTrue(blocks.any { it is ArticleBlock.Heading })
        assertTrue(blocks.any { it is ArticleBlock.Paragraph })
        assertTrue(blocks.any { it is ArticleBlock.ListItem })
        val p = blocks.filterIsInstance<ArticleBlock.Paragraph>().first()
        assertEquals("TPO", p.runs.firstOrNull { it.linkUrl != null }?.linkUrl)
    }
}
