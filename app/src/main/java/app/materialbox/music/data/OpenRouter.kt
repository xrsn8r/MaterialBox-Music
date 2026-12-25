package app.materialbox.music.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A model on OpenRouter, with what's needed to ask it properly and say what it costs. */
@Serializable
data class AiModel(
    val id: String,
    val name: String,
    /** US dollars per token; null when it depends on where the request ends up. */
    val promptPrice: Double? = null,
    val answerPrice: Double? = null,
    /** Can be held to an exact answer format. */
    val structured: Boolean = false,
    val lowEffort: Boolean = false,
    val canSkipThinking: Boolean = false,
    /** The longest answer it can be limited to, in tokens; null when it takes no limit. */
    val maxAnswer: Int? = null,
) {
    val free get() = promptPrice == 0.0 && answerPrice == 0.0
    /** "Latest" names move to each maker's newest version by themselves. */
    val latest get() = id.startsWith("~")
    /** Rough dollars for one playlist. */
    val estimate: Double? get() = (promptPrice ?: return null) * 10_000 + (answerPrice ?: return null) * 3_000
    val priceLabel: String get() {
        val cents = (estimate ?: return "Price varies") * 100
        return if (free) "Free" else if (cents < 1) "Under 1¢ per playlist" else "About ${Math.round(cents)}¢ per playlist"
    }
}

/** Something OpenRouter refused, in words that say what to do about it. */
open class AiException(message: String) : IOException(message)
/** Thinking counts towards the answer's length, and can use it all. */
private class OutOfRoom : AiException("The model used up its answer length before finishing. Try again, or choose another model.")

/** The parts of OpenRouter's API that playlists need. */
class OpenRouter(http: OkHttpClient, private val base: String = "https://openrouter.ai/api/v1") {
    private val json = Json { ignoreUnknownKeys = true }
    // Models can think for a while before anything comes back.
    private val http = http.newBuilder().readTimeout(3, TimeUnit.MINUTES).build()

    /** Throws [AiException] if the key isn't accepted. Free, and uses no model. */
    suspend fun checkKey(key: String) { send(request("key", key).build()) }

    /** Every model that answers in text. No key needed. */
    suspend fun models(): List<AiModel> = (send(request("models").build()).obj()?.get("data") as? JsonArray).orEmpty().mapNotNull(::model)

    /** If thinking leaves no room for the answer, asks once more without it. */
    suspend fun ask(key: String, model: AiModel, system: String, user: String, schema: JsonObject): String = try {
        askOnce(key, model, system, user, schema, true)
    } catch (e: OutOfRoom) {
        if (!model.canSkipThinking) throw e
        askOnce(key, model, system, user, schema, false)
    }

