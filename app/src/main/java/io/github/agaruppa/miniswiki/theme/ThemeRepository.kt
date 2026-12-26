package io.github.agaruppa.miniswiki.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import io.github.agaruppa.miniswiki.data.WikiSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ThemeRepository(
    private val context: Context,
    private val settings: WikiSettingsStore,
    private val scope: CoroutineScope,
) {
    private val reader = LauncherThemeReader(context)
    private val _launcherPalette = MutableStateFlow<MinisPalette?>(null)
    val launcherPalette: StateFlow<MinisPalette?> = _launcherPalette.asStateFlow()

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refresh()
        }
    }

    fun start() {
        scope.launch {
            val cached = MinisPalette.decode(settings.config.first().cachedLauncherPalette)
            if (cached != null) _launcherPalette.value = cached
            refresh()
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                LauncherThemeContract.ROOT_URI,
                true,
                observer,
            )
        }
    }

    fun refresh() {
        scope.launch {
            val fresh = reader.read()
            if (fresh != null) {
                _launcherPalette.value = fresh
                settings.saveLauncherPalette(fresh)
            }
        }
    }
}
