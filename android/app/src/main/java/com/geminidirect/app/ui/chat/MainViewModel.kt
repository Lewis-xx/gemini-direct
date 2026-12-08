package com.geminidirect.app.ui.chat

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geminidirect.app.GeminiDirectApp
import com.geminidirect.app.data.local.AssistantPresetEntity
import com.geminidirect.app.data.local.AttachmentEntity
import com.geminidirect.app.data.local.ConversationEntity
import com.geminidirect.app.data.local.MessageEntity
import com.geminidirect.app.data.local.MessageWithAttachments
import com.geminidirect.app.data.local.UserSettings
import com.geminidirect.app.data.remote.ApiAttachmentPart
import com.geminidirect.app.data.remote.ApiChatMessage
import com.geminidirect.app.data.remote.ChatStreamRequest
import com.geminidirect.app.data.remote.EndpointInfo
import com.geminidirect.app.data.remote.ModelInfo
import com.geminidirect.app.data.remote.QuotaInfo
import com.geminidirect.app.data.remote.ReleaseInfo
import com.geminidirect.app.data.remote.StreamEvent
import com.geminidirect.app.domain.ApkUpdater
import com.geminidirect.app.domain.DocumentProcessor
import com.geminidirect.app.domain.MediaUtils
import com.geminidirect.app.domain.UpdateActionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.io.File

data class PendingAttachment(
    val id: String = java.util.UUID.randomUUID().toString(),
    val type: String, // "image" | "pdf" | "audio"
    val localPath: String,
    val mimeType: String,
    val displayName: String,
    val remoteFileUri: String? = null,
    val isUploading: Boolean = false
)

data class EndpointProbeState(
    val url: String,
    val name: String,
    val latencyMs: Long? = null,
    val region: String? = null,
    val error: String? = null,
    val isChecking: Boolean = false
)

