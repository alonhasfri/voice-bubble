package com.voicebubble

/**
 * Spoken commands. Anything that starts with the trigger phrase ("out of context") is a command
 * for Voice Bubble, not text to type:
 *   "out of context, enable numbers and dates" / "…disable filler remover"
 *   "out of context, rewrite, make this more polite" / "…make this shorter"
 *   "out of context, translate to Spanish" / "…stop translating"
 *   "out of context, reply" / "…reply saying I'll be there at 6"
 *   "out of context, undo"
 */
object Commands {

    enum class Feature(val title: String, val words: List<String>) {
        COMMANDS("Voice commands", listOf("voice commands", "commands", "punctuation commands")),
        EMOJI("Emoji by voice", listOf("emoji", "emojis", "emoji by voice")),
        FILLER("Filler remover", listOf("filler remover", "filler removal", "filler words", "fillers", "filler")),
        NUMBERS("Numbers and dates", listOf("numbers and dates", "numbers", "dates", "number")),
        CAPS("Caps lock", listOf("caps lock", "caps", "capital letters", "all caps")),
        ONLY_TYPING("Only while typing", listOf("only while typing", "hide when not typing")),
        EXTRA("Extra accuracy", listOf("extra accuracy", "accuracy")),
        SOUNDS("Sounds", listOf("sounds", "sound", "sound effects")),
        QUIET("Quiet voice", listOf("quiet voice", "quiet", "whisper", "whispering", "whisper voice")),
        VIBRATION("Vibration", listOf("vibration", "vibrate", "haptics")),
        PACK_JJK("Jujutsu Kaisen words", listOf("jjk", "jujutsu kaisen", "jujutsu", "jjk mode", "jjk pack")),
        PACK_TOBY("Deltarune & Undertale words", listOf("deltarune", "undertale", "deltarune and undertale", "toby fox")),
        PACK_GENZ("Gen Z slang words", listOf("gen z", "gen z slang", "slang", "genz")),
    }

    sealed class Cmd {
        data class Toggle(val feature: Feature, val on: Boolean) : Cmd()
        data class Rewrite(val instruction: String) : Cmd()
        data class Translate(val language: String?) : Cmd()   // null = stop translating
        data class Reply(val instruction: String) : Cmd()
        data class Summarize(val instruction: String) : Cmd()
        /** Rewrite everything from now on to sound like someone (null = back to normal). */
        data class Persona(val who: String?) : Cmd()
        /** Royal English on: instant (on the phone), the AI version, or null = whichever you used last. */
        data class RoyalMode(val instant: Boolean?) : Cmd()
        /** How long AI text should be from now on: "short", "medium", "long", or "" for as you said it. */
        data class Length(val length: String) : Cmd()
        object Undo : Cmd()
        /** "what can I say?": the command library. */
        object Help : Cmd()
        /** Conversation Memory: "remember that my exam is Monday". */
        data class Remember(val fact: String) : Cmd()
        /** "forget what I told you" (last fact) / "forget this chat" / "forget everything". */
        data class Forget(val scope: String) : Cmd()
        /** "what did I say about the trade?" */
        data class Recall(val topic: String) : Cmd()
        /** One of your own commands (Explore → Create a command). */
        data class Custom(val phrase: String) : Cmd()
        /** "school mode" / "gaming mode on" (name), "stop school mode" / "mode off" (on = false). */
        data class Mode(val name: String?, val on: Boolean) : Cmd()
        /** "correction, author, like the author of a book": fix a misheard word in the last text. */
        data class Correct(val what: String) : Cmd()
        data class Unknown(val said: String) : Cmd()
    }

    /** "scratch that" and friends: remove what was just said. */
    const val SCRATCH = "scratch that|scrap that|strike that|delete that|remove that|forget that|cancel that|erase that"

    /** The whole recording is just "scratch that": undo the last dictation. */
    fun isScratch(text: String): Boolean =
        Regex("^(?:no |oops |wait )?(?:$SCRATCH)$").matches(norm(text))

    const val DEFAULT_WORD = "out of context"

