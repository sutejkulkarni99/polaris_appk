package com.quietpanel.app.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * "Local voice" profile: speech recognition and the spoken reply happen on the phone
 * (Android's recognizer, offline when the language pack is installed, and Android's TTS).
 * Polaris only gets the recognised text and returns the answer + actions.
 */
class LocalSpeech(
    private val context: Context,
    private val langProvider: () -> String = { "en" }
) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var appliedTtsLang: String? = null
    @Volatile var ttsReady = false
        private set
    private var onSpoken: (() -> Unit)? = null
    var lastError: String? = null
        private set

    val sttAvailable: Boolean get() = try { SpeechRecognizer.isRecognitionAvailable(context) } catch (_: Exception) { false }

    fun initTts() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            main.post {
                val t = tts ?: return@post
                if (status == TextToSpeech.SUCCESS) {
                    syncLanguage()
                    t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { main.post { val cb = onSpoken; onSpoken = null; cb?.invoke() } }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { main.post { val cb = onSpoken; onSpoken = null; cb?.invoke() } }
                    })
                } else {
                    ttsReady = false; lastError = "TTS init failed"
                }
            }
        }
    }

    fun syncLanguage() {
        val t = tts ?: return
        val lang = if (langProvider() == "de") "de" else "en"
        val locale = if (lang == "de") Locale.GERMANY else Locale.US
        val r = t.setLanguage(locale)
        ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        appliedTtsLang = lang
    }

    /** Speak; [done] runs when finished or stopped by an error. Returns false if TTS is not ready. */
    fun speak(text: String, done: () -> Unit): Boolean {
        val t = tts ?: return false
        if (appliedTtsLang != langProvider()) syncLanguage()
        if (!ttsReady || text.isBlank()) return false
        onSpoken = done
        val id = "qp" + System.currentTimeMillis()
        if (Build.VERSION.SDK_INT >= 21) t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id)
        return true
    }

    fun stopSpeaking() {
        onSpoken = null
        try { tts?.stop() } catch (_: Exception) {}
    }

    val isSpeaking: Boolean get() = try { tts?.isSpeaking == true } catch (_: Exception) { false }

    /**
     * One recognition turn. [partial] gets live text, [done] gets the final text (or null + an error reason).
     * Errors that mean "local recognition does not work here" set [fatal] = true so the caller can fall back to Polaris.
     */
    fun listen(partial: (String) -> Unit, level: (Float) -> Unit, done: (text: String?, err: String?, fatal: Boolean) -> Unit) {
        cancelListen()
        val r = try { SpeechRecognizer.createSpeechRecognizer(context) } catch (e: Exception) { null }
        if (r == null) { done(null, "No speech recognizer", true); return }
        recognizer = r
        var finished = false
        fun end(t: String?, e: String?, fatal: Boolean) {
            if (finished) return
            finished = true
            main.post { try { r.destroy() } catch (_: Exception) {}; if (recognizer === r) recognizer = null; done(t, e, fatal) }
        }
        val isDe = langProvider() == "de"
        val langTag = if (isDe) "de-DE" else "en-US"
        val notCaught = if (isDe) "Nicht verstanden" else "Didn't catch that"
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f) * 0.6f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> end(null, notCaught, false)
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, SpeechRecognizer.ERROR_CLIENT -> end(null, "Local recognizer error $error", true)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_AUDIO -> end(null, "Mic busy ($error)", false)
                    else -> end(null, "Recognizer error $error", true)
                }
            }
            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (t.isNullOrBlank()) end(null, notCaught, false) else end(t, null, false)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) partial(it) }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (Build.VERSION.SDK_INT >= 23) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        }
        try { r.startListening(i) } catch (e: Exception) { end(null, "Recognizer: ${e.message}", true) }
        // safety net
        main.postDelayed({ if (!finished) { try { r.stopListening() } catch (_: Exception) {} } }, 10_000L)
        main.postDelayed({ end(null, notCaught, false) }, 14_000L)
    }

    fun cancelListen() {
        val r = recognizer ?: return
        recognizer = null
        try { r.cancel() } catch (_: Exception) {}
        try { r.destroy() } catch (_: Exception) {}
    }

    fun shutdown() {
        cancelListen()
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        tts = null; ttsReady = false
    }
}
