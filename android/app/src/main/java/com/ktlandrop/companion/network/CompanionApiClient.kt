package com.ktlandrop.companion.network

import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.data.ConnectionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class CompanionInfo(
    val endpoint: String,
    val isTailscale: Boolean,
    val protocolVersion: Int,
    val pcId: String,
    val pcName: String,
    val libraryId: String,
    val receiveConfigured: Boolean,
    val receiveRootName: String,
    val chunkSizeBytes: Int,
    val maxFileSizeBytes: Long
)

data class PhoneLinkResult(
    val active: Boolean,
    val expiresInSeconds: Int,
    val observedIp: String
)

data class PcFileItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val recycleRevision: String = ""
)

data class PcFileListResult(
    val dir: String,
    val items: List<PcFileItem>,
    val recycleAuthorized: Boolean
)

data class PcQuickShareItem(
    val id: String,
    val name: String,
    val size: Long
)

data class ChatMessageItem(
    val id: Long,
    val sender: String,
    val text: String,
    val time: String
)

data class ChatMessagesResult(
    val session: String,
    val reset: Boolean,
    val messages: List<ChatMessageItem>
)

data class ComicChapter(
    val name: String,
    val path: String,
    val type: String
)

data class ComicInfoResult(
    val series: String,
    val current: String,
    val currentName: String,
    val chapters: List<ComicChapter>,
    val pageUrls: List<String>,
    val pageAspects: List<Float?>
)

data class ComicProgressResult(
    val series: String,
    val found: Boolean,
    val path: String,
    val page: Int,
    val mode: String
)

data class ShelfBook(
    val series: String, val title: String, val path: String, val chapter: String, val cover: String,
    val read: Boolean, val last: Long, val page: Int, val total: Int, val favorite: Boolean
)
data class ComicRecyclePlan(val item: PcFileItem, val chapters: Int, val files: Int, val authorized: Boolean)
data class ComicShelf(val books: List<ShelfBook>, val partial: Boolean)

sealed class InitUploadResult {
    data class Duplicate(val libraryId: String, val relativePath: String) : InitUploadResult()
    data class Uploading(
        val uploadId: String,
        val libraryId: String,
        val receivedBytes: Long,
        val chunkSizeBytes: Int
    ) : InitUploadResult()
}

data class UploadStatusResult(
    val uploadId: String,
    val libraryId: String,
    val status: String,
    val receivedBytes: Long,
    val size: Long,
    val chunkSizeBytes: Int
)

sealed class ChunkResult {
    data class Ok(val receivedBytes: Long, val size: Long) : ChunkResult()
    data class OffsetMismatch(val receivedBytes: Long) : ChunkResult()
}

data class CompleteResult(
    val status: String,
    val uploadId: String,
    val libraryId: String,
    val relativePath: String
)

class CompanionApiException(
    val httpCode: Int,
    val errorCode: String,
    override val message: String,
    val receivedBytes: Long? = null
) : IOException(message)

private class ProgressByteArrayRequestBody(
    private val mediaType: MediaType,
    private val data: ByteArray,
    private val byteCount: Int,
    private val onBytesWritten: ((Int) -> Unit)?
) : RequestBody() {
    override fun contentType(): MediaType = mediaType
    override fun contentLength(): Long = byteCount.toLong()

    override fun writeTo(sink: BufferedSink) {
        val step = 64 * 1024
        var pos = 0
        while (pos < byteCount) {
            val toWrite = minOf(step, byteCount - pos)
            sink.write(data, pos, toWrite)
            pos += toWrite
            onBytesWritten?.invoke(toWrite)
        }
    }
}

class CompanionApiClient {

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .writeTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    private val transferClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val completeClient = transferClient.newBuilder()
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val textMediaType = "text/plain; charset=utf-8".toMediaType()
    private val octetMediaType = "application/octet-stream".toMediaType()

