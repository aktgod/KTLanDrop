package com.ktlandrop.companion.phoneshare

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

class PhoneHttpServer(
    private val context: Context,
    private val port: Int,
    private val entryToken: String,
    private val onUserActivity: () -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val validSessions = ConcurrentHashMap.newKeySet<String>()
    private val downloadSlots = Semaphore(2)
    private val activeTransfers = AtomicInteger(0)

    @Volatile
    private var running = false

    val activeDownloadCount: Int
        get() = activeTransfers.get()

    fun start() {
        if (running) return
        val ss = ServerSocket(port)
        ss.reuseAddress = true
        serverSocket = ss
        running = true
        executor = Executors.newFixedThreadPool(6)
        Thread({
            while (running) {
                val sock = try {
                    ss.accept()
                } catch (_: Throwable) {
                    break
                }
                if (!running) {
                    runCatching { sock.close() }
                    break
                }
                activeSockets.add(sock)
                executor?.execute {
                    try {
                        handleClient(sock)
                    } finally {
                        activeSockets.remove(sock)
                        runCatching { sock.close() }
                    }
                }
            }
        }, "PhoneHttpServer-Accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        running = false
        validSessions.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        for (sock in activeSockets) {
            runCatching { sock.close() }
        }
        activeSockets.clear()
        executor?.shutdownNow()
        executor = null
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = 15000
        val input = socket.getInputStream()
        val output = socket.getOutputStream()

        val headerBytes = readHeaders(input) ?: return
        val headerText = String(headerBytes, Charsets.UTF_8)
        val lines = headerText.split("\r\n")
        if (lines.isEmpty()) return
        val reqParts = lines[0].split(" ")
        if (reqParts.size < 2) return
        val method = reqParts[0].uppercase(Locale.US)
        val rawTarget = reqParts[1]

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                val k = lines[i].substring(0, idx).trim().lowercase(Locale.US)
                val v = lines[i].substring(idx + 1).trim()
                headers[k] = v
            }
        }

        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val query = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

        onUserActivity()

        if (method == "GET" && path == "/") {
            sendText(output, 200, "OK", "text/html; charset=utf-8", PhoneWebUi.HTML)
            return
        }

        if (method == "POST" && path == "/api/auth") {
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength <= 0 || contentLength > 4096) {
                sendJson(output, 400, "Bad Request", """{"ok":false,"error":"invalid_body"}""")
                return
            }
            val bodyBytes = readFixedBytes(input, contentLength) ?: return
            val token = runCatching {
                JSONObject(String(bodyBytes, Charsets.UTF_8)).optString("token")
            }.getOrDefault("")
            if (token != entryToken) {
                sendJson(output, 401, "Unauthorized", """{"ok":false,"error":"invalid_token"}""")
                return
            }
            val sid = generateSessionCookie()
            validSessions.add(sid)
            sendJson(
                output,
                200,
                "OK",
                """{"ok":true}""",
                extraHeaders = "Set-Cookie: kt_phone_sid=$sid; HttpOnly; SameSite=Strict; Path=/\r\n"
            )
            return
        }

        // All API endpoints below require valid session cookie
        val cookieSid = extractCookie(headers["cookie"], "kt_phone_sid")
        if (cookieSid == null || !validSessions.contains(cookieSid)) {
            sendJson(output, 401, "Unauthorized", """{"ok":false,"error":"unauthorized"}""")
            return
        }

        when {
            method == "GET" && path == "/api/albums" -> handleAlbums(output)
            method == "GET" && path == "/api/media" -> handleMedia(output, query)
            method == "GET" && path == "/api/thumbnail" -> handleThumbnail(output, query["id"].orEmpty())
            (method == "GET" || method == "HEAD") && path == "/api/download" -> {
                handleDownload(output, query["id"].orEmpty(), query["dl"] == "1", method == "HEAD", headers["range"])
            }
            else -> sendJson(output, 404, "Not Found", """{"ok":false,"error":"not_found"}""")
        }
    }

    private fun handleAlbums(output: OutputStream) {
        val albumsArr = JSONArray()
        fun collect(uri: Uri, category: String) {
            val counts = LinkedHashMap<String, Pair<String, Int>>()
            val projection = arrayOf(
                MediaStore.MediaColumns.BUCKET_ID,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME
            )
            runCatching {
                context.contentResolver.query(
                    uri,
                    projection,
                    "${MediaStore.MediaColumns.IS_PENDING} = 0",
                    null,
                    null
                )?.use { c ->
                    val idIdx = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
                    val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                    while (c.moveToNext()) {
                        val bId = if (idIdx >= 0) c.getString(idIdx).orEmpty() else ""
                        val bName = if (nameIdx >= 0) c.getString(nameIdx).orEmpty().ifBlank { "默认" } else "默认"
                        val prev = counts[bId]
                        counts[bId] = bName to ((prev?.second ?: 0) + 1)
                    }
                }
            }
            counts.entries.sortedByDescending { it.value.second }.forEach { (bId, pair) ->
                albumsArr.put(
                    JSONObject().apply {
                        put("category", category)
                        put("bucketId", bId)
                        put("name", pair.first)
                        put("count", pair.second)
                    }
                )
            }
        }
        collect(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "photo")
        collect(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video")
        collect(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "music")

        val resp = JSONObject().apply {
            put("ok", true)
            put("deviceName", Build.MODEL ?: "Android")
            put("albums", albumsArr)
        }.toString()
        sendJson(output, 200, "OK", resp)
    }

    private fun handleMedia(output: OutputStream, query: Map<String, String>) {
        val category = query["category"].orEmpty().ifBlank { "photo" }
        val bucketId = query["bucketId"].orEmpty()
        val offset = (query["offset"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val limit = (query["limit"]?.toIntOrNull() ?: 60).coerceIn(1, 100)

        val uri = when (category) {
            "photo" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "music" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> {
                sendJson(output, 400, "Bad Request", """{"ok":false,"error":"invalid_category"}""")
                return
            }
        }

        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        val selBuilder = StringBuilder("${MediaStore.MediaColumns.IS_PENDING} = 0")
        val selArgs = mutableListOf<String>()
        if (bucketId.isNotBlank()) {
            selBuilder.append(" AND ${MediaStore.MediaColumns.BUCKET_ID} = ?")
            selArgs.add(bucketId)
        }

        val itemsArr = JSONArray()
        var hasMore = false
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        runCatching {
            context.contentResolver.query(
                uri,
                projection,
                selBuilder.toString(),
                if (selArgs.isEmpty()) null else selArgs.toTypedArray(),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val modIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)

                if (c.moveToPosition(offset)) {
                    var count = 0
                    do {
                        if (count >= limit) {
                            hasMore = true
                            break
                        }
                        val id = c.getLong(idIdx)
                        val name = c.getString(nameIdx).orEmpty().ifBlank { "${category}_$id" }
                        val size = c.getLong(sizeIdx)
                        val modSec = c.getLong(modIdx)
                        itemsArr.put(
                            JSONObject().apply {
                                put("id", "$category:$id")
                                put("category", category)
                                put("name", name)
                                put("size", size)
                                put("date", if (modSec > 0L) dateFmt.format(Date(modSec * 1000L)) else "")
                            }
                        )
                        count++
                    } while (c.moveToNext())
                }
            }
        }

        val resp = JSONObject().apply {
            put("ok", true)
            put("items", itemsArr)
            put("hasMore", hasMore)
        }.toString()
        sendJson(output, 200, "OK", resp)
    }

    private fun handleThumbnail(output: OutputStream, idToken: String) {
        val resolved = resolveMediaId(idToken)
        if (resolved == null) {
            sendJson(output, 404, "Not Found", """{"ok":false}""")
            return
        }
        val jpegBytes = runCatching {
            val bmp = context.contentResolver.loadThumbnail(resolved.uri, Size(360, 360), null)
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, baos)
            bmp.recycle()
            baos.toByteArray()
        }.getOrNull()

        if (jpegBytes == null) {
            sendJson(output, 404, "Not Found", """{"ok":false}""")
            return
        }
        writeHeaders(output, 200, "OK", "image/jpeg", jpegBytes.size.toLong(), "Cache-Control: private, max-age=300\r\n")
        output.write(jpegBytes)
        output.flush()
    }

    private fun handleDownload(
        output: OutputStream,
        idToken: String,
        asAttachment: Boolean,
        headOnly: Boolean,
        rangeHeader: String?
    ) {
        val resolved = resolveMediaId(idToken)
        if (resolved == null) {
            sendJson(output, 404, "Not Found", """{"ok":false,"error":"not_found"}""")
            return
        }

        val meta = queryMediaMeta(resolved.uri) ?: run {
            sendJson(output, 404, "Not Found", """{"ok":false,"error":"not_found"}""")
            return
        }

        if (!downloadSlots.tryAcquire()) {
            sendJson(output, 503, "Service Unavailable", """{"ok":false,"error":"busy"}""")
            return
        }
        activeTransfers.incrementAndGet()
        try {
            val disp = if (asAttachment) {
                val enc = URLEncoder.encode(meta.name, "UTF-8").replace("+", "%20")
                "Content-Disposition: attachment; filename*=UTF-8''$enc\r\n"
            } else ""

            val pfd = context.contentResolver.openFileDescriptor(resolved.uri, "r")
            if (pfd == null) {
                sendJson(output, 404, "Not Found", """{"ok":false}""")
                return
            }
            pfd.use { fd ->
                FileInputStream(fd.fileDescriptor).use { fis ->
                    val totalLen = meta.size.takeIf { it >= 0L } ?: runCatching { fis.channel.size() }.getOrDefault(0L)
                    val parsedRange = parseSingleRange(rangeHeader, totalLen)
                    val canSeek = parsedRange != null && runCatching {
                        fis.channel.position(parsedRange.first)
                        true
                    }.getOrDefault(false)

                    if (parsedRange != null && canSeek) {
                        val start = parsedRange.first
                        val end = parsedRange.second
                        val partLen = end - start + 1
                        val extra = "Accept-Ranges: bytes\r\nContent-Range: bytes $start-$end/$totalLen\r\n$disp"
                        writeHeaders(output, 206, "Partial Content", meta.mimeType, partLen, extra)
                        if (!headOnly) {
                            streamBytes(fis, output, partLen)
                        }
                    } else {
                        val extra = "Accept-Ranges: bytes\r\n$disp"
                        writeHeaders(output, 200, "OK", meta.mimeType, totalLen, extra)
                        if (!headOnly) {
                            streamBytes(fis, output, totalLen)
                        }
                    }
                }
            }
        } finally {
            activeTransfers.decrementAndGet()
            downloadSlots.release()
        }
    }

    private fun streamBytes(input: InputStream, output: OutputStream, maxBytes: Long) {
        val buf = ByteArray(128 * 1024)
        var remaining = maxBytes
        var lastTouch = SystemClock.elapsedRealtime()
        while (remaining > 0L && running) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = input.read(buf, 0, toRead)
            if (read <= 0) break
            output.write(buf, 0, read)
            remaining -= read
            val now = SystemClock.elapsedRealtime()
            if (now - lastTouch >= 5000L) {
                lastTouch = now
                onUserActivity()
            }
        }
        output.flush()
    }

    private data class ResolvedMedia(val category: String, val uri: Uri)
    private data class MediaMeta(val name: String, val size: Long, val mimeType: String)

    private fun resolveMediaId(idToken: String): ResolvedMedia? {
        val parts = idToken.split(":")
        if (parts.size != 2) return null
        val id = parts[1].toLongOrNull() ?: return null
        if (id < 0L) return null
        val base = when (parts[0]) {
            "photo" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "music" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> return null
        }
        return ResolvedMedia(parts[0], ContentUris.withAppendedId(base, id))
    }

    private fun queryMediaMeta(uri: Uri): MediaMeta? {
        val proj = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE
        )
        return runCatching {
            context.contentResolver.query(uri, proj, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val name = c.getString(0).orEmpty().ifBlank { "file.bin" }
                val size = c.getLong(1)
                val mime = c.getString(2).orEmpty().ifBlank { "application/octet-stream" }
                MediaMeta(name, size, mime)
            }
        }.getOrNull()
    }

    private fun parseSingleRange(header: String?, total: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || total <= 0L) return null
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes=") || trimmed.contains(",")) return null
        val spec = trimmed.removePrefix("bytes=")
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()
        val start: Long
        val end: Long
        if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            start = (total - suffix).coerceAtLeast(0L)
            end = total - 1L
        } else {
            start = startStr.toLongOrNull() ?: return null
            end = if (endStr.isEmpty()) total - 1L else (endStr.toLongOrNull() ?: return null)
        }
        if (start < 0L || start >= total || end < start) return null
        return start to minOf(end, total - 1L)
    }

    private fun readHeaders(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (out.size() < 16384) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) {
                val all = out.toByteArray()
                return all.copyOf(all.size - 4)
            }
        }
        return null
    }

    private fun readFixedBytes(input: InputStream, length: Int): ByteArray? {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buf, offset, length - offset)
            if (read <= 0) return null
            offset += read
        }
        return buf
    }

    private fun parseQuery(raw: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            val v = if (idx >= 0) pair.substring(idx + 1) else ""
            runCatching {
                map[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
            }
        }
        return map
    }

    private fun extractCookie(cookieHeader: String?, name: String): String? {
        if (cookieHeader.isNullOrBlank()) return null
        for (part in cookieHeader.split(';')) {
            val trimmed = part.trim()
            if (trimmed.startsWith("$name=")) {
                return trimmed.substring(name.length + 1)
            }
        }
        return null
    }

    private fun generateSessionCookie(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sendText(output: OutputStream, code: Int, status: String, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        writeHeaders(output, code, status, contentType, bytes.size.toLong(), "Cache-Control: no-store\r\n")
        output.write(bytes)
        output.flush()
    }

    private fun sendJson(
        output: OutputStream,
        code: Int,
        status: String,
        body: String,
        extraHeaders: String = ""
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        writeHeaders(output, code, status, "application/json; charset=utf-8", bytes.size.toLong(), "Cache-Control: no-store\r\n$extraHeaders")
        output.write(bytes)
        output.flush()
    }

    private fun writeHeaders(
        output: OutputStream,
        code: Int,
        status: String,
        contentType: String,
        contentLength: Long,
        extraHeaders: String
    ) {
        val header = "HTTP/1.1 $code $status\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: $contentLength\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            extraHeaders +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.US_ASCII))
    }
}
