package com.mukutist.mflow.engine

import com.mukutist.mflow.nativebridge.MFlowCoreBridge
import com.mukutist.mflow.storage.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class HttpCallResult(
    val statusCode: Int,
    val bodyText: String,
    val parsedJson: kotlinx.serialization.json.JsonElement?,
    val finalUrl: String,
)

data class HttpDownloadResult(
    val statusCode: Int,
    val savedPath: String,
    val bytesWritten: Long,
)

class HttpExecutor(
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun executeRequest(
        method: String,
        url: String,
        headersJson: String,
        bodyText: String,
        timeoutSecs: Long,
        httpsOnly: Boolean,
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    ): HttpCallResult = withContext(Dispatchers.IO) {
        val parsedUrl = validateHttpUrl(url, httpsOnly)
        val headers = parseHeaders(headersJson)
        val verb = method.uppercase().ifBlank { "GET" }
        val boundedClient = client.newBuilder()
            .connectTimeout(timeoutSecs.coerceIn(2L, 120L), TimeUnit.SECONDS)
            .readTimeout(timeoutSecs.coerceIn(2L, 120L), TimeUnit.SECONDS)
            .callTimeout(timeoutSecs.coerceIn(2L, 120L) + 5L, TimeUnit.SECONDS)
            .build()

        val initialBody = if (verb in BODY_METHODS) {
            val contentType = headers["Content-Type"] ?: "application/json; charset=utf-8"
            bodyText.toRequestBody(contentType.toMediaTypeOrNull())
        } else {
            null
        }

        val initialReq = Request.Builder()
            .url(parsedUrl)
            .headers(headers)
            .method(verb, initialBody)
            .build()

        executeWithRedirectGuard(boundedClient, initialReq, httpsOnly).use { response ->
            val rawBytes = readBoundedBytes(response, maxResponseBytes.toLong())
            val text = rawBytes.toString(StandardCharsets.UTF_8)
            val parsedEnv = MFlowCoreBridge.jsonParse(text)
            HttpCallResult(
                statusCode = response.code,
                bodyText = text,
                parsedJson = if (parsedEnv.ok) parsedEnv.result else null,
                finalUrl = response.request.url.toString(),
            )
        }
    }

    suspend fun downloadToWorkspace(
        url: String,
        destRelativePath: String,
        workspace: WorkspaceStorage,
        timeoutSecs: Long,
        httpsOnly: Boolean,
        maxDownloadBytes: Long = DEFAULT_MAX_DOWNLOAD_BYTES,
    ): HttpDownloadResult = withContext(Dispatchers.IO) {
        val parsedUrl = validateHttpUrl(url, httpsOnly)
        val sanitizedName = SafePath.sanitizeFilename(destRelativePath)
        val safePath = SafePath.normalizeRelative(
            if (destRelativePath.contains('/')) {
                destRelativePath.substringBeforeLast('/') + "/" + sanitizedName
            } else {
                sanitizedName
            },
        )
        val boundedClient = client.newBuilder()
            .connectTimeout(timeoutSecs.coerceIn(2L, 120L), TimeUnit.SECONDS)
            .readTimeout(timeoutSecs.coerceIn(2L, 120L), TimeUnit.SECONDS)
            .callTimeout(timeoutSecs.coerceIn(2L, 120L) + 15L, TimeUnit.SECONDS)
            .build()

        val req = Request.Builder().url(parsedUrl).get().build()
        executeWithRedirectGuard(boundedClient, req, httpsOnly).use { response ->
            if (!response.isSuccessful) {
                throw IOException("Download failed with HTTP ${response.code}")
            }
            val bytes = readBoundedBytes(response, maxDownloadBytes)
            val saved = workspace.writeBytes(safePath, bytes, append = false)
            HttpDownloadResult(
                statusCode = response.code,
                savedPath = saved,
                bytesWritten = bytes.size.toLong(),
            )
        }
    }

    suspend fun postMultipartDocument(
        url: String,
        chatId: String,
        caption: String,
        fileName: String,
        fileBytes: ByteArray,
        timeoutSecs: Long,
        httpsOnly: Boolean,
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    ): HttpCallResult = withContext(Dispatchers.IO) {
        val parsedUrl = validateHttpUrl(url, httpsOnly)
        val boundedClient = client.newBuilder()
            .connectTimeout(timeoutSecs.coerceIn(2L, 120L), TimeUnit.SECONDS)
            .readTimeout(timeoutSecs.coerceIn(2L, 120L), TimeUnit.SECONDS)
            .callTimeout(timeoutSecs.coerceIn(2L, 120L) + 15L, TimeUnit.SECONDS)
            .build()

        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
        if (caption.isNotEmpty()) {
            bodyBuilder.addFormDataPart("caption", caption)
        }
        val mediaType = "application/octet-stream".toMediaTypeOrNull()
        bodyBuilder.addFormDataPart("document", fileName, fileBytes.toRequestBody(mediaType))

        val initialReq = Request.Builder()
            .url(parsedUrl)
            .post(bodyBuilder.build())
            .build()

        executeWithRedirectGuard(boundedClient, initialReq, httpsOnly).use { response ->
            val rawBytes = readBoundedBytes(response, maxResponseBytes.toLong())
            val text = rawBytes.toString(StandardCharsets.UTF_8)
            val parsedEnv = MFlowCoreBridge.jsonParse(text)
            HttpCallResult(
                statusCode = response.code,
                bodyText = text,
                parsedJson = if (parsedEnv.ok) parsedEnv.result else null,
                finalUrl = response.request.url.toString(),
            )
        }
    }

    private fun validateHttpUrl(rawUrl: String, httpsOnly: Boolean): okhttp3.HttpUrl {
        val parsed = rawUrl.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid HTTP(S) URL: $rawUrl")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw SecurityException("Unsupported URL scheme: ${parsed.scheme}")
        }
        if (httpsOnly && !parsed.isHttps) {
            throw SecurityException("HTTPS-only policy blocked non-HTTPS URL.")
        }
        return parsed
    }

    private fun parseHeaders(raw: String): Headers {
        val builder = Headers.Builder()
        if (raw.isBlank() || raw.trim() == "{}") return builder.build()
        val parsed = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
            ?: return builder.build()
        for ((key, value) in parsed) {
            if (key.isNotBlank()) {
                val str = value.jsonPrimitive.content
                builder.add(key.trim(), str)
            }
        }
        return builder.build()
    }

    private fun executeWithRedirectGuard(
        boundedClient: OkHttpClient,
        initialRequest: Request,
        httpsOnly: Boolean,
    ): Response {
        var current = initialRequest
        var hops = 0
        while (true) {
            val response = boundedClient.newCall(current).execute()
            if (response.code !in REDIRECT_CODES || hops >= MAX_REDIRECTS) {
                return response
            }
            val location = response.header("Location") ?: return response
            val nextUrl = current.url.resolve(location) ?: run {
                response.close()
                throw IOException("Malformed redirect location: $location")
            }
            if ((httpsOnly || current.url.isHttps) && current.url.isHttps && !nextUrl.isHttps) {
                response.close()
                throw SecurityException("Blocked HTTPS-to-HTTP redirect downgrade to ${nextUrl.host}")
            }
            val sameOrigin = nextUrl.host == current.url.host && nextUrl.port == current.url.port
            val nextReqBuilder = current.newBuilder().url(nextUrl)
            if (!sameOrigin) {
                nextReqBuilder.removeHeader("Authorization")
                nextReqBuilder.removeHeader("Cookie")
                nextReqBuilder.removeHeader("X-API-Key")
            }
            if (response.code == 303 || (response.code in listOf(301, 302) && current.method != "HEAD")) {
                nextReqBuilder.method("GET", null)
            }
            response.close()
            current = nextReqBuilder.build()
            hops++
        }
    }

    private fun readBoundedBytes(response: Response, limit: Long): ByteArray {
        val body = response.body ?: return ByteArray(0)
        val contentLen = body.contentLength()
        if (contentLen > limit) {
            throw IOException("Response content length $contentLen exceeds limit $limit bytes.")
        }
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0L
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) {
                    throw IOException("HTTP response exceeded maximum limit of $limit bytes.")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 8 * 1024 * 1024
        const val DEFAULT_MAX_DOWNLOAD_BYTES = 16L * 1024L * 1024L
        private const val MAX_REDIRECTS = 5
        private val BODY_METHODS = setOf("POST", "PUT", "PATCH", "DELETE")
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
