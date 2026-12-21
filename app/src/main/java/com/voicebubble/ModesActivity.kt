package com.voicebubble

import android.content.Intent
import android.view.View

/** Modes: saved sets of settings you turn on by voice, by app or by time (see [Modes]). */
class ModesActivity : Screen() {
    override fun render() {
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, "Modes"))
        page.addView(Ui.note(this, "A mode changes several settings at once, and turning it off brings your normal ones back. " +
            "Say \"${Prefs(this).commandWord}, school mode\" (its name + mode), and \"…mode off\" to stop. " +
            "Modes can also turn on by themselves in chosen apps or at chosen times.").apply { setPaddingRelative(dp(4), dp(12), dp(4), 0) })

        val active = Modes.active(this)
        if (active != null) {
            page.addView(Ui.card(this).apply {
                background = Ui.rounded(Ui.tone(this@ModesActivity, "green").first, dp(20).toFloat())
                addView(Ui.row(this@ModesActivity, R.drawable.ui_check, "green", "${active.icon} ${active.name} is on",
                    sub = "Tap to turn it off and go back to your normal settings", chevron = false) {
                    Modes.deactivate(this@ModesActivity); refreshBubble(); render()
                })
            }, Ui.lp(this, 16))
        }

        val modes = Modes.all(this)
        page.addView(Ui.sectionTitle(this, "Your modes"))
        if (modes.isEmpty()) page.addView(Ui.paddedCard(this).apply {
            addView(Ui.note(this@ModesActivity, "No modes yet. Start from School or Gaming below, or save your current settings as one."))
        }) else page.addView(Ui.group(this, modes.map { m ->
            Ui.row(this, R.drawable.ui_layout, if (m.id == active?.id) "green" else "blue", "${m.icon} ${m.name}",
                value = if (m.id == active?.id) "On" else null, sub = ModeText.summary(this, m)) {
                startActivity(Intent(this, ModeEditActivity::class.java).putExtra("id", m.id))
            }
        }))

        page.addView(Ui.sectionTitle(this, "Add a mode"))
        page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_book, "purple", "🎓 School Mode", sub = "Formal writing, no character, no slang, no translation") {
                open(Modes.Mode("m" + System.currentTimeMillis(), "School Mode", "🎓", mapOf("style_ALL" to "FORMAL", "persona" to "",
                    "translateTo" to "", "feat_FILLER" to "1", "feat_PACK_GENZ" to "0", "caps" to "0")))
            },
            Ui.row(this, R.drawable.ui_zap, "orange", "🎮 Gaming Mode", sub = "Casual writing, gamer slang, Roblox-safe, short; turns on in Roblox") {
                open(Modes.Mode("m" + System.currentTimeMillis(), "Gaming Mode", "🎮", mapOf("style_ALL" to "VERY_CASUAL",
                    "feat_PACK_GENZ" to "1", "aiLength" to "short"), apps = listOf(Limit.ROBLOX)))
            },
            Ui.row(this, R.drawable.ui_plus, "green", "New empty mode") { open(Modes.Mode("m" + System.currentTimeMillis(), "My Mode")) },
            Ui.row(this, R.drawable.ui_copy, "teal", "Save my current settings as a mode") {
                open(Modes.snapshot(this, "My Settings"))
            },
            Ui.row(this, R.drawable.ui_download, "gray", "Paste a mode code", sub = "A code someone shared with you") { paste() },
        )))
        Ui.plainScreen(this, page)
    }

    private fun open(m: Modes.Mode) {
        Modes.save(this, m)
        startActivity(Intent(this, ModeEditActivity::class.java).putExtra("id", m.id))
    }

    private fun paste() {
        val f = Ui.field(this, "VBM1:…")
        val clip = runCatching { getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
        if (clip?.startsWith(Modes.CODE_PREFIX) == true) f.setText(clip)
        Ui.dialog(this).setTitle("Paste a mode code").setView(Ui.padded(this, f)).setPositiveButton("Add") { _, _ ->
            val m = Modes.fromCode(f.text.toString())
            if (m == null) toast("That isn't a mode code") else { open(m); toast("${m.icon} ${m.name} added") }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun refreshBubble() {
        if (BubbleService.running) startForegroundService(Intent(this, BubbleService::class.java))
    }

    @Suppress("unused") private val keep = View.NO_ID
}

/** How a mode's settings read in words. */
object ModeText {
    val features = listOf(Commands.Feature.COMMANDS, Commands.Feature.EMOJI, Commands.Feature.FILLER, Commands.Feature.NUMBERS,
        Commands.Feature.PACK_JJK, Commands.Feature.PACK_TOBY, Commands.Feature.PACK_GENZ)
    val engines = listOf("mega" to "Mega", "deepgram" to "Deepgram", "cloud" to "Groq", "google" to "Google", "parakeet" to "Parakeet",
        "whisper" to "Whisper", "live" to "Live")
    val limits = listOf(0 to "No limit", 100 to "100", 150 to "150", 200 to "200 (Roblox)", 280 to "280", 500 to "500")

    fun value(c: android.content.Context, key: String, v: String): String = when {
        key.startsWith("style_") -> Styles.Style.values().firstOrNull { it.name == v }?.title ?: v
        key == "persona" -> v.ifEmpty { "Off" }
        key == "translateTo" -> v.ifEmpty { "Off" }
        key == "charIntensity" -> listOf("Low", "Medium", "Intense", "Extreme").getOrElse(v.toIntOrNull() ?: 1) { v }
        key == "aiLength" -> Ai.lengthName(v)
        key == "lang" -> Langs.all.firstOrNull { it.first == v }?.second ?: v
        key == "engine" -> engines.firstOrNull { it.first == v }?.second ?: v
        key == "maxChars" -> limits.firstOrNull { "${it.first}" == v }?.second ?: v
        key == "skin" -> Skins.byId(c, v).title
        key == "caps" || key.startsWith("feat_") -> if (v == "1") "On" else "Off"
        else -> v
    }

    fun summary(c: android.content.Context, m: Modes.Mode): String {
        val bits = m.settings.entries.take(4).map { (k, v) -> label(k) + ": " + value(c, k, v) }
        val more = if (m.settings.size > 4) " +${m.settings.size - 4} more" else ""
        val auto = listOfNotNull(if (m.apps.isNotEmpty()) "auto in ${m.apps.size} app${if (m.apps.size == 1) "" else "s"}" else null,
            if (m.hasSchedule) "auto at set times" else null).joinToString(", ")
        return (bits.joinToString(" · ").ifEmpty { "Changes nothing yet" } + more + if (auto.isNotEmpty()) " · $auto" else "")
    }

    fun label(key: String): String = when {
        key == "style_ALL" -> "Style"
        key.startsWith("style_") -> "Style (${key.removePrefix("style_").lowercase()})"
        key == "persona" -> "Talk like"; key == "charIntensity" -> "Strength"; key == "translateTo" -> "Translate"
        key == "aiLength" -> "AI length"; key == "lang" -> "Language"; key == "engine" -> "Engine"; key == "caps" -> "Caps"
        key == "maxChars" -> "Limit"; key == "skin" -> "Skin"
        key.startsWith("feat_") -> Commands.Feature.values().firstOrNull { it.name == key.removePrefix("feat_") }?.title ?: key
        else -> key
    }
}
