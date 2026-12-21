package com.voicebubble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Modes ("School Mode", "Gaming Mode"…): a saved set of settings that sits ON TOP of your normal ones while it's on.
 * Nothing is overwritten, so turning it off brings back exactly what you had.
 *
 * A mode holds only the settings it changes (key → value):
 *   persona ("" = off), charIntensity, translateTo ("" = off), aiLength, caps ("1"/"0"), maxChars, skin, lang, engine,
 *   style_ALL / style_PERSONAL… (a Styles.Style name), feat_COMMANDS / feat_PACK_JJK… ("1"/"0").
 * It can turn itself on in chosen apps or at chosen times (checked whenever you start talking).
 */
object Modes {
    class Mode(
        val id: String,
        val name: String,
        val icon: String = "⭐",
        val settings: Map<String, String> = emptyMap(),
        /** Turns on by itself in these apps (package names). */
        val apps: List<String> = emptyList(),
        /** Turns on by itself on these days (1 = Sunday … 7 = Saturday) between these minutes of the day. */
        val days: Set<Int> = emptySet(), val from: Int = -1, val to: Int = -1,
    ) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("icon", icon)
            .put("settings", JSONObject(settings)).put("apps", JSONArray(apps)).put("days", JSONArray(days.toList()))
            .put("from", from).put("to", to)

        val hasSchedule get() = days.isNotEmpty() && from >= 0 && to >= 0
    }

    private fun sp(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)

    fun fromJson(o: JSONObject): Mode? = runCatching {
        val s = o.optJSONObject("settings") ?: JSONObject()
        Mode(
            o.optString("id").ifEmpty { "m" + System.nanoTime() }, o.getString("name").trim().take(30), o.optString("icon", "⭐").take(4),
            s.keys().asSequence().associateWith { s.getString(it) },
            o.optJSONArray("apps")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            o.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: emptySet(),
            o.optInt("from", -1), o.optInt("to", -1),
        )
    }.getOrNull()

    fun all(c: Context): List<Mode> = runCatching {
        val a = JSONArray(sp(c).getString("modes", "[]"))
        (0 until a.length()).mapNotNull { fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun save(c: Context, m: Mode) {
        val list = all(c).filter { it.id != m.id } + m
        sp(c).edit().putString("modes", JSONArray(list.map { it.toJson() }).toString()).apply()
        // Edited while on: the new settings apply now.
        if (activeId(c) == m.id) activate(c, m, auto = isAuto(c))
    }

    fun delete(c: Context, id: String) {
        if (activeId(c) == id) deactivate(c)
        sp(c).edit().putString("modes", JSONArray(all(c).filter { it.id != id }.map { it.toJson() }).toString()).apply()
    }

    fun byId(c: Context, id: String?) = all(c).firstOrNull { it.id == id }

    // ---------------- on and off ----------------

    fun activeId(c: Context): String? = sp(c).getString("activeMode", null)
    fun active(c: Context): Mode? = byId(c, activeId(c))
    private fun isAuto(c: Context) = sp(c).getBoolean("activeModeAuto", false)

    fun activate(c: Context, m: Mode, auto: Boolean = false) {
        sp(c).edit().putString("activeMode", m.id).putBoolean("activeModeAuto", auto)
            .putString("modeOverlay", JSONObject(m.settings).toString()).apply()
        cache = null
    }

    fun deactivate(c: Context) {
        sp(c).edit().remove("activeMode").remove("activeModeAuto").remove("modeOverlay").apply()
        cache = null
    }

    @Volatile private var cache: Map<String, String>? = null

    private fun overlay(c: Context): Map<String, String> = cache ?: runCatching {
        val o = JSONObject(sp(c).getString("modeOverlay", "{}")!!)
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap()).also { cache = it }

    /** The active mode's value for a setting, or null when it doesn't change that one. */
    fun over(c: Context, key: String): String? = if (activeId(c) == null) null else overlay(c)[key]

    /**
     * You changed a setting by hand while a mode is on: your choice wins for the rest of this mode
     * (the saved mode itself isn't changed).
     */
    fun release(c: Context, vararg keys: String) {
        val o = overlay(c)
        if (keys.none { it in o }) return
        sp(c).edit().putString("modeOverlay", JSONObject(o - keys.toSet()).toString()).apply()
        cache = null
    }

    /**
     * Called when you start talking: turns a mode on for the app you're in or the time it is, and off again when that
     * no longer fits. A mode you turned on yourself stays until you turn it off.
     */
    fun autoCheck(c: Context, app: String?): Mode? {
        val cur = activeId(c)
        if (cur != null && !isAuto(c)) return null
        val now = Calendar.getInstance()
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val day = now.get(Calendar.DAY_OF_WEEK)
        val fits = all(c).firstOrNull { m ->
            (app != null && app in m.apps) ||
                (m.hasSchedule && day in m.days && (if (m.from <= m.to) minute in m.from until m.to else minute >= m.from || minute < m.to))
        }
        return when {
            fits != null && fits.id != cur -> { activate(c, fits, auto = true); fits }
            fits == null && cur != null -> { deactivate(c); null }
            else -> null
        }
    }

    /** Your current settings, as a mode (for "save my current settings as a mode"). */
    fun snapshot(c: Context, name: String): Mode {
        val p = Prefs(c)
        val s = linkedMapOf(
            "persona" to (p.persona ?: ""), "charIntensity" to "${p.charIntensity}", "translateTo" to (p.translateTo ?: ""),
            "aiLength" to p.aiLength, "caps" to if (p.capsLock) "1" else "0", "lang" to p.lang,
        )
        Styles.Category.values().forEach { s["style_${it.name}"] = Styles.get(c, it).name }
        listOf(Commands.Feature.COMMANDS, Commands.Feature.EMOJI, Commands.Feature.FILLER, Commands.Feature.NUMBERS,
            Commands.Feature.PACK_JJK, Commands.Feature.PACK_TOBY, Commands.Feature.PACK_GENZ).forEach {
            s["feat_${it.name}"] = if (Features.isOn(c, it)) "1" else "0"
        }
        return Mode("m" + System.currentTimeMillis(), name, "⭐", s)
    }

    // ---------------- sharing ----------------

    const val CODE_PREFIX = "VBM1:"

    fun code(m: Mode): String = CODE_PREFIX + java.util.Base64.getEncoder()
        .encodeToString(Transfer.gzip(m.toJson().put("apps", JSONArray()).toString().toByteArray()))

    /** A shared mode code → a new mode (not saved yet). Null when it isn't one. */
    fun fromCode(code: String): Mode? = runCatching {
        val b = java.util.Base64.getDecoder().decode(code.trim().removePrefix(CODE_PREFIX).filter { !it.isWhitespace() })
        fromJson(JSONObject(String(Transfer.gunzip(b), Charsets.UTF_8)).put("id", "m" + System.nanoTime()))
    }.getOrNull()

    // ---------------- by voice ----------------

    private fun words(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(' ').filter { it.isNotEmpty() && it != "mode" }

    /** Does what you said ("school") name this mode ("School Mode")? Matched by sound. */
    fun find(said: String, name: String): Boolean {
        val heard = words(said); val want = words(name)
        return want.isNotEmpty() && want.size == heard.size && want.indices.all { i ->
            Words.sound(want[i]) == Words.sound(heard[i]) || Words.lev(Words.sound(want[i]), Words.sound(heard[i])) <= maxOf(1, want[i].length / 3)
        }
    }

    /** The mode whose name you said. */
    fun find(c: Context, said: String): Mode? = all(c).firstOrNull { find(said, it.name) }
}
