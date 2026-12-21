package com.voicebubble

import android.content.Intent
import android.view.View

/** Explore: featured packs, pack codes, making your own pack, and the packs you installed. */
class ExploreActivity : Screen() {
    companion object { @Volatile private var featured: List<Community.Featured>? = null }
    private var loading = false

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
        if (warn) sb.append("\n⚠ Some shortcuts type links. Only install if you trust where this pack came from.")
        Ui.dialog(this).setTitle("${p.icon} ${p.name}").setMessage(sb.toString().trim())
            .setPositiveButton(if (Community.isInstalled(this, p.id)) "Install again" else "Install") { _, _ ->
                if (Community.isInstalled(this, p.id)) Community.remove(this, p.id)
                Community.install(this, p); toast("${p.name} installed ✓"); render()
            }.setNegativeButton("Cancel", null).show()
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
        val items = arrayOf("My characters", "Dictionary words", "Shortcuts", "Modes", "My skins")
        val checked = booleanArrayOf(true, true, true, true, true)
        Ui.dialog(this).setTitle("What goes in it?").setMultiChoiceItems(items, checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Next") { _, _ ->
                Ui.dialog(this).setTitle("Name your pack").setView(Ui.padded(this, name)).setPositiveButton("Make") { _, _ ->
                    val p = Community.mine(this, name.text.toString().trim().ifEmpty { "My Pack" }, "",
                        checked[0], checked[1], checked[2], checked[3], checked[4])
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
