package com.voicebubble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Your own voice commands: "if I say this → do this". A command is a phrase plus one or more actions, made in
 * Explore → Create a command (no code). Said after the command word ("out of context, spicy"), or, if you choose,
 * on its own (the whole dictation is just the phrase). Shared in packs and on the marketplace.
 */
object CustomCommands {
    /** What a command can do. [value] depends on the kind. */
    class Action(val kind: String, val value: String) {
        fun toJson(): JSONObject = JSONObject().put("kind", kind).put("value", value)
    }

    class Cmd(val id: String, val phrase: String, val actions: List<Action>, val bare: Boolean = false) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("phrase", phrase).put("bare", bare)
            .put("actions", JSONArray(actions.map { it.toJson() }))
    }

    /** The kinds of action, with how they read. */
    val kinds = listOf(
        "type" to "Type this text",
        "ai" to "AI: change what I just said (an instruction)",
        "reply" to "Reply to the chat on screen (a tone or instruction)",
        "translate" to "Translate into a language (empty = stop)",
        "persona" to "Talk like a character (empty = normal voice)",
        "mode" to "Turn on a mode (empty = mode off)",
        "feature" to "Turn a feature on or off",
        "open" to "Open an app",
    )

    fun describe(a: Action): String = when (a.kind) {
        "type" -> "Type \"${a.value.take(40)}\""
        "ai" -> "AI: ${a.value}"
        "reply" -> "Reply: ${a.value.ifEmpty { "suggestions" }}"
        "translate" -> if (a.value.isEmpty()) "Stop translating" else "Translate into ${a.value}"
        "persona" -> if (a.value.isEmpty()) "Normal voice" else "Talk like ${a.value}"
        "mode" -> if (a.value.isEmpty()) "Mode off" else "${a.value} on"
        "feature" -> a.value.split(':').let { p -> "${Commands.Feature.values().firstOrNull { it.name == p[0] }?.title ?: p[0]} ${if (p.getOrNull(1) == "1") "on" else "off"}" }
        "open" -> "Open ${a.value.substringAfter('|', a.value)}"
        else -> a.kind
    }

    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)

    fun fromJson(o: JSONObject): Cmd? = runCatching {
        val acts = o.optJSONArray("actions")?.let { a -> (0 until minOf(a.length(), 8)).mapNotNull { i ->
            a.optJSONObject(i)?.let { j -> Action(j.optString("kind"), j.optString("value").take(600)).takeIf { it.kind in kinds.map { k -> k.first } } }
        } } ?: emptyList()
        Cmd(o.optString("id").ifEmpty { "c" + System.nanoTime() }, o.getString("phrase").trim().take(60), acts, o.optBoolean("bare"))
            .takeIf { it.phrase.isNotEmpty() && it.actions.isNotEmpty() }
    }.getOrNull()

    fun all(c: Context): List<Cmd> = runCatching {
        val a = JSONArray(sp(c).getString("customCmds", "[]"))
        (0 until a.length()).mapNotNull { fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun save(c: Context, cmd: Cmd) {
        val list = all(c).filter { it.id != cmd.id } + cmd
        sp(c).edit().putString("customCmds", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    fun delete(c: Context, id: String) =
        sp(c).edit().putString("customCmds", JSONArray(all(c).filter { it.id != id }.map { it.toJson() }).toString()).apply()

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Do these words say this phrase? Word by word, small mishearings allowed. */
    fun matches(said: String, phrase: String): Boolean {
        val a = norm(said).split(' ').filter { it.isNotEmpty() }
        val b = norm(phrase).split(' ').filter { it.isNotEmpty() }
        if (a.isEmpty() || a.size != b.size) return false
        return a.indices.all { i -> a[i] == b[i] || Words.lev(Words.sound(a[i]), Words.sound(b[i])) <= maxOf(0, b[i].length / 4) }
    }

    fun find(c: Context, said: String): Cmd? = all(c).firstOrNull { matches(said, it.phrase) }

    /** A whole dictation that is just a command's phrase (for commands set to work without the command word). */
    fun findBare(c: Context, said: String): Cmd? = all(c).firstOrNull { it.bare && matches(said, it.phrase) }
}
