package com.example.vision

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * Multilingual Text-to-Speech assistant that greets recognized students on check-in
 * using the exact "Marhaban [FirstName] [LastName]" greeting in Arabic or French.
 */
class VoiceAssistantPlayer(context: Context) {

    private var tts: TextToSpeech? = null

    @Volatile
    private var isReady: Boolean = false

    @Volatile
    private var pendingSpeech: Pair<String, String>? = null

    init {
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    isReady = true
                    tts?.setSpeechRate(0.95f)
                    pendingSpeech?.let { (name, lang) ->
                        pendingSpeech = null
                        speakNow(name, lang)
                    }
                } else {
                    Log.w("VoiceAssistantPlayer", "TTS init failed with status=$status")
                }
            }
        }
    }

    fun speakStudentGreeting(
        studentFullName: String,
        enabled: Boolean,
        voiceLanguage: String
    ) {
        if (!enabled || studentFullName.isBlank()) return
        if (!isReady) {
            pendingSpeech = studentFullName to voiceLanguage
            return
        }
        speakNow(studentFullName, voiceLanguage)
    }

    private fun speakNow(studentFullName: String, voiceLanguage: String) {
        val engine = tts ?: return
        runCatching {
            val isArabic = voiceLanguage.equals("AR", ignoreCase = true)
            val targetLocale = if (isArabic) Locale.forLanguageTag("ar") else Locale.FRANCE
            val langResult = engine.setLanguage(targetLocale)
            val phrase = if (isArabic && langResult != TextToSpeech.LANG_MISSING_DATA &&
                langResult != TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                buildGreetingPhrase(studentFullName, "AR")
            } else {
                if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                    langResult == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    engine.setLanguage(Locale.FRANCE)
                }
                buildGreetingPhrase(studentFullName, "FR")
            }
            engine.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "horizon_greeting_${System.nanoTime()}")
        }
    }

    fun release() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        isReady = false
    }

    companion object {
        fun buildGreetingPhrase(studentFullName: String, voiceLanguage: String): String {
            val cleanName = studentFullName.trim()
            return if (voiceLanguage.equals("AR", ignoreCase = true)) {
                "مرحباً $cleanName"
            } else {
                "Marhaban $cleanName"
            }
        }
    }
}
