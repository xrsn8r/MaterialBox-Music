package app.materialbox.music

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** The parts of the MaterialBox sync server this app uses, behaving the same. [CODE] signs in. */
class FakeSync : AutoCloseable {
    private class Row(val record: JsonObject, val seq: Long)
    private class Waiting(val name: String, val key: String?) { var login: JsonObject? = null }

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url = "http://127.0.0.1:${server.address.port}"
    private val rows = LinkedHashMap<String, Row>()
    private val pairs = HashMap<String, Waiting>()
    private val tokens = HashSet<String>()
    private var offered: String? = null
    /** Such a code needs nobody's approval. */
    private var direct = false
    private var seq = 0L; private var made = 0
    @Volatile var tooOld = false
    @Volatile var slowMs = 0L
    @Volatile var syncs = 0
    /** What it says about moving covers. Null like a server from before those. */
    @Volatile var cover: Pair<Int, String>? = null
    @Volatile var profiles = """[{"id":"me","name":"Me","color":1,"createdAt":1}]"""
    /** Everything it was sent about music, as text. */
    val seenText = StringBuffer()

    init {
        server.executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        server.createContext("/") { x -> if (x.requestURI.path == "/api/music/sync") { syncs++; Thread.sleep(slowMs) }; synchronized(this) { runCatching { answer(x) }.onFailure { x.reply(500, "") } } }
        server.start()
    }

    fun signOutEveryone() = synchronized(this) { tokens.clear() }
    fun reset() = synchronized(this) { rows.clear(); seq = 0 }

    private fun login(box: String? = null) = "token${++made}".let { t -> tokens += t; buildJsonObject { put("token", t); put("deviceId", t); put("profiles", Json.parseToJsonElement(profiles)); box?.let { put("box", it) } } }

    private fun answer(x: HttpExchange) {
        val path = x.requestURI.path; val text = x.requestBody.readBytes().decodeToString()
        val body = if (text.isEmpty()) JsonObject(emptyMap()) else Json.parseToJsonElement(text).jsonObject
        fun field(name: String) = body[name]?.jsonPrimitive?.contentOrNull
        when (path) {
            "/api/recovery" -> return x.reply(200, login().toString())
            "/api/auth" -> return x.reply(200, """{"passkeys":true,"password":false}""")
            "/api/passkeys/login/start" -> return x.reply(200, """{"id":"try","publicKey":{"challenge":"c"}}""")
            "/api/passkeys/login/finish" -> return if (body["credential"]?.jsonObject?.get("ok") != null) x.reply(200, login().toString()) else x.reply(400, """{"error":"That passkey didn't work"}""")
            "/api/pair/start" -> { val code = "ABCD-EFG${pairs.size + 2}"; pairs[code] = Waiting(field("deviceName")!!, field("key")); return x.reply(200, """{"code":"$code","secret":"$code","expiresInSeconds":600,"intervalSeconds":1}""") }
            "/api/pair/claim" -> { val code = field("code")!!; if (offered != code || code in pairs) return x.reply(400, """{"error":"That code is wrong or has expired"}"""); pairs[code] = Waiting(field("deviceName")!!, field("key")).apply { if (direct) login = login() }; return x.reply(200, """{"code":"$code","secret":"$code","expiresInSeconds":600,"intervalSeconds":1}""") }
            "/api/pair/poll" -> { val p = pairs[field("secret")] ?: return x.reply(410, ""); val l = p.login ?: return x.reply(202, "{}"); pairs.remove(field("secret")); return x.reply(200, l.toString()) }
        }
        if (x.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ") !in tokens) return x.reply(401, "")
        when {
            path == "/api/logout" -> x.reply(204, "")
            path == "/api/profiles" -> x.reply(200, profiles)
            path.endsWith("/unlock") -> if (field("pin") == "1234") x.reply(204, "") else x.reply(403, """{"error":"Wrong PIN"}""")
            path == "/api/pair/offer" -> { direct = body["direct"]?.jsonPrimitive?.booleanOrNull == true; offered = "WXYZ-234${"ABCDEFGH"[made % 8]}"; x.reply(200, """{"code":"$offered","secret":"$offered","expiresInSeconds":300,"intervalSeconds":1}""") }
            path == "/api/pair/offered" -> pairs[field("secret")]?.let { p -> x.reply(200, buildJsonObject { put("deviceName", p.name); p.key?.let { put("key", it) } }.toString()) } ?: x.reply(202, "{}")
            path == "/api/pair/lookup" -> pairs[field("code")]?.let { p -> x.reply(200, buildJsonObject { put("deviceName", p.name); p.key?.let { put("key", it) } }.toString()) } ?: x.reply(404, """{"error":"No device is waiting with that code"}""")
            path == "/api/pair/approve" -> { pairs[field("code")]!!.login = login(field("box")); x.reply(204, "") }
            tooOld -> x.reply(404, "")
            path == "/api/music/cover" -> { seenText.append(x.requestURI.query); cover?.let { (code, answer) -> x.reply(code, answer) } ?: x.reply(404, "") }
            path == "/api/music/sync" -> { seenText.append(text); x.reply(200, sync(body).toString()) }
            x.requestMethod == "DELETE" && path.startsWith("/api/music/") -> { rows.clear(); x.reply(204, "") }
            else -> x.reply(404, "")
        }
    }

    private fun sync(body: JsonObject): JsonElement {
        val since = body["since"]!!.jsonPrimitive.long
        for (c in body["changes"]!!.jsonArray.map { it.jsonObject }) {
            val id = c["kind"].toString() + c["key"]; val at = c["updatedAt"]!!.jsonPrimitive.long
            if ((rows[id]?.record?.get("updatedAt")?.jsonPrimitive?.long ?: 0) >= at) continue
            rows[id] = Row(if (c["deleted"]?.jsonPrimitive?.booleanOrNull == true) JsonObject(c - "value") else c, ++seq)
        }
        val new = rows.values.filter { it.seq > since }.sortedBy { it.seq }; val page = new.take(PAGE)
        return buildJsonObject { put("seq", if (new.size > PAGE) page.last().seq else seq); put("changes", JsonArray(page.map { it.record })); put("more", JsonPrimitive(new.size > PAGE)) }
    }

    private fun HttpExchange.reply(code: Int, text: String) { val b = text.toByteArray(); sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong()); if (b.isNotEmpty()) responseBody.write(b); close() }
    override fun close() = server.stop(0)

    companion object { const val CODE = "ABCD-EFGH-JKMN-PQRS"; private const val PAGE = 20 }
}
