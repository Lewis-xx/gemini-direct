package com.geminidirect.app.domain

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.speech.tts.TextToSpeech
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * 无 GMS 依赖的录音器：直接录制低码率 AAC/M4A 音频供后端 Gemini 原生转写或直传理解
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    fun startRecording(): File {
        stopRecording()
        val cacheDir = File(context.cacheDir, "audio").apply { mkdirs() }
        val file = File(cacheDir, "rec_${UUID.randomUUID()}.m4a")
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        mr.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(16000)
            setAudioEncodingBitRate(32000)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }
        recorder = mr
        currentFile = file
        return file
    }

    fun getNormalizedAmplitude(): Float {
        val mr = recorder ?: return 0f
        return runCatching {
            val raw = mr.maxAmplitude // 0..32767
            (raw / 10000f).coerceIn(0f, 1f)
        }.getOrDefault(0f)
    }

    fun stopRecording(): File? {
        val file = currentFile
        val mr = recorder
        recorder = null
        currentFile = null
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.release() }
        }
        return file?.takeIf { it.exists() && it.length() > 100 }
    }

    fun cancelRecording() {
        val file = stopRecording()
        file?.delete()
    }
}

/**
 * 双模朗读管理器：默认系统 TTS（零延迟/零费用），可选播放后端生成的自然语音 WAV 流
 */
class SpeechPlayer(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mediaPlayer: MediaPlayer? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.SIMPLIFIED_CHINESE
                ttsReady = true
            }
        }
    }

    fun speakSystem(text: String) {
        stop()
        if (!ttsReady) return
        val cleaned = text
            .replace(Regex("```[\\s\\S]*?```"), "代码块已略过。")
            .replace(Regex("[#*`>\\[\\]()]"), " ")
            .trim()
            .take(3500)
        tts?.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, "msg_${System.currentTimeMillis()}")
    }

    fun playAudioBytes(bytes: ByteArray, onComplete: () -> Unit = {}) {
        stop()
        val tmp = File(context.cacheDir, "tts_${System.currentTimeMillis()}.wav")
        tmp.writeBytes(bytes)
        mediaPlayer = MediaPlayer().apply {
            setDataSource(tmp.absolutePath)
            setOnCompletionListener {
                tmp.delete()
                onComplete()
            }
            setOnErrorListener { _, _, _ ->
                tmp.delete()
                onComplete()
                true
            }
            prepare()
            start()
        }
    }

    fun stop() {
        runCatching { tts?.stop() }
        mediaPlayer?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
    }
}
