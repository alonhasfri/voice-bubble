package com.voicebubble

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig

/**
 * Parakeet (NVIDIA, 0.6B, sherpa-onnx): the offline backup. More accurate and much faster than Whisper on a phone,
 * no internet needed. Used by itself when Google / Cloud can't be (no internet, or on a phone call), or all the time
 * if you pick it. English and 24 other European languages (not Hebrew).
 */
object Parakeet {
    val model = Live.LiveModel("parakeet", "Parakeet · offline backup",
        "NVIDIA Parakeet 0.6B · 672 MB · more accurate than Whisper on a phone, no internet needed · English + 24 European languages",
        "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8", "encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx",
        listOf("encoder.int8.onnx" to 653_312_901L, "decoder.int8.onnx" to 11_845_274L, "joiner.int8.onnx" to 6_355_277L, "tokens.txt" to 93_939L))

    /** The languages it knows (it finds which one by itself). */
    private val langs = setOf("en", "de", "fr", "es", "it", "pt", "nl", "ru", "uk", "pl", "cs", "sk", "sl", "hr", "bg", "ro",
        "hu", "el", "da", "sv", "fi", "et", "lv", "lt", "mt")

    fun ready(c: Context) = Live.isDownloaded(c, model)
    fun supports(lang: String) = lang == "auto" || lang in langs

    private val lock = Any()
    private var recognizer: OfflineRecognizer? = null
    @Volatile var lastError: String? = null

    fun ensureLoaded(c: Context): Boolean = synchronized(lock) {
        if (recognizer != null) return true
        if (!ready(c)) return false
        return try {
            val f = { n: String -> Live.file(c, model, n).path }
            recognizer = OfflineRecognizer(null, OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(encoder = f(model.encoder), decoder = f(model.decoder), joiner = f(model.joiner)),
                    tokens = f("tokens.txt"),
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
                    modelType = "nemo_transducer",
                ),
                decodingMethod = "greedy_search",
            ))
            lastError = null
            true
        } catch (e: Throwable) {
            lastError = (e.message ?: e.javaClass.simpleName).take(120)
            recognizer = null
            false
        }
    }

    /** 16 kHz mono samples to text, or null when it can't. */
    fun transcribe(c: Context, samples: FloatArray): String? = synchronized(lock) {
        if (!ensureLoaded(c)) return null
        val r = recognizer ?: return null
        return try {
            val st = r.createStream()
            // A little silence at the end lets it finish the last word.
            st.acceptWaveform(samples + FloatArray(16000 / 4), 16000)
            r.decode(st)
            val t = r.getResult(st).text.trim()
            st.release()
            t
        } catch (e: Throwable) { lastError = e.message; null }
    }

    fun release() = synchronized(lock) { runCatching { recognizer?.release() }; recognizer = null }
}