data class ChatUiState(
    val inputText: String = "",
    val selectedModelId: String = "gemini-4-neon",
    val enableSearch: Boolean = false,
    val enableImageGen: Boolean = false,
    val activeAssistant: AssistantPresetEntity? = null,
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    val isStreaming: Boolean = false,
    val isRecording: Boolean = false,
    val isTranscribing: Boolean = false,
    val recordingAmplitude: Float = 0f,
    val recordingDurationSec: Int = 0,
    val activeVoiceMode: String = "transcribe", // "transcribe" | "direct_audio"
    val isSpeaking: Boolean = false,
    val quota: QuotaInfo? = null,
    val serverRegion: String = "",
    val latestRelease: ReleaseInfo? = null,
    val showUpdateDialog: Boolean = false,
    val dismissedReleaseCode: Int = 0,
    val updateProgress: Float? = null,
    val isCheckingUpdate: Boolean = false,
    val endpointProbes: List<EndpointProbeState> = emptyList(),
    val isRefreshingBootstrap: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as GeminiDirectApp
    private val db = app.database
    private val settingsStore = app.settingsStore
    private val api = app.apiClient

    val userSettings: StateFlow<UserSettings> = settingsStore.settingsFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        UserSettings()
    )

    val conversations: StateFlow<List<ConversationEntity>> =
        db.conversationDao().observeAll().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    val assistants: StateFlow<List<AssistantPresetEntity>> =
        db.assistantPresetDao().observeAll().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    val activeConversationId: StateFlow<Long?> = _activeConversationId.asStateFlow()

    val messages: StateFlow<List<MessageWithAttachments>> = _activeConversationId
        .flatMapLatest { cid ->
            if (cid == null) flowOf(emptyList())
            else db.messageDao().observeByConversation(cid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents = _toastEvents.asSharedFlow()

    private var streamJob: Job? = null
    private var amplitudeJob: Job? = null
    private var restoredTogglePrefs = false

    init {
        viewModelScope.launch {
            settingsStore.settingsFlow.collect { s ->
                if (!restoredTogglePrefs) {
                    restoredTogglePrefs = true
                    val isImgModel = s.cachedModels
                        .firstOrNull { it.id == s.rememberedModelId }?.supportsImageGen == true
                    _uiState.update {
                        it.copy(
                            enableSearch = s.rememberedSearchEnabled,
                            selectedModelId = s.rememberedModelId,
                            enableImageGen = isImgModel
                        )
                    }
                }
                if (s.isConfigured && _uiState.value.quota == null && !_uiState.value.isRefreshingBootstrap) {
                    refreshBootstrap(silent = true)
                }
            }
        }
    }

    fun emitToast(msg: String) {
        _toastEvents.tryEmit(msg)
    }

    fun updateInputText(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun selectModel(model: ModelInfo) {
        _uiState.update {
            it.copy(
                selectedModelId = model.id,
                enableImageGen = model.supportsImageGen
            )
        }
        viewModelScope.launch {
            settingsStore.setRememberedModelId(model.id)
            val cid = _activeConversationId.value
            if (cid != null) {
                db.conversationDao().updateModel(cid, model.id)
            }
        }
    }

    fun toggleSearch() {
        val next = !_uiState.value.enableSearch
        _uiState.update { it.copy(enableSearch = next) }
        viewModelScope.launch {
            settingsStore.setRememberedSearchEnabled(next)
        }
    }

    fun toggleImageGen() {
        _uiState.update { cur ->
            val next = !cur.enableImageGen
            val targetModel = if (next) {
                userSettings.value.cachedModels.firstOrNull { it.supportsImageGen }?.id ?: cur.selectedModelId
            } else {
                if (userSettings.value.cachedModels.firstOrNull { it.id == cur.selectedModelId }?.supportsImageGen == true) {
                    userSettings.value.cachedModels.firstOrNull { it.isDefault }?.id ?: "gemini-2.5-flash"
                } else {
                    cur.selectedModelId
                }
            }
            cur.copy(enableImageGen = next, selectedModelId = targetModel)
        }
    }

    fun startNewChat(preset: AssistantPresetEntity? = null) {
        stopGeneration()
        _activeConversationId.value = null
        val chosen = preset ?: _uiState.value.activeAssistant
        val s = userSettings.value
        val defaultModel = preset?.defaultModel
            ?: s.rememberedModelId.ifBlank {
                s.cachedModels.firstOrNull { it.isDefault }?.id ?: "google/gemini-4-neon"
            }
        val isImgModel = s.cachedModels
            .firstOrNull { it.id == defaultModel }?.supportsImageGen == true
        val searchState = if (preset != null) {
            preset.defaultSearchEnabled
        } else {
            s.rememberedSearchEnabled
        }
        _uiState.update {
            it.copy(
                activeAssistant = chosen,
                selectedModelId = defaultModel,
                enableSearch = searchState,
                enableImageGen = isImgModel,
                pendingAttachments = emptyList()
            )
        }
    }

    fun selectConversation(conv: ConversationEntity) {
        stopGeneration()
        _activeConversationId.value = conv.id
        viewModelScope.launch {
            val preset = conv.assistantId?.let { db.assistantPresetDao().getById(it) }
            val isImgModel = userSettings.value.cachedModels
                .firstOrNull { it.id == conv.modelId }?.supportsImageGen == true
            _uiState.update {
                it.copy(
                    selectedModelId = conv.modelId,
                    activeAssistant = preset,
                    enableImageGen = isImgModel,
                    pendingAttachments = emptyList()
                )
            }
        }
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch {
            if (_activeConversationId.value == id) {
                stopGeneration()
                _activeConversationId.value = null
            }
            db.conversationDao().deleteById(id)
        }
    }

    // ---------- Attachments (Image / Camera / PDF / Audio) ----------

    fun addImageFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val (file, mime) = MediaUtils.copyAndCompressImage(app, uri)
                val att = PendingAttachment(
                    type = "image",
                    localPath = file.absolutePath,
                    mimeType = mime,
                    displayName = file.name
                )
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + att) }
            }.onFailure { emitToast("图片处理失败：${it.message}") }
        }
    }

    fun addDocumentFromUri(uri: Uri) {
        viewModelScope.launch {
            val settings = userSettings.value
            if (!settings.isConfigured) {
                emitToast("请先在设置中配置服务器和口令")
                return@launch
            }
            val displayName = MediaUtils.getDisplayName(app, uri)
            val detectedMime = app.contentResolver.getType(uri)
            val rawLocalFile = runCatching { MediaUtils.copyUriToLocalFile(app, uri, displayName) }
                .getOrElse {
                    emitToast("读取文件失败：${it.message}")
                    return@launch
                }

            val prepared = runCatching {
                withContext(Dispatchers.IO) {
                    DocumentProcessor.prepareForGemini(
                        localFile = rawLocalFile,
                        displayName = displayName,
                        detectedMime = detectedMime,
                        outputDir = File(app.filesDir, "media")
                    )
                }
            }.getOrElse { err ->
                emitToast(err.message ?: "暂不支持该文件格式")
                return@launch
            }

            // 图片直接走端侧压缩即可内联发送，无需额外上传
            if (prepared.attachmentType == "image") {
                addImageFromUri(uri)
                return@launch
            }

            val pending = PendingAttachment(
                type = prepared.attachmentType,
                localPath = prepared.uploadFile.absolutePath,
                mimeType = prepared.mimeType,
                displayName = displayName,
                isUploading = true
            )
            _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + pending) }

            runCatching {
                val uploaded = api.uploadFile(
                    candidates = settings.orderedCandidateUrls(),
                    token = settings.accessToken,
                    file = prepared.uploadFile,
                    mimeType = prepared.mimeType,
                    displayName = displayName,
                    onActiveEndpointChanged = { settingsStore.setActiveServerUrl(it) }
                )
                _uiState.update { state ->
                    state.copy(
                        pendingAttachments = state.pendingAttachments.map {
                            if (it.id == pending.id) {
                                it.copy(remoteFileUri = uploaded.fileUri, isUploading = false)
                            } else it
                        }
                    )
                }
                val note = prepared.extractedPreviewNote?.let { "（$it）" } ?: ""
                emitToast("文件已就绪：$displayName$note")
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == pending.id })
                }
                emitToast("文件上传失败：${err.message}")
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _uiState.update { state ->
            state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == id })
        }
    }

    // ---------- Voice Input (No-GMS) & TTS ----------

    fun toggleVoiceRecording(overrideMode: String? = null) {
        if (_uiState.value.isRecording) {
            stopAndProcessRecording()
        } else {
            val mode = overrideMode ?: userSettings.value.voiceInputMode
            runCatching {
                app.voiceRecorder.startRecording()
                val startMs = System.currentTimeMillis()
                _uiState.update {
                    it.copy(
                        isRecording = true,
                        activeVoiceMode = mode,
                        recordingAmplitude = 0.08f,
                        recordingDurationSec = 0
                    )
                }
                amplitudeJob?.cancel()
                amplitudeJob = viewModelScope.launch {
                    while (true) {
                        kotlinx.coroutines.delay(65)
                        val amp = app.voiceRecorder.getNormalizedAmplitude()
                        val elapsed = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                        _uiState.update {
                            it.copy(
                                recordingAmplitude = amp,
                                recordingDurationSec = elapsed
                            )
                        }
                    }
                }
            }.onFailure {
                emitToast("无法启动录音：${it.message}")
            }
        }
    }

    fun switchActiveVoiceMode() {
        _uiState.update { cur ->
            val next = if (cur.activeVoiceMode == "transcribe") "direct_audio" else "transcribe"
            cur.copy(activeVoiceMode = next)
        }
    }

    fun cancelVoiceRecording() {
        amplitudeJob?.cancel()
        amplitudeJob = null
        app.voiceRecorder.cancelRecording()
        _uiState.update { it.copy(isRecording = false, recordingAmplitude = 0f, recordingDurationSec = 0) }
    }

    private fun stopAndProcessRecording() {
        amplitudeJob?.cancel()
        amplitudeJob = null
        val mode = _uiState.value.activeVoiceMode
        val file = app.voiceRecorder.stopRecording()
        _uiState.update { it.copy(isRecording = false, recordingAmplitude = 0f, recordingDurationSec = 0) }
        if (file == null) {
            emitToast("录音时间太短")
            return
        }
        val settings = userSettings.value
        if (mode == "direct_audio") {
            val att = PendingAttachment(
                type = "audio",
                localPath = file.absolutePath,
                mimeType = "audio/mp4",
                displayName = "语音消息.m4a"
            )
            _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + att) }
            if (settings.isConfigured) {
                sendMessage()
            } else {
                emitToast("已添加语音附件，请先配置服务器后发送")
            }
            return
        }

        if (!settings.isConfigured) {
            emitToast("请先在设置中配置服务器和口令")
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isTranscribing = true) }
            runCatching {
                val text = api.transcribeAudio(
                    candidates = settings.orderedCandidateUrls(),
                    token = settings.accessToken,
                    audioFile = file,
                    mimeType = "audio/mp4",
                    onActiveEndpointChanged = { settingsStore.setActiveServerUrl(it) }
                )
                if (text.isNotBlank()) {
                    _uiState.update { cur ->
                        val sep = if (cur.inputText.isBlank()) "" else " "
                        cur.copy(inputText = cur.inputText + sep + text)
                    }
                } else {
                    emitToast("未识别到有效语音")
                }
            }.onFailure {
                emitToast("语音转写失败：${it.message}")
            }
            file.delete()
            _uiState.update { it.copy(isTranscribing = false) }
        }
    }

    fun speakMessage(text: String) {
        if (text.isBlank()) return
        if (_uiState.value.isSpeaking) {
            stopSpeaking()
            return
        }
        val settings = userSettings.value
        if (settings.ttsMode == "backend" && settings.isConfigured) {
            viewModelScope.launch {
                _uiState.update { it.copy(isSpeaking = true) }
                runCatching {
                    val audioBytes = api.synthesizeTts(
                        candidates = settings.orderedCandidateUrls(),
                        token = settings.accessToken,
                        text = text.take(1500),
                        onActiveEndpointChanged = { settingsStore.setActiveServerUrl(it) }
                    )
                    app.speechPlayer.playAudioBytes(audioBytes) {
                        _uiState.update { it.copy(isSpeaking = false) }
                    }
                }.onFailure {
                    _uiState.update { it.copy(isSpeaking = false) }
                    emitToast("后端朗读失败，已回退系统朗读：${it.message}")
                    app.speechPlayer.speakSystem(text)
                }
            }
        } else {
            app.speechPlayer.speakSystem(text)
            emitToast("正在使用系统语音朗读")
        }
    }

    fun stopSpeaking() {
        app.speechPlayer.stop()
        _uiState.update { it.copy(isSpeaking = false) }
    }

    // ---------- Chat Streaming ----------

    fun sendMessage() {
        val state = _uiState.value
        val settings = userSettings.value
        if (!settings.isConfigured) {
            emitToast("请先前往右上角「设置」填写服务器地址与亲友口令")
            return
        }
        if (state.isStreaming) return
        if (state.pendingAttachments.any { it.isUploading }) {
            emitToast("附件正在上传，请稍候...")
            return
        }
        val text = state.inputText.trim()
        if (text.isEmpty() && state.pendingAttachments.isEmpty()) return

        val pending = state.pendingAttachments
        _uiState.update { it.copy(inputText = "", pendingAttachments = emptyList()) }

        viewModelScope.launch {
            val convId = ensureConversation(text.ifBlank { pending.firstOrNull()?.displayName ?: "新对话" })
            val userMsgId = db.messageDao().insertMessage(
                MessageEntity(
                    conversationId = convId,
                    role = "user",
                    contentText = text,
                    status = "done"
                )
            )
            if (pending.isNotEmpty()) {
                db.messageDao().insertAttachments(
                    pending.map { p ->
                        AttachmentEntity(
                            messageId = userMsgId,
                            type = p.type,
                            localPath = p.localPath,
                            mimeType = p.mimeType,
                            displayName = p.displayName,
                            remoteFileUri = p.remoteFileUri
                        )
                    }
                )
            }
            db.conversationDao().touch(convId)
            launchStreamForConversation(convId)
        }
    }

    fun regenerateLastResponse() {
        val convId = _activeConversationId.value ?: return
        if (_uiState.value.isStreaming) return
        viewModelScope.launch {
            val history = db.messageDao().getByConversation(convId)
            val last = history.lastOrNull() ?: return@launch
            if (last.message.role == "model") {
                db.messageDao().deleteById(last.message.id)
            }
            launchStreamForConversation(convId)
        }
    }

    fun stopGeneration() {
        streamJob?.cancel()
        streamJob = null
        _uiState.update { it.copy(isStreaming = false) }
    }

    private suspend fun ensureConversation(firstTitle: String): Long {
        val existing = _activeConversationId.value
        if (existing != null) return existing
        val state = _uiState.value
        val title = firstTitle.replace("\n", " ").take(24)
        val id = db.conversationDao().insert(
            ConversationEntity(
                title = title,
                assistantId = state.activeAssistant?.id,
                modelId = state.selectedModelId
            )
        )
        _activeConversationId.value = id
        return id
    }

    private fun launchStreamForConversation(convId: Long) {
        stopGeneration()
        streamJob = viewModelScope.launch {
            val settings = userSettings.value
            val state = _uiState.value
            val history = db.messageDao().getByConversation(convId)
            val apiMessages = history.takeLast(24).map { item ->
                val parts = item.attachments.mapNotNull { att ->
                    when {
                        !att.remoteFileUri.isNullOrBlank() -> ApiAttachmentPart(
                            mimeType = att.mimeType,
                            fileUri = att.remoteFileUri,
                            displayName = att.displayName
                        )
                        File(att.localPath).exists() && File(att.localPath).length() <= 4 * 1024 * 1024 -> {
                            ApiAttachmentPart(
                                mimeType = att.mimeType,
                                dataBase64 = MediaUtils.encodeFileToBase64(File(att.localPath)),
                                displayName = att.displayName
                            )
                        }
                        else -> null
                    }
                }
                ApiChatMessage(
                    role = item.message.role,
                    text = item.message.contentText,
                    attachments = parts
                )
            }

            val assistantMsgId = db.messageDao().insertMessage(
                MessageEntity(
                    conversationId = convId,
                    role = "model",
                    contentText = "",
                    thinkingText = "",
                    status = "streaming"
                )
            )
            _uiState.update { it.copy(isStreaming = true) }

            val reqBody = ChatStreamRequest(
                model = state.selectedModelId,
                messages = apiMessages,
                systemInstruction = state.activeAssistant?.systemPrompt,
                temperature = state.activeAssistant?.temperature,
                enableSearch = state.enableSearch,
                enableImageGen = state.enableImageGen,
                includeThoughts = true
            )

            val contentBuilder = StringBuilder()
            val thinkingBuilder = StringBuilder()
            var groundingJson: String? = null
            var finalStatus = "done"

            try {
                api.streamChat(
                    candidates = settings.orderedCandidateUrls(),
                    token = settings.accessToken,
                    requestBody = reqBody,
                    onActiveEndpointChanged = { settingsStore.setActiveServerUrl(it) }
                ).collect { ev ->
                    when (ev) {
                        is StreamEvent.Thinking -> {
                            thinkingBuilder.append(ev.delta)
                            db.messageDao().updateMessage(
                                MessageEntity(
                                    id = assistantMsgId,
                                    conversationId = convId,
                                    role = "model",
                                    contentText = contentBuilder.toString(),
                                    thinkingText = thinkingBuilder.toString(),
                                    groundingJson = groundingJson,
                                    status = "streaming"
                                )
                            )
                        }
                        is StreamEvent.Delta -> {
                            contentBuilder.append(ev.delta)
                            db.messageDao().updateMessage(
                                MessageEntity(
                                    id = assistantMsgId,
                                    conversationId = convId,
                                    role = "model",
                                    contentText = contentBuilder.toString(),
                                    thinkingText = thinkingBuilder.toString(),
                                    groundingJson = groundingJson,
                                    status = "streaming"
                                )
                            )
                        }
                        is StreamEvent.Grounding -> {
                            groundingJson = api.json.encodeToString(ev.data)
                            db.messageDao().updateMessage(
                                MessageEntity(
                                    id = assistantMsgId,
                                    conversationId = convId,
                                    role = "model",
                                    contentText = contentBuilder.toString(),
                                    thinkingText = thinkingBuilder.toString(),
                                    groundingJson = groundingJson,
                                    status = "streaming"
                                )
                            )
                        }
                        is StreamEvent.GeneratedImage -> {
                            val saved = MediaUtils.saveBase64ImageToLocal(app, ev.base64, ev.mimeType)
                            db.messageDao().insertAttachment(
                                AttachmentEntity(
                                    messageId = assistantMsgId,
                                    type = "generated_image",
                                    localPath = saved.absolutePath,
                                    mimeType = ev.mimeType,
                                    displayName = saved.name
                                )
                            )
                        }
                        is StreamEvent.Usage -> {
                            _uiState.update { cur ->
                                cur.quota?.let { q ->
                                    cur.copy(
                                        quota = q.copy(
                                            todayTokens = q.todayTokens + ev.inputTokens + ev.outputTokens,
                                            monthTokens = q.monthTokens + ev.inputTokens + ev.outputTokens,
                                            todayImages = q.todayImages + ev.imagesGenerated
                                        )
                                    )
                                } ?: cur
                            }
                        }
                        is StreamEvent.Error -> {
                            finalStatus = "error"
                            if (contentBuilder.isEmpty()) {
                                contentBuilder.append("⚠️ ${ev.message}")
                            } else {
                                contentBuilder.append("\n\n⚠️ ${ev.message}")
                            }
                            emitToast(ev.message)
                        }
                        is StreamEvent.Done -> {
                            finalStatus = "done"
                        }
                    }
                }
            } finally {
                db.messageDao().updateMessage(
                    MessageEntity(
                        id = assistantMsgId,
                        conversationId = convId,
                        role = "model",
                        contentText = contentBuilder.toString().ifBlank { "（已停止生成）" },
                        thinkingText = thinkingBuilder.toString(),
                        groundingJson = groundingJson,
                        status = finalStatus
                    )
                )
                db.conversationDao().touch(convId)
                _uiState.update { it.copy(isStreaming = false) }
            }
        }
    }

    // ---------- Image Save ----------

    fun saveImageToGallery(localPath: String, mimeType: String) {
        viewModelScope.launch {
            val ok = MediaUtils.saveImageToGallery(app, File(localPath), mimeType)
            emitToast(if (ok) "图片已保存到系统相册" else "保存失败")
        }
    }

    // ---------- Assistants CRUD ----------

    fun saveAssistant(preset: AssistantPresetEntity) {
        viewModelScope.launch {
            if (preset.id == 0L) {
                db.assistantPresetDao().insert(preset)
                emitToast("已创建助手：${preset.name}")
            } else {
                db.assistantPresetDao().update(preset)
                emitToast("已更新助手：${preset.name}")
            }
        }
    }

    fun deleteAssistant(preset: AssistantPresetEntity) {
        viewModelScope.launch {
            db.assistantPresetDao().delete(preset)
            if (_uiState.value.activeAssistant?.id == preset.id) {
                _uiState.update { it.copy(activeAssistant = null) }
            }
            emitToast("已删除助手")
        }
    }

    // ---------- Settings, Multi-Endpoint Failover & Updates ----------

    fun saveConnectionAndSync(serverUrl: String, token: String) {
        viewModelScope.launch {
            settingsStore.saveConnection(serverUrl, token)
            refreshBootstrap(silent = false)
        }
    }

    fun addManualBackupEndpoint(name: String, url: String) {
        val clean = url.trim().trimEnd('/')
        if (clean.isBlank()) return
        viewModelScope.launch {
            val current = userSettings.value.backupEndpoints
            val next = current.filterNot { it.baseUrl.trimEnd('/') == clean } +
                EndpointInfo(name = name.ifBlank { "备用线路" }, baseUrl = clean, priority = current.size + 2)
            settingsStore.saveBackupEndpoints(next)
            emitToast("已添加备用线路")
        }
    }

    fun switchActiveEndpoint(url: String) {
        viewModelScope.launch {
            settingsStore.setActiveServerUrl(url)
            emitToast("已切换当前线路：$url")
        }
    }

    fun setTtsMode(mode: String) {
        viewModelScope.launch { settingsStore.setTtsMode(mode) }
    }

    fun setVoiceInputMode(mode: String) {
        viewModelScope.launch { settingsStore.setVoiceInputMode(mode) }
    }

    fun setDarkMode(mode: String) {
        viewModelScope.launch { settingsStore.setDarkMode(mode) }
    }

    fun refreshBootstrap(silent: Boolean = false) {
        viewModelScope.launch {
            val settings = userSettings.value
            if (!settings.isConfigured) {
                if (!silent) emitToast("请先填写服务器地址与访问口令")
                return@launch
            }
            _uiState.update { it.copy(isRefreshingBootstrap = true) }
            runCatching {
                val boot = api.fetchBootstrap(
                    candidates = settings.orderedCandidateUrls(),
                    token = settings.accessToken,
                    onActiveEndpointChanged = { settingsStore.setActiveServerUrl(it) }
                )
                settingsStore.updateRemoteConfig(boot.models, boot.endpoints)
                _uiState.update { cur ->
                    val newer = ApkUpdater.hasNewerVersion(boot.latestRelease)
                    val shouldPopup = newer && boot.latestRelease != null &&
                        (boot.latestRelease.forceUpdate || boot.latestRelease.versionCode != cur.dismissedReleaseCode)
                    cur.copy(
                        quota = boot.quota,
                        serverRegion = boot.region,
                        latestRelease = boot.latestRelease,
                        showUpdateDialog = cur.showUpdateDialog || shouldPopup
                    )
                }
                if (!silent) {
                    emitToast("连接成功（节点：${boot.region}，欢迎 ${boot.quota.userName}）")
                }
            }.onFailure { err ->
                if (!silent) emitToast("连接失败：${err.message}")
            }
            _uiState.update { it.copy(isRefreshingBootstrap = false) }
        }
    }

    fun probeAllEndpoints() {
        viewModelScope.launch {
            val s = userSettings.value
            val items = buildList {
                if (s.primaryServerUrl.isNotBlank()) {
                    add(EndpointProbeState(s.primaryServerUrl, "主线路", isChecking = true))
                }
                s.backupEndpoints.forEach { ep ->
                    if (ep.baseUrl.isNotBlank() && ep.baseUrl.trimEnd('/') != s.primaryServerUrl.trimEnd('/')) {
                        add(EndpointProbeState(ep.baseUrl.trimEnd('/'), ep.name, isChecking = true))
                    }
                }
            }
            _uiState.update { it.copy(endpointProbes = items) }
            items.forEachIndexed { idx, item ->
                launch {
                    val res = api.probeHealth(item.url)
                    val updated = res.fold(
                        onSuccess = { (health, rtt) ->
                            item.copy(latencyMs = rtt, region = health.region, isChecking = false)
                        },
                        onFailure = { e ->
                            item.copy(error = e.message ?: "不可达", isChecking = false)
                        }
                    )
                    _uiState.update { cur ->
                        val mutable = cur.endpointProbes.toMutableList()
                        if (idx in mutable.indices) mutable[idx] = updated
                        cur.copy(endpointProbes = mutable)
                    }
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        _uiState.update { cur ->
            val rel = cur.latestRelease
            if (rel?.forceUpdate == true) cur
            else cur.copy(
                showUpdateDialog = false,
                dismissedReleaseCode = rel?.versionCode ?: cur.dismissedReleaseCode
            )
        }
    }

    fun checkForUpdatesManually() {
        viewModelScope.launch {
            val settings = userSettings.value
            if (!settings.isConfigured) {
                emitToast("请先配置服务器地址与访问口令")
                return@launch
            }
            _uiState.update { it.copy(isCheckingUpdate = true) }
            runCatching {
                val boot = api.fetchBootstrap(
                    candidates = settings.orderedCandidateUrls(),
                    token = settings.accessToken,
                    onActiveEndpointChanged = { settingsStore.setActiveServerUrl(it) }
                )
                settingsStore.updateRemoteConfig(boot.models, boot.endpoints)
                val newer = ApkUpdater.hasNewerVersion(boot.latestRelease)
                _uiState.update {
                    it.copy(
                        quota = boot.quota,
                        serverRegion = boot.region,
                        latestRelease = boot.latestRelease,
                        showUpdateDialog = newer
                    )
                }
                if (!newer) {
                    emitToast("当前已是最新版本（v${com.geminidirect.app.BuildConfig.VERSION_NAME}）")
                }
            }.onFailure { err ->
                emitToast("检查更新失败：${err.message}")
            }
            _uiState.update { it.copy(isCheckingUpdate = false) }
        }
    }

    fun downloadAndInstallUpdate(release: ReleaseInfo) {
        viewModelScope.launch {
            val baseUrl = userSettings.value.orderedCandidateUrls().firstOrNull() ?: return@launch
            _uiState.update { it.copy(updateProgress = 0.01f) }
            runCatching {
                val result = ApkUpdater.downloadAndInstall(
                    context = app,
                    client = api,
                    activeBaseUrl = baseUrl,
                    release = release,
                    onProgress = { p -> _uiState.update { it.copy(updateProgress = p) } }
                )
                when (result) {
                    UpdateActionResult.NeedUnknownSourcesPermission -> {
                        emitToast("请先开启「允许安装未知来源应用」，返回后再次点击立即更新")
                    }
                    UpdateActionResult.InstallerLaunched -> {
                        emitToast("安装包下载完成，正在拉起系统安装器")
                    }
                }
            }.onFailure {
                emitToast("下载更新失败：${it.message}")
            }
            _uiState.update { it.copy(updateProgress = null) }
        }
    }
}
