package com.voicebubble

import android.text.Editable
import android.text.TextWatcher
import android.widget.LinearLayout

/** The command library: search, categories, examples, a safe practice box, the ones you use most, your own. */
class CommandsActivity : Screen() {
    private var query = ""
    private var list: LinearLayout? = null

    override fun render() {
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, "What can I say?"))
        page.addView(Ui.note(this, "Say your command word (\"${Prefs(this).commandWord}\"), then the command. " +
            "Tap an example to copy it.").apply { setPaddingRelative(dp(4), dp(12), dp(4), 0) })

        // Practice: dictate here, nothing goes to another app.
        page.addView(Ui.sectionTitle(this, "Try it here"))
        page.addView(Ui.paddedCard(this).apply {
            addView(Ui.field(this@CommandsActivity, "Tap here, tap the bubble, say something, then try a command…", multiLine = true).apply { minLines = 3 })
            addView(Ui.note(this@CommandsActivity, "Safe to experiment: what you say lands in this box only.").apply { setPaddingRelative(0, dp(8), 0, 0) })
        })

        val search = Ui.field(this, "Search commands (e.g. translate, undo, roast)").apply {
            setText(query)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable?) { query = e?.toString().orEmpty(); fill() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        page.addView(search, Ui.lp(this, 18))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(list)
        fill()
        Ui.plainScreen(this, page)
    }

    private fun fill() {
        val l = list ?: return
        l.removeAllViews()
        val q = query.trim().lowercase()
        val all = CommandLibrary.all(this)
        fun match(e: CommandLibrary.Entry) = q.isEmpty() || (e.title + " " + e.what + " " + e.category + " " + e.examples.joinToString(" ")).lowercase().contains(q)

        // The ones you use most.
        if (q.isEmpty()) {
            val used = CommandLibrary.mostUsed(this).mapNotNull { k -> all.firstOrNull { it.key == k } }.distinctBy { it.title }
            if (used.isNotEmpty()) {
                l.addView(Ui.sectionTitle(this, "You use these most"))
                l.addView(Ui.group(this, used.map { entryRow(it) }))
            }
        }
        all.filter(::match).groupBy { it.category }.forEach { (cat, entries) ->
            l.addView(Ui.sectionTitle(this, cat))
            l.addView(Ui.group(this, entries.map { entryRow(it) }))
        }
        // Yours: shortcuts / callouts and modes.
        val shorts = CommandLibrary.shortcuts(this).filter { q.isEmpty() || (it.say + " " + it.write).lowercase().contains(q) }
        l.addView(Ui.sectionTitle(this, "Your own"))
        l.addView(Ui.group(this, shorts.take(30).map { sc ->
            Ui.row(this, R.drawable.ui_zap, "gold", "\"${sc.say}\"", sub = "Types: ${sc.write}", chevron = false) { copy(sc.say); toast("Copied") }
        } + listOf(
            Ui.row(this, R.drawable.ui_plus, "green", "Add a shortcut or callout", sub = "Say a phrase → it types your text, instantly") {
                startActivity(android.content.Intent(this, ShortcutsActivity::class.java))
            },
            Ui.row(this, R.drawable.ui_layout, "blue", "Modes", sub = "Turn several settings on with one command") {
                startActivity(android.content.Intent(this, ModesActivity::class.java))
            },
        )))
    }

    private fun entryRow(e: CommandLibrary.Entry) = Ui.row(this, when (e.category) {
        "Editing" -> R.drawable.ui_edit; "Replies" -> R.drawable.ui_share; "Translation" -> R.drawable.ui_globe
        "Characters" -> R.drawable.ui_user; "Modes" -> R.drawable.ui_layout; "Settings" -> R.drawable.ui_gear
        "Typing" -> R.drawable.ui_type; "Memory" -> R.drawable.ui_book; else -> R.drawable.ui_help
    }, when (e.category) { "Editing" -> "blue"; "Replies" -> "purple"; "Translation" -> "teal"; "Characters" -> "orange"; "Modes" -> "green"; else -> "gray" },
        e.title, value = if (e.needsAi && !Ai.hasKey(this)) "AI key" else null,
        sub = e.what + "\n" + e.examples.joinToString("\n") { "“$it”" }) {
        copy(e.examples.first()); toast("Copied: ${e.examples.first()}")
    }
}
