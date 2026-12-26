package app.materialbox.music.sync

import okhttp3.HttpUrl.Companion.toHttpUrl
import app.materialbox.music.data.FoundClips
import app.materialbox.music.connect.Account
import app.materialbox.music.data.attempt
import app.materialbox.music.data.writeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import java.io.File

/** What the settings show about syncing. */
data class SyncState(
    val server: String? = null, val signedIn: Boolean = false, val profile: Profile? = null,
    /** The server holds music that was locked with a key this device doesn't have. */
    val locked: Boolean = false,
    val key: String? = null, val syncing: Boolean = false, val error: String? = null, val last: Long = 0,
)

/** A sign-in code this device is showing until another one approves it. */
class SignInCode internal constructor(val server: String, val code: String, internal val secret: String, internal val until: Long, internal val every: Long, internal val handover: Handover)

/**
 * Keeps likes, playlists, addons and settings the same on every device, through your own MaterialBox sync
 * server. Everything is locked with [SyncKey] before it's sent. For each entry the newest change wins.
 */
@OptIn(FlowPreview::class)
class MusicSync(http: OkHttpClient, private val file: File, private val scope: CoroutineScope, private val deviceName: String, private val parts: List<Synced>, private val now: () -> Long = System::currentTimeMillis) {
    @Serializable private data class SeenEntry(val kind: String, val key: String, val seen: Seen)
    @Serializable private data class Kept(
        val server: String? = null, val token: String? = null, val profile: Profile? = null, val key: String? = null,
        val since: Long = 0, val seen: List<SeenEntry> = emptyList(), val last: Long = 0, val version: Int = 0,
    )

    private val api = SyncServer(http, Json { ignoreUnknownKeys = true; explicitNulls = false })
    private val lock = Mutex()
    @Volatile private var kept = Kept()
    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state
    private val _account = MutableStateFlow<Account?>(null)
    /** For Connect, once everything it needs is there. */
    val account: StateFlow<Account?> = _account

    /**
     * Call once everything that's synced was read from storage, or it would look like it was all removed.
     * With [startOver] something couldn't be read, so it's fetched from the server again.
     */
    suspend fun start(changes: Flow<*>, startOver: Boolean = false) {
        lock.withLock {
            kept = withContext(Dispatchers.IO) { runCatching { api.json.decodeFromString(Kept.serializer(), file.readText()) }.getOrDefault(Kept()) }
            if (startOver || kept.version != VERSION) kept = kept.copy(since = 0, seen = emptyList(), version = VERSION)
            publish()
        }
        scope.launch { changes.debounce(SETTLE_MS).collect { request() } }
    }

    private fun publish() {
        _state.update { it.copy(server = kept.server, signedIn = kept.token != null, profile = kept.profile, key = kept.key, last = kept.last) }
        _account.value = kept.run { Account(server ?: return@run null, token ?: return@run null, profile?.id ?: return@run null, key?.let(SyncKey::parse) ?: return@run null) }
    }

    /** Written before anyone hears of it, and never half done. */
    private suspend fun keep(new: Kept) = withContext(NonCancellable) {
        withContext(Dispatchers.IO) { file.writeWhole(api.json.encodeToString(Kept.serializer(), new).toByteArray()) }
        kept = new; publish()
    }

    // Signing in.

    /** [ask] shows the phone's own prompt: it gets the server's options and returns the answer, both as JSON. */
    suspend fun signInWithPasskey(address: String, ask: suspend (String) -> String) {
        val server = SyncServer.address(address)
        val ways = api.read(Ways.serializer(), api.call("GET", "$server/api/auth"))
        if (!ways.passkeys) throw SyncException("This account has no passkey yet. Use a code instead.")
        val start = api.read(PasskeyStart.serializer(), api.call("POST", "$server/api/passkeys/login/start"))
        val answer = PasskeyAnswer(start.id, api.json.parseToJsonElement(ask(start.publicKey.toString())).jsonObject, deviceName, web = false)
        signedIn(server, api.read(LoginReply.serializer(), api.call("POST", "$server/api/passkeys/login/finish", body = api.body(PasskeyAnswer.serializer(), answer))), null)
    }

