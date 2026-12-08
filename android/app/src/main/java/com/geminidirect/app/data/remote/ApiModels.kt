package com.geminidirect.app.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class HealthResponse(
    val status: String = "ok",
    val region: String = "overseas",
    val ts: Long = 0L
)

@Serializable
data class QuotaInfo(
    @SerialName("user_name") val userName: String = "",
    @SerialName("today_tokens") val todayTokens: Int = 0,
    @SerialName("daily_token_limit") val dailyTokenLimit: Int = 200000,
    @SerialName("today_images") val todayImages: Int = 0,
    @SerialName("daily_image_limit") val dailyImageLimit: Int = 20,
    @SerialName("month_tokens") val monthTokens: Int = 0,
    @SerialName("monthly_token_limit") val monthlyTokenLimit: Int = 3000000
)

@Serializable
data class ModelInfo(
    val id: String,
    @SerialName("display_name") val displayName: String,
    val description: String = "",
    @SerialName("supports_vision") val supportsVision: Boolean = true,
    @SerialName("supports_audio") val supportsAudio: Boolean = true,
    @SerialName("supports_search") val supportsSearch: Boolean = true,
    @SerialName("supports_thinking") val supportsThinking: Boolean = false,
    @SerialName("supports_image_gen") val supportsImageGen: Boolean = false,
    @SerialName("is_default") val isDefault: Boolean = false
)

@Serializable
data class EndpointInfo(
    val name: String,
    @SerialName("base_url") val baseUrl: String,
    val priority: Int = 1
)

@Serializable
data class ReleaseInfo(
    val id: Int = 0,
    @SerialName("version_code") val versionCode: Int,
    @SerialName("version_name") val versionName: String,
    val changelog: String = "",
    @SerialName("apk_url") val apkUrl: String,
    val sha256: String = "",
    @SerialName("force_update") val forceUpdate: Boolean = false
)

@Serializable
data class BootstrapResponse(
    val region: String = "overseas",
    val quota: QuotaInfo = QuotaInfo(),
    val models: List<ModelInfo> = emptyList(),
    val endpoints: List<EndpointInfo> = emptyList(),
    @SerialName("latest_release") val latestRelease: ReleaseInfo? = null
)

@Serializable
data class ApiAttachmentPart(
    @SerialName("mime_type") val mimeType: String,
    @SerialName("data_base64") val dataBase64: String? = null,
    @SerialName("file_uri") val fileUri: String? = null,
    @SerialName("display_name") val displayName: String? = null
)

@Serializable
data class ApiChatMessage(
    val role: String,
    val text: String = "",
    val attachments: List<ApiAttachmentPart> = emptyList()
)

@Serializable
data class ChatStreamRequest(
    val model: String,
    val messages: List<ApiChatMessage>,
    @SerialName("system_instruction") val systemInstruction: String? = null,
    val temperature: Float? = null,
    @SerialName("enable_search") val enableSearch: Boolean = false,
    @SerialName("enable_image_gen") val enableImageGen: Boolean = false,
    @SerialName("include_thoughts") val includeThoughts: Boolean = true
)

@Serializable
data class FileUploadResponse(
    @SerialName("file_uri") val fileUri: String,
    val name: String = "",
    @SerialName("mime_type") val mimeType: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("expires_at") val expiresAt: String = ""
)

@Serializable
data class TranscribeResponse(
    val text: String = "",
    val model: String = ""
)

@Serializable
data class TtsRequest(
    val text: String,
    @SerialName("voice_name") val voiceName: String? = null
)

@Serializable
data class GroundingSource(
    val title: String,
    val url: String
)

@Serializable
data class GroundingData(
    val queries: List<String> = emptyList(),
    val sources: List<GroundingSource> = emptyList()
)

@Serializable
data class DeltaEventPayload(val delta: String = "")

@Serializable
data class ImageEventPayload(
    @SerialName("mime_type") val mimeType: String = "image/png",
    val base64: String = ""
)

@Serializable
data class UsageEventPayload(
    @SerialName("input_tokens") val inputTokens: Int = 0,
    @SerialName("output_tokens") val outputTokens: Int = 0,
    @SerialName("images_generated") val imagesGenerated: Int = 0
)

@Serializable
data class DoneEventPayload(
    @SerialName("finish_reason") val finishReason: String = "STOP"
)

@Serializable
data class ErrorEventPayload(val message: String = "未知错误")

sealed interface StreamEvent {
    data class Thinking(val delta: String) : StreamEvent
    data class Delta(val delta: String) : StreamEvent
    data class Grounding(val data: GroundingData) : StreamEvent
    data class GeneratedImage(val mimeType: String, val base64: String) : StreamEvent
    data class Usage(val inputTokens: Int, val outputTokens: Int, val imagesGenerated: Int) : StreamEvent
    data class Done(val finishReason: String) : StreamEvent
    data class Error(val message: String) : StreamEvent
}
