package com.voicebubble

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Translating while you talk, piece by piece: while you say sentence 2, sentence 1 is being translated; while you say 3,
 * sentence 2. When you stop only the last piece is left, so the translation is ready almost at once. Nothing is typed
 * while you talk (only shown next to the bubble); the whole translation goes in when you stop.
 */
class PreTranslate(private val c: Context, private val target: String, private val onProgress: () -> Unit = {}) {
    private val done = ConcurrentHashMap<String, String>()
    private val pending = ConcurrentHashMap<String, Future<String?>>()
    private val pool = Executors.newFixedThreadPool(3)
    @Volatile var lastSource = ""
        private set

    companion object {
        /** Sentences; a long one (or text with no full stops) in pieces of about 12 words, at a comma when there is one. */
        fun chunks(text: String): List<String> {
            val out = ArrayList<String>()
            for (sentence in text.trim().split(Regex("(?<=[.!?…؟])\\s+")).filter { it.isNotBlank() }) {
                val words = sentence.split(Regex("\\s+"))
                if (words.size <= 16) { out += sentence; continue }
                var start = 0
                while (start < words.size) {
                    var end = minOf(words.size, start + 12)
                    // End at a comma nearby, if there is one.
                    (end - 1 downTo start + 6).firstOrNull { words[it].endsWith(",") }?.let { end = it + 1 }
                    if (words.size - end < 4) end = words.size
                    out += words.subList(start, end).joinToString(" ")
                    start = end
                }
            }
            return out
        }

        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    }

    private fun start(chunk: String, before: String?) {
        val k = key(chunk)
        if (k.isEmpty() || done.containsKey(k) || pending.containsKey(k)) return
        pending[k] = pool.submit<String?> {
            runCatching { Ai.translateChunk(c, chunk, target, before) }.getOrNull()?.also { done[k] = it; onProgress() }
        }
    }

    /** The text so far: every finished piece (all but the last, which may still be growing) starts translating now. */
    fun feed(text: String) {
        lastSource = text
        val cs = chunks(text)
        cs.dropLast(1).forEachIndexed { i, ch -> start(ch, cs.getOrNull(i - 1)) }
    }

    /** What's translated so far, in order (for the preview next to the bubble). */
    fun preview(text: String = lastSource): String {
        val out = ArrayList<String>()
        for (ch in chunks(text)) out += done[key(ch)] ?: break
        return out.joinToString(" ")
    }

    /** You stopped: the pieces not done yet (usually just the last), then the whole translation. Null when it couldn't. */
    fun finish(text: String): String? {
        val cs = chunks(text)
        cs.forEachIndexed { i, ch -> start(ch, cs.getOrNull(i - 1)) }
        val parts = cs.map { ch ->
            val k = key(ch)
            done[k] ?: runCatching { pending[k]?.get(20, TimeUnit.SECONDS) }.getOrNull() ?: return null
        }
        return parts.joinToString(" ").trim().ifEmpty { null }
    }

    fun close() { pool.shutdownNow() }
}
