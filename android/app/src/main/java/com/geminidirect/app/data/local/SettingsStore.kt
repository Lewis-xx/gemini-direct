package com.geminidirect.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.geminidirect.app.data.remote.EndpointInfo
import com.geminidirect.app.data.remote.ModelInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "gemini_direct_prefs")

data class UserSettings(
    val primaryServerUrl: String = "https://api.262821.xyz",
    val activeServerUrl: String = "https://api.262821.xyz",
    val accessToken: String = "",
    val backupEndpoints: List<EndpointInfo> = emptyList(),
    val cachedModels: List<ModelInfo> = DEFAULT_LOCAL_MODELS,
    val ttsMode: String = "system", // "system" | "backend"
    val voiceInputMode: String = "transcribe", // "transcribe" | "direct_audio"
    val darkMode: String = "system", // "system" | "light" | "dark"
    val rememberedSearchEnabled: Boolean = false,
    val rememberedModelId: String = "google/gemini-4-neon"
) {
    val isConfigured: Boolean
        get() = primaryServerUrl.isNotBlank() && accessToken.isNotBlank()

    fun orderedCandidateUrls(): List<String> {
        val raw = buildList {
            if (activeServerUrl.isNotBlank()) add(activeServerUrl)
            if (primaryServerUrl.isNotBlank()) add(primaryServerUrl)
            backupEndpoints.sortedBy { it.priority }.forEach { ep ->
                if (ep.baseUrl.isNotBlank()) add(ep.baseUrl)
            }
        }
        return raw.map { it.trim().trimEnd('/') }.filter { it.isNotBlank() }.distinct()
    }
}

val DEFAULT_LOCAL_MODELS = listOf(
    ModelInfo(
        id = "gemini-4-neon",
        displayName = "Gemini 4 Neon",
        description = "默认推荐 · Gemini 4 强推理与编程/Agent 主力，接近旗舰水准",
        supportsVision = true,
        supportsAudio = true,
        supportsSearch = true,
        supportsThinking = true,
        supportsImageGen = false,
        isDefault = true
    ),
    ModelInfo(
        id = "gemini-4-hydrogen",
        displayName = "Gemini 4 Hydrogen",
        description = "Gemini 4 极速高效均衡版，适合日常高频对话与多模态",
        supportsVision = true,
        supportsAudio = true,
        supportsSearch = true,
        supportsThinking = true,
        supportsImageGen = false,
        isDefault = false
    ),
    ModelInfo(
        id = "gemini-4-carbon",
        displayName = "Gemini 4 Carbon",
        description = "Gemini 4 旗舰最强深度推理模型",
        supportsVision = true,
        supportsAudio = true,
        supportsSearch = true,
        supportsThinking = true,
        supportsImageGen = false,
        isDefault = false
    ),
    ModelInfo(
        id = "gemini-3.8-flash",
        displayName = "Gemini 3.8 Flash",
        description = "高效快速 · 高频日常问答与多模态",
        supportsVision = true,
        supportsAudio = true,
        supportsSearch = true,
        supportsThinking = true,
        supportsImageGen = false,
        isDefault = false
    ),
    ModelInfo(
        id = "gemini-3.5-flash-lite",
        displayName = "Gemini 3.5 Flash-Lite",
        description = "极速省额度 · 轻量翻译与润色",
        supportsVision = true,
        supportsAudio = true,
        supportsSearch = true,
        supportsThinking = false,
        supportsImageGen = false,
        isDefault = false
    ),
    ModelInfo(
        id = "gemini-3.1-flash-image-preview",
        displayName = "Gemini 3.1 Flash Image",
        description = "新一代原生生图与多轮改图",
        supportsVision = true,
        supportsAudio = false,
        supportsSearch = false,
        supportsThinking = false,
        supportsImageGen = true,
        isDefault = false
    ),
    ModelInfo(
        id = "gemini-2.5-flash-image",
        displayName = "Gemini 2.5 Flash Image",
        description = "稳定版原生生图与改图（备选）",
        supportsVision = true,
        supportsAudio = false,
        supportsSearch = false,
        supportsThinking = false,
        supportsImageGen = true,
        isDefault = false
    ),
    ModelInfo(
        id = "gemini-2.5-flash",
        displayName = "Gemini 2.5 Flash",
        description = "经典稳定版（免费层兜底）",
        supportsVision = true,
        supportsAudio = true,
        supportsSearch = true,
        supportsThinking = true,
        supportsImageGen = false,
        isDefault = false
    )
)

class SettingsStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val PRIMARY_URL = stringPreferencesKey("primary_server_url")
        val ACTIVE_URL = stringPreferencesKey("active_server_url")
        val ACCESS_TOKEN = stringPreferencesKey("access_token")
        val BACKUP_ENDPOINTS = stringPreferencesKey("backup_endpoints_json")
        val CACHED_MODELS = stringPreferencesKey("cached_models_json")
        val TTS_MODE = stringPreferencesKey("tts_mode")
        val VOICE_INPUT_MODE = stringPreferencesKey("voice_input_mode")
        val DARK_MODE = stringPreferencesKey("dark_mode")
        val REMEMBERED_SEARCH = booleanPreferencesKey("remembered_search_enabled")
        val REMEMBERED_MODEL = stringPreferencesKey("remembered_model_id")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val backups = prefs[Keys.BACKUP_ENDPOINTS]?.let {
            runCatching { json.decodeFromString<List<EndpointInfo>>(it) }.getOrNull()
        } ?: emptyList()

        val models = prefs[Keys.CACHED_MODELS]?.let {
            runCatching { json.decodeFromString<List<ModelInfo>>(it) }.getOrNull()
        }?.takeIf { it.isNotEmpty() } ?: DEFAULT_LOCAL_MODELS

        UserSettings(
            primaryServerUrl = prefs[Keys.PRIMARY_URL] ?: "https://api.262821.xyz",
            activeServerUrl = prefs[Keys.ACTIVE_URL] ?: "https://api.262821.xyz",
            accessToken = prefs[Keys.ACCESS_TOKEN] ?: "",
            backupEndpoints = backups,
            cachedModels = models,
            ttsMode = prefs[Keys.TTS_MODE] ?: "system",
            voiceInputMode = prefs[Keys.VOICE_INPUT_MODE] ?: "transcribe",
            darkMode = prefs[Keys.DARK_MODE] ?: "system",
            rememberedSearchEnabled = prefs[Keys.REMEMBERED_SEARCH] ?: false,
            rememberedModelId = prefs[Keys.REMEMBERED_MODEL] ?: "google/gemini-4-neon"
        )
    }

    suspend fun saveConnection(primaryUrl: String, token: String) {
        val normalized = primaryUrl.trim().trimEnd('/')
        context.dataStore.edit { prefs ->
            prefs[Keys.PRIMARY_URL] = normalized
            prefs[Keys.ACTIVE_URL] = normalized
            prefs[Keys.ACCESS_TOKEN] = token.trim()
        }
    }

    suspend fun setActiveServerUrl(url: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_URL] = url.trim().trimEnd('/')
        }
    }

    suspend fun updateRemoteConfig(models: List<ModelInfo>, endpoints: List<EndpointInfo>) {
        context.dataStore.edit { prefs ->
            if (models.isNotEmpty()) {
                prefs[Keys.CACHED_MODELS] = json.encodeToString(models)
            }
            prefs[Keys.BACKUP_ENDPOINTS] = json.encodeToString(endpoints)
        }
    }

    suspend fun saveBackupEndpoints(endpoints: List<EndpointInfo>) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BACKUP_ENDPOINTS] = json.encodeToString(endpoints)
        }
    }

    suspend fun setTtsMode(mode: String) {
        context.dataStore.edit { it[Keys.TTS_MODE] = mode }
    }

    suspend fun setVoiceInputMode(mode: String) {
        context.dataStore.edit { it[Keys.VOICE_INPUT_MODE] = mode }
    }

    suspend fun setDarkMode(mode: String) {
        context.dataStore.edit { it[Keys.DARK_MODE] = mode }
    }

    suspend fun setRememberedSearchEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REMEMBERED_SEARCH] = enabled }
    }

    suspend fun setRememberedModelId(modelId: String) {
        context.dataStore.edit { it[Keys.REMEMBERED_MODEL] = modelId }
    }
}