    suspend fun startCode(address: String): SignInCode {
        val server = SyncServer.address(address); val handover = Handover()
        val c = api.read(PairCode.serializer(), api.call("POST", "$server/api/pair/start", body = api.body(PairStart.serializer(), PairStart(deviceName, handover.publicKey))))
        return SignInCode(server, c.code, c.secret, now() + c.expiresInSeconds * 1000, c.intervalSeconds * 1000L, handover)
    }

    /** Uses the code [typed] from the phone that shows it. Its answer, with the key to the music, comes with [awaitCode]. */
    suspend fun claimCode(address: String, typed: String): SignInCode {
        val server = SyncServer.address(address); val handover = Handover()
        val c = try { api.read(PairCode.serializer(), api.call("POST", "$server/api/pair/claim", body = api.body(PairClaim.serializer(), PairClaim(typed, deviceName, handover.publicKey)))) } catch (e: SyncException) { throw tooOld(e) }
        return SignInCode(server, c.code, c.secret, now() + 60_000, c.intervalSeconds * 1000L, handover)
    }
    private fun tooOld(e: SyncException) = if (e.code == 404) SyncException("Update your sync server first, then try again.") else e

    /** Returns once [code] was approved. Carries on through lost connections. */
    suspend fun awaitCode(code: SignInCode) {
        while (now() < code.until) {
            delay(code.every)
            val (status, text) = attempt { api.raw("POST", "${code.server}/api/pair/poll", body = api.body(PairSecret.serializer(), PairSecret(code.secret))) }.getOrNull() ?: continue
            when (status) {
                200 -> { val reply = api.read(LoginReply.serializer(), text); return signedIn(code.server, reply, reply.box?.let(code.handover::open)) }
                202, 429 -> continue
                410 -> break
                else -> throw api.refusal(status, text)
            }
        }
        throw SyncException("This code has expired. Get a new one.")
    }

    private suspend fun signedIn(server: String, reply: LoginReply, key: SyncKey?) {
        lock.withLock {
            keep(Kept(server, reply.token, reply.profiles.singleOrNull()?.takeIf { !it.locked }, key?.toString(), version = VERSION))
            _state.update { it.copy(locked = false, error = null) }
        }
        request(0)
    }

    suspend fun profiles(): List<Profile> = api.read(ListSerializer(Profile.serializer()), authed("GET", "/api/profiles"))

    /** Which profile's music this is. A locked one needs its [pin]. */
    suspend fun choose(profile: Profile, pin: String? = null) {
        if (profile.locked) authed("POST", "/api/profiles/${profile.id}/unlock", api.body(Pin.serializer(), Pin(pin.orEmpty())))
        lock.withLock { keep(kept.copy(profile = profile, since = 0, seen = emptyList())); _state.update { it.copy(locked = false, error = null) } }
        request(0)
    }

    /** Signs this device out. The music stays, here and on the server. */
    suspend fun signOut() {
        // Finished, not just told to stop: signing in again right away has to start a new sync.
        job?.cancelAndJoin()
        attempt { authed("POST", "/api/logout") }
        lock.withLock { forget() }
    }

    /** An album's moving cover, if the server can look for them. Null when there's none. */
    suspend fun movingCover(artist: String, album: String): FoundClips? {
        val server = kept.server; val token = kept.token
        if (server == null || token == null) throw SyncException("Sign in under Sync first: your sync server finds these covers.")
        val url = "$server/api/music/cover".toHttpUrl().newBuilder().addQueryParameter("artist", artist).addQueryParameter("album", album).build()
        val (code, text) = api.raw("GET", url.toString(), token)
        return when (code) {
            200 -> api.read(FoundClips.serializer(), text)
            // An older server answers 404 without saying anything.
            404 -> if ("error" in text) null else throw SyncException("Your sync server needs an update to 1.18.0 or later first.", code)
            503 -> throw SyncException("The cover finder isn't turned on. The sync server's guide says how, under Moving covers.", code)
            else -> throw api.refusal(code, text)
        }
    }

