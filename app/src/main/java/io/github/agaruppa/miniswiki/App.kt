package io.github.agaruppa.miniswiki

import android.app.Application
import io.github.agaruppa.miniswiki.data.WikiSettingsStore
import io.github.agaruppa.miniswiki.mcp.WikiMcpService
import io.github.agaruppa.miniswiki.theme.ThemeRepository
import io.github.agaruppa.miniswiki.translate.ModelDownloader
import io.github.agaruppa.miniswiki.translate.OfflineTranslator
import io.github.agaruppa.miniswiki.zim.ZimLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class App : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var settings: WikiSettingsStore
        private set
    lateinit var themeRepository: ThemeRepository
        private set
    lateinit var zimLibrary: ZimLibrary
        private set
    lateinit var translator: OfflineTranslator
        private set
    lateinit var modelDownloader: ModelDownloader
        private set

    override fun onCreate() {
        super.onCreate()
        settings = WikiSettingsStore(this)
        themeRepository = ThemeRepository(this, settings, appScope).apply { start() }
        zimLibrary = ZimLibrary()
        translator = OfflineTranslator(this)
        modelDownloader = ModelDownloader(this)
        appScope.launch {
            val cfg = settings.config.first()
            if (cfg.mcpEnabled) {
                runCatching { WikiMcpService.start(this@App) }
            }
        }
    }
}
