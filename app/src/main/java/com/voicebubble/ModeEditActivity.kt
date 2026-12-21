package com.voicebubble

import android.app.TimePickerDialog
import android.content.Intent
import android.view.View

/** Edit one mode: what it changes, and when it turns on by itself. Every change is saved straight away. */
class ModeEditActivity : Screen() {
    private val id get() = intent.getStringExtra("id")

    override fun render() {
        val m = Modes.byId(this, id) ?: run { finish(); return }
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, "${m.icon} ${m.name}"))
        val on = Modes.activeId(this) == m.id

        page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_edit, "blue", "Name", value = m.name, sub = "Say \"${Prefs(this).commandWord}, ${m.name.lowercase().removeSuffix(" mode")} mode\"") {
                val f = Ui.field(this, "e.g. School Mode").apply { setText(m.name) }
                Ui.dialog(this).setTitle("Name").setView(Ui.padded(this, f)).setPositiveButton("Save") { _, _ ->
                    f.text.toString().trim().takeIf { it.isNotEmpty() }?.let { save(m.copy(name = it.take(30))) }
                }.setNegativeButton("Cancel", null).show()
            },
            Ui.row(this, R.drawable.ui_star, "gold", "Icon", value = m.icon) {
                val icons = listOf("⭐", "🎓", "🎮", "💼", "📚", "🏠", "🌙", "⚔️", "👑", "🤖", "💬", "🔥")
                Ui.dialog(this).setTitle("Icon").setItems(icons.toTypedArray()) { _, i -> save(m.copy(icon = icons[i])) }.show()
            },
        )), Ui.lp(this, 16))

        page.addView(Ui.sectionTitle(this, "What it changes"))
        val rows = ArrayList<View>()
        fun setting(key: String, icon: Int, tone: String, options: List<Pair<String, String>>) {
            val cur = m.settings[key]
            rows += Ui.row(this, icon, tone, ModeText.label(key), value = cur?.let { ModeText.value(this, key, it) } ?: "Don't change",
                valueColor = if (cur == null) p.muted else p.accentInk) {
                val all = listOf("\u0000" to "Don't change") + options
                Ui.dialog(this).setTitle(ModeText.label(key)).setItems(all.map { it.second }.toTypedArray()) { _, i ->
                    val v = all[i].first
                    save(m.copy(settings = if (v == "\u0000") m.settings - key else m.settings + (key to v)))
                }.show()
            }
        }
        setting("style_ALL", R.drawable.ui_type, "purple", Styles.Style.values().map { it.name to it.title })
        setting("persona", R.drawable.ui_user, "orange", listOf("" to "Off (my own voice)") +
            (Characters.custom(this).keys.sorted() + Characters.presets).map { it to it })
        setting("charIntensity", R.drawable.ui_spark, "gold", listOf("0" to "Low", "1" to "Medium", "2" to "Intense", "3" to "Extreme"))
        setting("translateTo", R.drawable.ui_globe, "purple", listOf("" to "Off") +
            listOf("English", "Hebrew", "Spanish", "French", "German", "Italian", "Portuguese", "Arabic", "Russian", "Japanese", "Korean", "Chinese").map { it to it })
        setting("aiLength", R.drawable.ui_wand, "blue", Ai.lengths)
        setting("lang", R.drawable.ui_globe, "teal", Langs.all)
        setting("engine", R.drawable.ui_cpu, "purple", ModeText.engines)
        setting("caps", R.drawable.ui_type, "orange", listOf("1" to "On", "0" to "Off"))
        setting("maxChars", R.drawable.ui_file, "orange", ModeText.limits.map { "${it.first}" to it.second })
        // Skin: the one you have on now.
        val skinNow = Prefs(this).skin
        rows += Ui.row(this, R.drawable.ui_star, "gold", "Skin", value = m.settings["skin"]?.let { ModeText.value(this, "skin", it) } ?: "Don't change",
            valueColor = if (m.settings["skin"] == null) p.muted else p.accentInk) {
            Ui.dialog(this).setTitle("Skin").setItems(arrayOf("Don't change", "Use my current skin (${Skins.byId(this, skinNow).title})")) { _, i ->
                save(m.copy(settings = if (i == 0) m.settings - "skin" else m.settings + ("skin" to skinNow)))
            }.show()
        }
        ModeText.features.forEach { f -> setting("feat_${f.name}", R.drawable.ui_check, "green", listOf("1" to "On", "0" to "Off")) }
        page.addView(Ui.group(this, rows))

        page.addView(Ui.sectionTitle(this, "Turn on by itself"))
        val apps = launcherApps()
        page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_layout, "blue", "In these apps",
                value = if (m.apps.isEmpty()) "None" else m.apps.joinToString(", ") { pkg -> apps.firstOrNull { it.first == pkg }?.second ?: pkg }) {
                val checked = apps.map { it.first in m.apps }.toBooleanArray()
                Ui.dialog(this).setTitle("Turn on in").setMultiChoiceItems(apps.map { it.second }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
                    .setPositiveButton("Save") { _, _ -> save(m.copy(apps = apps.filterIndexed { i, _ -> checked[i] }.map { it.first })) }
                    .setNegativeButton("Cancel", null).show()
            },
            Ui.row(this, R.drawable.ui_clock, "green", "At these times",
                value = if (!m.hasSchedule) "Never" else "${dayNames(m.days)} ${hm(m.from)}–${hm(m.to)}") { pickSchedule(m) },
        )))
        page.addView(Ui.note(this, "Checked when you start talking. It turns off by itself when you leave that app or time. " +
            "A mode you turn on yourself stays on until you turn it off.").apply { setPaddingRelative(dp(6), dp(10), dp(6), 0) })

        page.addView(if (on) Ui.secondary(this, "Turn off", R.drawable.ui_x) { Modes.deactivate(this); refreshBubble(); render() }
            else Ui.primary(this, "Turn on now", R.drawable.ui_play) { Modes.activate(this, m); refreshBubble(); toast("${m.icon} ${m.name} on"); render() },
            Ui.lp(this, 20))
        page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_share, "teal", "Share this mode", sub = "Copies a code (the apps it turns on in aren't shared)") {
                copy(Modes.code(m)); toast("Mode code copied")
            },
            Ui.row(this, R.drawable.ui_trash, "red", "Delete", chevron = false, danger = true) {
                Ui.dialog(this).setMessage("Delete ${m.name}?").setPositiveButton("Delete") { _, _ -> Modes.delete(this, m.id); finish() }
                    .setNegativeButton("Cancel", null).show()
            },
        )), Ui.lp(this, 12))
        Ui.plainScreen(this, page)
    }

    private fun Modes.Mode.copy(name: String = this.name, icon: String = this.icon, settings: Map<String, String> = this.settings,
                                apps: List<String> = this.apps, days: Set<Int> = this.days, from: Int = this.from, to: Int = this.to) =
        Modes.Mode(id, name, icon, settings, apps, days, from, to)

    private fun save(m: Modes.Mode) { Modes.save(this, m); refreshBubble(); render() }

    private fun hm(min: Int) = "%d:%02d".format(min / 60, min % 60)
    private val dayLabels = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private fun dayNames(days: Set<Int>) = when (days) {
        setOf(2, 3, 4, 5, 6) -> "Mon–Fri"; setOf(1, 2, 3, 4, 5) -> "Sun–Thu"; (1..7).toSet() -> "Every day"
        else -> days.sorted().joinToString(" ") { dayLabels[it - 1] }
    }

    private fun pickSchedule(m: Modes.Mode) {
        val checked = BooleanArray(7) { (it + 1) in m.days }
        Ui.dialog(this).setTitle("Which days?").setMultiChoiceItems(dayLabels.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Next") { _, _ ->
                val days = (1..7).filter { checked[it - 1] }.toSet()
                if (days.isEmpty()) { save(m.copy(days = emptySet(), from = -1, to = -1)); return@setPositiveButton }
                val f0 = if (m.from >= 0) m.from else 8 * 60
                TimePickerDialog(this, { _, h1, min1 ->
                    val t0 = if (m.to >= 0) m.to else 15 * 60
                    TimePickerDialog(this, { _, h2, min2 -> save(m.copy(days = days, from = h1 * 60 + min1, to = h2 * 60 + min2)) },
                        t0 / 60, t0 % 60, true).apply { setTitle("Until") }.show()
                }, f0 / 60, f0 % 60, true).apply { setTitle("From") }.show()
            }
            .setNeutralButton("Never") { _, _ -> save(m.copy(days = emptySet(), from = -1, to = -1)) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Installed apps you can open (name, package), for "turn on in these apps". */
    private fun launcherApps(): List<Pair<String, String>> = runCatching {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
    }.getOrDefault(emptyList())

    private fun refreshBubble() {
        if (BubbleService.running) startForegroundService(Intent(this, BubbleService::class.java))
    }
}
