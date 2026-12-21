package com.voicebubble

import android.content.Context
import org.json.JSONArray

/**
 * Conversation Memory (off until you turn it on).
 *
 * - Short-term: what you dictated in each chat (and, when you ask for a reply or summary, the chat that was on screen
 *   then), kept only in the phone's working memory, per app + chat name, for 30 minutes; never saved, gone when the
 *   bubble is turned off. Lets "reply to that" / "what did I say about…" know the context.
 * - Long-term: facts you tell it ("remember that my exam is Monday"), saved on the phone, editable.
 * Nothing is sent anywhere unless you use an AI command, and then only to the AI you chose. Some apps (banking,
 * passwords) are never remembered; password fields are never read.
 */
object Memory {
    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)

    fun isOn(c: Context) = sp(c).getBoolean("memoryOn", false)
    fun setOn(c: Context, on: Boolean) { sp(c).edit().putBoolean("memoryOn", on).apply(); if (!on) clearChats() }

    // ---------------- apps it never remembers ----------------

    private val alwaysOut = Regex("(?i)bank|wallet|paypal|venmo|revolut|crypto|authenticat|password|1password|bitwarden|lastpass|keepass|\\.pay|health")

    fun excluded(c: Context, app: String?): Boolean =
        app == null || alwaysOut.containsMatchIn(app) || app in (sp(c).getStringSet("memoryExclude", emptySet()) ?: emptySet())

    fun setExcluded(c: Context, apps: Set<String>) = sp(c).edit().putStringSet("memoryExclude", apps).apply()
    fun excludedApps(c: Context): Set<String> = sp(c).getStringSet("memoryExclude", emptySet()) ?: emptySet()

    // ---------------- short-term, per chat (RAM only) ----------------

    class Entry(val mine: Boolean, val text: String, val at: Long)
    class Chat(val key: String, val app: String, val title: String?) {
        val entries = ArrayList<Entry>()
        var last = 0L
    }

    private val chats = LinkedHashMap<String, Chat>()
    private const val IDLE_MS = 30 * 60_000L

    private fun key(app: String, title: String?) = app + "|" + (title ?: "")

    @Synchronized private fun prune() {
        val now = System.currentTimeMillis()
        chats.values.removeAll { now - it.last > IDLE_MS }
    }

    @Synchronized private fun chat(app: String, title: String?): Chat {
        prune()
        return chats.getOrPut(key(app, title)) { Chat(key(app, title), app, title) }
    }

    /** You dictated something here. */
    @Synchronized fun noteDictation(c: Context, app: String?, title: String?, text: String) {
        if (!isOn(c) || excluded(c, app) || text.isBlank()) return
        val ch = chat(app!!, title)
        ch.entries += Entry(true, text.take(500), System.currentTimeMillis())
        while (ch.entries.count { it.mine } > 10) ch.entries.remove(ch.entries.first { it.mine })
        ch.last = System.currentTimeMillis()
    }

    /** The chat on screen when you asked for a reply or summary. */
    @Synchronized fun noteScreen(c: Context, app: String?, title: String?, screen: String) {
        if (!isOn(c) || excluded(c, app) || screen.isBlank()) return
        val ch = chat(app!!, title)
        ch.entries += Entry(false, screen.takeLast(1500), System.currentTimeMillis())
        while (ch.entries.count { !it.mine } > 2) ch.entries.remove(ch.entries.first { !it.mine })
        ch.last = System.currentTimeMillis()
    }

    /** What it remembers about this chat, for the AI (at most ~2000 characters), or "" when nothing. */
    @Synchronized fun contextFor(c: Context, app: String?, title: String?): String {
        if (!isOn(c) || excluded(c, app)) return ""
        prune()
        val ch = chats[key(app!!, title)] ?: return ""
        val sb = StringBuilder()
        for (e in ch.entries.sortedBy { it.at }) sb.append(if (e.mine) "I said: " else "Chat on screen earlier: ").append(e.text).append("\n")
        return sb.toString().takeLast(2000).trim()
    }

    /** Your own dictations in this chat (for "what did I say about…"). */
    @Synchronized fun mine(c: Context, app: String?, title: String?): List<String> {
        if (!isOn(c)) return emptyList()
        prune()
        return chats[key(app ?: "", title)]?.entries?.filter { it.mine }?.map { it.text } ?: emptyList()
    }

    @Synchronized fun chatsNow(): List<Chat> { prune(); return chats.values.toList() }
    @Synchronized fun forgetChat(app: String?, title: String?) { chats.remove(key(app ?: "", title)) }
    @Synchronized fun forgetChatKey(k: String) { chats.remove(k) }
    @Synchronized fun clearChats() = chats.clear()

    // ---------------- long-term facts ----------------

    fun facts(c: Context): List<String> = runCatching {
        val a = JSONArray(sp(c).getString("memoryFacts", "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    fun saveFacts(c: Context, list: List<String>) =
        sp(c).edit().putString("memoryFacts", JSONArray(list.map { it.trim().take(200) }.filter { it.isNotEmpty() }.distinct().take(50)).toString()).apply()

    fun remember(c: Context, fact: String) = saveFacts(c, facts(c) + fact)
    fun forgetLastFact(c: Context): String? = facts(c).lastOrNull()?.also { saveFacts(c, facts(c).dropLast(1)) }

    /** Facts for AI prompts ("" when memory is off or there are none). */
    fun factsNote(c: Context): String {
        if (!isOn(c)) return ""
        val f = facts(c)
        return if (f.isEmpty()) "" else "\n\nThings the user asked you to remember about them (use only when relevant):\n" + f.joinToString("\n") { "- $it" }
    }

    fun forgetAll(c: Context) { clearChats(); saveFacts(c, emptyList()) }
}