    private suspend fun forget(error: String? = null) { keep(Kept(server = kept.server, version = VERSION)); _state.value = SyncState(server = kept.server, error = error) }

    // Other devices

    suspend fun waiting(code: String): Waiting = api.read(Waiting.serializer(), authed("POST", "/api/pair/lookup", api.body(PairApprove.serializer(), PairApprove(code))))

    /** A code for a new device to type. It isn't enough by itself: this device then has to [approve], because only it can hand over the key. */
    suspend fun offerCode(): SignInCode {
        val c = try { api.read(PairCode.serializer(), authed("POST", "/api/pair/offer", api.body(PairOffer.serializer(), PairOffer(direct = false)))) } catch (e: SyncException) { throw tooOld(e) }
        return SignInCode(kept.server!!, c.code, c.secret, now() + c.expiresInSeconds * 1000, c.intervalSeconds * 1000L, Handover())
    }

    /** Who typed the offered [code], or null once it has expired. */
    suspend fun awaitTyped(code: SignInCode): Waiting? {
        while (now() < code.until) {
            delay(code.every)
            val (status, text) = attempt { api.raw("POST", "${code.server}/api/pair/offered", kept.token, api.body(PairSecret.serializer(), PairSecret(code.secret))) }.getOrNull() ?: continue
            when (status) { 200 -> return api.read(Waiting.serializer(), text); 202, 429 -> continue; 410 -> return null; else -> throw api.refusal(status, text) }
        }
        return null
    }

    /** Signs the waiting device in and hands it the key. False when it has to be given the key by hand. */
    suspend fun approve(code: String, device: Waiting): Boolean {
        val box = device.key?.let { theirs -> kept.key?.let(SyncKey::parse)?.let { Handover.seal(it, theirs) } }
        authed("POST", "/api/pair/approve", api.body(PairApprove.serializer(), PairApprove(code, box)))
        return box != null
    }

    // The key

    /** Opens what the server holds with a key typed by hand. */
    suspend fun unlock(typed: String) {
        val key = SyncKey.parse(typed) ?: throw SyncException("A sync key has ${SyncKey.LENGTH} letters and digits.")
        val check = pull(0).first.lastOrNull { it.kind == KEY && !it.deleted }
        if (check != null && key.open(check.value.orEmpty(), KEY) == null) throw SyncException("That isn't the key your music was locked with.")
        lock.withLock { keep(kept.copy(key = key.toString(), since = 0, seen = emptyList())); _state.update { it.copy(locked = false, error = null) } }
        syncNow()
    }

    /** Removes the music on the server and sends what's on this device, locked with a new key. */
    suspend fun startOver() {
        val profile = kept.profile ?: return
        lock.withLock {
            authed("DELETE", "/api/music/${profile.id}")
            keep(kept.copy(key = null, since = 0, seen = emptyList())); _state.update { it.copy(locked = false, error = null) }
        }
        syncNow()
    }

    // Syncing

    private var job: Job? = null
    @Volatile private var again = false
    private var begun = 0L

    /** Syncs soon. Changes made shortly after each other go together, and one that's under way is left to finish. */
    @Synchronized fun request(wait: Long = (begun + GAP_MS - now()).coerceIn(500, GAP_MS)) {
        if (kept.token == null || kept.profile == null || _state.value.locked) return
        if (job?.isActive == true) { if (running) again = true else if (wait < 500) { job?.cancel(); job = null } else return }
        if (running) return
        job = scope.launch { delay(wait); while (true) { begin(); val more = try { attempt { sync() }; again } finally { running = false }; if (!more) break; delay(GAP_MS) } }
    }
    /** Sends waiting changes now, because the app is leaving the screen. */
    @Synchronized fun flush() { if (job?.isActive == true && !running) request(0) }
    @Volatile private var running = false
    @Synchronized private fun begin() { running = true; again = false; begun = now() }

