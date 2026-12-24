package app.materialbox.music

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** A pretend TorBox: answers on this computer, in the shapes its API documentation shows. */
class FakeTorBox(private val answer: FakeTorBox.(path: String, query: Map<String, String>, exchange: HttpExchange) -> Pair<Int, Any>) : AutoCloseable {
    val asked = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newFixedThreadPool(4)
    val url = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = pool
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            asked += "${ex.requestMethod} ${ex.requestURI}"
            val (status, body) = answer(path, query, ex)
            val bytes = body as? ByteArray ?: body.toString().toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong().let { if (it == 0L) -1 else it })
            runCatching { ex.responseBody.use { it.write(bytes) } }
        }
        server.start()
    }

    fun ok(data: String) = 200 to """{"success":true,"error":null,"detail":"Fine.","data":$data}"""
    fun no(status: Int, error: String, detail: String = "No.") = status to """{"success":false,"error":"$error","detail":"$detail","data":null}"""
    override fun close() { server.stop(0); pool.shutdownNow() }
}