    private suspend fun askOnce(key: String, model: AiModel, system: String, user: String, schema: JsonObject, think: Boolean): String {
        val body = buildJsonObject {
            put("model", model.id)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject { put("role", "user"); put("content", user) }
            }
            model.maxAnswer?.let { put("max_tokens", it.coerceAtMost(MAX_TOKENS)) }
            if (!think) putJsonObject("reasoning") { put("effort", "none") }
            else if (model.lowEffort) putJsonObject("reasoning") { put("effort", "low"); put("exclude", true) }
            if (model.structured) {
                putJsonObject("response_format") {
                    put("type", "json_schema")
                    putJsonObject("json_schema") { put("name", "playlist"); put("strict", true); put("schema", schema) }
                }
                putJsonObject("provider") { put("require_parameters", true) }
            }
        }
        val answer = send(request("chat/completions", key).post(body.toString().toRequestBody("application/json".toMediaType())).build()).obj()
        val choice = (answer?.get("choices") as? JsonArray)?.firstOrNull().obj()
        // Errors while answering arrive inside a successful response.
        (answer?.get("error").obj() ?: choice?.get("error").obj())?.let { throw AiException(explain((it["code"] as? JsonPrimitive)?.intOrNull ?: 0, it["message"].text())) }
        val text = choice?.get("message").obj()?.get("content").text()?.takeIf { it.isNotBlank() }
        if (text == null || choice?.get("finish_reason").text() == "length") throw OutOfRoom()
        return text
    }

    private fun model(el: JsonElement): AiModel? {
        val m = el.obj() ?: return null
        val id = m["id"].text() ?: return null
        fun modes(name: String) = (m["architecture"].obj()?.get(name) as? JsonArray)?.mapNotNull { it.text() }
        // Batch versions answer hours later, and picture models aren't for text.
        if (id.endsWith(":batch") || modes("output_modalities")?.contains("text") == false || modes("input_modalities")?.contains("text") == false) return null
        if (modes("output_modalities")?.contains("image") == true && !id.startsWith("openrouter/")) return null
        val takes = (m["supported_parameters"] as? JsonArray).orEmpty().mapNotNull { it.text() }
        val efforts = (m["reasoning"].obj()?.get("supported_efforts") as? JsonArray)?.mapNotNull { it.text() }.orEmpty()
        fun price(name: String) = m["pricing"].obj()?.get(name).text()?.toDoubleOrNull()?.takeIf { it >= 0 }
        return AiModel(
            id, m["name"].text() ?: id, price("prompt"), price("completion"), "structured_outputs" in takes,
            lowEffort = "reasoning" in takes && "low" in efforts, canSkipThinking = "reasoning" in takes && "none" in efforts,
            maxAnswer = if ("max_tokens" in takes) (m["top_provider"].obj()?.get("max_completion_tokens") as? JsonPrimitive)?.intOrNull ?: MAX_TOKENS else null,
        )
    }

    private fun request(path: String, key: String? = null) = Request.Builder().url("$base/$path").apply { if (key != null) header("Authorization", "Bearer $key") }

    private suspend fun send(request: Request): JsonElement = withContext(Dispatchers.IO) {
        val (code, text) = try {
            http.newCall(request).await().use { it.code to it.body.string() }
        } catch (e: IOException) { throw AiException("Couldn't reach OpenRouter. Check your connection.") }
        val answer = runCatching { json.parseToJsonElement(text) }.getOrNull()
        if (code !in 200..299 || answer == null) throw AiException(explain(code, answer.obj()?.get("error").obj()?.get("message").text()))
        answer
    }

    /** Closing the sheet stops the request too. */
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }
        })
    }

    private fun JsonElement?.obj() = this as? JsonObject
    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull

    companion object {
        const val KEYS_URL = "https://openrouter.ai/settings/keys"
        /** Includes the model's thinking. */
        private const val MAX_TOKENS = 16_000

        internal fun explain(code: Int, message: String?): String = when (code) {
            in 200..299 -> "OpenRouter sent an answer that couldn't be read. Try again."
            401 -> "OpenRouter didn't accept this key. Check it, or create a new one."
            402 -> "Your OpenRouter account or key is out of credit."
            404 -> "This model isn't available to your OpenRouter account right now. Choose another, or check your privacy settings on OpenRouter."
            429 -> "This model is busy or you've reached its limit. Try again in a while, or choose another."
            408, in 500..599 -> "The model isn't responding right now. Try again in a while."
            else -> "OpenRouter: ${message?.take(160) ?: "error $code"}"
        }

        /** Each maker's newest models first, then free ones, then everything; or whatever matches the search. */
        fun sections(models: List<AiModel>, query: String): List<Pair<String, List<AiModel>>> {
            val words = query.lowercase().split(' ').filter { it.isNotEmpty() }
            if (words.isNotEmpty()) return listOf("Results" to models.filter { m -> words.all { it in m.name.lowercase() || it in m.id.lowercase() } }).filter { it.second.isNotEmpty() }
            val (free, paid) = models.partition { it.free }
            val (latest, rest) = paid.partition { it.latest && ':' !in it.id && it.estimate != null }
            return listOf(
                "Newest from each maker, cheapest first" to latest.sortedBy { it.estimate },
                "Free, with daily limits" to free.sortedBy { it.name.lowercase() }, "All models" to rest.sortedBy { it.name.lowercase() },
            ).filter { it.second.isNotEmpty() }
        }
    }
}
