package app.materialbox.music.data

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.core.DataStore
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.materialbox.music.player.Crossfade
import app.materialbox.music.player.Equalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json

data class Prefs(val token: String?, val theme: ThemeMode, val pureBlack: Boolean, val recent: List<String>, val wifiOnly: Boolean = true, val findCovers: Boolean = true, val airlock: Boolean = false, val aiKey: String? = null, val aiModel: AiModel? = null, /** Lyrics collections that aren't asked. */ val lyricsOff: Set<String> = emptySet(), val signatures: Boolean = true, val endless: Boolean = true, /** It may use songs from addons too. */ val endlessAddons: Boolean = true, val history: Boolean = true, val evenVolume: Boolean = true, val equalizer: Equalizer = Equalizer(), /** In seconds, 0 is off. */ val crossfade: Int = 0, val brainzToken: String? = null, /** Whose it is. */ val brainzUser: String? = null, val movingCovers: Boolean = false, val playerStyle: PlayerStyle = PlayerStyle.MB, /** The colour of what Home opens with, known before its cover has loaded. 0 for one without colour. */ val homeColour: Int? = null,
    /** For songs from addons: on Wi-Fi or a PC, on mobile data, and for downloads. */ val quality: Quality = Quality.LOSSLESS, val mobileQuality: Quality = Quality.LOSSLESS, val downloadQuality: Quality = Quality.LOSSLESS, /** Leaves the sound alone on its way to a USB device. */ val bitPerfect: Boolean = false, val style: AppStyle = AppStyle.MATERIAL,
    /** The AI model chooses what joins the endless queue. */ val endlessAi: Boolean = false, /** It also puts every new queue in order. */ val autoMix: Boolean = false, /** Songs are mixed on the beat where that works. */ val beatMix: Boolean = false)