    suspend fun resolveEndpoint(settings: CompanionSettings): CompanionInfo = withContext(Dispatchers.IO) {
        val candidates = buildList {
            when (settings.connectionMode) {
                ConnectionMode.AUTO_LAN_FIRST -> {
                    if (settings.lanEndpoint.isNotBlank()) add(settings.lanEndpoint to false)
                    if (settings.tailscaleEndpoint.isNotBlank()) add(settings.tailscaleEndpoint to true)
                }
                ConnectionMode.LAN_ONLY -> {
                    if (settings.lanEndpoint.isNotBlank()) add(settings.lanEndpoint to false)
                }
                ConnectionMode.TAILSCALE_ONLY -> {
                    if (settings.tailscaleEndpoint.isNotBlank()) add(settings.tailscaleEndpoint to true)
                }
            }
        }

        if (candidates.isEmpty()) {
            throw IOException("尚未配置电脑地址，请先到「设置」填写局域网或 Tailscale 地址")
        }

        var lastError: Throwable? = null
        for ((endpoint, isTailscale) in candidates) {
            try {
                return@withContext fetchInfo(endpoint, isTailscale, probeClient)
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw IOException("无法连接电脑：${lastError?.message ?: "请检查 KTLanDrop 是否已启动"}", lastError)
    }

    suspend fun fetchInfo(
        endpoint: String,
        isTailscale: Boolean = false,
        client: OkHttpClient = transferClient
    ): CompanionInfo = withContext(Dispatchers.IO) {
        val url = "${endpoint.trimEnd('/')}/api/companion/info".toHttpUrl()
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                throw toApiException(resp.code, json, body)
            }
            CompanionInfo(
                endpoint = endpoint.trimEnd('/'),
                isTailscale = isTailscale,
                protocolVersion = json.optInt("protocolVersion", 1),
                pcId = json.optString("pcId"),
                pcName = json.optString("pcName", "PC"),
                libraryId = json.optString("libraryId"),
                receiveConfigured = json.optBoolean("receiveConfigured", false),
                receiveRootName = json.optString("receiveRootName"),
                chunkSizeBytes = json.optInt("chunkSizeBytes", 4 * 1024 * 1024),
                maxFileSizeBytes = json.optLong("maxFileSizeBytes", 1099511627776L)
            )
        }
    }

