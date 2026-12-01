package com.farmnav.app.location

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * 免費 Android 內建中文語音播報器（TextToSpeech）。
 * 用於在吵雜的割稻機／運穀車駕駛艙內自動大聲朗讀同組載穀呼叫提醒。
 */
class VoiceAnnouncer(context: Context) {

    private var tts: TextToSpeech? = null
    private var isReady = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale.TAIWAN)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.TRADITIONAL_CHINESE)
                }
                tts?.setSpeechRate(0.95f)
                isReady = true
            }
        }
    }

    fun speak(message: String) {
        if (!isReady || message.isBlank()) return
        tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "farmnav-${System.currentTimeMillis()}")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isReady = false
    }
}
