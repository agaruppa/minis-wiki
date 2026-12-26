package io.github.agaruppa.miniswiki

import io.github.agaruppa.miniswiki.zim.ZimBookInfo
import io.github.agaruppa.miniswiki.zim.ZimLibrary
import io.github.agaruppa.miniswiki.zim.ZimLibraryStatus
import io.github.agaruppa.miniswiki.zim.ZimLibraryStatusRules
import io.github.agaruppa.miniswiki.zim.ZimNativeLibs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MinisWikiZimLibraryTest {

    @Test
    fun nativeLibs_loadsInDependencyOrderAndOnlyOnce() {
        ZimNativeLibs.resetForTest()
        val calls = ArrayList<String>()
        ZimNativeLibs.ensureLoaded { calls.add(it) }
        ZimNativeLibs.ensureLoaded { calls.add(it) }
        assertEquals(listOf("c++_shared", "zim", "zim_wrapper"), calls.toList())
        assertTrue(ZimNativeLibs.isLoaded)
    }

    @Test
    fun nativeLibs_failedLoadIsNotMarkedAsLoaded() {
        ZimNativeLibs.resetForTest()
        val calls = ArrayList<String>()
        runCatching {
            ZimNativeLibs.ensureLoaded { name ->
                calls.add(name)
                if (name == "zim") error("boom")
            }
        }
        assertFalse(ZimNativeLibs.isLoaded)
        assertEquals(listOf("c++_shared", "zim"), calls.toList())
        // повторная попытка начинается сначала
        val retry = ArrayList<String>()
        ZimNativeLibs.ensureLoaded { retry.add(it) }
        assertEquals(listOf("c++_shared", "zim", "zim_wrapper"), retry.toList())
        assertTrue(ZimNativeLibs.isLoaded)
        ZimNativeLibs.resetForTest()
    }

    @Test
    fun loadDirectory_requestsNativeLibsAndReportsBrokenVolumesAsErrors() = runBlocking {
        val dir = Files.createTempDirectory("zim-lib-test").toFile()
        try {
            File(dir, "broken_book.zim").writeText("not a real zim")
            var loaderCalls = 0
            val library = ZimLibrary(nativeLoader = { loaderCalls++ })

            val books = library.loadDirectory(dir.absolutePath, force = true)

            assertEquals("нативные библиотеки должны запрашиваться перед открытием архивов", 1, loaderCalls)
            assertEquals(1, books.size)
            assertEquals("broken_book.zim", books[0].fileName)
            assertNotNull("битый том не должен ронять загрузку, а попадать в ошибки", books[0].error)

            val status = ZimLibraryStatusRules.classify(dir.absolutePath, books)
            assertTrue(status is ZimLibraryStatus.AllFailed)
            assertEquals(1, (status as ZimLibraryStatus.AllFailed).total)
            assertFalse(status.hasBooks)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun loadDirectory_missingDirReturnsEmptyList() = runBlocking {
        val library = ZimLibrary(nativeLoader = { })
        val books = library.loadDirectory("/nonexistent/minis-wiki/zims", force = true)
        assertTrue(books.isEmpty())
        assertTrue(
            ZimLibraryStatusRules.classify("/nonexistent/minis-wiki/zims", books) is ZimLibraryStatus.MissingDir
        )
    }

    @Test
    fun statusRules_distinguishesEmptyFolderFromAllFailed() {
        val emptyDir = Files.createTempDirectory("zim-empty-test").toFile()
        try {
            assertEquals(
                ZimLibraryStatus.NoZimFiles,
                ZimLibraryStatusRules.classify(emptyDir.absolutePath, emptyList()),
            )
            assertEquals(
                ZimLibraryStatus.MissingDir,
                ZimLibraryStatusRules.classify(File(emptyDir, "nope").absolutePath, emptyList()),
            )
            // папка с .zim, но пустой список книг (например, сбой листинга) — это не «файлов нет»
            File(emptyDir, "some.zim").writeText("x")
            val status = ZimLibraryStatusRules.classify(emptyDir.absolutePath, emptyList())
            assertTrue(status is ZimLibraryStatus.AllFailed)
            assertEquals(1, (status as ZimLibraryStatus.AllFailed).total)
        } finally {
            emptyDir.deleteRecursively()
        }
    }

    @Test
    fun statusRules_partialAndReady() {
        val ok = book("a.zim", null)
        val bad = book("b.zim", "UnsatisfiedLinkError: No implementation found")

        val ready = ZimLibraryStatusRules.classify("/x", listOf(ok, ok.copy(id = "a2", fileName = "a2.zim")))
        assertTrue(ready is ZimLibraryStatus.Ready)
        assertEquals(2, (ready as ZimLibraryStatus.Ready).ok)
        assertTrue(ready.hasBooks)

        val partial = ZimLibraryStatusRules.classify("/x", listOf(ok, bad))
        assertTrue(partial is ZimLibraryStatus.Partial)
        partial as ZimLibraryStatus.Partial
        assertEquals(1, partial.ok)
        assertEquals(1, partial.failed)
        assertTrue(partial.sampleError!!.contains("b.zim"))

        val allFailed = ZimLibraryStatusRules.classify("/x", listOf(bad, bad.copy(id = "b2", fileName = "b2.zim")))
        assertTrue(allFailed is ZimLibraryStatus.AllFailed)
        assertEquals(2, (allFailed as ZimLibraryStatus.AllFailed).total)
        assertFalse(allFailed.hasBooks)
    }

    @Test
    fun headline_neverSaysNotFoundWhenVolumesFailed() {
        val failed = ZimLibraryStatus.AllFailed(3, "a.zim: UnsatisfiedLinkError")
        val failedText = ZimLibraryStatusRules.headline(failed, "/storage/6638-3034/library")
        assertTrue(failedText.contains("3"))
        assertTrue(failedText.contains("UnsatisfiedLinkError"))
        assertFalse(failedText.contains("не найдены"))

        val emptyText = ZimLibraryStatusRules.headline(ZimLibraryStatus.NoZimFiles, "/storage/x")
        assertTrue(emptyText.contains("не найдены"))

        val missingText = ZimLibraryStatusRules.headline(ZimLibraryStatus.MissingDir, "/storage/x")
        assertTrue(missingText.contains("недоступна"))
    }

    private fun book(name: String, error: String?) = ZimBookInfo(
        id = name,
        fileName = name,
        filePath = "/storage/zim/$name",
        title = name,
        description = "",
        language = "ru",
        articleCount = 1,
        sizeBytes = 10,
        error = error,
    )
}
