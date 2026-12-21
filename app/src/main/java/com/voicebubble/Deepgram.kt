package com.voicebubble

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The "Deepgram" engine: Nova-3, streamed. The audio goes to Deepgram as you talk and the words come back as you
 * talk, so the text is ready the moment you stop. Your own key (deepgram.com, $200 free credit). Audio goes to Deepgram.
 */
object Deepgram {
    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)
    fun key(c: Context) = sp(c).getString("deepgramKey", "")!!.trim()
    fun setKey(c: Context, k: String) = sp(c).edit().putString("deepgramKey", k.trim()).apply()
    fun hasKey(c: Context) = key(c).isNotEmpty()

    private val http by lazy { OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build() }

    /** "auto" = Nova-3's multilingual mode; otherwise the language you speak. */
    private fun langParam(lang: String) = if (lang == "auto" || lang.isBlank()) "multi" else lang

    /** Words Deepgram should hear well (your command word): "keyterm" works for English. */
    @Volatile var keyterms: List<String> = emptyList()

    private fun query(lang: String) = "model=nova-3&smart_format=true&punctuate=true&language=${langParam(lang)}" +
        (if (lang == "en") keyterms.joinToString("") { "&keyterm=" + java.net.URLEncoder.encode(it, "UTF-8") } else "")

    fun pcm(samples: FloatArray): ByteArray {
        val b = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32767).toInt()
            b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte()
        }
        return b
    }

    /** One recording at once (backup when streaming didn't work). Null when it can't. */
    fun transcribe(c: Context, samples: FloatArray, lang: String): String? = runCatching {
        val req = Request.Builder().url("https://api.deepgram.com/v1/listen?${query(lang)}")
            .header("Authorization", "Token ${key(c)}")
            .post(Cloud.wav(samples).toRequestBody("audio/wav".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            JSONObject(r.body!!.string()).getJSONObject("results").getJSONArray("channels").getJSONObject(0)
                .getJSONArray("alternatives").getJSONObject(0).optString("transcript").trim()
        }
    }.getOrNull()

    /** One dictation, streamed. */
    class Stream(private val key: String, private val lang: String, private val onText: (String) -> Unit) : WebSocketListener() {
        private var ws: WebSocket? = null
        private val finals = ArrayList<String>()
        @Volatile private var interim = ""
        private val closed = CountDownLatch(1)
        /** Why it stopped working, or null. */
        @Volatile var error: String? = null
            private set

        /** Only the words Deepgram has finished (no longer changing). */
        val settled: String get() = synchronized(finals) { finals.filter { it.isNotBlank() }.joinToString(" ").trim() }

        val text: String get() = synchronized(finals) { (finals + interim).filter { it.isNotBlank() }.joinToString(" ").trim() }

        fun start() {
            val url = "wss://api.deepgram.com/v1/listen?${query(lang)}&encoding=linear16&sample_rate=16000&channels=1&interim_results=true"
            ws = http.newWebSocket(Request.Builder().url(url).header("Authorization", "Token $key").build(), this)
        }

        fun feed(samples: FloatArray) {
            if (samples.isEmpty() || error != null) return
            ws?.send(pcm(samples).toByteString())
        }

        /** No more audio: waits (briefly) for the last words, then returns the whole text, or null when it failed. */
        fun finish(timeoutMs: Long = 4000): String? {
            runCatching { ws?.send("{\"type\":\"CloseStream\"}") }
            closed.await(timeoutMs, TimeUnit.MILLISECONDS)
            runCatching { ws?.close(1000, null) }
            return text.takeIf { it.isNotEmpty() || error == null }
        }

        fun cancel() { runCatching { ws?.cancel() }; closed.countDown() }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (o.optString("type") != "Results") return
            val t = o.optJSONObject("channel")?.optJSONArray("alternatives")?.optJSONObject(0)?.optString("transcript")?.trim().orEmpty()
            synchronized(finals) {
                if (o.optBoolean("is_final")) { if (t.isNotEmpty()) finals += t; interim = "" } else interim = t
            }
            onText(this.text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {}
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.countDown() }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            error = when (response?.code) {
                401, 403 -> "the Deepgram key doesn't work"
                402 -> "the Deepgram credit is used up"
                400 -> "Deepgram doesn't support this language"
                null -> "no internet"
                else -> "Deepgram error ${response.code}"
            }
            closed.countDown()
        }
    }
}
