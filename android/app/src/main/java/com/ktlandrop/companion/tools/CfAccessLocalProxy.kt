package com.ktlandrop.companion.tools

import android.net.Uri
import android.util.Base64
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Loopback HTTP/1.1 + WebSocket reverse proxy for WebView tools protected by
 * Cloudflare Access Service Tokens.
 *
 * Why this exists:
 * 1. Android WebView only sends custom loadUrl() headers on the initial HTML document,
 *    not on subresources (JS/CSS/API) or WebSocket upgrades.
 * 2. Cloudflare Access Service Tokens do not mint browser CF_Authorization cookies, so
 *    subresources and Nezha v1's /api/v1/ws/server WebSocket get 302-redirected to login.
 *
 * By serving WebView from http://127.0.0.1:<random-port>/ and forwarding every HTTP
 * request and WebSocket connection through a shared HTTP/2 OkHttpClient with
 * CF-Access-Client-Id and CF-Access-Client-Secret injected, both subresources and
 * WebSockets work seamlessly at full speed with zero logins.
 */
class CfAccessLocalProxy(
    targetUrl: String,
    private val cfClientId: String,
    private val cfClientSecret: String
) : Closeable {

    private val upstreamScheme: String
    val upstreamHost: String
    private val upstreamOrigin: String
    private val wsUpstreamOrigin: String
    private val initialPathAndQuery: String

    private val serverSocket: ServerSocket
    val localPort: Int
    val localOrigin: String
    val localStartUrl: String

    private val closed = AtomicBoolean(false)
    private val activeSockets = CopyOnWriteArraySet<Socket>()
    private val activeWebSockets = CopyOnWriteArraySet<WebSocket>()
    private val acceptExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val workerExecutor: ExecutorService = Executors.newCachedThreadPool()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    init {
        val parsed = Uri.parse(targetUrl)
        upstreamScheme = (parsed.scheme ?: "https").lowercase(Locale.US)
        upstreamHost = parsed.host.orEmpty()
        val portSuffix = if (parsed.port != -1) ":${parsed.port}" else ""
        upstreamOrigin = "$upstreamScheme://$upstreamHost$portSuffix"
        val wsScheme = if (upstreamScheme == "https") "wss" else "ws"
        wsUpstreamOrigin = "$wsScheme://$upstreamHost$portSuffix"

        val rawPath = parsed.encodedPath?.takeIf { it.isNotBlank() } ?: "/"
        val rawQuery = parsed.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" } ?: ""
        initialPathAndQuery = "$rawPath$rawQuery"

        serverSocket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        localPort = serverSocket.localPort
        localOrigin = "http://127.0.0.1:$localPort"
        localStartUrl = "$localOrigin$initialPathAndQuery"

        acceptExecutor.execute { acceptLoop() }
    }

    fun rewriteTargetUrlToLocal(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        if (!uri.host.equals(upstreamHost, ignoreCase = true)) return null
        val path = uri.encodedPath?.takeIf { it.isNotBlank() } ?: "/"
        val query = uri.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" } ?: ""
        val frag = uri.encodedFragment?.takeIf { it.isNotBlank() }?.let { "#$it" } ?: ""
        return "$localOrigin$path$query$frag"
    }

    private fun acceptLoop() {
        while (!closed.get()) {
            val client = try {
                serverSocket.accept()
            } catch (_: IOException) {
                break
            }
            if (closed.get()) {
                runCatching { client.close() }
                break
            }
            activeSockets.add(client)
            workerExecutor.execute {
                try {
                    client.tcpNoDelay = true
                    handleClient(client)
                } catch (_: Throwable) {
                    // Connection closed or reset by WebView
                } finally {
                    activeSockets.remove(client)
                    runCatching { client.close() }
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
        val output = socket.getOutputStream()

        val requestLine = readAsciiLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0].uppercase(Locale.US)
        val rawTarget = parts[1]
        val pathAndQuery = normalizeRequestTarget(rawTarget)

        val headers = LinkedHashMap<String, MutableList<String>>()
        while (true) {
            val line = readAsciiLine(input) ?: return
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            headers.getOrPut(name.lowercase(Locale.US)) { mutableListOf() }.add(value)
        }

        val upgrade = headers["upgrade"]?.firstOrNull().orEmpty()
        val wsKey = headers["sec-websocket-key"]?.firstOrNull().orEmpty()
        if (upgrade.equals("websocket", ignoreCase = true) && wsKey.isNotBlank()) {
            handleWebSocket(socket, input, output, pathAndQuery, headers, wsKey)
        } else {
            handleHttp(input, output, method, pathAndQuery, headers)
        }
    }

    private fun handleHttp(
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        pathAndQuery: String,
        headers: Map<String, List<String>>
    ) {
        val transferEncoding = headers["transfer-encoding"]?.joinToString(",").orEmpty()
        val contentLength = headers["content-length"]?.firstOrNull()?.toLongOrNull() ?: 0L
        val bodyBytes: ByteArray? = when {
            transferEncoding.contains("chunked", ignoreCase = true) -> readChunkedBody(input)
            contentLength > 0L -> readExactBytes(input, contentLength)
            method in METHODS_REQUIRING_BODY -> ByteArray(0)
            else -> null
        }

        val contentType = headers["content-type"]?.firstOrNull()?.toMediaTypeOrNull()
        val requestBody = bodyBytes?.toRequestBody(contentType)

        val reqBuilder = Request.Builder()
            .url("$upstreamOrigin$pathAndQuery")
            .method(method, requestBody)

        for ((lowerName, values) in headers) {
            if (lowerName in HOP_BY_HOP_REQ_HEADERS) continue
            for (v in values) {
                val rewritten = when (lowerName) {
                    "origin" -> rewriteLocalOriginToUpstream(v)
                    "referer" -> rewriteLocalOriginToUpstream(v)
                    else -> v
                }
                reqBuilder.addHeader(lowerName, rewritten)
            }
        }

        // Inject Cloudflare Access Service Token headers on every single request
        reqBuilder.header("CF-Access-Client-Id", cfClientId)
        reqBuilder.header("CF-Access-Client-Secret", cfClientSecret)

        val response: Response = try {
            httpClient.newCall(reqBuilder.build()).execute()
        } catch (e: IOException) {
            writeSimpleError(output, 502, "Bad Gateway", "Upstream request failed: ${e.message}")
            return
        }

        response.use { resp ->
            val statusCode = resp.code
            val statusMsg = resp.message.ifBlank { defaultStatusText(statusCode) }
            val hasBody = method != "HEAD" &&
                statusCode !in 100..199 &&
                statusCode != 204 &&
                statusCode != 304 &&
                resp.body != null

            val headerBuf = StringBuilder()
            headerBuf.append("HTTP/1.1 ").append(statusCode).append(' ').append(statusMsg).append("\r\n")

            val respHeaders = resp.headers
            for (i in 0 until respHeaders.size) {
                val name = respHeaders.name(i)
                val lower = name.lowercase(Locale.US)
                if (lower in SKIPPED_RESP_HEADERS) continue
                val rawValue = respHeaders.value(i)
                val value = when (lower) {
                    "location" -> rewriteUpstreamLocationToLocal(rawValue)
                    "set-cookie" -> rewriteSetCookieForLocal(rawValue)
                    else -> rawValue
                }
                headerBuf.append(name).append(": ").append(value).append("\r\n")
            }

            headerBuf.append("Connection: close\r\n")
            if (hasBody) {
                headerBuf.append("Transfer-Encoding: chunked\r\n")
            } else {
                headerBuf.append("Content-Length: 0\r\n")
            }
            headerBuf.append("\r\n")

            output.write(headerBuf.toString().toByteArray(Charsets.ISO_8859_1))
            output.flush()

            if (hasBody) {
                val stream = resp.body!!.byteStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    val chunkHeader = "${Integer.toHexString(read)}\r\n".toByteArray(Charsets.ISO_8859_1)
                    output.write(chunkHeader)
                    output.write(buf, 0, read)
                    output.write(CRLF)
                    output.flush()
                }
                output.write(FINAL_CHUNK)
                output.flush()
            }
        }
    }

    private fun handleWebSocket(
        socket: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        pathAndQuery: String,
        headers: Map<String, List<String>>,
        wsKey: String
    ) {
        val reqBuilder = Request.Builder()
            .url("$wsUpstreamOrigin$pathAndQuery")
            .header("CF-Access-Client-Id", cfClientId)
            .header("CF-Access-Client-Secret", cfClientSecret)

        headers["cookie"]?.forEach { reqBuilder.addHeader("Cookie", it) }
        headers["user-agent"]?.firstOrNull()?.let { reqBuilder.header("User-Agent", it) }
        headers["sec-websocket-protocol"]?.forEach { reqBuilder.addHeader("Sec-WebSocket-Protocol", it) }
        reqBuilder.header("Origin", upstreamOrigin)

        val openLatch = CountDownLatch(1)
        val opened = AtomicBoolean(false)
        val negotiatedProtocol = AtomicReference<String?>(null)
        val writeLock = Any()
        val wsClosed = AtomicBoolean(false)

        val upstreamWs = httpClient.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    negotiatedProtocol.set(response.header("Sec-WebSocket-Protocol"))
                    opened.set(true)
                    openLatch.countDown()
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (wsClosed.get()) return
                    try {
                        writeServerWsFrame(output, writeLock, 0x1, text.toByteArray(Charsets.UTF_8))
                    } catch (_: IOException) {
                        wsClosed.set(true)
                        webSocket.cancel()
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (wsClosed.get()) return
                    try {
                        writeServerWsFrame(output, writeLock, 0x2, bytes.toByteArray())
                    } catch (_: IOException) {
                        wsClosed.set(true)
                        webSocket.cancel()
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (wsClosed.compareAndSet(false, true)) {
                        runCatching { writeServerWsFrame(output, writeLock, 0x8, ByteArray(0)) }
                        runCatching { socket.close() }
                    }
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    wsClosed.set(true)
                    activeWebSockets.remove(webSocket)
                    runCatching { socket.close() }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    openLatch.countDown()
                    wsClosed.set(true)
                    activeWebSockets.remove(webSocket)
                    runCatching { socket.close() }
                }
            }
        )
        activeWebSockets.add(upstreamWs)

        val didOpen = openLatch.await(15, TimeUnit.SECONDS) && opened.get()
        if (!didOpen) {
            upstreamWs.cancel()
            activeWebSockets.remove(upstreamWs)
            writeSimpleError(output, 502, "Bad Gateway", "Upstream WebSocket failed")
            return
        }

        val acceptKey = computeWebSocketAccept(wsKey)
        val handshake = StringBuilder()
            .append("HTTP/1.1 101 Switching Protocols\r\n")
            .append("Upgrade: websocket\r\n")
            .append("Connection: Upgrade\r\n")
            .append("Sec-WebSocket-Accept: ").append(acceptKey).append("\r\n")
        negotiatedProtocol.get()?.takeIf { it.isNotBlank() }?.let {
            handshake.append("Sec-WebSocket-Protocol: ").append(it).append("\r\n")
        }
        handshake.append("\r\n")

        synchronized(writeLock) {
            output.write(handshake.toString().toByteArray(Charsets.ISO_8859_1))
            output.flush()
        }

        // Relay client frames (WebView -> Upstream OkHttp WebSocket)
        val dataIn = DataInputStream(input)
        var fragmentedOpcode = -1
        val fragmentBuffer = ByteArrayOutputStream()

        try {
            while (!closed.get() && !wsClosed.get()) {
                val b0 = dataIn.read()
                if (b0 == -1) break
                val b1 = dataIn.read()
                if (b1 == -1) break

                val fin = (b0 and 0x80) != 0
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var payloadLen = (b1 and 0x7F).toLong()
                when (payloadLen) {
                    126L -> payloadLen = dataIn.readUnsignedShort().toLong()
                    127L -> payloadLen = dataIn.readLong()
                }
                if (payloadLen < 0L || payloadLen > MAX_WS_FRAME_BYTES) break

                val maskKey = if (masked) ByteArray(4).also { dataIn.readFully(it) } else null
                val payload = ByteArray(payloadLen.toInt())
                if (payload.isNotEmpty()) {
                    dataIn.readFully(payload)
                    if (maskKey != null) {
                        for (i in payload.indices) {
                            payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                        }
                    }
                }

                when (opcode) {
                    0x8 -> { // CLOSE
                        wsClosed.set(true)
                        upstreamWs.close(1000, "")
                        break
                    }
                    0x9 -> { // PING -> respond with PONG
                        writeServerWsFrame(output, writeLock, 0xA, payload)
                    }
                    0xA -> { // PONG -> ignore
                    }
                    0x1, 0x2 -> {
                        if (fin) {
                            sendToUpstream(upstreamWs, opcode, payload)
                        } else {
                            fragmentedOpcode = opcode
                            fragmentBuffer.reset()
                            fragmentBuffer.write(payload)
                        }
                    }
                    0x0 -> { // CONTINUATION
                        if (fragmentedOpcode != -1) {
                            fragmentBuffer.write(payload)
                            if (fin) {
                                val combined = fragmentBuffer.toByteArray()
                                val op = fragmentedOpcode
                                fragmentedOpcode = -1
                                fragmentBuffer.reset()
                                sendToUpstream(upstreamWs, op, combined)
                            }
                        }
                    }
                }
            }
        } catch (_: EOFException) {
            // Normal close
        } catch (_: IOException) {
            // Socket closed
        } finally {
            wsClosed.set(true)
            upstreamWs.close(1000, "")
            activeWebSockets.remove(upstreamWs)
        }
    }

    private fun sendToUpstream(ws: WebSocket, opcode: Int, payload: ByteArray) {
        if (opcode == 0x1) {
            ws.send(String(payload, Charsets.UTF_8))
        } else {
            ws.send(payload.toByteString())
        }
    }

    private fun writeServerWsFrame(
        output: OutputStream,
        writeLock: Any,
        opcode: Int,
        payload: ByteArray
    ) {
        val len = payload.size
        val header = ByteArrayOutputStream(10)
        header.write(0x80 or (opcode and 0x0F)) // FIN=1, unmasked server frame
        when {
            len <= 125 -> header.write(len)
            len <= 65535 -> {
                header.write(126)
                header.write((len ushr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(127)
                val longLen = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    header.write(((longLen ushr shift) and 0xFFL).toInt())
                }
            }
        }
        synchronized(writeLock) {
            output.write(header.toByteArray())
            if (payload.isNotEmpty()) {
                output.write(payload)
            }
            output.flush()
        }
    }

    private fun computeWebSocketAccept(key: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((key + WS_GUID).toByteArray(Charsets.ISO_8859_1))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    private fun normalizeRequestTarget(rawTarget: String): String {
        if (rawTarget.startsWith("/")) return rawTarget
        val uri = runCatching { Uri.parse(rawTarget) }.getOrNull() ?: return "/"
        val path = uri.encodedPath?.takeIf { it.isNotBlank() } ?: "/"
        val query = uri.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" } ?: ""
        return "$path$query"
    }

    private fun rewriteLocalOriginToUpstream(value: String): String {
        return value.replace(localOrigin, upstreamOrigin, ignoreCase = true)
    }

    private fun rewriteUpstreamLocationToLocal(location: String): String {
        if (location.startsWith(upstreamOrigin, ignoreCase = true)) {
            return localOrigin + location.substring(upstreamOrigin.length)
        }
        val httpOrigin = "http://$upstreamHost"
        if (location.startsWith(httpOrigin, ignoreCase = true)) {
            return localOrigin + location.substring(httpOrigin.length)
        }
        return location
    }

    private fun rewriteSetCookieForLocal(cookie: String): String {
        val parts = cookie.split(';')
        val kept = mutableListOf<String>()
        for ((index, rawPart) in parts.withIndex()) {
            val part = rawPart.trim()
            if (index == 0) {
                kept.add(part)
                continue
            }
            val lower = part.lowercase(Locale.US)
            when {
                lower == "secure" -> continue
                lower.startsWith("domain=") -> continue
                lower == "samesite=none" -> kept.add("SameSite=Lax")
                else -> kept.add(part)
            }
        }
        return kept.joinToString("; ")
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString("ISO-8859-1")
    }

    private fun readExactBytes(input: BufferedInputStream, length: Long): ByteArray {
        val safeLen = length.coerceAtMost(MAX_HTTP_BODY_BYTES).toInt()
        val out = ByteArray(safeLen)
        var offset = 0
        while (offset < safeLen) {
            val read = input.read(out, offset, safeLen - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == safeLen) out else out.copyOf(offset)
    }

    private fun readChunkedBody(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            val hex = sizeLine.substringBefore(';').trim()
            val chunkSize = hex.toIntOrNull(16) ?: break
            if (chunkSize <= 0) {
                // Consume trailing headers until empty line
                while (true) {
                    val trailer = readAsciiLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            val chunk = readExactBytes(input, chunkSize.toLong())
            out.write(chunk)
            readAsciiLine(input) // consume trailing CRLF
            if (out.size() > MAX_HTTP_BODY_BYTES) break
        }
        return out.toByteArray()
    }

    private fun writeSimpleError(output: OutputStream, code: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        runCatching {
            output.write(header.toByteArray(Charsets.ISO_8859_1))
            output.write(bytes)
            output.flush()
        }
    }

    private fun defaultStatusText(code: Int): String = when (code) {
        200 -> "OK"
        201 -> "Created"
        204 -> "No Content"
        301 -> "Moved Permanently"
        302 -> "Found"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        502 -> "Bad Gateway"
        else -> "OK"
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { serverSocket.close() }
        activeWebSockets.forEach { runCatching { it.cancel() } }
        activeWebSockets.clear()
        activeSockets.forEach { runCatching { it.close() } }
        activeSockets.clear()
        acceptExecutor.shutdownNow()
        workerExecutor.shutdownNow()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    companion object {
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_HTTP_BODY_BYTES = 16L * 1024L * 1024L
        private const val MAX_WS_FRAME_BYTES = 16L * 1024L * 1024L
        private val CRLF = "\r\n".toByteArray(Charsets.ISO_8859_1)
        private val FINAL_CHUNK = "0\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        private val METHODS_REQUIRING_BODY = setOf("POST", "PUT", "PATCH")

        private val HOP_BY_HOP_REQ_HEADERS = setOf(
            "host",
            "connection",
            "keep-alive",
            "proxy-connection",
            "transfer-encoding",
            "upgrade",
            "accept-encoding",
            "content-length"
        )

        private val SKIPPED_RESP_HEADERS = setOf(
            "transfer-encoding",
            "connection",
            "keep-alive",
            "content-encoding",
            "content-length",
            "strict-transport-security",
            "content-security-policy",
            "content-security-policy-report-only"
        )
    }
}
