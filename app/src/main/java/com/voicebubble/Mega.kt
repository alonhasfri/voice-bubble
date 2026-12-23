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

    // ---------------- Smart Mega: the room, the internet, and what worked for you ----------------

    var Context.doubleCheckInNoise: Boolean
        get() = sp(this).getBoolean("megaNoiseCheck", true)
        set(v) = sp(this).edit().putBoolean("megaNoiseCheck", v).apply()
    var Context.megaLearn: Boolean
        get() = sp(this).getBoolean("megaLearn", true)
        set(v) = sp(this).edit().putBoolean("megaLearn", v).apply()

    /** How the last recordings sounded: background loudness and speech loudness (100 ms frames). */
    class Room(val noise: Float, val speech: Float) {
        val noisy get() = noise >= 0.012f && speech / maxOf(noise, 1e-4f) < 6f
        val quiet get() = speech < 0.03f
    }

    fun room(audio: FloatArray): Room? {
        val rms = Audio.frameRms(audio)
        if (rms.size < 5) return null
        val sorted = rms.sortedArray()
        // The quietest part is the room; the loud part is you.
        return Room(sorted[(sorted.size * 0.15).toInt()], sorted[(sorted.size * 0.9).toInt().coerceAtMost(sorted.size - 1)])
    }

    /** A noisy recording a minute ago means it's probably still noisy now. */
    @Volatile private var noisyAt = 0L
    fun noisyNow() = System.currentTimeMillis() - noisyAt < 3 * 60_000L
    fun noteRoom(r: Room?) { if (r?.noisy == true) noisyAt = System.currentTimeMillis() }

    /** Quiet speech made louder before it's turned into text (helps Whisper, Parakeet and Groq). */
    fun louder(audio: FloatArray): FloatArray {
        if (audio.isEmpty()) return audio
        val peaks = audio.map { Math.abs(it) }.sorted()
        val peak = peaks[(peaks.size * 0.995).toInt().coerceAtMost(peaks.size - 1)]
        if (peak >= 0.3f || peak < 1e-4f) return audio
        val gain = minOf(0.6f / peak, 6f)
        return FloatArray(audio.size) { (audio[it] * gain).coerceIn(-1f, 1f) }
    }

    // How good the internet is: Android's estimate, and how long Deepgram takes to answer (checked now and then).
    @Volatile private var rttMs = -1L
    @Volatile private var probedAt = 0L

    fun probe() {
        if (System.currentTimeMillis() - probedAt < 60_000L) return
        probedAt = System.currentTimeMillis()
        Thread {
            rttMs = runCatching {
                val t = System.nanoTime()
                (java.net.URL("https://api.deepgram.com/").openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 3000; readTimeout = 3000; requestMethod = "HEAD"
                }.let { it.responseCode; it.disconnect() }
                (System.nanoTime() - t) / 1_000_000
            }.getOrDefault(5000L)
        }.start()
    }

    fun weakNet(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        caps.linkUpstreamBandwidthKbps in 1..299 || rttMs > 1500
    }.getOrDefault(false)

    // What worked: per engine and room (quiet / noisy): uses, failures, corrections (undo / correction soon after).
    private fun cond(noisy: Boolean) = if (noisy) "noisy" else "quiet"
    private fun score(c: Context) = runCatching { org.json.JSONObject(sp(c).getString("megaScore", "{}")!!) }.getOrDefault(org.json.JSONObject())

    private fun bump(c: Context, engine: String, noisy: Boolean, field: String) {
        if (!c.megaLearn) return
        val all = score(c)
        val k = "$engine|${cond(noisy)}"
        val o = all.optJSONObject(k) ?: org.json.JSONObject()
        o.put(field, o.optInt(field) + 1)
        all.put(k, o)
        sp(c).edit().putString("megaScore", all.toString()).apply()
    }

    /** How often this engine went wrong for you here (null until it has been used 5 times). */
    fun badRate(c: Context, engine: String, noisy: Boolean): Double? {
        val o = score(c).optJSONObject("$engine|${cond(noisy)}") ?: return null
        val n = o.optInt("n")
        return if (n < 5) null else (o.optInt("fail") + o.optInt("bad")).toDouble() / n
    }

    private class Use(val engine: String, val noisy: Boolean, val at: Long)
    @Volatile private var lastUse: Use? = null

    /** A dictation was typed by [engine]. */
    fun used(c: Context, engine: String, noisy: Boolean) {
        bump(c, engine, noisy, "n")
        lastUse = Use(engine, noisy, System.currentTimeMillis())
    }

    fun failed(c: Context, engine: String, noisy: Boolean) { bump(c, engine, noisy, "n"); bump(c, engine, noisy, "fail") }

    /** Undo, "scratch that" or a correction soon after: that text was probably wrong. */
    fun corrected(c: Context) {
        val u = lastUse ?: return
        if (System.currentTimeMillis() - u.at > 30_000) return
        lastUse = null
        bump(c, u.engine, u.noisy, "bad")
    }

    fun forget(c: Context) = sp(c).edit().remove("megaScore").apply()

    // How you talk: speed (words a second) and mixing languages (Hebrew and English in one message).
    @Volatile private var mixedAt = 0L
    @Volatile var wordsPerSecond = 0.0
        private set

    fun noteSpeech(text: String, seconds: Float) {
        val words = text.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }
        if (seconds > 1f && words >= 3) wordsPerSecond = words / seconds.toDouble()
        val latin = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        val other = text.count { it.isLetter() && it.code > 0x24F }
        if (latin >= 3 && other >= 3) mixedAt = System.currentTimeMillis()
    }

    /** How many words your last few dictations in [app] had (kept per app, last 6). */
    fun noteLength(c: Context, app: String?, text: String) {
        val words = text.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }
        if (words == 0) return
        val k = "megaLen_" + (app ?: "?")
        val old = sp(c).getString(k, "").orEmpty().split(',').filter { it.isNotBlank() }
        sp(c).edit().putString(k, (old + words.toString()).takeLast(6).joinToString(",")).apply()
    }

    /**
     * This dictation will probably be short (a word or a few): in a one-line box (search, game chat) unless you
     * usually say long things in this app, or when what you said in this app lately was mostly short.
     */
    fun expectShort(c: Context, app: String?, oneLineBox: Boolean): Boolean {
        val past = sp(c).getString("megaLen_" + (app ?: "?"), "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        return shortGuess(past, oneLineBox)
    }

    fun shortGuess(past: List<Int>, oneLineBox: Boolean): Boolean {
        val median = past.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        return when {
            median == null -> oneLineBox
            past.size >= 3 && median <= 3 -> true
            oneLineBox -> median <= 8
            else -> false
        }
    }

    /** You mixed languages lately: Whisper (Groq) with no fixed language handles that best. */
    fun mixingNow() = System.currentTimeMillis() - mixedAt < 10 * 60_000L

    /** Why Mega picked what it picked (shown in Speech model). */
    @Volatile var lastWhy = ""

    /** The engine to use now. */
    fun pick(c: Context, lang: String, online: Boolean, inCall: Boolean, whisperReady: Boolean, short: Boolean = false, quiet: Boolean = false): String {
        val noisy = noisyNow()
        val weak = online && weakNet(c)
        // Online engines that can work right now, in the usual order.
        var online3 = listOfNotNull(
            "deepgram".takeIf { online && Deepgram.hasKey(c) && !skipped(c, "deepgram") && lang !in badLangs(c) },
            "cloud".takeIf { online && Cloud.hasKey(c) && !skipped(c, "cloud") },
            "google".takeIf { online && !inCall && GoogleSpeech.available(c) },
        )
        // Weak internet: Google copes best; then the offline one before the uploads.
        if (weak) online3 = online3.sortedBy { if (it == "google") 0 else 1 }
        // Mixing languages: Groq (Whisper, language detected) first. Fast talking: the cloud engines before Google.
        if (mixingNow()) online3 = online3.sortedBy { if (it == "cloud") 0 else 1 }
        else if (wordsPerSecond > 3.3) online3 = online3.sortedBy { if (it == "google") 1 else 0 }
        // Learned: an engine that often went wrong for you here moves down (default ~15%).
        online3 = online3.sortedBy { badRate(c, it, noisy) ?: 0.15 }
        // Something short (a word or a few): Google, it starts and finishes fastest. Not when mixing languages.
        if (short && !quiet && !mixingNow()) online3 = online3.sortedBy { if (it == "google") 0 else 1 }
        // Talking quietly: Google opens the mic itself, so its sound can't be boosted. The others first.
        if (quiet) online3 = online3.sortedBy { if (it == "google") 1 else 0 }
        val offline = "parakeet".takeIf { Parakeet.ready(c) && Parakeet.supports(lang) }
        val pick = when {
            quiet && offline != null && online3.firstOrNull() == "google" -> offline
            weak && offline != null && online3.firstOrNull() != "google" -> offline
            online3.isNotEmpty() -> online3.first()
            offline != null -> offline
            whisperReady -> "whisper"
            online && GoogleSpeech.available(c) -> "google"   // on a call, nothing else ready: still try
            else -> "whisper"
        }
        lastWhy = listOfNotNull(if (!online) "no internet" else if (weak) "weak internet" else "good internet",
            if (noisy) "noisy" else "quiet", if (inCall) "on a call" else null, if (mixingNow()) "mixing languages" else null,
            if (wordsPerSecond > 3.3) "fast talking" else null, if (short) "short" else null, if (quiet) "quiet voice" else null).joinToString(" · ")
        return pick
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
