package org.iloni.fetch.e2e

import org.junit.rules.ExternalResource
import java.io.BufferedReader
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The website the tests browse: a small HTTP server inside the test process, which is also
 * Fetch's. It needs no network, port forwarding or cleanup outside the emulator, it knows
 * every request the engine really made, and it can end a response early.
 */
class FixtureSite : ExternalResource() {
    private val pages = ConcurrentHashMap<String, (Request) -> Response>()
    private val received = CopyOnWriteArrayList<Request>()
    private lateinit var socket: ServerSocket

    /** Every request so far, in order. */
    val requests: List<Request> get() = received

    fun requestsFor(path: String): List<Request> = received.filter { it.path == path }

    fun url(path: String): String = "http://localhost:${socket.localPort}$path"

    /** Answers [path] with [respond]; everything else is a 404. */
    fun serve(
        path: String,
        respond: (Request) -> Response,
    ) {
        pages[path] = respond
    }

    /**
     * Serves an HTML page at [path] and returns its address. It takes its [title] once it has drawn a
     * few frames, which [FetchDriver.open] waits for: the engine ignores touches on a page that has
     * only just appeared.
     */
    fun page(
        path: String,
        title: String,
        body: String,
        style: String = "",
        headers: Map<String, String> = emptyMap(),
    ): String {
        val html =
            """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>html, body { margin: 0 } $style</style></head><body>$body<script>
            (() => {
                const start = performance.now();
                let frames = 0;
                const frame = () => {
                    if (++frames < 10 || performance.now() < start + 300) requestAnimationFrame(frame);
                    else document.title = "$title";
                };
                requestAnimationFrame(frame);
            })()</script></body></html>
            """.trimIndent()
        serve(path) { Response(headers = headers, body = html.toByteArray()) }
        return url(path)
    }

    override fun before() {
        socket = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true, name = "fixture-site") {
            while (true) {
                val connection =
                    try {
                        socket.accept()
                    } catch (_: IOException) {
                        return@thread // Closed: the test is over.
                    }
                thread(isDaemon = true, name = "fixture-request") {
                    try {
                        connection.use(::answer)
                    } catch (_: IOException) {
                        // The engine went away, as it does when a load is replaced.
                    }
                }
            }
        }
    }

    override fun after() = socket.close()

    private fun answer(connection: Socket) {
        val request = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1).readRequest() ?: return
        received += request
        val response = pages[request.path]?.invoke(request) ?: Response(status = "404 Not Found")
        connection.getOutputStream().write(response)
    }

    private fun BufferedReader.readRequest(): Request? {
        val line = readLine()?.split(' ') ?: return null
        val target = line.getOrNull(1) ?: return null
        val headers =
            generateSequence { readLine()?.takeIf { it.isNotEmpty() } }
                .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val body = CharArray(headers["content-length"]?.toIntOrNull() ?: 0)
        var length = 0
        while (length < body.size) {
            val count = read(body, length, body.size - length)
            if (count < 0) break
            length += count
        }
        return Request(target.substringBefore('?'), headers, method = line[0], body = String(body, 0, length))
    }

    private fun OutputStream.write(response: Response) {
        val headers =
            mapOf(
                "Content-Type" to response.type,
                "Content-Length" to (response.announcedLength ?: response.body.size).toString(),
                "Cache-Control" to "no-store",
                "Connection" to "close",
            ) + response.headers
        write("${response.protocol} ${response.status}\r\n".toByteArray())
        headers.forEach { (name, value) -> write("$name: $value\r\n".toByteArray()) }
        write("\r\n".toByteArray())
        write(response.body)
        flush()
        response.rest?.let {
            write(it())
            flush()
        }
    }

    data class Request(
        val path: String,
        /** By name in lower case. */
        val headers: Map<String, String>,
        val method: String = "GET",
        val body: String = "",
    )

    class Response(
        val status: String = "200 OK",
        val type: String = "text/html; charset=utf-8",
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
        /** A length other than the body's: the connection closes before it is reached. */
        val announcedLength: Int? = null,
        val protocol: String = "HTTP/1.1",
        /** Sent after [body], once it returns: how a slow server holds the end back. Needs an [announcedLength]. */
        val rest: (() -> ByteArray)? = null,
    )

    private companion object {
        const val BACKLOG = 50
    }
}
