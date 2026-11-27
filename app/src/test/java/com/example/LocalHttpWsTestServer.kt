package com.example

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class RecordedHttpRequest(
    val method: String,
    val pathWithQuery: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String
)

data class HttpTestResponse(
    val statusCode: Int = 200,
    val statusText: String = "OK",
    val body: String = "{}",
    val contentType: String = "application/json; charset=utf-8"
)

/**
 * Lightweight, 100%-offline JVM HTTP/1.1 + RFC-6455 WebSocket test server backed by ServerSocket.
 * Enables end-to-end integration testing of Retrofit, OkHttp WebSocket, HMAC headers, and Firebase REST.
 */
class LocalHttpWsTestServer(
    private val httpHandler: (RecordedHttpRequest) -> HttpTestResponse = { HttpTestResponse() },
    private val wsAuthValidator: (RecordedHttpRequest) -> Boolean = { true },
    private val wsMessageHandler: (session: WsSession, text: String) -> Unit = { _, _ -> },
    private val onWsConnected: (session: WsSession) -> Unit = {}
) : AutoCloseable {

    class WsSession(
        private val socket: Socket,
        private val out: OutputStream
    ) {
        @Synchronized
        fun sendText(text: String) {
            if (socket.isClosed) return
            val payload = text.toByteArray(Charsets.UTF_8)
            val header = ByteArrayOutputStream()
            header.write(0x81) // FIN + text frame
            when {
                payload.size < 126 -> header.write(payload.size)
                payload.size < 65536 -> {
                    header.write(126)
                    header.write((payload.size shr 8) and 0xFF)
                    header.write(payload.size and 0xFF)
                }
                else -> error("Test frame too large")
            }
            out.write(header.toByteArray())
            out.write(payload)
            out.flush()
        }

        @Synchronized
        fun closeConnection() {
            runCatching { socket.close() }
        }
    }

    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(true)
    val port: Int = serverSocket.localPort
    val baseUrl: String = "http://127.0.0.1:$port/"
    val wsUrl: String = "ws://127.0.0.1:$port/ws"

    val recordedRequests = CopyOnWriteArrayList<RecordedHttpRequest>()
    val wsSessions = CopyOnWriteArrayList<WsSession>()
    private val clientSockets = CopyOnWriteArrayList<Socket>()

    private val acceptThread = thread(start = true, isDaemon = true, name = "local-test-server-$port") {
        while (running.get() && !serverSocket.isClosed) {
            val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
            clientSockets.add(client)
            thread(start = true, isDaemon = true) {
                handleClient(client)
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            while (running.get() && !socket.isClosed) {
                val request = readHttpRequest(input) ?: break
                recordedRequests.add(request)

                val upgrade = request.headers["upgrade"]
                if (upgrade != null && upgrade.equals("websocket", ignoreCase = true)) {
                    if (!wsAuthValidator(request)) {
                        writeHttpResponse(
                            output,
                            HttpTestResponse(
                                statusCode = 401,
                                statusText = "Unauthorized",
                                body = """{"success":false,"status":"AUTH_FAILED","message":"WebSocket unauthorized"}"""
                            )
                        )
                        break
                    }
                    val wsKey = request.headers["sec-websocket-key"].orEmpty()
                    val acceptSeed = "${wsKey}258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
                    val sha1 = MessageDigest.getInstance("SHA-1").digest(acceptSeed.toByteArray(Charsets.UTF_8))
                    val accept = Base64.getEncoder().encodeToString(sha1)
                    val handshake = buildString {
                        append("HTTP/1.1 101 Switching Protocols\r\n")
                        append("Upgrade: websocket\r\n")
                        append("Connection: Upgrade\r\n")
                        append("Sec-WebSocket-Accept: $accept\r\n")
                        append("\r\n")
                    }
                    output.write(handshake.toByteArray(Charsets.UTF_8))
                    output.flush()

                    val session = WsSession(socket, output)
                    wsSessions.add(session)
                    onWsConnected(session)
                    pumpWebSocketFrames(input, output, session)
                    wsSessions.remove(session)
                    break
                } else {
                    val resp = httpHandler(request)
                    writeHttpResponse(output, resp)
                    if (request.headers["connection"].equals("close", ignoreCase = true)) {
                        break
                    }
                }
            }
        } catch (_: Exception) {
            // Normal close on server shutdown or client disconnect
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun pumpWebSocketFrames(input: InputStream, output: OutputStream, session: WsSession) {
        while (running.get()) {
            val b0 = input.read()
            if (b0 == -1) break
            val b1 = input.read()
            if (b1 == -1) break
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var length = (b1 and 0x7F).toLong()
            if (length == 126L) {
                val hi = input.read()
                val lo = input.read()
                if (hi == -1 || lo == -1) break
                length = ((hi shl 8) or lo).toLong()
            } else if (length == 127L) {
                var acc = 0L
                for (i in 0 until 8) {
                    val b = input.read()
                    if (b == -1) throw EOFException()
                    acc = (acc shl 8) or (b.toLong() and 0xFF)
                }
                length = acc
            }
            val mask = if (masked) {
                ByteArray(4) { input.read().also { if (it == -1) throw EOFException() }.toByte() }
            } else null

            val data = ByteArray(length.toInt())
            var read = 0
            while (read < data.size) {
                val n = input.read(data, read, data.size - read)
                if (n <= 0) throw EOFException()
                read += n
            }
            if (mask != null) {
                for (i in data.indices) {
                    data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
            }

            when (opcode) {
                0x8 -> break // Close
                0x9 -> { // Ping -> Pong
                    synchronized(session) {
                        output.write(0x8A)
                        output.write(0)
                        output.flush()
                    }
                }
                0x1 -> { // Text frame
                    wsMessageHandler(session, String(data, Charsets.UTF_8))
                }
            }
        }
    }

    private fun readHttpRequest(input: InputStream): RecordedHttpRequest? {
        val headerBuf = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read()
            if (b == -1) return null
            headerBuf.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }

        val rawHeaders = String(headerBuf.toByteArray(), Charsets.UTF_8)
        val lines = rawHeaders.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val requestLineParts = lines[0].split(" ")
        val method = requestLineParts.getOrElse(0) { "GET" }
        val pathWithQuery = requestLineParts.getOrElse(1) { "/" }
        val path = pathWithQuery.substringBefore("?")

        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                val k = lines[i].substring(0, idx).trim().lowercase()
                val v = lines[i].substring(idx + 1).trim()
                headers[k] = v
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val bodyBytes = ByteArray(contentLength)
        var offset = 0
        while (offset < contentLength) {
            val n = input.read(bodyBytes, offset, contentLength - offset)
            if (n <= 0) break
            offset += n
        }
        val body = String(bodyBytes, 0, offset, Charsets.UTF_8)
        return RecordedHttpRequest(method, pathWithQuery, path, headers, body)
    }

    private fun writeHttpResponse(output: OutputStream, resp: HttpTestResponse) {
        val bodyBytes = resp.body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ${resp.statusCode} ${resp.statusText}\r\n")
            append("Content-Type: ${resp.contentType}\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: keep-alive\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(bodyBytes)
        output.flush()
    }

    override fun close() {
        running.set(false)
        wsSessions.forEach { it.closeConnection() }
        clientSockets.forEach { runCatching { it.close() } }
        runCatching { serverSocket.close() }
        runCatching { acceptThread.interrupt() }
    }
}