    /** Your modes' names (set by the app), so "school mode" is a command only if you have a School mode. */
    @Volatile var modeNames: () -> List<String> = { emptyList() }
    /** Your own commands' phrases (set by the app): they win over the built-in ones. */
    @Volatile var customPhrases: () -> List<String> = { emptyList() }
    private val modeReserved = setOf("royal", "shakespeare", "medieval", "normal", "short", "medium", "long", "caps", "jjk", "genz")

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}' ]+"), " ").replace(Regex("\\s+"), " ").trim()

    /** A word in the text, with where it is. */
    private class Tok(val start: Int, val end: Int, val word: String)
    private fun toks(text: String) =
        Regex("[\\p{L}\\p{N}'’]+").findAll(text).map { Tok(it.range.first, it.range.last + 1, it.value) }.toList()

    /** Two words sound alike: small differences allowed ("bubbles"/"bubble", "hay"/"hey", "contacts"/"context"). */
    private fun alike(heard: String, want: String): Boolean {
        val a = Words.sound(heard).removeSuffix("s")
        val b = Words.sound(want).removeSuffix("s")
        if (a == b) return true
        if (a.isEmpty() || b.isEmpty()) return false
        val len = maxOf(a.length, b.length)
        // Longer words must start the same ("bubble" ≠ "double").
        if (len >= 4 && a[0] != b[0]) return false
        val allowed = if (len <= 3) 1 else maxOf(1, len / 3)
        return Words.lev(a, b) <= allowed
    }

    /**
     * Where the command phrase is: the token index range, matched by sound word by word.
     * The first word of a longer phrase may be any short word ("hey" heard as "a" or "hi").
     */
    private fun phraseAt(t: List<Tok>, i: Int, phrase: List<String>): Boolean {
        if (i + phrase.size > t.size) return false
        // Heard in another alphabet (talking Hebrew, the English command word comes out as "אאוט אוף קונטקסט"):
        // compare how it sounds, letters turned into Latin ones.
        val window = (i until i + phrase.size).map { t[it].word }
        if (window.any { w -> w.any { it.isLetter() && it.code > 0x24F } }) {
            val heard = skeleton(window.joinToString(" "))
            val want = skeleton(phrase.joinToString(" "))
            return heard.isNotEmpty() && Words.lev(heard, want) <= maxOf(1, want.length / 5)
        }
        return phrase.indices.all { j ->
            val heard = t[i + j].word
            alike(heard, phrase[j]) || (j == 0 && phrase.size > 1 && phrase[0].length <= 3 && heard.length <= 3)
        }
    }

    private val hebrew = mapOf('א' to "", 'ב' to "b", 'ג' to "g", 'ד' to "d", 'ה' to "", 'ו' to "o", 'ז' to "z", 'ח' to "h",
        'ט' to "t", 'י' to "", 'כ' to "k", 'ך' to "k", 'ל' to "l", 'מ' to "m", 'ם' to "m", 'נ' to "n", 'ן' to "n", 'ס' to "s",
        'ע' to "", 'פ' to "p", 'ף' to "f", 'צ' to "ts", 'ץ' to "ts", 'ק' to "k", 'ר' to "r", 'ש' to "sh", 'ת' to "t")
    private val cyrillic = mapOf('а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh",
        'з' to "z", 'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh", 'ы' to "i",
        'э' to "e", 'ю' to "u", 'я' to "a")

    /** The consonants of a phrase, in Latin letters ("out of context" and "אאוט אוף קונטקסט" both → "tfkntkst"). */
    fun skeleton(s: String): String {
        val latin = s.lowercase().map { ch -> hebrew[ch] ?: cyrillic[ch] ?: ch.toString() }.joinToString("")
        return latin.replace("ph", "f").replace("ck", "k").replace("sh", "s").replace("ch", "k").replace("ts", "s")
            .replace('c', 'k').replace('q', 'k').replace("x", "ks").replace('w', 'v')
            .filter { it.isLetter() && it !in "aeiouyh" }
    }

    private fun phraseWords(word: String) = norm(word).ifEmpty { DEFAULT_WORD }.split(' ').filter { it.isNotEmpty() }

    /** A command, plus what you dictated before it (empty when the recording starts with the command). */
    data class Split(val before: String, val cmd: Cmd)

    /**
     * Finds a command anywhere in the dictation. Said after some text, it must be a real command,
     * so a normal sentence like "that quote was out of context" is still typed as text.
     */
    fun split(text: String, word: String = DEFAULT_WORD): Split? {
        val phrase = phraseWords(word)
        val t = toks(text)
        for (i in t.indices) {
            if (!phraseAt(t, i, phrase)) continue
            val before = text.substring(0, t[i].start).trim().trimEnd(',', ';', ':', '-', '.').trim()
            val cmd = parseRest(text.substring(t[i + phrase.size - 1].end).trimStart(' ', ',', '.', ':', ';', '!', '-').trim())
            // After some text it must be a real command, so normal sentences aren't swallowed.
            if (before.isNotEmpty() && cmd is Cmd.Unknown) continue
            return Split(before, cmd)
        }
        return null
    }

    /**
     * "short", "short mode", "keep it short", "long answers", "medium length", "normal length".
     * ("make this shorter" stays a one-off rewrite.)
     */
    private fun length(n: String): String? {
        Regex("^(?:keep (?:it|them|everything|things|my messages|messages|replies|answers) |always |use |switch to |go |set (?:it |length |the length )?to )?" +
            "(short|shorter|brief|medium|middle|normal|regular|long|longer|any|no|auto|automatic|smart)" +
            "(?: (?:mode|length|size|answers|replies|messages|ones|texts?))?(?: from now on| please)?$").find(n)?.let { m ->
            val word = m.groupValues[1]
            val plain = m.value == word
            // Bare "normal" means "talk normally", not a length; "any"/"no" only with "length".
            if (word in setOf("normal", "regular", "any", "no") && !Regex("\\b(length|size)\\b").containsMatchIn(n)) return null
            if (plain && word in setOf("shorter", "longer")) return null
            return when (word) {
                "short", "shorter", "brief" -> "short"
                "medium", "middle" -> "medium"
                "long", "longer" -> "long"
                "auto", "automatic", "smart" -> "auto"
                else -> ""
            }
        }
        Regex("^(?:length|size) (short|medium|long|normal|off|any|auto|automatic)$").find(n)?.let { m ->
            return when (val w = m.groupValues[1]) { "short", "medium", "long" -> w; "auto", "automatic" -> "auto"; else -> "" }
        }
        if (Regex("^(?:stop|turn off|disable|no more) (?:short|long|medium) (?:mode|length|answers)$").matches(n)) return ""
        return null
    }

    /** Null when it's normal dictation (command at the start only; "um"/"okay" before it is fine). */
    fun parse(text: String, word: String = DEFAULT_WORD): Cmd? {
        val phrase = phraseWords(word)
        val t = toks(text)
        val start = when {
            phraseAt(t, 0, phrase) -> 0
            t.isNotEmpty() && t[0].word.lowercase() in setOf("um", "uh", "okay", "ok", "so", "and") && phraseAt(t, 1, phrase) -> 1
            else -> return null
        }
        return parseRest(text.substring(t[start + phrase.size - 1].end).trimStart(' ', ',', '.', ':', ';', '!', '-').trim())
    }

    private fun parseRest(rest: String): Cmd {
        val n = norm(rest)
        customPhrases().firstOrNull { CustomCommands.matches(rest, it) }?.let { return Cmd.Custom(it) }

        Regex("^(?:please )?(enable|turn on|switch on|activate|start|disable|turn off|switch off|deactivate|stop) (?:the )?(.+?)(?: mode| pack| words)?$")
            .find(n)?.let { mm ->
                val on = mm.groupValues[1] in setOf("enable", "turn on", "switch on", "activate", "start")
                val what = mm.groupValues[2]
                if (what == "translating" || what == "translation") return Cmd.Translate(null)
                feature(what)?.let { return Cmd.Toggle(it, on) }
            }
        // "quiet voice", "quiet voice on", "whisper mode off".
        Regex("^(?:quiet voice|quiet mode|whisper mode)( on| off)?$").find(n)?.let { m ->
            if (modeNames().none { it.equals("quiet", true) || it.equals("whisper", true) }) return Cmd.Toggle(Feature.QUIET, m.groupValues[1] != " off")
        }
        // Your modes: "school mode", "start gaming mode", "stop school mode", "mode off" / "no mode".
        if (Regex("^(?:(?:stop|end|exit|leave|turn off|disable|cancel) (?:the )?(?:mode|modes)|(?:mode|modes) off|no (?:mode|modes))$").matches(n))
            return Cmd.Mode(null, false)
        Regex("^(?:(?:start|turn on|activate|enable|switch to|go to|use|go into) (?:the )?)?(.+?) mode(?: on| please)?$").find(n)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.isNotEmpty() && name !in modeReserved && modeNames().any { Modes.find(name, it) }) return Cmd.Mode(name, true)
        }
        Regex("^(?:(?:stop|end|exit|leave|turn off|disable|cancel) (?:the )?(.+?) mode|(.+?) mode off)$").find(n)?.let { m ->
            val name = m.groupValues[1].ifEmpty { m.groupValues[2] }.trim()
            if (name.isNotEmpty() && name !in modeReserved && modeNames().any { Modes.find(name, it) }) return Cmd.Mode(name, false)
        }
        // "talk normally" / "stop talking like Shakespeare": persona off.
        if (Regex("^(?:(?:make|let) (?:me|it|this) )?(?:talk|speak|sound|be|write) normal(?:ly)?|^(?:go )?back to normal|" +
                "^normal(?: mode| voice| me)?$|^stop (?:talking|sounding|speaking|writing) like|" +
                "^stop (?:the )?(?:character|persona|voice|accent|shakespeare|royal|medieval)|^no more (?:persona|character|shakespeare|royal|medieval)|" +
                "^(?:turn off|disable) (?:the )?(?:character|persona|talk like)|^be (?:myself|me)\\b|^my (?:own|normal) voice").containsMatchIn(n))
            return Cmd.Persona(null)
        length(n)?.let { return Cmd.Length(it) }
        // "royal mode" / "offline royal" / "switch to AI royal" (and the old "offline Shakespeare"): Royal English.
        Regex("^(?:(?:switch|change|go) (?:to )?|use |turn on |enable |start )?(?:the )?" +
            "(?:(instant|offline|fast|quick|simple|ai|a i|online|smart|better|full|real|good|normal) )?" +
            "(?:shakespeare|royal|medieval|old english)(?: english)?(?: mode| version| one| talk)?$")
            .find(n)?.let { mm ->
                val q = mm.groupValues[1]
                return Cmd.RoyalMode(if (q.isEmpty()) null else q in setOf("instant", "offline", "fast", "quick", "simple"))
            }
        // "make me sound like Shakespeare", "talk like Rouxls Kaard from now on", "in the style of a pirate".
        Regex("^(?:make (?:me|it|this) (?:sound|talk|speak|write|look) like|make (?:me|it|this) (?:sound|talk|speak) as|sound like|talk like|speak like|write like|say it like|say this like|rewrite (?:it |this )?(?:like|as)|in the style of|(?:always )?(?:talk|sound|speak) like)\\s+(.+)$")
            .find(n)?.let { mm ->
                val lasting = Regex("\\b(from now on|for now|until i say|always|mode)\\b").containsMatchIn(n) || n.startsWith("always")
                // The name as you said it (keeps capitals), without "from now on".
                val who = rest.replace(Regex("^(?i).*?\\blike\\s+|^(?i)in the style of\\s+"), "")
                    .replace(Regex("(?i)[\\s,]*(from now on|for now|until i say.*|mode|always)[.!]*$"), "")
                    .trim().trimEnd('.', '!', ',').ifEmpty { mm.groupValues[1] }
                // Shakespeare, medieval, royal… all mean Royal English now.
                val named = if (Royal.wanted(who)) Royal.NAME else who
                return if (lasting) Cmd.Persona(named) else Cmd.Rewrite("Make me sound like $named")
            }
        if (n.startsWith("stop translating") || n == "translation off" || n == "no translation") return Cmd.Translate(null)
        Regex("^translate (?:it |this |everything )?(?:to|into) ([\\p{L} ]+)$").find(n)?.let { return Cmd.Translate(it.groupValues[1].trim()) }
        if (n == "undo" || n == "undo that" || isScratch(n)) return Cmd.Undo
        // "correction, author, like the author of a book" / "correct offer to author" / "I meant author".
        Regex("^(?:correction|correct(?:ion)? (?:it|that|this)|fix (?:the )?(?:word|mistake)|wrong word|i meant|i said|it'?s|it should be|should be)\\b").find(n)?.let {
            val what = rest.replace(Regex("^(?i)(?:correction|correct(?:ion)? (?:it|that|this)|fix (?:the )?(?:word|mistake)|wrong word|i meant|i said|it'?s|it should be|should be)[\\s,.:;!-]*"), "")
                .trim().trimEnd('.')
            if (what.isNotEmpty()) return Cmd.Correct(what)
        }
        Regex("^correct (.+)$").find(n)?.let { return Cmd.Correct(rest.replace(Regex("^(?i)correct[\\s,.:;!-]*"), "").trim().trimEnd('.')) }
        if (n.startsWith("rewrite") || n.startsWith("make this") || n.startsWith("make it")) {
            // Keep the original wording (with its punctuation) of the instruction.
            val instr = rest.replace(Regex("^(?i)rewrite[\\s,.:;!-]*(?:it|this)?[\\s,.:;!-]*"), "").trim().trimEnd('.')
            return Cmd.Rewrite(instr.ifEmpty { "Make it clearer and better written" })
        }
        if (Regex("^(summarise|summarize|sum up|sum it up|tldr|tl dr|give me a summary|recap)\\b").containsMatchIn(n)) {
            val instr = rest.replace(Regex("^(?i)(?:summari[sz]e|sum (?:it )?up|tl;? ?dr|give me a summary|recap)[\\s,.:;!-]*(?:this chat|the chat|this|it)?[\\s,.:;!-]*"), "")
                .trim().trimEnd('.')
            return Cmd.Summarize(instr)
        }
        // Discord-style reactions to the message on screen.
        if (Regex("^roast (?:that|this|it|him|her|them|the (?:last )?message)\\b").containsMatchIn(n) || n == "roast")
            return Cmd.Reply("Roast that message: a playful, funny comeback, not hateful, no slurs, nothing about looks or family")
        if (Regex("^(?:make|write|give me|send) (?:a |me a )?(?:funny|joke|silly) (?:response|reply|answer|comeback)|^(?:reply|respond|answer) (?:funny|in a funny way)").containsMatchIn(n))
            return Cmd.Reply("A funny reply")
        if (Regex("^(?:respond|reply|answer) (?:professionally|formally|politely)|^(?:make|write|give me) (?:a |me a )?(?:professional|formal|polite) (?:response|reply|answer)").containsMatchIn(n))
            return Cmd.Reply("A professional, polite reply")
        // Conversation Memory.
        Regex("^remember (?:that )?(.+)$").find(n)?.let {
            return Cmd.Remember(rest.replace(Regex("^(?i)remember\\s+(?:that\\s+)?"), "").trim().trimEnd('.'))
        }
        if (Regex("^forget (?:this|the) (?:chat|conversation)$|^clear (?:the |this )?(?:chat )?memory$").matches(n)) return Cmd.Forget("chat")
        if (Regex("^forget everything(?: you remember)?$").matches(n)) return Cmd.Forget("all")
        if (Regex("^forget (?:what i (?:just )?told you|the last (?:thing|memory|fact)|that fact)$").matches(n)) return Cmd.Forget("fact")
        Regex("^what (?:did|have) i (?:say|said|tell|told)(?: you| them| him| her)?(?: earlier| before)?(?: about (.+))?$").find(n)?.let {
            return Cmd.Recall(it.groupValues[1].trim())
        }
        // "what can I say" / "help" / "commands": the command library.
        if (Regex("^(?:what can i say|what can you do|help|commands|show (?:me )?(?:the )?commands|list (?:the )?commands)$").matches(n)) return Cmd.Help
        if (n.startsWith("reply") || n.startsWith("answer")) {
            val instr = rest.replace(Regex("^(?i)(?:reply|answer)[\\s,.:;!-]*"), "").trim().trimEnd('.')
            return Cmd.Reply(instr)
        }
        // Anything else that starts like an instruction ("turn this into a rap", "add more emojis")
        // is a rewrite request for the AI.
        if (Regex("^(make|turn|change|rewrite|fix|add|remove|put|use|write|talk|speak|say|shorten|lengthen|convert|reword|rephrase|improve|translate|correct|expand|simplify|format)\\b").containsMatchIn(n))
            return Cmd.Rewrite(rest.trim().trimEnd('.'))
        return Cmd.Unknown(rest)
    }

    fun feature(said: String): Feature? {
        val s = norm(said)
        return Feature.values().firstOrNull { f -> f.words.any { it == s } }
            ?: Feature.values().firstOrNull { f -> f.words.any { w -> Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(s) } }
    }
}
