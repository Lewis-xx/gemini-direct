package com.geminidirect.app.data.remote

import com.geminidirect.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, override val message: String) : IOException(message)

class GeminiDirectClient {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val shortClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // SSE stream client: short connect timeout for fast failover, infinite read timeout for long thinking streams
    private val streamClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun extractErrorMessage(body: String?, fallbackCode: Int): String {
        if (body.isNullOrBlank()) return "请求失败 (HTTP $fallbackCode)"
        return runCatching {
            val map = json.decodeFromString<Map<String, String>>(body)
            map["detail"] ?: map["message"] ?: body
        }.getOrElse { body.take(240) }
    }

    private suspend fun <T> executeWithFailover(
        candidates: List<String>,
        onActiveEndpointChanged: suspend (String) -> Unit,
        block: suspend (baseUrl: String) -> T
    ): T {
        if (candidates.isEmpty()) {
            throw ApiException(0, "尚未配置服务器地址，请先在设置中填写。")
        }
        var lastError: Throwable? = null
        for ((index, baseUrl) in candidates.withIndex()) {
            try {
                val res = block(baseUrl)
                if (index > 0) {
                    onActiveEndpointChanged(baseUrl)
                }
                return res
            } catch (e: ApiException) {
                // Only failover on 502/503/504 gateway errors; 401/400/429 are authoritative
                if (e.code in listOf(502, 503, 504) && index < candidates.lastIndex) {
                    lastError = e
                    continue
                }
                throw e
            } catch (e: IOException) {
                lastError = e
                if (index < candidates.lastIndex) continue
            }
        }
        throw lastError ?: IOException("所有线路均无法连接，请检查网络或备用线路配置。")
    }