    /** Like [sync], but carries on when whoever asked for it is gone, such as a page that was closed. */
    suspend fun syncNow() = scope.async { attempt { sync() } }.await().getOrThrow()

    /** Sends what changed here and takes over what changed elsewhere. */
    suspend fun sync() = lock.withLock {
        if (kept.token == null || kept.profile == null || _state.value.locked) return@withLock
        _state.update { it.copy(syncing = true) }
        try {
            exchange()
            keep(kept.copy(last = now()))
            _state.update { it.copy(syncing = false, error = null) }
        } catch (e: SyncException) {
            if (e.code == 401) forget(e.message)
            if (e.message == NO_PROFILE) keep(kept.copy(profile = null, since = 0, seen = emptyList()))
            _state.update { it.copy(syncing = false, error = e.message) }
            throw e
        } catch (e: Throwable) {
            _state.update { it.copy(syncing = false) }
            throw e
        }
    }

    private suspend fun exchange() {
        val first = kept.since == 0L
        val (waiting, start) = if (first) pull(0) else (emptyList<Remote>() to kept.since)
        val check = waiting.lastOrNull { it.kind == KEY && !it.deleted }?.value
        val key = kept.key?.let(SyncKey::parse)?.takeIf { check == null || it.open(check, KEY) != null } ?: run {
            if (check != null) { lockUp(); return }
            SyncKey.new().also { keep(kept.copy(key = it.toString())) }
        }
        val before = entries()
        val seen = kept.seen.associate { Id(it.kind, it.key) to it.seen }
        // Whatever the account already has comes before what a new device brings along.
        val theirs = waiting.filter { !it.deleted }.mapTo(HashSet()) { it.kind to it.key }
        val mine = Changes.since(seen, before, now(), ::hash, ::removes).filter { (it.id.kind to key.name(it.id.kind, it.id.key)) !in theirs }
        val names = (seen.keys + before.keys).associateBy { it.kind to key.name(it.kind, it.key) }
        val sent = mine.mapNotNull { m ->
            val name = key.name(m.id.kind, m.id.key)
            val value = m.value?.let { key.seal(JsonObject(mapOf("k" to JsonPrimitive(m.id.key), "v" to it)).toString(), "${m.id.kind}\n$name") }
            // Something absurdly large mustn't stop everything else from syncing.
            if ((value?.length ?: 0) > MAX_VALUE) null else m to Remote(m.id.kind, name, value, m.at, deleted = value == null)
        }
        val newKey = if (first && check == null) listOf(Remote(KEY, KEY, key.seal("ok", KEY), now())) else emptyList()

        val got = waiting.toMutableList()
        var since = start
        val chunks = (newKey + sent.map { it.second }).chunked(CHUNK).ifEmpty { listOf(emptyList()) }
        var i = 0
        while (true) {
            val reply = post(since, chunks.getOrElse(i) { emptyList() })
            if (reply.seq < since) {
                // The server was reset, so nothing it once agreed on counts any more.
                keep(kept.copy(since = 0, seen = emptyList()))
                return exchange()
            }
            got += reply.changes; since = reply.seq; i++
            if (i >= chunks.size && !reply.more) break
        }
        // Another device started over with a new key.
        if (got.lastOrNull { it.kind == KEY && !it.deleted }?.let { key.open(it.value.orEmpty(), KEY) == null } == true) { lockUp(); return }

        val ours = sent.associate { (it.second.kind to it.second.key) to it.second.updatedAt }
        val foreign = got.associateBy { it.kind to it.key }.filter { (name, r) -> r.kind != KEY && ours[name] != r.updatedAt }.values.mapNotNull { r ->
            if (r.deleted) return@mapNotNull names[r.kind to r.key]?.let { Change(it, null) to r.updatedAt }
            val o = key.open(r.value.orEmpty(), "${r.kind}\n${r.key}")?.let { runCatching { api.json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return@mapNotNull null
            Change(Id(r.kind, o["k"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null), o["v"] ?: return@mapNotNull null) to r.updatedAt
        }.filter { (c, _) -> part(c.id)?.knows(c.id) == true }

        withContext(NonCancellable) {
            // Something changed here while the server was answering is newer: it's sent next time.
            val current = entries()
            val taken = foreign.filter { (c, _) -> current[c.id] == before[c.id] }
            for (p in parts) taken.map { it.first }.filter { it.id.kind in p.kinds }.takeIf { it.isNotEmpty() }?.let { p.apply(it) }
            // Remembered as this device writes it, so another version's extra fields don't look like a change.
            val after = if (taken.isEmpty()) current else entries()
            val next = seen.toMutableMap()
            sent.forEach { (m, r) -> if (m.value == null) next.remove(m.id) else next[m.id] = Seen(hash(m.id, m.value), r.updatedAt) }
            taken.forEach { (c, at) -> val v = after[c.id]; if (c.value == null || v == null) next.remove(c.id) else next[c.id] = Seen(hash(c.id, v), at) }
            // What was changed on both sides is sent again, as newer than what just came in.
            (foreign - taken.toSet()).forEach { (c, at) -> next[c.id] = Seen(0, at) }
            keep(kept.copy(since = since, seen = next.map { (id, s) -> SeenEntry(id.kind, id.key, s) }))
        }
    }

    private suspend fun lockUp() { keep(kept.copy(key = null, since = 0, seen = emptyList())); _state.update { it.copy(locked = true) } }

    private suspend fun entries(): Map<Id, JsonElement> = parts.fold(LinkedHashMap()) { all, p -> all.apply { putAll(p.entries()) } }
    private fun part(id: Id) = parts.firstOrNull { id.kind in it.kinds }
    private fun removes(id: Id) = part(id)?.removes(id) == true
    private fun hash(id: Id, value: JsonElement) = part(id)?.hash(id, value) ?: Changes.hash(value)

    /** Everything after [since], without sending anything. */
    private suspend fun pull(since: Long): Pair<List<Remote>, Long> {
        val all = mutableListOf<Remote>(); var at = since
        while (true) { val r = post(at, emptyList()); all += r.changes; at = r.seq; if (!r.more) return all to at }
    }

    private suspend fun post(since: Long, changes: List<Remote>): SyncReply = try {
        api.read(SyncReply.serializer(), authed("POST", "/api/music/sync", api.body(SyncBody.serializer(), SyncBody(kept.profile?.id ?: throw SyncException(NO_PROFILE), since, changes))))
    } catch (e: SyncException) {
        throw if (e.code in setOf(404, 405) && e.message != NO_PROFILE) SyncException("Your sync server is too old for music. Update it first.", e.code) else e
    }

    private suspend fun authed(method: String, path: String, body: String? = null): String {
        val k = kept
        return api.call(method, (k.server ?: throw SyncException("Sign in first.")) + path, k.token ?: throw SyncException("Sign in first."), body)
    }

    companion object {
        /** Raise when more is synced, so devices fetch what an older version skipped. */
        private const val VERSION = 5
        private const val KEY = "key"
        private const val NO_PROFILE = "No such profile"
        private const val SETTLE_MS = 3_000L
        /** While music plays something changes all the time; this keeps the radio asleep in between. */
        private const val GAP_MS = 30_000L
        private const val CHUNK = 300
        private const val MAX_VALUE = 64_000
    }
}