/** Everything the app remembers besides the library. It isn't backed up anywhere, so the sign-in never leaves the device. */
class Settings(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val token = stringPreferencesKey("torbox_token")
    private val theme = stringPreferencesKey("theme")
    private val black = booleanPreferencesKey("pure_black")
    private val wifi = booleanPreferencesKey("wifi_only")
    private val covers = booleanPreferencesKey("find_covers")
    private val appStyle = stringPreferencesKey("app_style")
    private val playerStyle = stringPreferencesKey("player_style")
    private val moving = booleanPreferencesKey("moving_covers")
    private val bitPerfect = booleanPreferencesKey("bit_perfect")
    private val airlock = booleanPreferencesKey("airlock")
    private val aiKey = stringPreferencesKey(AI_KEY)
    private val aiModel = stringPreferencesKey("openrouter_model")
    private val json = Json { ignoreUnknownKeys = true }
    private val recent = stringPreferencesKey("recent_albums")
    private val lyricsOff = stringSetPreferencesKey("lyrics_off")
    private val endless = booleanPreferencesKey("endless_queue")
    private val endlessAi = booleanPreferencesKey("endless_ai")
    private val autoMix = booleanPreferencesKey("auto_mix")
    private val endlessAddons = booleanPreferencesKey("endless_addons")
    private val signatures = booleanPreferencesKey("artist_signatures")
    private val history = booleanPreferencesKey("listening_history")
    private val evenVolume = booleanPreferencesKey("even_volume")
    private val equalizer = stringPreferencesKey("equalizer")
    private val crossfade = intPreferencesKey("crossfade")
    private val beatMix = booleanPreferencesKey("beat_mix")
    private val brainzToken = stringPreferencesKey(BRAINZ_TOKEN)
    private val brainzUser = stringPreferencesKey(BRAINZ_USER)
    private val searches = stringPreferencesKey("recent_searches")
    private val homeColour = intPreferencesKey("home_colour")
    private val quality = stringPreferencesKey("quality")
    private val mobileQuality = stringPreferencesKey("quality_mobile")
    private val savedQuality = stringPreferencesKey("quality_downloads")
    private fun Preferences.quality(of: Preferences.Key<String>) = Quality.entries.firstOrNull { it.name == this[of] } ?: Quality.LOSSLESS

    private val Preferences.style get() = AppStyle.entries.firstOrNull { it.name == this[appStyle] } ?: AppStyle.MATERIAL

    /** What was searched for on this device, the last one first. */
    val searched: StateFlow<List<String>> = store.data.map { p -> p[searches]?.split('\n')?.filter { it.isNotEmpty() }.orEmpty() }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Null until it was read from storage. */
    val prefs: StateFlow<Prefs?> = store.data.map { p ->
        Prefs(
            p[token], ThemeMode.entries.firstOrNull { it.name == p[theme] } ?: ThemeMode.SYSTEM, p[black] ?: false,
            p[recent]?.split('\n')?.filter { it.isNotEmpty() }.orEmpty(), p[wifi] ?: true, p[covers] ?: true, p[airlock] ?: false, p[aiKey],
            p[aiModel]?.let { runCatching { json.decodeFromString(AiModel.serializer(), it) }.getOrNull() }, p[lyricsOff].orEmpty(), p[signatures] ?: true, p[endless] ?: true, p[endlessAddons] ?: true, p[history] ?: true, p[evenVolume] ?: true,
            p[equalizer]?.let { runCatching { json.decodeFromString(Equalizer.serializer(), it).sane() }.getOrNull() } ?: Equalizer(),
            (p[crossfade] ?: 0).coerceIn(0, Crossfade.MOST), p[brainzToken], p[brainzUser], p[moving] ?: false,
            PlayerStyle.entries.firstOrNull { it.name == p[playerStyle] } ?: if (p.style == AppStyle.GLASS) PlayerStyle.APPLE else PlayerStyle.MB, p[homeColour],
            p.quality(quality), p.quality(mobileQuality), p.quality(savedQuality), p[bitPerfect] ?: false, p.style, p[endlessAi] ?: false, p[autoMix] ?: false, p[beatMix] ?: false,
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Changes whenever something in [shared] might have. */
    val changes = store.data

    /** The settings that are the same on every device, as they're stored. One that was never touched is left out. */
    suspend fun sharedValues(): Map<String, JsonElement> = store.data.first().asMap().mapNotNull { (k, v) ->
        if (k.name !in shared) return@mapNotNull null
        k.name to when (v) {
            is String -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Int -> JsonPrimitive(v)
            is Set<*> -> JsonArray(v.map { it.toString() }.sorted().map(::JsonPrimitive))
            else -> return@mapNotNull null
        }
    }.toMap()

    /** Null removes a setting. A value of the wrong type is ignored. */
    suspend fun takeOver(values: Map<String, JsonElement?>) {
        store.edit { p ->
            for ((name, v) in values) when {
                name in texts && v == null -> p.remove(stringPreferencesKey(name))
                name in texts -> (v as? JsonPrimitive)?.takeIf { it.isString }?.let { p[stringPreferencesKey(name)] = it.content }
                name in switches -> (v as? JsonPrimitive)?.booleanOrNull?.let { p[booleanPreferencesKey(name)] = it }
                name in numbers -> (v as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.let { p[intPreferencesKey(name)] = it }
                name in lists -> (v as? JsonArray)?.let { a -> p[stringSetPreferencesKey(name)] = a.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet() }
            }
        }
    }

    companion object {
        const val AI_KEY = "openrouter_key"
        private const val BRAINZ_TOKEN = "listenbrainz_token"
        private const val BRAINZ_USER = "listenbrainz_user"
        /** Keys to other services. Removing one here removes it everywhere. */
        val keys = setOf(AI_KEY, BRAINZ_TOKEN, BRAINZ_USER)
        const val SEARCHES = 6
        private val texts = setOf("theme", "recent_albums", "openrouter_model") + keys
        private val switches = setOf("pure_black", "find_covers", "endless_queue", "endless_addons", "endless_ai", "auto_mix", "beat_mix", "artist_signatures", "listening_history", "even_volume")
        private val lists = setOf("lyrics_off")
        private val numbers = setOf("crossfade")
        val shared = texts + switches + lists + numbers
    }

    suspend fun setToken(value: String?) { store.edit { if (value == null) { it.remove(token); it.remove(recent); it.remove(airlock); it.remove(searches); it.remove(homeColour) } else it[token] = value } }
    suspend fun setTheme(value: ThemeMode) { store.edit { it[theme] = value.name } }
    /** Only for this device, so the computer can look different from the phone. */
    suspend fun setPlayerStyle(value: PlayerStyle) { store.edit { it[playerStyle] = value.name } }
    suspend fun setStyle(value: AppStyle) { store.edit { it[appStyle] = value.name } }
    suspend fun setPureBlack(value: Boolean) { store.edit { it[black] = value } }

    /** These three are only for this device: what's worth it depends on its connection, room and speakers. */
    suspend fun setQuality(value: Quality) { store.edit { it[quality] = value.name } }
    suspend fun setMobileQuality(value: Quality) { store.edit { it[mobileQuality] = value.name } }
    suspend fun setDownloadQuality(value: Quality) { store.edit { it[savedQuality] = value.name } }

    suspend fun setWifiOnly(value: Boolean) { store.edit { it[wifi] = value } }
    suspend fun setLyricsFrom(collection: String, on: Boolean) { store.edit { it[lyricsOff] = it[lyricsOff].orEmpty().let { o -> if (on) o - collection else o + collection } } }
    suspend fun setSignatures(value: Boolean) { store.edit { it[signatures] = value } }
    /** Only for this device: one can show them while another keeps still covers. */
    suspend fun setMovingCovers(value: Boolean) { store.edit { it[moving] = value } }
    /** Only for this device, because it depends on what's plugged in. */
    suspend fun setBitPerfect(value: Boolean) { store.edit { it[bitPerfect] = value } }
    suspend fun setHistory(value: Boolean) { store.edit { it[history] = value } }
    suspend fun setEvenVolume(value: Boolean) { store.edit { it[evenVolume] = value } }
    /** Only for this device, because every speaker and headphone needs something else. */
    suspend fun setEqualizer(value: Equalizer) { store.edit { it[equalizer] = json.encodeToString(Equalizer.serializer(), value) } }
    suspend fun setBeatMix(on: Boolean) { store.edit { it[beatMix] = on } }
    suspend fun setCrossfade(seconds: Int) { store.edit { it[crossfade] = seconds.coerceIn(0, Crossfade.MOST) } }
    suspend fun setEndless(value: Boolean) { store.edit { it[endless] = value } }
    suspend fun setEndlessAi(value: Boolean) { store.edit { it[endlessAi] = value } }
    suspend fun setAutoMix(value: Boolean) { store.edit { it[autoMix] = value } }
    suspend fun setEndlessAddons(value: Boolean) { store.edit { it[endlessAddons] = value } }
    suspend fun setFindCovers(value: Boolean) { store.edit { it[covers] = value } }

    /** Returns once [prefs] has it too. */
    suspend fun setAirlock(value: Boolean) { store.edit { it[airlock] = value }; prefs.first { it?.airlock == value } }

    suspend fun setAiKey(value: String?) { store.edit { if (value == null) it.remove(aiKey) else it[aiKey] = value } }
    /** Null signs out. */
    suspend fun setBrainz(value: Pair<String, String>?) { store.edit { p -> if (value == null) { p.remove(brainzToken); p.remove(brainzUser) } else { p[brainzToken] = value.first; p[brainzUser] = value.second } } }
    suspend fun setAiModel(value: AiModel?) { store.edit { if (value == null) it.remove(aiModel) else it[aiModel] = json.encodeToString(AiModel.serializer(), value) } }

    suspend fun search(what: String) { val q = what.trim().replace('\n', ' '); if (q.length > 1) keepSearches { old -> (listOf(q) + old.filterNot { it.equals(q, ignoreCase = true) }).take(SEARCHES) } }
    /** Null forgets all of them. */
    suspend fun forgetSearch(q: String?) = keepSearches { if (q == null) emptyList() else it - q }
    private suspend fun keepSearches(change: (List<String>) -> List<String>) { store.edit { p -> change(p[searches]?.split('\n').orEmpty()).let { if (it.isEmpty()) p.remove(searches) else p[searches] = it.joinToString("\n") } } }

    suspend fun setHomeColour(value: Int) { store.edit { it[homeColour] = value } }

    suspend fun playedAlbum(id: String) {
        store.edit { p ->
            val before = p[recent]?.split('\n')?.filter { it.isNotEmpty() && it != id }.orEmpty()
            p[recent] = (listOf(id) + before).take(20).joinToString("\n")
        }
    }
}
