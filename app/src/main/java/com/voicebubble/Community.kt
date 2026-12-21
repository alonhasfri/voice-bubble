package com.voicebubble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Packs (Explore): your characters, dictionary words, shortcuts, modes and skins, bundled to share as a code (VBP1:…)
 * or downloaded from the featured list. Packs are only data, never code. Everything is checked before it's added
 * (lengths, links flagged, skins rebuilt), and removing a pack removes exactly what it added.
 */
object Community {
    const val CODE_PREFIX = "VBP1:"
    /** The featured packs (in this app's repository). */
    const val INDEX = "https://raw.githubusercontent.com/alonhasfri/voice-bubble/main/packs/index.json"

    class Pack(
        val id: String, val name: String, val icon: String, val author: String, val about: String,
        val characters: Map<String, String> = emptyMap(),
        val dictionary: List<String> = emptyList(),
        val shortcuts: List<Shortcut> = emptyList(),
        val modes: List<Modes.Mode> = emptyList(),
        val skins: List<JSONObject> = emptyList(),
        val commands: List<CustomCommands.Cmd> = emptyList(),
    ) {
        val isEmpty get() = characters.isEmpty() && dictionary.isEmpty() && shortcuts.isEmpty() && modes.isEmpty() && skins.isEmpty() && commands.isEmpty()

        fun toJson(): JSONObject = JSONObject().put("v", 1).put("id", id).put("name", name).put("icon", icon)
            .put("author", author).put("about", about)
            .put("characters", JSONObject(characters))
            .put("dictionary", JSONArray(dictionary))
            .put("shortcuts", JSONArray(shortcuts.map { JSONObject().put("say", it.say).put("write", it.write) }))
            .put("modes", JSONArray(modes.map { it.toJson().put("apps", JSONArray()) }))
            .put("skins", JSONArray(skins))
            .put("commands", JSONArray(commands.map { it.toJson() }))

        /** What's in it, in words ("2 characters · 14 words · 3 shortcuts…"). */
        fun contents(): String = listOfNotNull(
            n(characters.size, "character"), n(dictionary.size, "word"), n(shortcuts.size, "shortcut"),
            n(modes.size, "mode"), n(skins.size, "skin"), n(commands.size, "command"),
        ).joinToString(" · ").ifEmpty { "Empty" }

        private fun n(k: Int, what: String) = if (k == 0) null else "$k $what${if (k == 1) "" else "s"}"
    }

    // ---------------- reading a pack safely ----------------

    private val urlRe = Regex("(?i)\\b(?:https?://|www\\.)\\S+|\\b[a-z0-9-]+\\.(?:com|net|org|io|gg|xyz|ru|link|ly|me|app)\\b(?:/\\S*)?")

    /** Links in a shortcut or guide: shown as a warning before installing. */
    fun links(text: String) = urlRe.findAll(text).map { it.value }.toList()

    private fun clip(s: String, max: Int) = s.trim().take(max)

    fun fromJson(o: JSONObject): Pack? = runCatching {
        val chars = o.optJSONObject("characters")?.let { j ->
            j.keys().asSequence().take(20).associate { k ->
                // Guides: no links (a character must never slip a link into your messages), limited length.
                clip(k, 40) to clip(urlRe.replace(j.getString(k), ""), 1500)
            }.filter { it.key.isNotEmpty() && it.value.isNotEmpty() }
        } ?: emptyMap()
        val dict = o.optJSONArray("dictionary")?.let { a -> (0 until minOf(a.length(), 300)).map { clip(a.getString(it), 40) } }
            ?.filter { it.isNotEmpty() } ?: emptyList()
        val shorts = o.optJSONArray("shortcuts")?.let { a ->
            (0 until minOf(a.length(), 100)).mapNotNull { i -> a.optJSONObject(i)?.let { s -> Shortcut(clip(s.optString("say"), 60), clip(s.optString("write"), 600)) } }
        }?.filter { it.say.isNotEmpty() && it.write.isNotEmpty() } ?: emptyList()
        val modes = o.optJSONArray("modes")?.let { a ->
            (0 until minOf(a.length(), 10)).mapNotNull { i -> a.optJSONObject(i)?.let { Modes.fromJson(it.put("apps", JSONArray())) } }
        } ?: emptyList()
        // Skins are rebuilt from their shapes (bad ones are dropped).
        val skins = o.optJSONArray("skins")?.let { a ->
            (0 until minOf(a.length(), 20)).mapNotNull { i -> a.optJSONObject(i)?.let { SkinArt.parseSpec(it.toString(), minShapes = 1) } }
        } ?: emptyList()
        // Commands: "open an app" isn't shared (it could open anything); AI instructions and typed text lose links.
        val cmds = o.optJSONArray("commands")?.let { a ->
            (0 until minOf(a.length(), 30)).mapNotNull { i -> a.optJSONObject(i)?.let { CustomCommands.fromJson(it) } }
                .map { c -> CustomCommands.Cmd(c.id, c.phrase, c.actions.filter { it.kind != "open" }, c.bare) }
                .filter { it.actions.isNotEmpty() }
        } ?: emptyList()
        Pack(clip(o.optString("id").ifEmpty { "p" + System.nanoTime() }, 40), clip(o.getString("name"), 40).ifEmpty { "Pack" },
            clip(o.optString("icon", "📦"), 4), clip(o.optString("author"), 30), clip(o.optString("about"), 300),
            chars, dict, shorts, modes, skins, cmds)
    }.getOrNull()

