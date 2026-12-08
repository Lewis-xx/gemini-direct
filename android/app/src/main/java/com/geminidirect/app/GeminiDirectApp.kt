package com.geminidirect.app

import android.app.Application
import com.geminidirect.app.data.local.AppDatabase
import com.geminidirect.app.data.local.SettingsStore
import com.geminidirect.app.data.remote.GeminiDirectClient
import com.geminidirect.app.domain.SpeechPlayer
import com.geminidirect.app.domain.VoiceRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class GeminiDirectApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: AppDatabase
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var apiClient: GeminiDirectClient
        private set
    lateinit var voiceRecorder: VoiceRecorder
        private set
    lateinit var speechPlayer: SpeechPlayer
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        settingsStore = SettingsStore(this)
        apiClient = GeminiDirectClient()
        voiceRecorder = VoiceRecorder(this)
        speechPlayer = SpeechPlayer(this)

        appScope.launch {
            val dao = database.assistantPresetDao()
            if (dao.count() == 0) {
                dao.insertAll(AppDatabase.BUILTIN_PRESETS)
            }
        }
    }

    override fun onTerminate() {
        speechPlayer.release()
        super.onTerminate()
    }
}
