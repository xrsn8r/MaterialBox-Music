package app.materialbox.music.player

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.util.concurrent.atomic.AtomicInteger

val isWindows = System.getProperty("os.name").lowercase().startsWith("windows")

/** mpv ships with the installer; while developing, the one on the PATH does. */
fun findMpv(): String? {
    System.getProperty("compose.application.resources.dir")?.let { dir -> File(dir, if (isWindows) "mpv/mpv.exe" else "mpv/mpv").takeIf { it.canExecute() }?.let { return it.absolutePath } }
    return System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, if (isWindows) "mpv.exe" else "mpv") }.firstOrNull { it.canExecute() }?.absolutePath
}

/**
 * An mpv without a window that waits for songs, controlled through its JSON connection. One connection is for commands
 * and their answers, another for [onEvent], because a Windows pipe can't be read and written at the same time.
 * Everything here blocks, so it belongs on a background thread.
 */
class Mpv(path: String, options: List<String>, observe: List<String> = emptyList(), onExit: () -> Unit = {}, private val onEvent: (JsonObject) -> Unit) : AutoCloseable {
    private val address = "mbmusic-mpv-${ProcessHandle.current().pid()}-${count.incrementAndGet()}".let { if (isWindows) """\\.\pipe\$it""" else File(System.getProperty("java.io.tmpdir"), "$it.sock").absolutePath }
    private val script = File.createTempFile("mbmusic", ".lua").apply { deleteOnExit(); writeText(WATCH) }
    private val process: Process = ProcessBuilder(
        listOf(path, "--no-config", "--idle=yes", "--input-ipc-server=$address", "--no-terminal", "--force-window=no", "--no-ytdl", "--load-scripts=no", "--script=${script.absolutePath}",
            "--osc=no", "--input-default-bindings=no", "--save-position-on-quit=no", "--audio-display=no", "--sid=no") + options,
    ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    private val orphan = Thread { process.destroy() }
    private val commands: Connection
    private val events: Connection

    init {
        Runtime.getRuntime().addShutdownHook(orphan)
        try {
            commands = connect()
            command("disable_event", "all")
            events = connect()
        } catch (e: IOException) { process.destroy(); throw e }
        observe.forEachIndexed { i, name -> events.send(JsonObject(mapOf("command" to JsonArray(listOf(JsonPrimitive("observe_property"), JsonPrimitive(i + 1), JsonPrimitive(name)))))) }
        Thread({
            runCatching { while (true) { val e = parse(events.lines.readLine() ?: break); if ("event" in e) onEvent(e) } }
            runCatching { process.waitFor() }
            if (!isWindows) File(address).delete()
            onExit()
        }, "mpv events").apply { isDaemon = true }.start()
        Thread({ runCatching { while (alive) { command("script-message", "still-here"); Thread.sleep(10_000) } } }, "mpv watch").apply { isDaemon = true }.start()
    }

    val alive: Boolean get() = process.isAlive

    fun command(vararg parts: Any): JsonElement? = ask(JsonArray(parts.map(::json)))
    /** With named arguments, which mean the same in every version of mpv. */
    fun command(name: String, args: Map<String, Any>): JsonElement? = ask(JsonObject(mapOf("name" to JsonPrimitive(name)) + args.mapValues { json(it.value) }))
    fun set(property: String, value: Any) { command("set_property", property, value) }
    fun get(property: String): JsonElement? = try { command("get_property", property) } catch (_: MpvException) { null }

    @Synchronized private fun ask(command: JsonElement): JsonElement? {
        val id = ++asked
        commands.send(JsonObject(mapOf("command" to command, "request_id" to JsonPrimitive(id))))
        while (true) {
            val answer = parse(commands.lines.readLine() ?: throw IOException("mpv closed"))
            if (answer["request_id"]?.jsonPrimitive?.intOrNull != id) continue
            val error = answer["error"]?.jsonPrimitive?.contentOrNull
            if (error != "success") throw MpvException(error ?: "unknown")
            return answer["data"]?.takeIf { it !is JsonNull }
        }
    }
    private var asked = 0

    private fun connect(): Connection {
        val until = System.nanoTime() + 15_000_000_000
        while (true) {
            if (!process.isAlive) throw IOException("mpv didn't start")
            try { return Connection.open(address) } catch (e: IOException) { if (System.nanoTime() > until) throw e }
            Thread.sleep(30)
        }
    }

    override fun close() {
        process.destroy()
        runCatching { Runtime.getRuntime().removeShutdownHook(orphan) }
        script.delete()
    }

    class MpvException(message: String) : IOException(message)

    private class Connection(input: InputStream, private val output: OutputStream) {
        val lines: BufferedReader = input.bufferedReader(Charsets.UTF_8)
        fun send(message: JsonObject) { output.write((message.toString() + "\n").toByteArray()); output.flush() }

        companion object {
            fun open(address: String): Connection {
                val channel = if (isWindows) RandomAccessFile(address, "rw").channel else SocketChannel.open(StandardProtocolFamily.UNIX).apply { connect(UnixDomainSocketAddress.of(address)) }
                return Connection(Channels.newInputStream(channel), Channels.newOutputStream(channel))
            }
        }
    }

    private companion object {
        val count = AtomicInteger()
        /** If the app is ended by force, mpv would play on by itself. This makes it stop when it hasn't heard from the app for a while. */
        const val WATCH = """
local quiet = 0
mp.register_script_message("still-here", function() quiet = 0 end)
mp.add_periodic_timer(10, function() quiet = quiet + 1; if quiet > 3 then mp.command("quit") end end)
"""
        fun parse(line: String): JsonObject = Json.parseToJsonElement(line).jsonObject
        fun json(value: Any): JsonElement = when (value) {
            is JsonElement -> value
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to json(v!!) })
            else -> JsonPrimitive(value.toString())
        }
    }
}
