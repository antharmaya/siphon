package com.antharmaya.siphon.engine

import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** A tiny Range-aware file server on the JDK's built-in HTTP server, for engine tests. */
class TestHttpServer(
    @Volatile var body: ByteArray,
    @Volatile var etag: String = "\"v1\"",
    @Volatile var honorRange: Boolean = true,
    /** Sleep this long per 64 KiB chunk sent, per connection (simulates a capped connection). */
    @Volatile var perChunkDelayMs: Long = 0,
    @Volatile var contentType: String = "video/mp4",
) : Closeable {
    val bytesServed = AtomicLong(0)
    val rangeRequests = AtomicInteger(0)
    val maxConcurrent = AtomicInteger(0)
    private val concurrent = AtomicInteger(0)
    private val routes = mutableMapOf<String, Pair<Int, String>>()

    /** A recorded request to a handler route. */
    data class Hit(val method: String, val path: String, val query: String?, val headers: Map<String, String>, val body: ByteArray)

    /** Reply for a handler route: status, body, extra headers. */
    data class Reply(val code: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    val hits = java.util.concurrent.CopyOnWriteArrayList<Hit>()
    private val handlers = java.util.concurrent.ConcurrentHashMap<String, (Hit) -> Reply>()
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    init {
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val handler = handlers.entries.firstOrNull { path.startsWith(it.key) }?.value
            if (handler != null) {
                val hit = Hit(
                    ex.requestMethod, path, ex.requestURI.rawQuery,
                    ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString(",") },
                    ex.requestBody.readBytes(),
                )
                hits += hit
                val reply = handler(hit)
                reply.headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
                if (reply.headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    ex.responseHeaders.add("Content-Type", "application/json")
                }
                val bytes = reply.body.toByteArray()
                ex.sendResponseHeaders(reply.code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) } else ex.close()
                return@createContext
            }
            routes[path]?.let { (code, text) ->
                val bytes = text.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) } else ex.close()
                return@createContext
            }
            val now = concurrent.incrementAndGet()
            maxConcurrent.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            try {
                val data = body
                val range = ex.requestHeaders.getFirst("Range")
                ex.responseHeaders.add("ETag", etag)
                ex.responseHeaders.add("Content-Type", contentType)
                ex.responseHeaders.add("Accept-Ranges", if (honorRange) "bytes" else "none")
                var from = 0
                var to = data.size - 1
                if (range != null && honorRange) {
                    rangeRequests.incrementAndGet()
                    val m = Regex("""bytes=(\d+)-(\d*)""").find(range)!!
                    from = m.groupValues[1].toInt()
                    if (m.groupValues[2].isNotEmpty()) to = minOf(to, m.groupValues[2].toInt())
                    if (from >= data.size) {
                        ex.responseHeaders.add("Content-Range", "bytes */${data.size}")
                        ex.sendResponseHeaders(416, -1); ex.close(); return@createContext
                    }
                    ex.responseHeaders.add("Content-Range", "bytes $from-$to/${data.size}")
                    ex.sendResponseHeaders(206, (to - from + 1).toLong())
                } else {
                    ex.sendResponseHeaders(200, data.size.toLong())
                }
                try {
                    ex.responseBody.use { out ->
                        var i = from
                        while (i <= to) {
                            val n = minOf(65536, to - i + 1)
                            out.write(data, i, n)
                            out.flush()
                            bytesServed.addAndGet(n.toLong())
                            i += n
                            if (perChunkDelayMs > 0) Thread.sleep(perChunkDelayMs)
                        }
                    }
                } catch (_: Exception) {
                    // client hung up (steal, pause, cancel)
                }
            } finally {
                concurrent.decrementAndGet()
            }
        }
        server.start()
    }

    fun route(path: String, code: Int, json: String) { routes[path] = code to json }

    /** Handle every request whose path starts with [prefix]. */
    fun handle(prefix: String, fn: (Hit) -> Reply) { handlers[prefix] = fn }

    val base: String get() = "http://127.0.0.1:${server.address.port}"

    fun url(path: String = "/file.mp4") = base + path

    override fun close() = server.stop(0)
}
