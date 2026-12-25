package app.materialbox.music

import app.materialbox.music.data.AiException
import app.materialbox.music.data.AiModel
import app.materialbox.music.data.Album
import app.materialbox.music.data.OpenRouter
import app.materialbox.music.data.PlaylistIdeas
import app.materialbox.music.data.Playlists
import app.materialbox.music.data.Song
import app.materialbox.music.data.Spotify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AiPlaylistsTest {
    private val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var answers = listOf<Pair<Int, String>>()
    private val box = FakeTorBox { path, _, ex ->
        val body = ex.requestBody.readBytes().decodeToString()
        when (path) {
            "/key" -> if (ex.requestHeaders.getFirst("Authorization") == "Bearer good") 200 to """{"data":{}}""" else 401 to """{"error":{"message":"No auth","code":401}}"""
            "/models" -> 200 to """{"data":[
                {"id":"~m/large-latest","name":"Large Latest","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"pricing":{"prompt":"0.000001","completion":"0.000006"},"top_provider":{"max_completion_tokens":8000},"supported_parameters":["max_tokens","reasoning","structured_outputs"],"reasoning":{"supported_efforts":["low","none"]}},
                {"id":"m/free:free","name":"Free one","pricing":{"prompt":"0","completion":"0"}},{"id":"m/draws","name":"Draws","architecture":{"output_modalities":["image","text"]}},{"id":"m/slow:batch","name":"Slow"}]}"""
            "/chat/completions" -> { sent += body; answers.first().also { answers = answers.drop(1) } }
            else -> 404 to ""
        }
    }
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private val ai = OpenRouter(OkHttpClient(), box.url)
    private fun said(text: String, finish: String = "stop") = 200 to """{"choices":[{"finish_reason":"$finish","message":{"content":${kotlinx.serialization.json.JsonPrimitive(text)}}}]}"""
    private fun song(title: String, artist: String, id: String = "torrent:1:$title", album: String = "Night Bus") = Song(id, title, artist, "x", album, null, null, "", 0, 200_000L)
    @After fun stop() { box.close(); scope.cancel() }

    @Test fun keysAndModels() = runBlocking {
        ai.checkKey("good")
        assertEquals("OpenRouter didn't accept this key. Check it, or create a new one.", assertThrows(AiException::class.java) { runBlocking { ai.checkKey("bad") } }.message)
        val models = ai.models()
        assertEquals("No picture or overnight models", listOf("Large Latest", "Free one"), models.map { it.name })
        assertEquals("About 3¢ per playlist", models[0].priceLabel); assertEquals("Free", models[1].priceLabel)
        assertEquals(8000, models[0].maxAnswer); assertTrue(models[0].structured && models[0].lowEffort && models[0].canSkipThinking)
        assertEquals(listOf("Newest from each maker, cheapest first", "Free, with daily limits"), OpenRouter.sections(models, "").map { it.first })
        assertEquals(listOf("Large Latest"), OpenRouter.sections(models, "large m/").single().second.map { it.name })
    }

    @Test fun thinkingTooLongIsAskedAgainWithoutIt() = runBlocking {
        val model = ai.models().first()
        answers = listOf(said("", "length"), said("yes"))
        assertEquals("yes", ai.ask("good", model, "s", "u", PlaylistIdeas.schema))
        assertTrue("\"effort\":\"low\"" in sent[0] && "json_schema" in sent[0]); assertTrue("\"effort\":\"none\"" in sent[1])
        answers = listOf(200 to """{"error":{"code":402,"message":"x"}}""")
        assertTrue(assertThrows(AiException::class.java) { runBlocking { ai.ask("good", model, "s", "u", PlaylistIdeas.schema) } }.message!!.contains("out of credit"))
        answers = listOf(said("yes"))
        ai.ask("good", AiModel("m/plain", "Plain"), "s", "u", PlaylistIdeas.schema); assertFalse("Only what it understands", "json_schema" in sent.last() || "reasoning" in sent.last())
    }

    @Test fun readingAnswersAndWritingRequests() {
        val idea = PlaylistIdeas.parse("Here you go:\n```json\n{\"name\":\"“Late trains”\",\"songs\":[{\"title\":\"Harbour\",\"artist\":\"Ivy Lane\"},{\"title\":\"Harbour (feat. Moss)\",\"artist\":\"Ivy Lane\"},{\"title\":\"\",\"artist\":\"x\"}]}\n```")
        assertEquals("Late trains", idea.name); assertEquals(listOf("Harbour" to "Ivy Lane"), idea.songs)
        assertThrows(AiException::class.java) { PlaylistIdeas.parse("I can't do that.") }
        val songs = listOf(song("Harbour", "Ivy Lane"), song("Last Stop", "Ivy Lane"))
        val album = Album("a", "Night Bus", "Ivy Lane", 2003, songs)
        val asked = PlaylistIdeas.request(" rainy evening ", listOf(album), listOf(album), listOf(song("Kites", "Kestrel", "addon:https://secret.example/key/x:1")))
        assertTrue(asked, "Request: rainy evening\n" in asked && "Ivy Lane: Night Bus (2003) [Harbour, Last Stop]" in asked && "Liked songs: Kestrel - Kites" in asked)
        assertFalse("Addon links stay on the phone", "secret" in asked)
        val huge = List(30) { a -> Album("$a", "Album $a", "Artist $a", null, List(60) { song("Track $it", "Artist $a") }) }
        assertFalse("A big library is only told by its albums", "Track" in PlaylistIdeas.request("x", huge, emptyList(), emptyList()))
    }

    /** A playlist made just as the last search finishes still gets its songs. */
    @Test fun noPlaylistIsForgotten() = runBlocking {
        val mine = song("Harbour", "Ivy Lane")
        val lists = Playlists(File(Files.createTempDirectory("lists").toFile(), "playlists.json"), scope, Spotify(OkHttpClient(), box.url), { mapOf(mine.id to mine) }, 0) { emptyList() }
        lists.load()
        val idea = PlaylistIdeas.parse("""{"name":"Late trains","songs":[{"title":"Harbour","artist":"Ivy Lane"}]}""")
        repeat(3_000) { n ->
            val id = lists.create(idea, "x", true)
            val end = System.currentTimeMillis() + 5_000
            while (lists.all.value.first { it.id == id }.looking > 0) { if (System.currentTimeMillis() > end) throw AssertionError("Forgotten after $n"); Thread.onSpinWait() }
            lists.delete(id)
        }
    }

    @Test fun whatIsFoundStaysAndTheRestIsLeftOut() = runBlocking {
        val file = File(Files.createTempDirectory("lists").toFile(), "playlists.json")
        val mine = song("Harbour", "Ivy Lane"); val theirs = song("Kites", "Kestrel", "addon:k:1"); val also = song("Kites", "Kestrel", "addon:k:2", "Kites")
        var searches = 0
        val lists = Playlists(file, scope, Spotify(OkHttpClient(), box.url), { mapOf(mine.id to mine) }, 1) { q -> searches++; listOf(Result.success(if ("Kites" in q) listOf(theirs, also, song("Kites (Live)", "Kestrel", "addon:k:3")) else listOf(song("Paper Crown (Live)", "Moss", "addon:k:4")))) }
        val idea = PlaylistIdeas.parse("""{"name":"Late trains","songs":[{"title":"Harbour","artist":"Ivy Lane"},{"title":"Kites","artist":"Kestrel"},{"title":"Paper Crown","artist":"Moss"}]}""")
        fun settled(id: String) = lists.all.value.first { it.id == id }.let { it.looking == 0 }
        suspend fun until(done: () -> Boolean) { repeat(200) { if (done()) return; kotlinx.coroutines.delay(20) }; throw AssertionError("Too slow: ${lists.all.value}") }
        lists.load(); val id = lists.create(idea, "rainy evening", false); until { settled(id) }
        val p = lists.all.value.first { it.id == id }
        assertEquals("Several copies of the right song are fine, a live one isn't", listOf(mine.id, theirs.id), p.entries.map { it.song?.id }); assertTrue(p.unsure.isEmpty()); assertEquals(true, p.pinned)
        val before = searches
        val own = lists.create(idea, "x", true); until { settled(own) }
        assertEquals("Only from your own music", listOf(mine.id), lists.all.value.first { it.id == own }.entries.map { it.song?.id }); assertEquals(before, searches)
        until { "rainy evening" in file.takeIf { it.exists() }?.readText().orEmpty() }
    }
}
