package io.github.agaruppa.miniswiki.data

import android.content.Context
import android.os.Environment
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.agaruppa.miniswiki.theme.MinisPalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

private val Context.wikiDataStore by preferencesDataStore(name = "minis_wiki_settings")

data class WikiConfig(
    val zimsDir: String,
    val modelsDir: String,
    val updatesDir: String,
    val themeMode: String = "launcher",
    val cachedLauncherPalette: String = "",
    val fontScale: Float = 1.0f,
    val autoTranslateRu: Boolean = true,
    val onboardingDone: Boolean = false,
    val mcpEnabled: Boolean = false,
    val mcpPort: Int = 8798,
    val mcpToken: String = "",
    val recentQueries: List<String> = emptyList(),
)

class WikiSettingsStore(private val context: Context) {

    private object Keys {
        val ZIMS_DIR = stringPreferencesKey("zims_dir")
        val MODELS_DIR = stringPreferencesKey("models_dir")
        val UPDATES_DIR = stringPreferencesKey("updates_dir")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LAUNCHER_PALETTE = stringPreferencesKey("launcher_palette")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val AUTO_TRANSLATE_RU = booleanPreferencesKey("auto_translate_ru")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val MCP_ENABLED = booleanPreferencesKey("mcp_enabled")
        val MCP_PORT = intPreferencesKey("mcp_port")
        val MCP_TOKEN = stringPreferencesKey("mcp_token")
        val RECENT_QUERIES = stringPreferencesKey("recent_queries")
    }

    val defaultZimsDir: String by lazy {
        val ext = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            File(ext, "Minis/zims"),
            File(ext, "Kiwix"),
            File(ext, "Download/zims"),
        )
        candidates.firstOrNull { it.exists() }?.absolutePath ?: File(ext, "Minis/zims").absolutePath
    }

    val defaultModelsDir: String by lazy {
        File(Environment.getExternalStorageDirectory(), "Minis/translate-models").absolutePath
    }

    val defaultUpdatesDir: String by lazy {
        File(Environment.getExternalStorageDirectory(), "Minis/updates").absolutePath
    }

    val config: Flow<WikiConfig> = context.wikiDataStore.data.map { p -> toConfig(p) }

    private fun toConfig(p: Preferences): WikiConfig = WikiConfig(
        zimsDir = p[Keys.ZIMS_DIR]?.takeIf { it.isNotBlank() } ?: defaultZimsDir,
        modelsDir = p[Keys.MODELS_DIR]?.takeIf { it.isNotBlank() } ?: defaultModelsDir,
        updatesDir = p[Keys.UPDATES_DIR]?.takeIf { it.isNotBlank() } ?: defaultUpdatesDir,
        themeMode = p[Keys.THEME_MODE] ?: "launcher",
        cachedLauncherPalette = p[Keys.LAUNCHER_PALETTE] ?: "",
        fontScale = (p[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.8f, 1.6f),
        autoTranslateRu = p[Keys.AUTO_TRANSLATE_RU] ?: true,
        onboardingDone = p[Keys.ONBOARDING_DONE] ?: false,
        mcpEnabled = p[Keys.MCP_ENABLED] ?: false,
        mcpPort = (p[Keys.MCP_PORT] ?: 8798).coerceIn(1024, 65535),
        mcpToken = p[Keys.MCP_TOKEN] ?: "",
        recentQueries = p[Keys.RECENT_QUERIES]
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList(),
    )

    suspend fun setZimsDir(path: String) {
        context.wikiDataStore.edit { it[Keys.ZIMS_DIR] = path.trim() }
    }

    suspend fun setModelsDir(path: String) {
        context.wikiDataStore.edit { it[Keys.MODELS_DIR] = path.trim() }
    }

    suspend fun setUpdatesDir(path: String) {
        context.wikiDataStore.edit { it[Keys.UPDATES_DIR] = path.trim() }
    }

    suspend fun setThemeMode(mode: String) {
        context.wikiDataStore.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun saveLauncherPalette(palette: MinisPalette) {
        context.wikiDataStore.edit { it[Keys.LAUNCHER_PALETTE] = palette.encode() }
    }

    suspend fun setFontScale(scale: Float) {
        context.wikiDataStore.edit { it[Keys.FONT_SCALE] = scale.coerceIn(0.8f, 1.6f) }
    }

    suspend fun setAutoTranslateRu(enabled: Boolean) {
        context.wikiDataStore.edit { it[Keys.AUTO_TRANSLATE_RU] = enabled }
    }

    suspend fun setOnboardingDone(done: Boolean) {
        context.wikiDataStore.edit { it[Keys.ONBOARDING_DONE] = done }
    }

    suspend fun setMcpEnabled(enabled: Boolean) {
        context.wikiDataStore.edit { it[Keys.MCP_ENABLED] = enabled }
    }

    suspend fun setMcpPort(port: Int) {
        context.wikiDataStore.edit { it[Keys.MCP_PORT] = port.coerceIn(1024, 65535) }
    }

    suspend fun ensureMcpToken(): String {
        var result = ""
        context.wikiDataStore.edit { prefs ->
            val existing = prefs[Keys.MCP_TOKEN].orEmpty()
            result = if (existing.length >= 16) existing else generateToken()
            prefs[Keys.MCP_TOKEN] = result
        }
        return result
    }

    suspend fun regenerateMcpToken(): String {
        val fresh = generateToken()
        context.wikiDataStore.edit { it[Keys.MCP_TOKEN] = fresh }
        return fresh
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    suspend fun pushRecentQuery(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        context.wikiDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_QUERIES]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() && !it.equals(q, ignoreCase = true) }
                ?: emptyList()
            val updated = (listOf(q) + current).take(12)
            prefs[Keys.RECENT_QUERIES] = updated.joinToString("\n")
        }
    }

    suspend fun clearRecentQueries() {
        context.wikiDataStore.edit { it.remove(Keys.RECENT_QUERIES) }
    }
}