    suspend fun probeHealth(baseUrl: String): Result<Pair<HealthResponse, Long>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val start = System.currentTimeMillis()
                val req = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/health")
                    .get()
                    .build()
                shortClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw ApiException(resp.code, extractErrorMessage(body, resp.code))
                    }
                    val parsed = json.decodeFromString<HealthResponse>(body)
                    parsed to (System.currentTimeMillis() - start)
                }
            }
        }

    suspend fun fetchBootstrap(
        candidates: List<String>,
        token: String,
        onActiveEndpointChanged: suspend (String) -> Unit
    ): BootstrapResponse = withContext(Dispatchers.IO) {
        executeWithFailover(candidates, onActiveEndpointChanged) { baseUrl ->
            val req = Request.Builder()
                .url("$baseUrl/v1/bootstrap")
                .header("Authorization", "Bearer $token")
                .header("X-Client-Version", BuildConfig.VERSION_NAME)
                .get()
                .build()
            shortClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ApiException(resp.code, extractErrorMessage(body, resp.code))
                }
                json.decodeFromString<BootstrapResponse>(body)
            }
        }
    }

    suspend fun uploadFile(
        candidates: List<String>,
        token: String,
        file: File,
        mimeType: String,
        displayName: String,
        onActiveEndpointChanged: suspend (String) -> Unit
    ): FileUploadResponse = withContext(Dispatchers.IO) {
        executeWithFailover(candidates, onActiveEndpointChanged) { baseUrl ->
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    displayName,
                    file.asRequestBody(mimeType.toMediaType())
                )
                .build()
            val req = Request.Builder()
                .url("$baseUrl/v1/files")
                .header("Authorization", "Bearer $token")
                .post(multipart)
                .build()
            shortClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ApiException(resp.code, extractErrorMessage(body, resp.code))
                }
                json.decodeFromString<FileUploadResponse>(body)
            }
        }
    }

    suspend fun transcribeAudio(
        candidates: List<String>,
        token: String,
        audioFile: File,
        mimeType: String = "audio/mp4",
        onActiveEndpointChanged: suspend (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        executeWithFailover(candidates, onActiveEndpointChanged) { baseUrl ->
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    audioFile.name,
                    audioFile.asRequestBody(mimeType.toMediaType())
                )
                .build()
            val req = Request.Builder()
                .url("$baseUrl/v1/audio/transcribe")
                .header("Authorization", "Bearer $token")
                .post(multipart)
                .build()
            shortClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ApiException(resp.code, extractErrorMessage(body, resp.code))
                }
                json.decodeFromString<TranscribeResponse>(body).text
            }
        }
    }

    suspend fun synthesizeTts(
        candidates: List<String>,
        token: String,
        text: String,
        onActiveEndpointChanged: suspend (String) -> Unit
    ): ByteArray = withContext(Dispatchers.IO) {
        executeWithFailover(candidates, onActiveEndpointChanged) { baseUrl ->
            val payload = json.encodeToString(TtsRequest(text = text))
            val req = Request.Builder()
                .url("$baseUrl/v1/audio/tts")
                .header("Authorization", "Bearer $token")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            shortClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string()
                    throw ApiException(resp.code, extractErrorMessage(errBody, resp.code))
                }
                resp.body?.bytes() ?: throw IOException("服务端未返回音频数据")
            }
        }
    }

    suspend fun downloadFile(
        url: String,
        destFile: File,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).get().build()
        shortClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw ApiException(resp.code, "下载失败 (HTTP ${resp.code})")
            }
            val body = resp.body ?: throw IOException("下载内容为空")
            val total = body.contentLength().coerceAtLeast(1L)
            destFile.parentFile?.mkdirs()
            body.byteStream().use { input ->
                destFile.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    var readTotal = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        readTotal += n
                        onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
        }
        destFile
    }

    fun streamChat(
        candidates: List<String>,
        token: String,
        requestBody: ChatStreamRequest,
        onActiveEndpointChanged: suspend (String) -> Unit
    ): Flow<StreamEvent> = flow {
        if (candidates.isEmpty()) {
            emit(StreamEvent.Error("尚未配置服务器地址，请先前往设置。"))
            return@flow
        }

        val payloadJson = json.encodeToString(requestBody)
        var connected = false
        var lastErr = "无法连接到服务器"

        for ((index, baseUrl) in candidates.withIndex()) {
            val req = Request.Builder()
                .url("$baseUrl/v1/chat/stream")
                .header("Authorization", "Bearer $token")
                .header("Accept", "text/event-stream")
                .header("X-Client-Version", BuildConfig.VERSION_NAME)
                .post(payloadJson.toRequestBody(jsonMediaType))
                .build()

            val call = streamClient.newCall(req)
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errStr = extractErrorMessage(resp.body?.string(), resp.code)
                        if (resp.code in listOf(502, 503, 504) && index < candidates.lastIndex) {
                            lastErr = errStr
                            return@use
                        }
                        emit(StreamEvent.Error(errStr))
                        return@flow
                    }

                    connected = true
                    if (index > 0) {
                        onActiveEndpointChanged(baseUrl)
                    }

                    val source = resp.body?.source() ?: run {
                        emit(StreamEvent.Error("服务端返回空流"))
                        return@flow
                    }

                    var currentEvent = ""
                    while (currentCoroutineContext().isActive && !source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (line.isBlank() || line.startsWith(":")) {
                            // SSE heartbeat ping or event separator
                            continue
                        }
                        if (line.startsWith("event:")) {
                            currentEvent = line.substringAfter("event:").trim()
                        } else if (line.startsWith("data:") && currentEvent.isNotEmpty()) {
                            val dataStr = line.substringAfter("data:").trim()
                            parseEvent(currentEvent, dataStr)?.let { emit(it) }
                            currentEvent = ""
                        }
                    }
                    return@flow
                }
            } catch (e: IOException) {
                lastErr = e.message ?: "网络连接中断"
                if (connected || index == candidates.lastIndex) {
                    emit(StreamEvent.Error("网络错误：$lastErr"))
                    return@flow
                }
            }
        }

        if (!connected) {
            emit(StreamEvent.Error("所有线路均不可达：$lastErr"))
        }
    }.flowOn(Dispatchers.IO)

    private fun parseEvent(event: String, dataStr: String): StreamEvent? {
        return runCatching {
            when (event) {
                "thinking" -> StreamEvent.Thinking(
                    json.decodeFromString<DeltaEventPayload>(dataStr).delta
                )
                "delta" -> StreamEvent.Delta(
                    json.decodeFromString<DeltaEventPayload>(dataStr).delta
                )
                "grounding" -> StreamEvent.Grounding(
                    json.decodeFromString<GroundingData>(dataStr)
                )
                "image" -> {
                    val p = json.decodeFromString<ImageEventPayload>(dataStr)
                    StreamEvent.GeneratedImage(p.mimeType, p.base64)
                }
                "usage" -> {
                    val p = json.decodeFromString<UsageEventPayload>(dataStr)
                    StreamEvent.Usage(p.inputTokens, p.outputTokens, p.imagesGenerated)
                }
                "done" -> StreamEvent.Done(
                    json.decodeFromString<DoneEventPayload>(dataStr).finishReason
                )
                "error" -> StreamEvent.Error(
                    json.decodeFromString<ErrorEventPayload>(dataStr).message
                )
                else -> null
            }
        }.getOrNull()
    }
}
