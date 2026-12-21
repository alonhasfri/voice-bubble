package com.voicebubble

import android.content.Intent

/** Conversation Memory: on/off, what it remembers (chats now, your facts), apps it never remembers. */
class MemoryActivity : Screen() {
    override fun render() {
        val page = Ui.page(this)
        val w = Prefs(this).commandWord
        page.addView(Ui.backHeader(this, "Conversation memory"))
        page.addView(Ui.note(this, "Lets commands know what you were talking about: \"$w, reply\", \"…summarise\" and " +
            "\"…what did I say about the trade?\". Off until you turn it on.").apply { setPaddingRelative(dp(4), dp(12), dp(4), 0) })
        val on = Memory.isOn(this)
        page.addView(Ui.group(this, listOf(
            Ui.switchRow(this, R.drawable.ui_book, "purple", "Conversation memory",
                "Remembers what you dictate in each chat for 30 minutes (only on this phone, never saved), plus facts you ask it to keep", on) { v ->
                Memory.setOn(this, v); render()
            },
        )), Ui.lp(this, 16))
        if (!on) {
            page.addView(Ui.note(this, "When it's on: nothing is sent anywhere unless you use an AI command, and then only to the AI you chose. " +
                "Banking and password apps are never remembered, and password boxes are never read.").apply { setPaddingRelative(dp(4), dp(12), dp(4), 0) })
            Ui.plainScreen(this, page); return
        }

        // Chats it remembers right now.
        page.addView(Ui.sectionTitle(this, "Chats it remembers now"))
        val chats = Memory.chatsNow()
        if (chats.isEmpty()) page.addView(Ui.paddedCard(this).apply {
            addView(Ui.note(this@MemoryActivity, "Nothing yet. Dictate in a chat and it shows up here for 30 minutes."))
        }) else page.addView(Ui.group(this, chats.map { ch ->
            val label = (ch.title ?: "") .ifEmpty { appName(ch.app) }
            Ui.row(this, R.drawable.ui_share, "blue", label, value = "${ch.entries.size}",
                sub = (if (ch.title != null) appName(ch.app) + " · " else "") + (ch.entries.lastOrNull()?.text?.take(70) ?: ""), chevron = false) {
                Ui.dialog(this).setMessage("Forget this chat?").setPositiveButton("Forget") { _, _ -> Memory.forgetChatKey(ch.key); render() }
                    .setNegativeButton("Cancel", null).show()
            }
        }))

        // Facts it keeps.
        page.addView(Ui.sectionTitle(this, "Things it remembers about you"))
        val facts = Memory.facts(this)
        page.addView(Ui.group(this, facts.mapIndexed { i, f ->
            Ui.row(this, R.drawable.ui_star, "gold", f, sub = "Tap to remove", chevron = false) {
                Memory.saveFacts(this, facts.filterIndexed { j, _ -> j != i }); render()
            }
        } + Ui.row(this, R.drawable.ui_plus, "green", "Add something", sub = "Or say \"$w, remember that my exam is Monday\"") {
            val fl = Ui.field(this, "e.g. My Roblox name is …")
            Ui.dialog(this).setTitle("Remember").setView(Ui.padded(this, fl)).setPositiveButton("Save") { _, _ ->
                Memory.remember(this, fl.text.toString()); render()
            }.setNegativeButton("Cancel", null).show()
        }))

        page.addView(Ui.sectionTitle(this, "Privacy"))
        page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_shield, "green", "Never remember these apps", value = "${Memory.excludedApps(this).size}",
                sub = "Banking and password apps are always left out") { pickExcluded() },
            Ui.row(this, R.drawable.ui_trash, "red", "Forget everything", chevron = false, danger = true) {
                Ui.dialog(this).setMessage("Forget all chats and everything it remembers about you?")
                    .setPositiveButton("Forget") { _, _ -> Memory.forgetAll(this); toast("Forgotten"); render() }
                    .setNegativeButton("Cancel", null).show()
            },
        )))
        page.addView(Ui.note(this, "Android only shows apps what's on screen, so memory knows what was visible when you used a command, " +
            "not a chat's whole history.").apply { setPaddingRelative(dp(4), dp(12), dp(4), 0) })
        Ui.plainScreen(this, page)
    }

    private fun appName(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    private fun pickExcluded() {
        val apps = runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                .filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        }.getOrDefault(emptyList())
        val cur = Memory.excludedApps(this)
        val checked = apps.map { it.first in cur }.toBooleanArray()
        Ui.dialog(this).setTitle("Never remember").setMultiChoiceItems(apps.map { it.second }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Save") { _, _ -> Memory.setExcluded(this, apps.filterIndexed { i, _ -> checked[i] }.map { it.first }.toSet()); render() }
            .setNegativeButton("Cancel", null).show()
    }
}
