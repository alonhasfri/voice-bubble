package com.voicebubble

import android.content.Intent

/** Create or edit one of your commands: "When I say … → do …". Saved as you go. */
class CustomCommandActivity : Screen() {
    private var cmd: CustomCommands.Cmd? = null

    override fun render() {
        val id = intent.getStringExtra("id")
        val c = cmd ?: (id?.let { i -> CustomCommands.all(this).firstOrNull { it.id == i } }
            ?: CustomCommands.Cmd("c" + System.currentTimeMillis(), "", emptyList())).also { cmd = it }
        val w = Prefs(this).commandWord
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, if (c.phrase.isEmpty()) "New command" else "\"${c.phrase}\""))
        page.addView(Ui.note(this, "Make Voice Bubble do things when you say something. No code: pick a phrase, then what happens.")
            .apply { setPaddingRelative(dp(4), dp(12), dp(4), 0) })

        page.addView(Ui.sectionTitle(this, "When I say"))
        page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_mic, "blue", c.phrase.ifEmpty { "Tap to choose a phrase" },
                sub = if (c.bare) "Said on its own, or after \"$w\"" else "Said after \"$w\": \"$w, ${c.phrase.ifEmpty { "…" }}\"") {
                val f = Ui.field(this, "e.g. gaming time, spicy, tell them I'm busy").apply { setText(c.phrase) }
                Ui.dialog(this).setTitle("The phrase").setView(Ui.padded(this, f)).setPositiveButton("Save") { _, _ ->
                    update(CustomCommands.Cmd(c.id, f.text.toString().trim().take(60), c.actions, c.bare))
                }.setNegativeButton("Cancel", null).show()
            },
            Ui.switchRow(this, R.drawable.ui_zap, "gold", "Works without the command word",
                "When everything you say is just this phrase. Best for short, unusual phrases", c.bare) { on ->
                update(CustomCommands.Cmd(c.id, c.phrase, c.actions, on))
            },
        )))

        page.addView(Ui.sectionTitle(this, "Do this"))
        val rows = c.actions.mapIndexed { i, a ->
            Ui.row(this, R.drawable.ui_check, "green", "${i + 1}. ${CustomCommands.describe(a)}", sub = "Tap to remove", chevron = false) {
                update(CustomCommands.Cmd(c.id, c.phrase, c.actions.filterIndexed { j, _ -> j != i }, c.bare))
            }
        } + Ui.row(this, R.drawable.ui_plus, "blue", "Add an action", sub = "Type text, AI change, reply, translate, character, mode, feature, open an app") { addAction(c) }
        page.addView(Ui.group(this, rows))

        val ready = c.phrase.isNotEmpty() && c.actions.isNotEmpty()
        page.addView(Ui.primary(this, if (ready) "Save" else "Add a phrase and an action", R.drawable.ui_check) {
            if (!ready) { toast("Add a phrase and at least one action"); return@primary }
            CustomCommands.save(this, c); toast("Saved: say \"$w, ${c.phrase}\""); finish()
        }, Ui.lp(this, 18))
        if (id != null) page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_share, "teal", "Share", sub = "As a pack code, or publish it in Explore → Community") {
                val p = Community.Pack("cmd_" + c.id, "\"${c.phrase}\" command", "⚡", "", CustomCommands.describe(c.actions.first()), commands = listOf(c))
                copy(Community.code(p)); toast("Code copied")
            },
            Ui.row(this, R.drawable.ui_trash, "red", "Delete", chevron = false, danger = true) { CustomCommands.delete(this, c.id); finish() },
        )), Ui.lp(this, 12))
        Ui.plainScreen(this, page)
    }

    private fun update(c: CustomCommands.Cmd) {
        cmd = c
        if (CustomCommands.all(this).any { it.id == c.id } && c.phrase.isNotEmpty() && c.actions.isNotEmpty()) CustomCommands.save(this, c)
        render()
    }

    private fun addAction(c: CustomCommands.Cmd) {
        val kinds = CustomCommands.kinds
        Ui.dialog(this).setTitle("Add an action").setItems(kinds.map { it.second }.toTypedArray()) { _, i ->
            val kind = kinds[i].first
            fun add(v: String) = update(CustomCommands.Cmd(c.id, c.phrase, c.actions + CustomCommands.Action(kind, v), c.bare))
            fun ask(title: String, hint: String, allowEmpty: Boolean = false) {
                val f = Ui.field(this, hint, multiLine = kind == "type")
                Ui.dialog(this).setTitle(title).setView(Ui.padded(this, f)).setPositiveButton("Add") { _, _ ->
                    val v = f.text.toString().trim()
                    if (v.isNotEmpty() || allowEmpty) add(v)
                }.setNegativeButton("Cancel", null).show()
            }
            fun pick(title: String, options: List<Pair<String, String>>) =
                Ui.dialog(this).setTitle(title).setItems(options.map { it.second }.toTypedArray()) { _, j -> add(options[j].first) }.show()
            when (kind) {
                "type" -> ask("Text to type", "e.g. on my way, be there in 10!")
                "ai" -> ask("What should the AI do?", "e.g. make it sound excited, add emojis, make it rhyme")
                "reply" -> ask("What kind of reply?", "e.g. funny, say no politely, agree", allowEmpty = true)
                "translate" -> pick("Translate into", listOf("" to "Stop translating") +
                    listOf("English", "Hebrew", "Spanish", "French", "German", "Arabic", "Russian", "Japanese").map { it to it })
                "persona" -> pick("Talk like", listOf("" to "My normal voice") + (Characters.custom(this).keys.sorted() + Characters.presets).map { it to it })
                "mode" -> pick("Mode", listOf("" to "Mode off") + Modes.all(this).map { it.name to "${it.icon} ${it.name}" })
                "feature" -> pick("Feature", Commands.Feature.values().flatMap { f -> listOf("${f.name}:1" to "${f.title}: on", "${f.name}:0" to "${f.title}: off") })
                "open" -> {
                    val apps = runCatching {
                        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
                    }.getOrDefault(emptyList())
                    pick("Open which app?", apps.map { "${it.first}|${it.second}" to it.second })
                }
            }
        }.show()
    }
}
