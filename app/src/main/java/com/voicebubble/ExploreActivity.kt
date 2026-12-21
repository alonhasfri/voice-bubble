package com.voicebubble

import android.content.Intent
import android.view.View

/** Explore: featured packs, pack codes, making your own pack, and the packs you installed. */
class ExploreActivity : Screen() {
    companion object {
        @Volatile private var featured: List<Community.Featured>? = null
        @Volatile private var market: List<Market.Item>? = null
        @Volatile private var marketError: String? = null
    }
    private var loading = false
    private var marketLoading = false
    private var query = ""
    private var kind: String? = null

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    /** A pack shared to Voice Bubble, or a voicebubble://pack?c=… link. */
    private fun handle(i: Intent?) {
        val text = i?.getStringExtra(Intent.EXTRA_TEXT) ?: i?.data?.getQueryParameter("c")?.let { Community.CODE_PREFIX + it.removePrefix(Community.CODE_PREFIX) }
        text?.let { Community.fromCode(it) }?.let { preview(it) }
    }

    override fun render() {
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, "Explore packs"))
        page.addView(Ui.note(this, "Packs add characters, words, shortcuts, modes and skins in one go. " +
            "Share yours as a code; removing a pack takes away exactly what it added.").apply { setPaddingRelative(dp(4), dp(12), dp(4), 0) })

        // Your own commands: "if I say this → do this".
        page.addView(Ui.primary(this, "Create a command", R.drawable.ui_plus) {
            startActivity(Intent(this, CustomCommandActivity::class.java))
        }, Ui.lp(this, 16))
        val mine = CustomCommands.all(this)
        if (mine.isNotEmpty()) {
            page.addView(Ui.sectionTitle(this, "Your commands"))
            page.addView(Ui.group(this, mine.map { c ->
                Ui.row(this, R.drawable.ui_zap, "gold", "\"${c.phrase}\"", sub = c.actions.joinToString(" → ") { CustomCommands.describe(it) }) {
                    startActivity(Intent(this, CustomCommandActivity::class.java).putExtra("id", c.id))
                }
            }))
        }

        // The community marketplace.
        page.addView(Ui.sectionTitle(this, "Community"))
        val search = Ui.field(this, "Search packs and commands").apply {
            setText(query)
            setOnEditorActionListener { v, _, _ -> query = v.text.toString(); market = null; render(); true }
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        page.addView(search)
        page.addView(Ui.segmented(this, listOf("All", "Packs", "Commands"), when (kind) { "pack" -> 1; "command" -> 2; else -> 0 }) { i ->
            kind = when (i) { 1 -> "pack"; 2 -> "command"; else -> null }; market = null; render()
        }, Ui.lp(this, 10))
        val m = market
        when {
            m == null && marketLoading -> page.addView(Ui.paddedCard(this).apply { addView(Ui.note(this@ExploreActivity, "Loading…")) }, Ui.lp(this, 10))
            m == null -> {
                page.addView(Ui.paddedCard(this).apply { addView(Ui.note(this@ExploreActivity, marketError ?: "Loading…")) }, Ui.lp(this, 10))
                if (!marketLoading) {
                    marketLoading = true
                    val q = query; val k = kind
                    Thread {
                        val r = runCatching { Market.list(applicationContext, q, k) }
                        market = r.getOrNull(); marketError = r.exceptionOrNull()?.message
                        marketLoading = false
                        runOnUiThread { if (!isFinishing && market != null) render() }
                    }.start()
                }
            }
            m.isEmpty() -> page.addView(Ui.paddedCard(this).apply {
                addView(Ui.note(this@ExploreActivity, if (query.isBlank()) "Nothing here yet. Be the first: publish a pack or a command below." else "Nothing found for \"$query\"."))
            }, Ui.lp(this, 10))
            else -> page.addView(Ui.group(this, m.take(60).map { item ->
                val stars = if (item.ratingCount > 0) "★ %.1f".format(item.stars) else "new"
                Ui.row(this, if (item.kind == "command") R.drawable.ui_zap else R.drawable.ui_download, if (item.kind == "command") "gold" else "blue",
                    "${item.icon} ${item.name}", value = stars,
                    sub = listOfNotNull(item.about.takeIf { it.isNotEmpty() }, "⬇ ${item.downloads}" + (item.author.takeIf { it.isNotEmpty() }?.let { " · by $it" } ?: "")).joinToString("\n")) {
                    openItem(item)
                }
            }), Ui.lp(this, 10))
        }
        page.addView(Ui.secondary(this, "Publish to the community", R.drawable.ui_upload) { publish() }, Ui.lp(this, 12))

        page.addView(Ui.sectionTitle(this, "Featured"))
        val f = featured
        if (f == null) {
            page.addView(Ui.paddedCard(this).apply { addView(Ui.note(this@ExploreActivity, if (loading) "Loading…" else "Couldn't load the list (no internet?)")) })
            if (!loading) { loading = true; Thread { featured = Community.featured(); loading = false; runOnUiThread { if (!isFinishing) render() } }.start() }
        } else page.addView(Ui.group(this, f.map { fp ->
            Ui.row(this, R.drawable.ui_download, if (Community.isInstalled(this, fp.id)) "green" else "blue", "${fp.icon} ${fp.name}",
                value = if (Community.isInstalled(this, fp.id)) "Installed" else null, sub = fp.about) {
                toast("Getting ${fp.name}…")
                Thread {
                    val p = Community.download(fp)
                    runOnUiThread { if (p == null) toast("Couldn't download it") else preview(p) }
                }.start()
            }
        }))

        page.addView(Ui.sectionTitle(this, "Share and add"))
        page.addView(Ui.group(this, listOf(
            Ui.row(this, R.drawable.ui_copy, "teal", "Paste a pack code", sub = "A code that starts with ${Community.CODE_PREFIX}") { paste() },
            Ui.row(this, R.drawable.ui_share, "purple", "Make a pack from my things", sub = "Your characters, words, shortcuts, modes and skins") { make() },
        )))

        val inst = Community.installed(this)
        if (inst.length() > 0) {
            page.addView(Ui.sectionTitle(this, "Installed"))
            page.addView(Ui.group(this, inst.keys().asSequence().toList().map { id ->
                val o = inst.getJSONObject(id)
                Ui.row(this, R.drawable.ui_trash, "red", "${o.optString("icon")} ${o.optString("name")}", sub = "Tap to remove what it added", chevron = false) {
                    Ui.dialog(this).setMessage("Remove ${o.optString("name")} and everything it added?")
                        .setPositiveButton("Remove") { _, _ -> Community.remove(this, id); toast("Removed"); render() }
                        .setNegativeButton("Cancel", null).show()
                }
            }))
        }
        Ui.plainScreen(this, page)
    }

    /** What's inside, every shortcut written out and links flagged, before anything is added. */
    private fun preview(p: Community.Pack) {
        val sb = StringBuilder()
        if (p.author.isNotEmpty()) sb.append("By ${p.author}\n")
        if (p.about.isNotEmpty()) sb.append(p.about).append("\n")
        sb.append("\n").append(p.contents()).append("\n")
        if (p.characters.isNotEmpty()) sb.append("\nCharacters: ").append(p.characters.keys.joinToString(", ")).append("\n")
        if (p.modes.isNotEmpty()) sb.append("Modes: ").append(p.modes.joinToString(", ") { "${it.icon} ${it.name}" }).append("\n")
        var cmdLink = false
        if (p.commands.isNotEmpty()) {
            sb.append("\nCommands:\n")
            p.commands.forEach { c ->
                if (c.actions.any { Community.links(it.value).isNotEmpty() }) cmdLink = true
                sb.append("• \"${c.phrase}\" → ").append(c.actions.joinToString(" → ") { CustomCommands.describe(it) }).append("\n")
            }
        }
        if (p.dictionary.isNotEmpty()) sb.append("Words: ").append(p.dictionary.take(25).joinToString(", ")).append(if (p.dictionary.size > 25) "…" else "").append("\n")
        var warn = false
        if (p.shortcuts.isNotEmpty()) {
            sb.append("\nShortcuts (what they type):\n")
            p.shortcuts.forEach { s ->
                val l = Community.links(s.write)
                if (l.isNotEmpty()) warn = true
                sb.append("• \"${s.say}\" → ${s.write}").append(if (l.isNotEmpty()) "   ⚠ has a link" else "").append("\n")
            }
        }
        if (warn || cmdLink) sb.append("\n⚠ Some shortcuts or commands type links. Only install if you trust where this came from.")
        Ui.dialog(this).setTitle("${p.icon} ${p.name}").setMessage(sb.toString().trim())
            .setPositiveButton(if (Community.isInstalled(this, p.id)) "Install again" else "Install") { _, _ ->
                if (Community.isInstalled(this, p.id)) Community.remove(this, p.id)
                Community.install(this, p); toast("${p.name} installed ✓"); render()
            }.setNegativeButton("Cancel", null).show()
    }

    /** A community item: download, preview, then install / rate / report (or delete, if it's yours). */
    private fun openItem(item: Market.Item) {
        toast("Getting ${item.name}…")
        Thread {
            val r = runCatching { Market.get(applicationContext, item.id) }
            runOnUiThread {
                val p = r.getOrNull()
                if (p == null) { toast(r.exceptionOrNull()?.message ?: "Couldn't open it"); return@runOnUiThread }
                preview(p)
                val mine = item.owner == Market.uid(this)
                val extra = if (mine) arrayOf("Delete my upload") else arrayOf("Rate it", "Report it")
                Ui.dialog(this).setTitle("${item.icon} ${item.name}").setItems(extra) { _, i ->
                    when {
                        mine -> background({ Market.delete(applicationContext, item.id) }, "Deleted")
                        i == 0 -> Ui.dialog(this).setTitle("Rate ${item.name}").setItems(arrayOf("★★★★★", "★★★★", "★★★", "★★", "★")) { _, s ->
                            background({ Market.rate(applicationContext, item.id, 5 - s) }, "Thanks for rating")
                        }.show()
                        else -> Ui.dialog(this).setTitle("Report ${item.name}").setItems(arrayOf("Rude or hateful", "Scam or dangerous links", "Spam", "Something else")) { _, s ->
                            background({ Market.report(applicationContext, item.id, listOf("rude", "scam", "spam", "other")[s]) }, "Reported. Thanks")
                        }.show()
                    }
                }.setNegativeButton("Close", null).show()
            }
        }.start()
    }

    private fun background(work: () -> Unit, done: String) {
        Thread {
            val r = runCatching { work() }
            runOnUiThread { toast(r.exceptionOrNull()?.message ?: done); market = null; render() }
        }.start()
    }

    /** Publish one of your commands, or a pack of your things, for everyone. */
    private fun publish() {
        if (Market.myName(this).isEmpty()) {
            val f = Ui.field(this, "Creator name (shown on what you publish)")
            Ui.dialog(this).setTitle("Your creator name").setMessage("Don't use your real full name.").setView(Ui.padded(this, f))
                .setPositiveButton("Next") { _, _ ->
                    val n = f.text.toString().trim()
                    if (n.isEmpty()) return@setPositiveButton
                    Thread { Market.setName(applicationContext, n); runOnUiThread { publish() } }.start()
                }.setNegativeButton("Cancel", null).show()
            return
        }
        val cmds = CustomCommands.all(this)
        val options = cmds.map { "⚡ \"${it.phrase}\" (command)" } + "📦 A pack of my things"
        Ui.dialog(this).setTitle("What do you want to publish?").setItems(options.toTypedArray()) { _, i ->
            val cmd = cmds.getOrNull(i)
            val name = Ui.field(this, "Name").apply { setText(cmd?.let { "\"${it.phrase}\"" } ?: "") }
            val about = Ui.field(this, "What it does (one line)").apply { setText(cmd?.actions?.joinToString(" → ") { CustomCommands.describe(it) } ?: "") }
            val tags = Ui.field(this, "Tags, e.g. roblox, funny, school")
            val box = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(name); addView(about, Ui.lp(this@ExploreActivity, 8)); addView(tags, Ui.lp(this@ExploreActivity, 8))
            }
            Ui.dialog(this).setTitle("Publish").setMessage("Everyone can see and install it. Don't include personal info.")
                .setView(Ui.padded(this, box)).setPositiveButton("Publish") { _, _ ->
                    val n = RobloxSafe.clean(name.text.toString().trim().ifEmpty { "My pack" }).text
                    val a = RobloxSafe.clean(about.text.toString().trim()).text
                    val p = if (cmd != null) Community.Pack("cmd_" + cmd.id, n, "⚡", Market.myName(this), a, commands = listOf(cmd))
                        else Community.mine(this, n, Market.myName(this), true, true, true, true, true, true).let {
                            Community.Pack(it.id, n, "📦", Market.myName(this), a, it.characters, it.dictionary, it.shortcuts, it.modes, it.skins, it.commands)
                        }
                    if (p.isEmpty) { toast("Nothing to publish yet"); return@setPositiveButton }
                    val t = tags.text.toString().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                    background({ Market.publish(applicationContext, p, if (cmd != null) "command" else "pack", t) }, "Published ✓")
                }.setNegativeButton("Cancel", null).show()
        }.show()
    }

    private fun paste() {
        val f = Ui.field(this, "${Community.CODE_PREFIX}…")
        val clip = runCatching { getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
        if (clip?.contains(Community.CODE_PREFIX) == true) f.setText(clip)
        Ui.dialog(this).setTitle("Paste a pack code").setView(Ui.padded(this, f)).setPositiveButton("Open") { _, _ ->
            Community.fromCode(f.text.toString())?.let { preview(it) } ?: toast("That isn't a pack code")
        }.setNegativeButton("Cancel", null).show()
    }

    private fun make() {
        val name = Ui.field(this, "Pack name, e.g. My Roblox Pack")
        val items = arrayOf("My characters", "Dictionary words", "Shortcuts", "Modes", "My skins", "My commands")
        val checked = booleanArrayOf(true, true, true, true, true, true)
        Ui.dialog(this).setTitle("What goes in it?").setMultiChoiceItems(items, checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Next") { _, _ ->
                Ui.dialog(this).setTitle("Name your pack").setView(Ui.padded(this, name)).setPositiveButton("Make") { _, _ ->
                    val p = Community.mine(this, name.text.toString().trim().ifEmpty { "My Pack" }, "",
                        checked[0], checked[1], checked[2], checked[3], checked[4], checked[5])
                    if (p.isEmpty) { toast("Nothing to put in it yet"); return@setPositiveButton }
                    val code = Community.code(p)
                    copy(code)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
                        "${p.icon} ${p.name} for Voice Bubble (${p.contents()}). Open Voice Bubble → Explore packs → Paste a pack code:\n\n$code"),
                        "Share your pack"))
                    toast("Pack code copied")
                }.setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
    }

    @Suppress("unused") private val keep = View.NO_ID
}
