package com.voicebubble

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The "Cloud" engine: Whisper large-v3 turbo on Groq (free key from console.groq.com). Much more accurate than the
 * models a phone can run, and back in about a second. Audio goes to Groq. Used with your own key only.
 */
object Cloud {
    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)
    fun key(c: Context) = sp(c).getString("groqKey", "")!!.trim()
    fun setKey(c: Context, k: String) = sp(c).edit().putString("groqKey", k.trim()).apply()
    fun hasKey(c: Context) = key(c).isNotEmpty()

    class Failure(message: String) : Exception(message)

    /** 16 kHz mono samples → a WAV file. */
    fun wav(samples: FloatArray): ByteArray {
        val data = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32767).toInt()
            data[2 * i] = v.toByte(); data[2 * i + 1] = (v shr 8).toByte()
        }
        val out = ByteArrayOutputStream(44 + data.size)
        fun i32(v: Int) { out.write(v); out.write(v shr 8); out.write(v shr 16); out.write(v shr 24) }
        fun i16(v: Int) { out.write(v); out.write(v shr 8) }
        out.write("RIFF".toByteArray()); i32(36 + data.size); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(16000); i32(32000); i16(2); i16(16)
        out.write("data".toByteArray()); i32(data.size); out.write(data)
        return out.toByteArray()
    }

    /**
     * Speech to text. [lang] "auto" lets it detect the language; [toEnglish] translates into English instead.
     * Throws [Failure] with a readable reason (no key, no internet, daily limit…).
     */
    fun transcribe(c: Context, samples: FloatArray, lang: String, prompt: String, toEnglish: Boolean = false): String {
        val key = key(c).ifEmpty { throw Failure("no Groq key") }
        val boundary = "----vb" + System.nanoTime()
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        }
        // Turbo is the fast one; translating into English needs the full large-v3.
        field("model", if (toEnglish) "whisper-large-v3" else "whisper-large-v3-turbo")
        field("response_format", "json")
        field("temperature", "0")
        if (!toEnglish && lang != "auto" && lang.isNotBlank()) field("language", lang)
        if (prompt.isNotBlank()) field("prompt", prompt.takeLast(600))
        body.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
        body.write(wav(samples))
        body.write("\r\n--$boundary--\r\n".toByteArray())
        val url = "https://api.groq.com/openai/v1/audio/" + if (toEnglish) "translations" else "transcriptions"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 8000; readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
                throw Failure(when (code) {
                    401, 403 -> "the Groq key doesn't work"
                    429 -> "Groq's free limit for now is used up"
                    413 -> "too long for one piece"
                    else -> "Groq error $code ${err.take(80)}"
                })
            }
            return JSONObject(conn.inputStream.bufferedReader().readText()).optString("text").trim()
        } catch (e: Failure) { throw e
        } catch (e: java.io.IOException) { throw Failure("no internet")
        } finally { conn.disconnect() }
    }
}
