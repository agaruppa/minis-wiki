package io.github.agaruppa.miniswiki

import io.github.agaruppa.miniswiki.zim.ArticleBlock
import io.github.agaruppa.miniswiki.zim.ArticleBlocks
import io.github.agaruppa.miniswiki.zim.ZimLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MinisWikiImageTest {

    @Test
    fun resolveArchivePath_relativeToArticleDir() {
        assertEquals(
            "pdf/book-page-001.jpg",
            ArticleBlocks.resolveArchivePath("pdf/book.html", "book-page-001.jpg"),
        )
        // путь статьи в корне архива
        assertEquals(
            "book-page-001.jpg",
            ArticleBlocks.resolveArchivePath("book.html", "book-page-001.jpg"),
        )
        // вложенный каталог
        assertEquals(
            "a/b/img.png",
            ArticleBlocks.resolveArchivePath("a/b/article.html", "img.png"),
        )
    }

    @Test
    fun resolveArchivePath_absoluteAndDotSegments() {
        assertEquals(
            "images/logo.png",
            ArticleBlocks.resolveArchivePath("pdf/book.html", "/images/logo.png"),
        )
        assertEquals(
            "images/logo.png",
            ArticleBlocks.resolveArchivePath("pdf/book.html", "../images/logo.png"),
        )
        assertEquals(
            "pdf/sub/img.png",
            ArticleBlocks.resolveArchivePath("pdf/book.html", "./sub/../sub/img.png"),
        )
    }

    @Test
    fun resolveArchivePath_stripsQueryAndFragment() {
        assertEquals(
            "pdf/book-page-001.jpg",
            ArticleBlocks.resolveArchivePath("pdf/book.html", "book-page-001.jpg?v=2#top"),
        )
    }

    @Test
    fun resolveArchivePath_ignoresExternalAndEmpty() {
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "https://example.com/a.jpg"))
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "http://example.com/a.jpg"))
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "data:image/png;base64,AAAA"))
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "mailto:a@b.c"))
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "//cdn.example.com/a.jpg"))
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "#frag"))
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "   "))
        assertNull(ArticleBlocks.resolveArchivePath("pdf/book.html", "?x=1"))
    }

    @Test
    fun fromHtml_resolvesImageSrcAgainstArticlePath() {
        val html = """
            <p>Текст статьи</p>
            <img src="book-page-001.jpg" alt="Страница 1">
            <figure><img src="/covers/cover.png" alt="Обложка"></figure>
        """.trimIndent()
        val blocks = ArticleBlocks.fromHtml(html, imageBasePath = "pdf/book.html")
        val images = blocks.filterIsInstance<ArticleBlock.Image>()
        assertEquals(2, images.size)
        assertEquals("pdf/book-page-001.jpg", images[0].url)
        assertEquals("Страница 1", images[0].alt)
        assertEquals("covers/cover.png", images[1].url)
        assertEquals("Обложка", images[1].alt)
    }

    @Test
    fun fromHtml_withoutImageBasePathKeepsRawSrc() {
        val blocks = ArticleBlocks.fromHtml("""<p>x</p><img src="book-page-001.jpg" alt="a">""")
        val images = blocks.filterIsInstance<ArticleBlock.Image>()
        assertEquals(1, images.size)
        assertEquals("book-page-001.jpg", images[0].url)
    }

    @Test
    fun fromHtml_linksStayRelativeAndTextSurvives() {
        val html = """
            <p>Смотри <a href="other.html">другую статью</a> и <a href="https://example.com">сайт</a>.</p>
        """.trimIndent()
        val blocks = ArticleBlocks.fromHtml(html, imageBasePath = "pdf/book.html")
        val paragraph = blocks.filterIsInstance<ArticleBlock.Paragraph>().single()
        val links = paragraph.runs.mapNotNull { it.linkUrl }
        assertEquals(listOf("other.html", "https://example.com"), links)
        assertTrue(ArticleBlocks.plainText(blocks).contains("другую статью"))
    }

    @Test
    fun imagePathsMatchRelativeLinkResolver() {
        val library = ZimLibrary(nativeLoader = { })
        assertEquals(
            library.resolveRelativePath("pdf/book.html", "book-page-001.jpg"),
            ArticleBlocks.resolveArchivePath("pdf/book.html", "book-page-001.jpg"),
        )
        assertEquals(
            library.resolveRelativePath("pdf/book.html", "other.html"),
            ArticleBlocks.resolveArchivePath("pdf/book.html", "other.html"),
        )
    }

    @Test
    fun readEntryBytes_unknownBookOrPathReturnsNull() = kotlinx.coroutines.runBlocking {
        val library = ZimLibrary(nativeLoader = { })
        assertNull(library.readEntryBytes("no-such-book", "pdf/book-page-001.jpg"))
        assertNull(library.readEntryBytes("no-such-book", ""))
    }
}