    fun code(p: Pack): String = CODE_PREFIX + java.util.Base64.getEncoder().encodeToString(Transfer.gzip(p.toJson().toString().toByteArray()))

    /** A pasted code (or a message with a code in it) → a pack. */
    fun fromCode(text: String): Pack? = runCatching {
        val start = text.indexOf(CODE_PREFIX)
        if (start < 0) return null
        val b64 = text.substring(start + CODE_PREFIX.length).takeWhile { !it.isWhitespace() }
        fromJson(JSONObject(String(Transfer.gunzip(java.util.Base64.getDecoder().decode(b64)), Charsets.UTF_8)))
    }.getOrNull()

    // ---------------- installing and removing ----------------

    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)

    /** Installed packs: id → what each one added. */
    fun installed(c: Context): JSONObject = runCatching { JSONObject(sp(c).getString("installedPacks", "{}")!!) }.getOrDefault(JSONObject())

    fun isInstalled(c: Context, id: String) = installed(c).has(id)

    /** Adds what you don't have yet (your own things are never replaced). */
    fun install(c: Context, p: Pack) {
        val added = JSONObject().put("name", p.name).put("icon", p.icon)
        val haveChars = Characters.custom(c).keys.map { it.lowercase() }.toSet()
        val newChars = p.characters.filterKeys { it.lowercase() !in haveChars }
        newChars.forEach { (name, guide) -> Characters.saveCustom(c, name, guide) }
        added.put("characters", JSONArray(newChars.keys.toList()))

        val dict = Words.dictionary(c)
        val newWords = p.dictionary.filter { w -> dict.none { it.equals(w, true) } }
        Words.saveDictionary(c, dict + newWords)
        added.put("dictionary", JSONArray(newWords))

        val shorts = Words.shortcuts(c)
        val newShorts = p.shortcuts.filter { s -> shorts.none { it.say.equals(s.say, true) } }
        Words.saveShortcuts(c, shorts + newShorts)
        added.put("shortcuts", JSONArray(newShorts.map { it.say }))

        val modeIds = p.modes.map { m ->
            val copy = Modes.Mode("m" + System.nanoTime(), m.name, m.icon, m.settings, emptyList(), m.days, m.from, m.to)
            Modes.save(c, copy); copy.id
        }
        added.put("modes", JSONArray(modeIds))
        added.put("skins", JSONArray(p.skins.map { SkinArt.addDesign(c, JSONObject(it.toString())) }))
        val have = CustomCommands.all(c).map { it.phrase.lowercase() }.toSet()
        val newCmds = p.commands.filter { it.phrase.lowercase() !in have }.map { CustomCommands.Cmd("c" + System.nanoTime(), it.phrase, it.actions, it.bare) }
        newCmds.forEach { CustomCommands.save(c, it) }
        added.put("commands", JSONArray(newCmds.map { it.id }))

        sp(c).edit().putString("installedPacks", installed(c).put(p.id, added).toString()).apply()
    }

    /** Removes exactly what this pack added. */
    fun remove(c: Context, id: String) {
        val all = installed(c)
        val a = all.optJSONObject(id) ?: return
        fun list(k: String) = a.optJSONArray(k)?.let { j -> (0 until j.length()).map { j.getString(it) } } ?: emptyList()
        list("characters").forEach { Characters.saveCustom(c, it, null) }
        val words = list("dictionary").map { it.lowercase() }.toSet()
        Words.saveDictionary(c, Words.dictionary(c).filter { it.lowercase() !in words })
        val says = list("shortcuts").map { it.lowercase() }.toSet()
        Words.saveShortcuts(c, Words.shortcuts(c).filter { it.say.lowercase() !in says })
        list("modes").forEach { Modes.delete(c, it) }
        list("skins").forEach { SkinArt.delete(c, it) }
        list("commands").forEach { CustomCommands.delete(c, it) }
        all.remove(id)
        sp(c).edit().putString("installedPacks", all.toString()).apply()
    }

    // ---------------- making a pack from your things ----------------

    fun mine(c: Context, name: String, author: String, chars: Boolean, dict: Boolean, shorts: Boolean, modes: Boolean, skins: Boolean,
             cmds: Boolean = true) = Pack(
        "p" + System.currentTimeMillis(), name, "📦", author, "",
        if (chars) Characters.custom(c) else emptyMap(),
        if (dict) Words.dictionary(c) else emptyList(),
        if (shorts) Words.shortcuts(c) else emptyList(),
        if (modes) Modes.all(c) else emptyList(),
        if (skins) SkinArt.list(c).mapNotNull { s -> s.spec?.let { JSONObject(it.toString()).put("name", s.title) } } else emptyList(),
        if (cmds) CustomCommands.all(c) else emptyList(),
    )

    // ---------------- featured ----------------

    class Featured(val id: String, val name: String, val icon: String, val about: String, val url: String)

    /** The featured list (blocking; null when offline). */
    fun featured(): List<Featured>? = runCatching {
        val a = JSONArray(get(INDEX))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Featured(it.getString("id"), it.getString("name"), it.optString("icon", "📦"), it.optString("about"), it.getString("url")) } }
    }.getOrNull()

    fun download(f: Featured): Pack? = runCatching {
        if (!f.url.startsWith("https://raw.githubusercontent.com/alonhasfri/voice-bubble/")) return null
        fromJson(JSONObject(get(f.url)))
    }.getOrNull()

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000; conn.readTimeout = 10000
        return conn.inputStream.bufferedReader().use { it.readText() }.also { conn.disconnect() }
    }
}
