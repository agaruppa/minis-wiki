package io.github.agaruppa.miniswiki.zim

/**
 * Загрузка нативных библиотек libzim (JNI-обёртки из AAR `org.kiwix:libkiwix`).
 *
 * AAR кладёт в APK `libc++_shared.so`, `libzim.so`, `libzim_wrapper.so`, `libkiwix.so`,
 * `libkiwix_wrapper.so`, но сам их не загружает: JNI-классы `org.kiwix.libzim.*`
 * (Archive, Searcher, SuggestionSearcher…) требуют явного `System.loadLibrary`,
 * иначе конструктор `Archive(path)` падает с
 * `UnsatisfiedLinkError: No implementation found for org.kiwix.libzim.Archive`.
 *
 * Порядок загрузки обязателен и подтверждён `readelf -d`:
 * `libzim_wrapper.so` NEEDED `libzim.so`, `libzim.so` NEEDED `libc++_shared.so`.
 * Поэтому: c++_shared → zim → zim_wrapper.
 *
 * `libkiwix.so` / `libkiwix_wrapper.so` не грузим: классы `org.kiwix.libkiwix.*`
 * приложением не используются, а libkiwix.so весит ~28 МБ.
 */
object ZimNativeLibs {

    /** Имена библиотек в обязательном порядке загрузки. */
    val LIBRARIES: List<String> = listOf("c++_shared", "zim", "zim_wrapper")

    @Volatile
    private var loaded: Boolean = false

    val isLoaded: Boolean
        get() = loaded

    /**
     * Загружает нативные библиотеки один раз. При ошибке флаг не выставляется,
     * поэтому следующий вызов попробует ещё раз.
     */
    @Synchronized
    fun ensureLoaded(loader: (String) -> Unit = { name -> System.loadLibrary(name) }) {
        if (loaded) return
        for (lib in LIBRARIES) loader(lib)
        loaded = true
    }

    @Synchronized
    internal fun resetForTest() {
        loaded = false
    }
}
