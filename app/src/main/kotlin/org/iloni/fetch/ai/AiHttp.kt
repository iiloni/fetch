package org.iloni.fetch.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.SSLException

/** One request: a POST of its [body], or a GET without one. Its [headers] hold the key. */
internal class AiCall(
    val url: String,
    val headers: Map<String, String>,
    val body: String? = null,
)

/**
 * Sends requests that hold a key and what the user reads. They go to their address alone: a redirect is a
 * failure, whatever it leads to. Without encryption they go only to the user's own network, which is
 * checked again here, with what the name leads to. Android itself allows Fetch plain HTTP anywhere
 * (`network_security_config.xml`), as it cannot tell networks apart.
 *
 * Nothing that fails here says more than an [AiProblem]: the messages of the platform's exceptions can
 * quote headers and addresses.
 */
internal class AiHttp(
    private val connectTimeoutMs: Int = 15_000,
    /** The longest silence. A model can think for a while before its first word. */
    private val readTimeoutMs: Int = 120_000,
    private val totalTimeoutMs: Long = 300_000,
    private val resolve: (host: String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Has [read] take in the answer to [call], on a background thread. An answer other than 200 goes to
     * [problemOf], with what it says for the code to look at. Cancelling it ends the connection.
     */
    suspend fun <T : Any> send(
        call: AiCall,
        problemOf: (status: Int, body: String) -> AiProblem,
        read: (InputStream) -> T,
    ): T =
        withTimeoutOrNull(totalTimeoutMs) {
            coroutineScope {
                val connection = withContext(io) { open(URL(call.url)) }
                // Its failure is a result: ending the connection makes one, which is not to win over being cancelled.
                val work = async(io) { runCatching { exchange(connection, call, problemOf, read) } }
                try {
                    work.await().getOrThrow()
                } catch (e: CancellationException) {
                    // What ends a blocking read.
                    withContext(NonCancellable + io) { connection.disconnect() }
                    throw e
                }
            }
        } ?: throw AiException(AiProblem.Timeout)

    private fun open(url: URL): HttpURLConnection {
        val isPlain =
            when (url.protocol) {
                "https" -> false
                "http" -> true
                else -> throw AiException(AiProblem.BadAddress)
            }
        if (!isPlain) return url.openConnection() as HttpURLConnection
        if (!isOwnNetworkHost(url.host)) throw AiException(AiProblem.NotOwnNetwork)
        val addresses =
            try {
                resolve(url.host.removeSurrounding("[", "]"))
            } catch (_: IOException) {
                throw AiException(AiProblem.Unreachable)
            }
        val own = addresses.filter { it.isOwnNetwork }
        if (own.isEmpty()) throw AiException(AiProblem.NotOwnNetwork)
        // A proxy would be one more that can read along, and could be anywhere.
        if (own.size == addresses.size) return url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        // A computer at home often has an address on the internet too. Android would choose between them, so it gets only this one.
        val address = own.find { it is Inet4Address } ?: own.first()
        val there = URL(url.protocol, address.hostAddress, url.port, url.file)
        return (there.openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            setRequestProperty("Host", url.authority)
        }
    }

    private fun <T> exchange(
        connection: HttpURLConnection,
        call: AiCall,
        problemOf: (status: Int, body: String) -> AiProblem,
        read: (InputStream) -> T,
    ): T {
        var isAnswered = false
        try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept-Encoding", "identity")
            call.headers.forEach(connection::setRequestProperty)
            if (call.body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
            }
            try {
                connection.connect()
            } catch (_: SocketTimeoutException) {
                throw AiException(AiProblem.Unreachable)
            }
            if (call.body != null) connection.outputStream.use { it.write(call.body.toByteArray()) }
            val status = connection.responseCode
            isAnswered = true
            if (status in REDIRECTS) throw AiException(AiProblem.BadAddress, status)
            if (status !=
                HttpURLConnection.HTTP_OK
            ) {
                throw AiException(problemOf(status, connection.errorText()), status)
            }
            return connection.inputStream.use(read)
        } catch (e: AiException) {
            throw e
        } catch (_: SocketTimeoutException) {
            throw AiException(AiProblem.Timeout)
        } catch (_: SSLException) {
            throw AiException(if (isAnswered) AiProblem.BadAnswer else AiProblem.Insecure)
        } catch (_: IOException) {
            throw AiException(if (isAnswered) AiProblem.BadAnswer else AiProblem.Unreachable)
        } catch (_: RuntimeException) {
            throw AiException(AiProblem.BadAnswer)
        } finally {
            connection.disconnect()
        }
    }

    /** Only for finding out what is wrong, so what is too long or breaks off is as good as nothing. */
    private fun HttpURLConnection.errorText(): String =
        try {
            errorStream?.use { it.readNBytesCompat(MAX_ERROR_BYTES).decodeToString() }.orEmpty()
        } catch (_: IOException) {
            ""
        }

    private companion object {
        // Generic on purpose: nothing about the device or its user.
        const val USER_AGENT = "Fetch-Android"
        const val MAX_ERROR_BYTES = 64 * 1024
        val REDIRECTS = 300..399
    }
}

/** `InputStream.readNBytes`, which Android has from version 13 on. */
internal fun InputStream.readNBytesCompat(count: Int): ByteArray {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(BUFFER_BYTES)
    while (bytes.size() < count) {
        val read = read(buffer, 0, minOf(buffer.size, count - bytes.size()))
        if (read < 0) break
        bytes.write(buffer, 0, read)
    }
    return bytes.toByteArray()
}

/**
 * Reads a stream of server-sent events and hands over the data of each, until [onEvent] says no or it ends.
 * Event names are left out: every provider says in the data what it is. More than an answer can be is a
 * [AiProblem.BadAnswer].
 */
internal fun InputStream.forEachEvent(onEvent: (data: String) -> Boolean) {
    val input = buffered()
    val line = ByteArrayOutputStream()
    val data = mutableListOf<String>()
    var total = 0
    var eventBytes = 0
    while (true) {
        val next = input.read()
        if (next >= 0 && ++total > MAX_STREAM_BYTES) throw AiException(AiProblem.BadAnswer)
        if (next >= 0 && next != '\n'.code) {
            if (++eventBytes > MAX_EVENT_BYTES) throw AiException(AiProblem.BadAnswer)
            line.write(next)
            continue
        }
        val text = line.toByteArray().decodeToString().removeSuffix("\r")
        line.reset()
        if (text.startsWith(DATA)) data += text.removePrefix(DATA).removePrefix(" ")
        // Some leave out the empty line after the last one.
        if (text.isEmpty() || next < 0) {
            eventBytes = 0
            if (data.isNotEmpty() && !onEvent(data.joinToString("\n"))) return
            data.clear()
        }
        if (next < 0) return
    }
}

private const val DATA = "data:"
private const val BUFFER_BYTES = 16 * 1024
private const val MAX_EVENT_BYTES = 1024 * 1024
private const val MAX_STREAM_BYTES = 16 * 1024 * 1024
