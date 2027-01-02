package org.iloni.fetch.ai

import org.junit.rules.ExternalResource
import java.io.BufferedReader
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** A provider on this machine: it keeps what it is asked, and answers with what the test gives it. */
class FakeAiServer : ExternalResource() {
    class Request(
        val method: String,
        val target: String,
        /** By name in lower case. */
        val headers: Map<String, String>,
        val body: String,
    )

    class Response(
        val status: Int = 200,
        val body: String = "",
        val headers: Map<String, String> = emptyMap(),
        /** Writes after [body] until the connection is closed. */
        val more: ((OutputStream) -> Unit)? = null,
    )

    val requests = CopyOnWriteArrayList<Request>()
    var respond: (Request) -> Response = { Response(404) }

    /** Counted down once a client has gone while [Response.more] wrote. */
    val clientLeft = CountDownLatch(1)
    private lateinit var socket: ServerSocket

    val address: String get() = "http://127.0.0.1:${socket.localPort}"

    /** Answers every request with [events], as a stream. */
    fun stream(vararg events: String) {
        respond = { Response(body = events.joinToString("") { "data: $it\n\n" }) }
    }

    override fun before() {
        socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val connection =
                    try {
                        socket.accept()
                    } catch (_: IOException) {
                        return@thread
                    }
                thread(isDaemon = true) {
                    connection.use {
                        try {
                            val input = it.getInputStream().buffered()
                            input.mark(1)
                            val isTls = input.read() == TLS_HANDSHAKE
                            input.reset()
                            // As a server without encryption answers what it cannot read.
                            if (isTls) return@use it.getOutputStream().write(Response(400))
                            val request = input.bufferedReader(Charsets.UTF_8).readRequest()
                            if (request != null) {
                                requests += request
                                it.getOutputStream().write(respond(request))
                            }
                        } catch (_: IOException) {
                            clientLeft.countDown()
                        }
                    }
                }
            }
        }
    }

    override fun after() = socket.close()

    private fun BufferedReader.readRequest(): Request? {
        val (method, target) = readLine()?.split(' ') ?: return null
        val headers =
            generateSequence { readLine()?.takeIf { it.isNotEmpty() } }
                .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = StringBuilder()
        val length = headers["content-length"]?.toInt() ?: 0
        // In characters, which is right until the bytes that it stands for are there.
        while (body.toString().toByteArray().size < length) body.append(read().toChar())
        return Request(method, target, headers, body.toString())
    }

    private fun OutputStream.write(response: Response) {
        val head = StringBuilder("HTTP/1.1 ${response.status} Whatever\r\nConnection: close\r\n")
        response.headers.forEach { (name, value) -> head.append("$name: $value\r\n") }
        write("$head\r\n".toByteArray())
        write(response.body.toByteArray())
        flush()
        response.more?.invoke(this)
    }

    private companion object {
        const val TLS_HANDSHAKE = 0x16
    }
}
