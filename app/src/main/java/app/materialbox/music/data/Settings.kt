package app.materialbox.music.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json

private val Context.store by preferencesDataStore("settings")

data class Prefs(val token: String?, val theme: ThemeMode, val pureBlack: Boolean, val recent: List<String>, val wifiOnly: Boolean = true, val findCovers: Boolean = true, val airlock: Boolean = false, val aiKey: String? = null, val aiModel: AiModel? = null, /** Lyrics collections that aren't asked. */ val lyricsOff: Set<String> = emptySet(), val signatures: Boolean = true, val endless: Boolean = true, /** It may use songs from addons too. */ val endlessAddons: Boolean = true)

/** Everything the app remembers besides the library. Android's backup is off, so the sign-in never leaves the phone. */
class Settings(private val context: Context, scope: CoroutineScope) {
    private val token = stringPreferencesKey("torbox_token")
    private val theme = stringPreferencesKey("theme")
    private val black = booleanPreferencesKey("pure_black")
    private val wifi = booleanPreferencesKey("wifi_only")
    private val covers = booleanPreferencesKey("find_covers")
    private val airlock = booleanPreferencesKey("airlock")
    private val aiKey = stringPreferencesKey("openrouter_key")
    private val aiModel = stringPreferencesKey("openrouter_model")
    private val json = Json { ignoreUnknownKeys = true }
    private val recent = stringPreferencesKey("recent_albums")
    private val lyricsOff = stringSetPreferencesKey("lyrics_off")
    private val endless = booleanPreferencesKey("endless_queue")
    private val endlessAddons = booleanPreferencesKey("endless_addons")
    private val signatures = booleanPreferencesKey("artist_signatures")

    /** Null until it was read from storage. */
    val prefs: StateFlow<Prefs?> = context.store.data.map { p ->
        Prefs(
            p[token], ThemeMode.entries.firstOrNull { it.name == p[theme] } ?: ThemeMode.SYSTEM, p[black] ?: false,
            p[recent]?.split('\n')?.filter { it.isNotEmpty() }.orEmpty(), p[wifi] ?: true, p[covers] ?: true, p[airlock] ?: false, p[aiKey],
            p[aiModel]?.let { runCatching { json.decodeFromString(AiModel.serializer(), it) }.getOrNull() }, p[lyricsOff].orEmpty(), p[signatures] ?: true, p[endless] ?: true, p[endlessAddons] ?: true,
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun setToken(value: String?) { context.store.edit { if (value == null) { it.remove(token); it.remove(recent); it.remove(airlock) } else it[token] = value } }
    suspend fun setTheme(value: ThemeMode) { context.store.edit { it[theme] = value.name } }
    suspend fun setPureBlack(value: Boolean) { context.store.edit { it[black] = value } }

    suspend fun setWifiOnly(value: Boolean) { context.store.edit { it[wifi] = value } }
    suspend fun setLyricsFrom(collection: String, on: Boolean) { context.store.edit { it[lyricsOff] = it[lyricsOff].orEmpty().let { o -> if (on) o - collection else o + collection } } }
    suspend fun setSignatures(value: Boolean) { context.store.edit { it[signatures] = value } }
    suspend fun setEndless(value: Boolean) { context.store.edit { it[endless] = value } }
    suspend fun setEndlessAddons(value: Boolean) { context.store.edit { it[endlessAddons] = value } }
    suspend fun setFindCovers(value: Boolean) { context.store.edit { it[covers] = value } }

    /** Returns once [prefs] has it too. */
    suspend fun setAirlock(value: Boolean) { context.store.edit { it[airlock] = value }; prefs.first { it?.airlock == value } }

    suspend fun setAiKey(value: String?) { context.store.edit { if (value == null) it.remove(aiKey) else it[aiKey] = value } }
    suspend fun setAiModel(value: AiModel) { context.store.edit { it[aiModel] = json.encodeToString(AiModel.serializer(), value) } }

    suspend fun playedAlbum(id: String) {
        context.store.edit { p ->
            val before = p[recent]?.split('\n')?.filter { it.isNotEmpty() && it != id }.orEmpty()
            p[recent] = (listOf(id) + before).take(20).joinToString("\n")
        }
    }
}
