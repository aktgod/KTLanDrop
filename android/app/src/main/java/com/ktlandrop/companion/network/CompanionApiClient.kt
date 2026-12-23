package com.ktlandrop.companion.network

import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.data.ConnectionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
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

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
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
        val req = Request.Builder()
            .url("${endpoint.trimEnd('/')}/api/companion/info")
            .get()
            .build()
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
            val encodedId = URLEncoder.encode(uploadId, "UTF-8")
            val req = Request.Builder()
                .url("${endpoint.trimEnd('/')}/api/companion/uploads/status?uploadId=$encodedId")
                .get()
                .build()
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
        length: Int
    ): ChunkResult = withContext(Dispatchers.IO) {
        val encodedId = URLEncoder.encode(uploadId, "UTF-8")
        val bodyReq = bytes.toRequestBody(octetMediaType, 0, length)
        val req = Request.Builder()
            .url("${endpoint.trimEnd('/')}/api/companion/uploads/chunk?uploadId=$encodedId&offset=$offset")
            .put(bodyReq)
            .build()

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
