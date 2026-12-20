package com.voicebubble

import android.content.Context

/**
 * "Mega": picks the best engine for each dictation by itself, and (Mega Best) has two engines hear the same recording
 * and keeps the better text.
 *
 * Order: Deepgram → Groq → Google → Parakeet → the phone's Whisper. An engine is skipped when it can't be used right now:
 * no key, no internet, a phone call (Google can't listen then), a language it doesn't know, or it failed recently
 * (credit used up, daily limit), so the next dictation doesn't wait for it to fail again.
 */
object Mega {
    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)

    var Context.megaBest: Boolean
        get() = sp(this).getBoolean("megaBest", false)
        set(v) = sp(this).edit().putBoolean("megaBest", v).apply()

    /** The engine's name as shown everywhere (Home tile, Options, quick menu). */
    fun engineName(c: Context): String {
        val p = Prefs(c)
        return when (p.engine) {
            "mega" -> if (c.megaBest) "Mega Best" else "Mega Auto"
            "deepgram" -> "Deepgram"
            "cloud" -> "Groq (Cloud Whisper)"
            "google" -> "Google · like Gboard"
            "parakeet" -> "Parakeet (offline)"
            "live" -> Live.byId(p.liveModelId).title
            else -> Models.byId(p.modelId).title.substringBefore(" (")
        }
    }

    private fun skipped(c: Context, engine: String) = sp(c).getLong("megaSkip_$engine", 0) > System.currentTimeMillis()

    /** An engine failed in a way that won't fix itself soon: leave it out for a while. */
    fun rest(c: Context, engine: String, hours: Double) =
        sp(c).edit().putLong("megaSkip_$engine", System.currentTimeMillis() + (hours * 3_600_000).toLong()).apply()

    private fun badLangs(c: Context) = sp(c).getStringSet("deepgramBadLangs", emptySet())!!
    fun deepgramBadLang(c: Context, lang: String) = sp(c).edit().putStringSet("deepgramBadLangs", badLangs(c) + lang).apply()

    /** The engine to use now. */
    fun pick(c: Context, lang: String, online: Boolean, inCall: Boolean, whisperReady: Boolean): String = when {
        online && Deepgram.hasKey(c) && !skipped(c, "deepgram") && lang !in badLangs(c) -> "deepgram"
        online && Cloud.hasKey(c) && !skipped(c, "cloud") -> "cloud"
        online && !inCall && GoogleSpeech.available(c) -> "google"
        Parakeet.ready(c) && Parakeet.supports(lang) -> "parakeet"
        whisperReady -> "whisper"
        online && GoogleSpeech.available(c) -> "google"   // on a call, nothing else ready: still try
        else -> "whisper"
    }

    /** Can Mega Best add Groq next to Deepgram right now? */
    fun canDoubleCheck(c: Context) = Cloud.hasKey(c) && !skipped(c, "cloud")

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }

    /**
     * Two engines' text for the same recording → the better one. Same words: the first. Different: the AI merges them
     * (only words one of them heard), or without an AI key the more complete, less broken one.
     */
    fun choose(c: Context, deepgram: String?, groq: String?): String? {
        if (deepgram.isNullOrBlank()) return groq?.takeIf { it.isNotBlank() }
        if (groq.isNullOrBlank() || looksBroken(groq)) return deepgram
        if (looksBroken(deepgram)) return groq
        val a = words(deepgram); val b = words(groq)
        if (a == b) return deepgram
        if (Ai.hasKey(c)) runCatching { Ai.mergeTranscripts(c, deepgram, groq) }.getOrNull()?.let { merged ->
            val m = words(merged)
            val known = (a + b).toSet()
            // Only words they heard, about as long as they were.
            if (m.isNotEmpty() && m.count { it in known } >= m.size * 0.9 && m.size in (minOf(a.size, b.size) * 8 / 10)..(maxOf(a.size, b.size) * 12 / 10 + 1))
                return merged
        }
        // No AI: Whisper large usually gets the words right; Deepgram when Whisper clearly missed some.
        return if (b.size >= a.size * 0.8) groq else deepgram
    }
}
