package com.voicebubble

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * The "Google" engine: Android's own speech recognizer (Google's speech service, the same kind Gboard voice typing
 * uses). Fast, accurate, any language, punctuation on Android 13+, words appear while you talk. Audio goes to Google
 * unless the phone has the offline pack for that language. Runs on the main thread (Android requires it).
 *
 * Google stops by itself after a pause; while you haven't tapped stop it starts again right away and the pieces are
 * joined, so you can talk as long as you like.
 */
class GoogleSpeech(
    private val ctx: Context,
    private val lang: String?,
    /** Words to hear well (your command word, names): Android 13+. */
    private val bias: List<String> = emptyList(),
    private val onText: (String) -> Unit,
    private val onLevel: (Float) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private val pieces = ArrayList<String>()
    private var current = ""
    private var stopping = false
    private var finished = false
    private var onDone: ((String, String?) -> Unit)? = null
    private var lastError: String? = null

    companion object {
        fun available(c: Context) = SpeechRecognizer.isRecognitionAvailable(c)

        /** Google wants a full locale ("en-US"), not just the language. */
        fun locale(lang: String?): String? = when (lang) {
            null, "", "auto" -> null
            "en" -> "en-US"; "he" -> "he-IL"; "de" -> "de-DE"; "fr" -> "fr-FR"; "it" -> "it-IT"; "es" -> "es-ES"
            "pt" -> "pt-BR"; "ar" -> "ar-SA"; "ru" -> "ru-RU"; "nl" -> "nl-NL"; "tr" -> "tr-TR"
            else -> lang
        }
    }

    /** Only the pieces Google has finished (no longer changing). */
    val settled: String get() = pieces.filter { it.isNotBlank() }.joinToString(" ").trim()

    val text: String get() = (pieces + current).filter { it.isNotBlank() }.joinToString(" ").trim()

    fun start() {
        sr = SpeechRecognizer.createSpeechRecognizer(ctx).apply { setRecognitionListener(listener) }
        listen()
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        locale(lang)?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        // Wait longer before deciding you've finished (some phones listen to this).
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
        // Capitals and punctuation, like Gboard (Android 13 and newer).
        if (Build.VERSION.SDK_INT >= 33) {
            putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            if (bias.isNotEmpty()) putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(bias))
        }
    }

    private fun listen() {
        if (finished) return
        runCatching { sr?.startListening(intent()) }.onFailure { lastError = it.message; finish() }
    }

    /** You tapped stop: the last words are finished off, then [done] gets the whole text (and an error, if any). */
    fun stop(done: (String, String?) -> Unit) {
        onDone = done
        stopping = true
        runCatching { sr?.stopListening() }
        // Some phones never answer after stopping: don't wait forever.
        main.postDelayed({ finish() }, 3500)
    }

    fun cancel() {
        finished = true
        runCatching { sr?.cancel(); sr?.destroy() }
        sr = null
    }

    private fun finish() {
        if (finished) return
        finished = true
        runCatching { sr?.destroy() }
        sr = null
        onDone?.invoke(text, if (text.isEmpty()) lastError else null)
    }

    private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val t = best(partialResults)
            if (t.isNotEmpty()) { current = t; onText(text) }
        }

        override fun onResults(results: Bundle?) {
            val t = best(results).ifEmpty { current }
            if (t.isNotBlank()) pieces += t
            current = ""
            onText(text)
            if (stopping) finish() else listen()   // still talking: carry on
        }

        override fun onError(error: Int) {
            if (current.isNotBlank()) { pieces += current; current = "" }
            if (stopping) { finish(); return }
            when (error) {
                // A pause with nothing new, or Google stopping by itself: listen again.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listen()
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> main.postDelayed({ listen() }, 300)
                else -> {
                    lastError = when (error) {
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "no internet (Google's speech needs it unless the offline pack is installed)"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "no microphone permission"
                        SpeechRecognizer.ERROR_AUDIO -> "the microphone is busy"
                        12, 13 -> "Google doesn't support this language here"   // LANGUAGE_NOT_SUPPORTED / UNAVAILABLE
                        else -> "Google speech error $error"
                    }
                    finish()
                }
            }
        }
    }
}