    suspend fun initUpload(
        endpoint: String,
        fileName: String,
        category: String,
        size: Long,
        sha256: String,
        takenAtMs: Long,
        clientKey: String
    ): InitUploadResult = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("fileName", fileName)
            put("category", category)
            put("size", size)
            put("sha256", sha256)
            put("takenAtMs", takenAtMs)
            put("clientKey", clientKey)
        }.toString()

        val req = Request.Builder()
            .url("${endpoint.trimEnd('/')}/api/companion/uploads/init")
            .post(payload.toByteArray(Charsets.UTF_8).toRequestBody(jsonMediaType))
            .build()

        transferClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                throw toApiException(resp.code, json, body)
            }
            when (json.optString("status")) {
                "duplicate" -> InitUploadResult.Duplicate(
                    libraryId = json.optString("libraryId"),
                    relativePath = json.optString("relativePath")
                )
                else -> InitUploadResult.Uploading(
                    uploadId = json.optString("uploadId"),
                    libraryId = json.optString("libraryId"),
                    receivedBytes = json.optLong("receivedBytes", 0L),
                    chunkSizeBytes = json.optInt("chunkSizeBytes", 4 * 1024 * 1024)
                )
            }
        }
    }

    suspend fun getUploadStatus(endpoint: String, uploadId: String): UploadStatusResult =
        withContext(Dispatchers.IO) {
            val url = "${endpoint.trimEnd('/')}/api/companion/uploads/status".toHttpUrl()
                .newBuilder()
                .addQueryParameter("uploadId", uploadId)
                .build()
            val req = Request.Builder().url(url).get().build()
            transferClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val json = parseJsonOrThrow(resp.code, body)
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    throw toApiException(resp.code, json, body)
                }
                UploadStatusResult(
                    uploadId = json.optString("uploadId"),
                    libraryId = json.optString("libraryId"),
                    status = json.optString("status"),
                    receivedBytes = json.optLong("receivedBytes", 0L),
                    size = json.optLong("size", 0L),
                    chunkSizeBytes = json.optInt("chunkSizeBytes", 4 * 1024 * 1024)
                )
            }
        }

    suspend fun uploadChunk(
        endpoint: String,
        uploadId: String,
        offset: Long,
        bytes: ByteArray,
        length: Int,
        onBytesWritten: ((Int) -> Unit)? = null
    ): ChunkResult = withContext(Dispatchers.IO) {
        val url = "${endpoint.trimEnd('/')}/api/companion/uploads/chunk".toHttpUrl()
            .newBuilder()
            .addQueryParameter("uploadId", uploadId)
            .addQueryParameter("offset", offset.toString())
            .build()
        val bodyReq = ProgressByteArrayRequestBody(octetMediaType, bytes, length, onBytesWritten)
        val req = Request.Builder().url(url).put(bodyReq).build()

        transferClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (resp.code == 409 && json.optString("code") == "offset_mismatch") {
                return@withContext ChunkResult.OffsetMismatch(json.optLong("receivedBytes", 0L))
            }
            if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                throw toApiException(resp.code, json, body)
            }
            ChunkResult.Ok(
                receivedBytes = json.optLong("receivedBytes", offset + length),
                size = json.optLong("size", 0L)
            )
        }
    }

    suspend fun completeUpload(endpoint: String, uploadId: String): CompleteResult =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("uploadId", uploadId).toString()
            val req = Request.Builder()
                .url("${endpoint.trimEnd('/')}/api/companion/uploads/complete")
                .post(payload.toByteArray(Charsets.UTF_8).toRequestBody(jsonMediaType))
                .build()

            completeClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val json = parseJsonOrThrow(resp.code, body)
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    throw toApiException(resp.code, json, body)
                }
                CompleteResult(
                    status = json.optString("status", "completed"),
                    uploadId = json.optString("uploadId", uploadId),
                    libraryId = json.optString("libraryId"),
                    relativePath = json.optString("relativePath")
                )
            }
        }

    suspend fun registerPhoneLink(
        endpoint: String,
        sessionId: String,
        phoneName: String,
        port: Int,
        token: String
    ): PhoneLinkResult = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("sessionId", sessionId)
            put("phoneName", phoneName)
            put("port", port)
            put("token", token)
            put("active", true)
        }.toString()

        val req = Request.Builder()
            .url("${endpoint.trimEnd('/')}/api/companion/phone-link")
            .post(payload.toByteArray(Charsets.UTF_8).toRequestBody(jsonMediaType))
            .build()

        probeClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                throw toApiException(resp.code, json, body)
            }
            PhoneLinkResult(
                active = json.optBoolean("active", true),
                expiresInSeconds = json.optInt("expiresInSeconds", 60),
                observedIp = json.optString("observedIp")
            )
        }
    }

    suspend fun unregisterPhoneLink(endpoint: String, sessionId: String) = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("sessionId", sessionId)
            put("active", false)
        }.toString()
        val req = Request.Builder()
            .url("${endpoint.trimEnd('/')}/api/companion/phone-link")
            .post(payload.toByteArray(Charsets.UTF_8).toRequestBody(jsonMediaType))
            .build()
        runCatching { probeClient.newCall(req).execute().use { } }
    }

    private val recycleClient = transferClient.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

    suspend fun previewComicRecycle(endpoint: String, book: ShelfBook): ComicRecyclePlan = withContext(Dispatchers.IO) {
        val url = "${endpoint.trimEnd('/')}/api/comic/recycle-preview".toHttpUrl()
            .newBuilder().addQueryParameter("series", book.series).build()
        recycleClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.code != 404) { "请先更新电脑端 KTLanDrop" }
            check(response.isSuccessful) { "无法确认单本漫画范围。合集、混合目录和历史记录不能整组回收，请刷新书架后选择具体作品。" }
            val json = JSONObject(response.body!!.string())
            ComicRecyclePlan(
                PcFileItem(book.title, book.series, true, json.getLong("size"), json.getString("revision")),
                json.getInt("chapters"), json.getInt("files"), RecycleIdentity.matches(json.optString("recycleKeyId"))
            )
        }
    }

    suspend fun recyclePcFile(endpoint: String, item: PcFileItem, code: String, comic: Boolean = false) = withContext(Dispatchers.IO) {
        require(item.isDir == comic && item.recycleRevision.isNotEmpty())
        val base = "${endpoint.trimEnd('/')}/api/companion/recycle"
        if (code.isNotEmpty()) {
            val pairing = okhttp3.FormBody.Builder().add("modulus", RecycleIdentity.publicKey()).build()
            val pair = Request.Builder().url("$base/pair").header("X-KT-Recycle-Code", code).post(pairing).build()
            recycleClient.newCall(pair).execute().use { response ->
                check(response.code == 200 && JSONObject(response.body!!.string()).optBoolean("ok")) {
                    if (response.code == 403) "配对码错误或已失效，请在电脑托盘重新获取" else "配对失败，请检查电脑端版本和授权"
                }
            }
        }
        val challenge = Request.Builder().url("$base/challenge").post(okhttp3.FormBody.Builder().build()).build()
        val nonce = recycleClient.newCall(challenge).execute().use { response ->
            check(response.code == 200) { "获取回收授权失败，请刷新目录重试" }
            JSONObject(response.body!!.string()).getString("nonce")
        }
        val body = okhttp3.FormBody.Builder().add("path", item.path)
            .add("revision", item.recycleRevision).add("nonce", nonce)
            .add("signature", RecycleIdentity.sign(nonce, item, comic)).build()
        val request = Request.Builder().url(if (comic) "$base/comic" else base).post(body).build()
        recycleClient.newCall(request).execute().use { response ->
            when (response.code) {
                200 -> check(JSONObject(response.body!!.string()).optBoolean("ok"))
                403 -> error("授权已失效，请刷新目录并重新配对")
                409 -> error(if (comic) "漫画目录已变化，请刷新书架后重新确认" else "文件已变化或不允许回收，请刷新目录")
                423 -> error("电脑正在处理其他文件，请稍后再试")
                else -> error("电脑未确认回收，请检查文件占用和回收站")
            }
        }
    }

    suspend fun listPcFiles(endpoint: String, dir: String): PcFileListResult = withContext(Dispatchers.IO) {
        val url = "${endpoint.trimEnd('/')}/api/files".toHttpUrl()
            .newBuilder()
            .addQueryParameter("dir", dir)
            .build()
        val req = Request.Builder().url(url).get().build()
        transferClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful) {
                throw toApiException(resp.code, json, body)
            }
            val arr = json.optJSONArray("items")
            val items = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        add(
                            PcFileItem(
                                name = obj.optString("name"),
                                path = obj.optString("path"),
                                isDir = obj.optBoolean("isDir", false),
                                size = obj.optLong("size", 0L),
                                recycleRevision = obj.optString("recycleRevision")
                            )
                        )
                    }
                }
            }
            PcFileListResult(dir = json.optString("dir"), items = items,
                recycleAuthorized = RecycleIdentity.matches(json.optString("recycleKeyId")))
        }
    }

    suspend fun listPcQuickShares(endpoint: String): List<PcQuickShareItem> = withContext(Dispatchers.IO) {
        val url = "${endpoint.trimEnd('/')}/api/quick-shares".toHttpUrl()
        val req = Request.Builder().url(url).get().build()
        transferClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful) {
                throw toApiException(resp.code, json, body)
            }
            val arr = json.optJSONArray("items")
            buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        add(
                            PcQuickShareItem(
                                id = obj.optString("id"),
                                name = obj.optString("name"),
                                size = obj.optLong("size", 0L)
                            )
                        )
                    }
                }
            }
        }
    }

    fun downloadCall(endpoint: String, key: String, isQuickShare: Boolean, offset: Long, digest: String?): okhttp3.Call {
        val url = if (isQuickShare) {
            "${endpoint.trimEnd('/')}/api/quick-download".toHttpUrl()
                .newBuilder()
                .addQueryParameter("id", key)
                .addQueryParameter("dl", "1")
                .build()
        } else {
            "${endpoint.trimEnd('/')}/api/download".toHttpUrl()
                .newBuilder()
                .addQueryParameter("path", key)
                .addQueryParameter("dl", "1")
                .build()
        }
        val req = Request.Builder().url(url).header("Accept-Encoding", "identity")
        if (offset > 0 && digest != null) {
            req.header("Range", "bytes=$offset-").header("X-KT-Prefix-SHA256", digest)
        }
        return (if (offset > 0) completeClient else downloadClient).newCall(req.get().build())
    }

    suspend fun getMessages(
        endpoint: String,
        since: Long,
        session: String
    ): ChatMessagesResult = withContext(Dispatchers.IO) {
        val url = "${endpoint.trimEnd('/')}/api/messages".toHttpUrl()
            .newBuilder()
            .addQueryParameter("since", since.toString())
            .addQueryParameter("session", session)
            .build()
        val req = Request.Builder().url(url).get().build()
        probeClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful) {
                throw toApiException(resp.code, json, body)
            }
            val arr = json.optJSONArray("messages")
            val list = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        add(
                            ChatMessageItem(
                                id = obj.optLong("id", 0L),
                                sender = obj.optString("sender"),
                                text = obj.optString("text"),
                                time = obj.optString("time")
                            )
                        )
                    }
                }
            }
            ChatMessagesResult(
                session = json.optString("session"),
                reset = json.optBoolean("reset", false),
                messages = list
            )
        }
    }

    suspend fun sendMessage(endpoint: String, text: String) = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${endpoint.trimEnd('/')}/api/messages")
            .post(text.toByteArray(Charsets.UTF_8).toRequestBody(textMediaType))
            .build()
        probeClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                throw toApiException(resp.code, json, body)
            }
        }
    }

    fun buildDownloadUrl(endpoint: String, key: String, isQuickShare: Boolean): String {
        return if (isQuickShare) {
            "${endpoint.trimEnd('/')}/api/quick-download".toHttpUrl()
                .newBuilder()
                .addQueryParameter("id", key)
                .build()
                .toString()
        } else {
            "${endpoint.trimEnd('/')}/api/download".toHttpUrl()
                .newBuilder()
                .addQueryParameter("path", key)
                .build()
                .toString()
        }
    }

    suspend fun getComicInfo(endpoint: String, relPath: String): ComicInfoResult = withContext(Dispatchers.IO) {
        val base = endpoint.trimEnd('/')
        val url = "$base/api/comic/info".toHttpUrl()
            .newBuilder()
            .addQueryParameter("path", relPath)
            .addQueryParameter("sizes", "1")
            .build()
        val req = Request.Builder().url(url).get().build()
        transferClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful || json.has("error")) {
                throw toApiException(resp.code, json, body)
            }
            val chArr = json.optJSONArray("chapters")
            val chapters = buildList {
                if (chArr != null) {
                    for (i in 0 until chArr.length()) {
                        val o = chArr.optJSONObject(i) ?: continue
                        add(ComicChapter(o.optString("name"), o.optString("path"), o.optString("type")))
                    }
                }
            }
            val pArr = json.optJSONArray("pages")
            val pageUrls = buildList {
                if (pArr != null) {
                    for (i in 0 until pArr.length()) {
                        val rel = pArr.optString(i)
                        if (rel.isNotBlank()) add("$base$rel")
                    }
                }
            }
            val sArr = json.optJSONArray("pageSizes")
            val aspects = buildList {
                for (i in pageUrls.indices) {
                    val sz = sArr?.optJSONArray(i)
                    val w = sz?.optInt(0, 0) ?: 0
                    val h = sz?.optInt(1, 0) ?: 0
                    add(if (w > 0 && h > 0) w.toFloat() / h.toFloat() else null)
                }
            }
            ComicInfoResult(
                series = json.optString("series"),
                current = json.optString("current"),
                currentName = json.optString("currentName"),
                chapters = chapters,
                pageUrls = pageUrls,
                pageAspects = aspects
            )
        }
    }

    suspend fun getComicProgress(endpoint: String, series: String): ComicProgressResult = withContext(Dispatchers.IO) {
        val url = "${endpoint.trimEnd('/')}/api/comic/progress".toHttpUrl()
            .newBuilder()
            .addQueryParameter("series", series)
            .build()
        val req = Request.Builder().url(url).get().build()
        probeClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = parseJsonOrThrow(resp.code, body)
            if (!resp.isSuccessful) {
                throw toApiException(resp.code, json, body)
            }
            ComicProgressResult(
                series = json.optString("series", series),
                found = json.optBoolean("found", false),
                path = json.optString("path"),
                page = json.optInt("page", 0), mode = json.optString("mode")
            )
        }
    }

    suspend fun comicShelf(endpoint: String, refresh: Boolean): ComicShelf = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("${endpoint.trimEnd('/')}/api/comic/shelf?refresh=${if (refresh) 1 else 0}").build()
        transferClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) error("请先更新电脑端 KTLanDrop")
            if (!resp.isSuccessful) error("书架加载失败 (${resp.code})")
            val json = JSONObject(resp.body!!.string())
            if (json.optBoolean("unavailable")) error("请在电脑端开启共享目录")
            val items = json.getJSONArray("books")
            ComicShelf(List(items.length()) { i ->
                val b = items.getJSONObject(i)
                ShelfBook(b.getString("series"), b.getString("title"), b.getString("path"),
                    b.getString("chapter"), b.getString("cover"), b.getBoolean("read"),
                    b.getLong("last"), b.getInt("page"), b.getInt("total"), b.getBoolean("favorite"))
            }, json.optBoolean("partial"))
        }
    }

    suspend fun favorite(endpoint: String, book: ShelfBook, value: Boolean) = withContext(Dispatchers.IO) {
        val body = okhttp3.FormBody.Builder().add("series", book.series).add("path", book.path)
            .add("favorite", value.toString()).build()
        val req = Request.Builder().url("${endpoint.trimEnd('/')}/api/comic/favorite").post(body).build()
        transferClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("收藏未保存，请刷新后重试")
        }
    }

    private val progressLock = Mutex()

    suspend fun saveComicProgress(endpoint: String, series: String, chapterPath: String, page: Int,
                                  total: Int, webtoon: Boolean) =
        withContext(Dispatchers.IO) {
            val form = "series=${java.net.URLEncoder.encode(series, "UTF-8")}" +
                "&path=${java.net.URLEncoder.encode(chapterPath, "UTF-8")}" +
                "&page=$page&total=$total&mode=${if (webtoon) "webtoon" else "page"}"
            val req = Request.Builder()
                .url("${endpoint.trimEnd('/')}/api/comic/progress")
                .post(form.toByteArray(Charsets.UTF_8).toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            progressLock.withLock {
                runCatching { probeClient.newCall(req).execute().use { it.isSuccessful } }.getOrDefault(false)
            }
        }

    private fun parseJsonOrThrow(httpCode: Int, body: String): JSONObject {
        return try {
            if (body.isBlank()) JSONObject() else JSONObject(body)
        } catch (_: Throwable) {
            throw CompanionApiException(httpCode, "invalid_json", "服务端返回异常响应 ($httpCode)")
        }
    }

    private fun toApiException(httpCode: Int, json: JSONObject, raw: String): CompanionApiException {
        val code = json.optString("code", "http_$httpCode")
        val msg = json.optString("error").ifBlank { raw.ifBlank { "HTTP $httpCode" } }
        val received = if (json.has("receivedBytes")) json.optLong("receivedBytes") else null
        return CompanionApiException(httpCode, code, msg, received)
    }
}
