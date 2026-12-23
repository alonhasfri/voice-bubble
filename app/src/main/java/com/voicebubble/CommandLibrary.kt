package com.voicebubble

import android.content.Context
import org.json.JSONObject

/**
 * Every voice command, with what it does and phrases you can say (the command library). [key] is the command's kind,
 * used to show the ones you use most. Built from the real command syntax in [Commands]; nothing here changes it.
 */
object CommandLibrary {
    class Entry(val key: String, val category: String, val title: String, val what: String, val examples: List<String>, val needsAi: Boolean = false)

    fun all(c: Context): List<Entry> {
        val w = Prefs(c).commandWord
        val modes = Modes.all(c)
        return listOf(
            Entry("Undo", "Editing", "Undo", "Takes back what was just typed. \"Scratch that\" works without the command word.",
                listOf("$w, undo", "scratch that")),
            Entry("Correct", "Editing", "Fix a misheard word", "Swaps a wrong word in what was just typed. With an AI key you can describe it.",
                listOf("$w, correction, author not offer", "$w, correction, author, like the author of a book", "$w, I meant Gojo"), needsAi = false),
            Entry("Rewrite", "Editing", "Rewrite", "Rewrites what you just said, the way you ask.",
                listOf("$w, make this more polite", "$w, make this shorter", "$w, make it less aggressive", "…your text…, $w, make this longer"), needsAi = true),
            Entry("Reply", "Replies", "Reply suggestions", "Reads the chat on screen and offers 3 replies to tap (nothing is sent until you send it).",
                listOf("$w, reply", "$w, reply saying I'll be there at 6", "$w, reply like Gojo"), needsAi = true),
            Entry("Reply", "Replies", "Discord reactions", "A reply in a tone, to the message on screen.",
                listOf("$w, roast that", "$w, make a funny response", "$w, respond professionally"), needsAi = true),
            Entry("Summarize", "Replies", "Summarise", "A short summary of the chat on screen.", listOf("$w, summarise", "$w, sum it up"), needsAi = true),
            Entry("Translate", "Translation", "Translate", "Everything you say comes out in another language until you stop it.",
                listOf("$w, translate to Spanish", "$w, translate into Hebrew", "$w, stop translating")),
            Entry("Persona", "Characters", "Talk like a character", "Rewrites everything you say in a character's voice.",
                listOf("$w, talk like Sans from now on", "$w, make me sound like a pirate", "$w, talk normally"), needsAi = true),
            Entry("RoyalMode", "Characters", "Royal English", "1500s royal English. The offline one needs no AI.",
                listOf("$w, royal mode", "$w, offline royal", "$w, back to normal")),
            Entry("Length", "Characters", "AI text length", "How long AI text is (characters, rewrites, replies).",
                listOf("$w, short", "$w, medium", "$w, long", "$w, auto")),
            Entry("Mode", "Modes", "Modes", "Turn a saved set of settings on or off." +
                (if (modes.isNotEmpty()) " Yours: " + modes.joinToString(", ") { it.name } else " Make them in Home → Modes."),
                (modes.take(2).map { "$w, ${it.name.lowercase().removeSuffix(" mode")} mode" } + "$w, mode off").ifEmpty { listOf("$w, school mode", "$w, mode off") }),
            Entry("Toggle", "Settings", "Turn things on and off", "Switch a feature without opening the app.",
                listOf("$w, enable numbers and dates", "$w, disable filler remover", "$w, turn on caps lock", "$w, quiet voice on", "$w, enable JJK words")),
            Entry("Typing", "Typing", "Punctuation and emoji", "Said normally, no command word needed.",
                listOf("new line", "question mark", "comma", "fire emoji", "skull emoji")),
            Entry("Remember", "Memory", "Remember something", "Conversation memory keeps it (turn memory on in Settings → Memory and privacy).",
                listOf("$w, remember that my exam is Monday", "$w, forget what I told you")),
            Entry("Recall", "Memory", "What did I say?", "Answers from what you dictated in this chat lately (memory on).",
                listOf("$w, what did I say about the trade", "$w, what did I say earlier"), needsAi = false),
            Entry("Forget", "Memory", "Forget this chat", "Clears what memory knows about the chat you're in.", listOf("$w, forget this chat", "$w, forget everything")),
            Entry("Help", "Help", "What can I say?", "Opens this library.", listOf("$w, what can I say", "$w, help")),
        )
    }

    /** Your shortcuts and callouts (say → type), shown as their own section. */
    fun shortcuts(c: Context) = Words.shortcuts(c)

    // ---------------- the ones you use most ----------------

    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)

    fun note(c: Context, cmd: Commands.Cmd) {
        val key = cmd.javaClass.simpleName
        val o = runCatching { JSONObject(sp(c).getString("cmdUse", "{}")!!) }.getOrDefault(JSONObject())
        o.put(key, o.optInt(key) + 1)
        sp(c).edit().putString("cmdUse", o.toString()).apply()
    }

    fun mostUsed(c: Context, n: Int = 4): List<String> = runCatching {
        val o = JSONObject(sp(c).getString("cmdUse", "{}")!!)
        o.keys().asSequence().sortedByDescending { o.optInt(it) }.take(n).toList()
    }.getOrDefault(emptyList())

    /** A short spoken-style list for "what can I say?" (shown next to the bubble). */
    fun quickHelp(c: Context): String {
        val w = Prefs(c).commandWord
        return "Say \"$w\", then:\n• undo · correction, author not offer\n• make this shorter / more polite\n• reply · roast that · summarise\n" +
            "• translate to Spanish · stop translating\n• talk like Sans · talk normally\n• short / medium / long\nAll commands: Home → Commands"
    }
}
