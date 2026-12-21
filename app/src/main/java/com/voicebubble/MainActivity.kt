package com.voicebubble

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Home: the floating microphone switch, setup checklist, stats, a box to try it,
 * and your recent dictations.
 */
/** Choose a length limit (in characters). [save] gets 0 for "no limit"; [pkg] = for one app. */
fun pickLimit(a: android.app.Activity, pkg: String? = null, done: () -> Unit) {
    val opts = listOf(0 to "No limit", 100 to "100 characters", 150 to "150 characters", 200 to "200 characters (Roblox)",
        280 to "280 characters (X / Twitter)", 500 to "500 characters", -1 to "Custom…")
    fun save(n: Int) {
        if (pkg == null) Prefs(a).maxChars = n else Styles.setAppLimit(a, pkg, n)
        done()
    }
    Ui.dialog(a).setTitle("Longest message").setItems(opts.map { it.second }.toTypedArray()) { _, i ->
        val n = opts[i].first
        if (n >= 0) save(n) else {
            val f = Ui.field(a, "Characters, e.g. 250").apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }
            Ui.dialog(a).setTitle("Custom limit").setView(Ui.padded(a, f))
                .setPositiveButton("Save") { _, _ -> save(f.text.toString().toIntOrNull()?.coerceIn(20, 5000) ?: 0) }
                .setNegativeButton("Cancel", null).show()
        }
    }.setNegativeButton("Cancel", null).show()
}

class MainActivity : Screen() {
    companion object { private var homeTab = 0 }


    private var update: Updates.Release? = null
    private var statusLine: TextView? = null
    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { verifyKeyboard(); updateStatusLine(); ticker.postDelayed(this, 700) }
    }

    override fun onResume() {
        super.onResume()
        ticker.post(tick)
        Updates.check(this, force = false) { r ->
            runOnUiThread {
                if (!isFinishing && (r?.build != update?.build)) { update = r; render() }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tick)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = render()

    override fun render() {
        // A section opened from elsewhere (Style tab, Settings, "See all"): just that part, with a back arrow.
        intent.getStringExtra("section")?.let { renderSection(it); return }

        val page = Ui.page(this)
        page.addView(Ui.header(this, "Voice Bubble", gear = true, sub = "Your voice, everywhere."))

        update?.let { r -> page.addView(updateCard(r), Ui.lp(this, 16)) }
        page.addView(hero(), Ui.lp(this, 16))

        val steps = Setup.steps(this)
        val missing = steps.filter { !it.done }
        if (missing.any { it.required } || (missing.isNotEmpty() && Stats.total(this) == 0)) {
            page.addView(setupCard(steps), Ui.lp(this, 14))
        }

        // New here: the quick tour (until it's done or skipped).
        if (!TutorialActivity.done(this)) {
            page.addView(Ui.card(this).apply {
                background = Ui.rounded(Ui.tone(this@MainActivity, "blue").first, dp(20).toFloat())
                addView(Ui.row(this@MainActivity, R.drawable.ui_play, "blue", "Take the 2-minute tour",
                    sub = "Try the bubble, a command and the swipe menus for real. You can skip any step") {
                    startActivity(Intent(this@MainActivity, TutorialActivity::class.java))
                })
            }, Ui.lp(this, 14))
        }

        // Still on a phone model: point to the faster, more accurate engine once.
        val prefs = Prefs(this)
        if (prefs.engine !in listOf("google", "cloud", "deepgram", "mega") && GoogleSpeech.available(this) &&
            !getSharedPreferences("voice", MODE_PRIVATE).getBoolean("googleTipDone", false)) {
            page.addView(Ui.card(this).apply {
                background = Ui.rounded(Ui.tone(this@MainActivity, "gold").first, dp(20).toFloat())
                addView(Ui.row(this@MainActivity, R.drawable.ui_zap, "gold", "Faster and more accurate: Mega",
                    sub = "Picks the best speech engine by itself (Google, like Gboard, with no keys; Deepgram or Groq if you add one). Tap to switch") {
                    prefs.engine = "mega"
                    getSharedPreferences("voice", MODE_PRIVATE).edit().putBoolean("googleTipDone", true).apply()
                    refreshBubble(); toast("Mega on ✓"); render()
                })
            }, Ui.lp(this, 14))
        }

        // Quick actions: the few things you use most (you choose which).
        page.addView(titleRow("Quick actions", "Customize") { customizeQuick() }, Ui.lp(this, 22))
        page.addView(tiles(quickKeys()), Ui.lp(this, 10))
        page.addView(Ui.secondary(this, "All features", R.drawable.ui_layout) {
            startActivity(Intent(this, MainActivity::class.java).putExtra("section", "all"))
        }, Ui.lp(this, 12))

        // Your activity, short.
        page.addView(titleRow("Your activity", "See all") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("section", "activity"))
        }, Ui.lp(this, 22))
        page.addView(activityCard(), Ui.lp(this, 10))

        Ui.tabScreen(this, page, "home")
        updateStatusLine()
    }

    /** One part of the old Home on its own screen. */
    private fun renderSection(which: String) {
        val page = Ui.page(this)
        when (which) {
            "writing" -> {
                page.addView(Ui.backHeader(this, "Writing helpers"))
                page.addView(helpers(), Ui.lp(this, 16))
                page.addView(commandsCard(), Ui.lp(this, 12))
            }
            "options" -> {
                page.addView(Ui.backHeader(this, "Speech and bubble"))
                page.addView(quickSettings(), Ui.lp(this, 16))
            }
            "activity" -> {
                page.addView(Ui.backHeader(this, "Your activity"))
                page.addView(Ui.sectionTitle(this, "Your numbers"))
                page.addView(statsRow())
                page.addView(Ui.sectionTitle(this, "Recent"))
                page.addView(recent())
                page.addView(Ui.sectionTitle(this, "Try it"))
                page.addView(tryCard())
            }
            else -> {
                page.addView(Ui.backHeader(this, "All features"))
                page.addView(tiles(allTiles().map { it.key }), Ui.lp(this, 16))
            }
        }
        Ui.plainScreen(this, page)
    }

    /** A section title with a small link on the right ("Customize", "See all"). */
    private fun titleRow(title: String, link: String, onLink: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(dp(4), 0, dp(4), 0)
        addView(Ui.text(this@MainActivity, title, 18f, p.ink), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        addView(Ui.text(this@MainActivity, link, 14f, p.accentInk).apply {
            setPaddingRelative(dp(10), dp(10), dp(4), dp(10)); isClickable = true; Ui.ripple(this@MainActivity, this)
            setOnClickListener { onLink() }
        })
    }

    /** Words today and your last dictation. */
    private fun activityCard(): View = Ui.paddedCard(this).apply {
        val head = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(this@MainActivity, "${Stats.todayWords(this@MainActivity)} words today", 17f, p.ink), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(Ui.text(this@MainActivity, "🔥 ${Stats.streak(this@MainActivity)}", 15f, p.muted))
        addView(head)
        val last = Stats.history(this@MainActivity).firstOrNull()
        addView(Ui.note(this@MainActivity, last?.let { "Last: \u201c${it.text.take(90)}\u201d" } ?: "Your dictations show up here.")
            .apply { setPaddingRelative(0, dp(6), 0, 0); maxLines = 2 })
        isClickable = true; Ui.ripple(this@MainActivity, this)
        setOnClickListener { startActivity(Intent(this@MainActivity, MainActivity::class.java).putExtra("section", "activity")) }
    }

    private fun quickKeys(): List<String> = getSharedPreferences("voice", MODE_PRIVATE).getString("quickTiles", null)
        ?.split(',')?.filter { k -> allTiles().any { it.key == k } }?.takeIf { it.isNotEmpty() }
        ?: listOf("talk", "translate", "phrases", "commands")

    private fun customizeQuick() {
        val all = allTiles()
        val cur = quickKeys()
        val checked = all.map { it.key in cur }.toBooleanArray()
        Ui.dialog(this).setTitle("Quick actions (up to 6)").setMultiChoiceItems(all.map { it.title }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Save") { _, _ ->
                val keys = all.filterIndexed { i, _ -> checked[i] }.map { it.key }.take(6)
                getSharedPreferences("voice", MODE_PRIVATE).edit().putString("quickTiles", keys.joinToString(",").ifEmpty { null }).apply()
                render()
            }.setNegativeButton("Cancel", null).show()
    }

    // ----- floating microphone -----

    /** Every feature, as a tile (Home shows the ones you picked; "All features" shows them all). */
    private fun allTiles(): List<Tile> {
        val prefs = Prefs(this)
        return listOf(
            Tile("talk", R.drawable.ui_user, "orange", "Talk like", prefs.persona ?: "Normal") { pickPersona() },
            Tile("translate", R.drawable.ui_globe, "purple", "Translate", prefs.translateTo ?: "Off") { pickTranslate() },
            Tile("phrases", R.drawable.ui_zap, "red", "Quick phrases", "${prefs.quickPhrases.size} phrases") { editQuickPhrases() },
            Tile("commands", R.drawable.ui_help, "blue", "Commands", "What can I say?") { startActivity(Intent(this, CommandsActivity::class.java)) },
            Tile("explore", R.drawable.ui_search, "purple", "Explore", "Create commands, community") { startActivity(Intent(this, ExploreActivity::class.java)) },
            Tile("modes", R.drawable.ui_layout, "green", "Modes", Modes.active(this)?.let { "${it.icon} ${it.name} on" } ?: "${Modes.all(this).size} modes") {
                startActivity(Intent(this, ModesActivity::class.java))
            },
            Tile("lang", R.drawable.ui_type, "teal", "Language I speak", langName(prefs.lang)) { pickLanguage() },
            Tile("skin", R.drawable.ui_star, "gold", "Bubble skin", Skins.byId(this, prefs.skin).title) { startActivity(Intent(this, SkinsActivity::class.java)) },
            Tile("model", R.drawable.ui_download, "green", "Speech model", Mega.engineName(this)) { startActivity(Intent(this, ModelActivity::class.java)) },
            Tile("length", R.drawable.ui_wand, "blue", "AI length", Ai.lengthName(prefs.aiLength).substringBefore(" (")) { pickLength() },
            Tile("notes", R.drawable.ui_mic, "purple", "Recording to text", "Voice notes, 1 hour+") { startActivity(Intent(this, VoiceNoteActivity::class.java)) },
            Tile("history", R.drawable.ui_book, "teal", "History", "Search everything") { startActivity(Intent(this, HistoryActivity::class.java)) },
            Tile("writing", R.drawable.ui_edit, "orange", "Writing helpers", "Emoji, fillers, numbers…") {
                startActivity(Intent(this, MainActivity::class.java).putExtra("section", "writing"))
            },
            Tile("options", R.drawable.ui_gear, "gray", "Speech and bubble", "Only while typing, caps…") {
                startActivity(Intent(this, MainActivity::class.java).putExtra("section", "options"))
            },
        )
    }

    private fun tiles(keys: List<String>): View {
        val all = allTiles()
        val items = keys.mapNotNull { k -> all.firstOrNull { it.key == k } }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.chunked(2).forEachIndexed { r, pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, t ->
                val card = Ui.card(this).apply {
                    setPaddingRelative(dp(14), dp(14), dp(14), dp(14))
                    minimumHeight = dp(112)
                    addView(Ui.tile(this@MainActivity, t.icon, t.tone, 36, 20))
                    addView(Ui.text(this@MainActivity, t.title, 16f, p.ink).apply { setPaddingRelative(0, dp(12), 0, 0); maxLines = 1 })
                    addView(Ui.text(this@MainActivity, t.value, 13f, p.muted, bold = false).apply {
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPaddingRelative(0, dp(2), 0, 0)
                    })
                    isClickable = true; isFocusable = true
                    contentDescription = "${t.title}, ${t.value}"
                    Ui.ripple(this@MainActivity, this)
                    setOnClickListener { t.open() }
                }
                row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(12) })
            }
            col.addView(row, Ui.lp(this, if (r == 0) 0 else 12))
        }
        return col
    }

    private fun langName(code: String) = Langs.all.firstOrNull { it.first == code }?.second ?: code

    private fun pickLanguage() {
        val prefs = Prefs(this)
        val names = Langs.all.map { it.second }.toTypedArray()
        val cur = Langs.all.indexOfFirst { it.first == prefs.lang }.coerceAtLeast(0)
        Ui.dialog(this).setTitle("Language you speak").setSingleChoiceItems(names, cur) { d, i ->
            prefs.lang = Langs.all[i].first; d.dismiss(); refreshBubble(); render()
        }.setNegativeButton("Cancel", null).show()
    }

    private class Tile(val key: String, val icon: Int, val tone: String, val title: String, val value: String, val open: () -> Unit)

    private fun pickTranslate() {
        val langs = listOf(null, "English", "Hebrew", "Spanish", "French", "German", "Arabic", "Russian", "Portuguese", "Italian", "Japanese")
        Ui.dialog(this).setTitle("Translate everything into").setItems(langs.map { it ?: "Off" }.toTypedArray()) { _, i ->
            Prefs(this).translateTo = langs[i]; refreshBubble(); render()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun pickLength() {
        val prefs = Prefs(this)
        val cur = Ai.lengths.indexOfFirst { it.first == prefs.aiLength }.coerceAtLeast(0)
        Ui.dialog(this).setTitle("How long should AI text be?").setSingleChoiceItems(Ai.lengths.map { it.second }.toTypedArray(), cur) { d, i ->
            prefs.aiLength = Ai.lengths[i].first; d.dismiss(); render()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun editQuickPhrases() {
        val prefs = Prefs(this)
        val f = Ui.field(this, "One per line, e.g. gg, brb, trade?", multiLine = true).apply { setText(prefs.quickPhrases.joinToString("\n")) }
        Ui.dialog(this).setTitle("Quick phrases").setMessage("One per line. Swipe up on the bubble to use them.")
            .setView(Ui.padded(this, f)).setPositiveButton("Save") { _, _ ->
                prefs.quickPhrases = f.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(12)
                render()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun hero(): View {
        val on = BubbleService.running
        val ready = Setup.readyToStart(this)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if (on) intArrayOf(0xFF3B2F8F.toInt(), 0xFF5B47D6.toInt()) else intArrayOf(0xFF242940.toInt(), 0xFF2E3450.toInt())
            ).apply { cornerRadius = dp(24).toFloat() }
            clipToOutline = true
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.text(this, "Floating microphone", 20f, 0xFFFFFFFF.toInt()))
        col.addView(Ui.text(this, if (on) "On · ready to type anywhere" else "Off", 14f, 0xE6FFFFFF.toInt()).apply { setPaddingRelative(0, dp(2), 0, 0) })
        statusLine = Ui.text(this, "", 13f, 0xE6FFFFFF.toInt(), bold = false).apply { setPaddingRelative(0, dp(2), 0, 0) }
        col.addView(statusLine)
        top.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))

        // Big round switch.
        val knob = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (on) 0xFFFFFFFF.toInt() else 0x22FFFFFF)
                setStroke(dp(2), 0x66FFFFFF)
            }
            addView(Ui.icon(this@MainActivity, R.drawable.ui_mic, if (on) 0xFF7564F5.toInt() else 0xFFFFFFFF.toInt()),
                FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            isClickable = true; isFocusable = true
            contentDescription = if (on) "Turn the floating microphone off" else "Turn the floating microphone on"
            Ui.ripple(this@MainActivity, this); clipToOutline = true
            setOnClickListener { toggleBubble() }
        }
        top.addView(knob, LinearLayout.LayoutParams(dp(64), dp(64)))
        card.addView(top)

        card.addView(Ui.button(this, if (on) "Turn off" else if (ready) "Start voice typing" else "Finish setup to start",
            if (on) R.drawable.ui_x else R.drawable.ui_mic,
            if (on) 0x26FFFFFF else 0xFF7564F5.toInt(), 0xFFFFFFFF.toInt(), heightDp = 50) { toggleBubble() },
            Ui.lp(this, 18))
        card.addView(Ui.text(this, "Tap the bubble to talk · tap again to finish · hold to cancel",
            13f, 0xCCFFFFFF.toInt(), bold = false).apply { setPaddingRelative(0, dp(10), 0, 0); gravity = Gravity.CENTER })
        return card
    }

    private fun updateStatusLine() {
        val v = statusLine ?: return
        val prefs = Prefs(this)
        v.text = when {
            !BubbleService.running -> if (Setup.readyToStart(this)) "Tap the button to show the bubble" else "A few steps left (see below)"
            !prefs.onlyWithKeyboard -> "Always on screen"
            InsertService.isOn || (prefs.keyboardVerified && !prefs.keyboardBroken) ->
                if (BubbleService.keyboardNow) "Keyboard open · bubble showing" else "Hidden until a keyboard opens"
            prefs.keyboardBroken -> "Always on screen (keyboard detection doesn't work on this phone)"
            else -> "On screen · tap the Try it box once to finish setting up \"only while typing\""
        }
    }

    // ----- keyboard check -----
    private var ownKeyboardTicks = 0

    /**
     * Checks the bubble's keyboard detection against this screen's own keyboard, which Android
     * reports reliably. Agrees → hiding is allowed. Keyboard clearly open but not detected → the
     * bubble stays on screen for good, so it can never get stuck hidden.
     */
    private fun verifyKeyboard() {
        if (android.os.Build.VERSION.SDK_INT < 30 || !BubbleService.running) return
        val ownOpen = window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
        if (!ownOpen) { ownKeyboardTicks = 0; return }
        ownKeyboardTicks++
        val prefs = Prefs(this)
        if (BubbleService.keyboardNow) {
            if (!prefs.keyboardVerified || prefs.keyboardBroken) {
                prefs.keyboardVerified = true; prefs.keyboardBroken = false
                toast("Keyboard detection works ✓ The bubble will hide when you're not typing")
            }
        } else if (ownKeyboardTicks >= 4 && !prefs.keyboardBroken) {
            prefs.keyboardBroken = true; prefs.keyboardVerified = false
            toast("Keyboard detection doesn't work on this phone, so the bubble will stay on screen")
        }
    }

    // ----- quick settings (the important ones; the rest is under the gear) -----

    private fun quickSettings(): View {
        val prefs = Prefs(this)
        val model = Models.byId(prefs.modelId)
        val live = prefs.engine == "live"
        val rows = mutableListOf<View>(
            Ui.row(this, R.drawable.ui_cpu, "purple", "Speech model",
                value = Mega.engineName(this) +
                    if (Setup.modelReady(this)) "" else " · download",
                valueColor = if (Setup.modelReady(this)) null else p.danger) {
                startActivity(Intent(this, ModelActivity::class.java))
            },
        )
        rows += Ui.row(this, R.drawable.ui_globe, "teal", "Language I speak", value = langName(prefs.lang),
            sub = "\"Same as my keyboard\": English keyboard → English, Hebrew keyboard → Hebrew") { pickLanguage() }
        rows += Ui.switchRow(this, R.drawable.ui_layout, "blue", "Only while typing",
            "Show the bubble only when a keyboard is open", prefs.onlyWithKeyboard) { on ->
            prefs.onlyWithKeyboard = on; refreshBubble(); updateStatusLine()
        }
        rows += Ui.switchRow(this, R.drawable.ui_upload, "teal", "Sit right above the keyboard",
            "Drag it to set how high", prefs.dockAboveKeyboard) { on ->
            prefs.dockAboveKeyboard = on; prefs.dockLift = 0; refreshBubble()
        }
        rows += Ui.switchRow(this, R.drawable.ui_type, "orange", "Caps lock",
            "EVERYTHING IN CAPITALS. Also the ABC button next to the bubble while you speak", prefs.capsLock) { on ->
            prefs.capsLock = on; refreshBubble()
        }
        rows += Ui.row(this, R.drawable.ui_file, "orange", "Length limit (all apps)",
            value = if (prefs.maxChars > 0) "${prefs.maxChars}" else "Off",
            sub = "Roblox gets 200 by itself. For one app: Styles → Specific apps") { pickLimit(this) { render() } }
        rows += Ui.switchRow(this, R.drawable.ui_target, "green", "AI fixes mistakes",
            if (Ai.hasKey(this)) "Fixes misheard words from the context. Adds about a second"
            else "Needs an AI key (Settings → AI)", prefs.aiFix) { on -> prefs.aiFix = on }
        rows += Ui.row(this, R.drawable.ui_wand, "purple", "AI text length", value = Ai.lengthName(prefs.aiLength),
            sub = "Talk like, rewrite, reply and summary. Or say \"${prefs.commandWord}, short\" / \"medium\" / \"long\" / \"auto\"") {
            val names = Ai.lengths.map { it.second }.toTypedArray()
            val cur = Ai.lengths.indexOfFirst { it.first == prefs.aiLength }.coerceAtLeast(0)
            Ui.dialog(this).setTitle("How long should AI text be?").setSingleChoiceItems(names, cur) { d, i ->
                prefs.aiLength = Ai.lengths[i].first; d.dismiss(); render()
            }.setNegativeButton("Cancel", null).show()
        }
        if (prefs.engine == "live" && BuildConfig.AUTOTYPE) rows += Ui.switchRow(this, R.drawable.ui_wand, "gold", "Type while I talk",
            "Live engine: words appear in the text box as you speak", prefs.typeWhileTalking) { on -> prefs.typeWhileTalking = on }
        if (prefs.engine == "live") rows += Ui.switchRow(this, R.drawable.ui_target, "purple", "Whisper checks the final text",
            if (Cpu.hasI8mm()) "Live types a quick draft; when you stop, Whisper's more accurate text replaces it"
            else "More accurate, but on your phone it adds a wait after you stop. Off = instant", prefs.liveFinalWhisper) { on -> prefs.liveFinalWhisper = on }
        rows += Ui.switchRow(this, R.drawable.ui_book, "green", "Learn how I talk",
            "Remembers your fixes, names you use and how you write", Adapt.isOn(this)) { on -> Adapt.setOn(this, on) }
        rows += Ui.switchRow(this, R.drawable.ui_type, "blue", "Live text",
            "Shows your words next to the bubble as you talk", prefs.liveText) { on -> prefs.liveText = on }
        rows += Ui.switchRow(this, R.drawable.ui_target, "green", "Extra accuracy",
            "Slower, more careful", prefs.extraAccuracy) { on -> prefs.extraAccuracy = on }
        return Ui.group(this, rows)
    }

    /** The switchable text helpers, plus translation. Each can also be switched by voice. */
    private fun helpers(): View {
        val prefs = Prefs(this)
        val rows = mutableListOf<View>()
        listOf(
            Triple(Commands.Feature.COMMANDS, R.drawable.ui_mic to "blue", "\"new line\", \"question mark\", \"scratch that\""),
            Triple(Commands.Feature.EMOJI, R.drawable.ui_spark to "gold", "\"fire emoji\" → 🔥, \"skull emoji\" → 💀"),
            Triple(Commands.Feature.FILLER, R.drawable.ui_x to "red", "Removes um, uh and repeated words"),
            Triple(Commands.Feature.NUMBERS, R.drawable.ui_clock to "green", "\"twenty five percent\" → 25%, \"March third\" → March 3"),
        ).forEach { (f, look, sub) ->
            rows += Ui.switchRow(this, look.first, look.second, f.title, sub, Features.isOn(this, f)) { on -> Features.set(this, f, on) }
        }
        rows += Ui.row(this, R.drawable.ui_user, "orange", "Talk like", value = prefs.persona ?: "Off",
            sub = if (prefs.persona != null && !Ai.hasKey(this)) "Needs an AI key (Settings → AI)" else "Rewrite everything you say in someone's voice. Quick menu: swipe down on the bubble") {
            pickPersona()
        }
        val langs = listOf("Off", "English", "Hebrew", "Spanish", "French", "German", "Italian", "Portuguese", "Arabic",
            "Russian", "Japanese", "Korean", "Chinese")
        rows += Ui.row(this, R.drawable.ui_globe, "purple", "Translate into", value = prefs.translateTo ?: "Off",
            sub = if (prefs.translateTo.equals("English", true)) "Into English happens on the phone"
                  else if (prefs.translateTo != null && !Ai.hasKey(this)) "Needs an AI key (Settings → AI)" else null) {
            val cur = langs.indexOf(prefs.translateTo ?: "Off").coerceAtLeast(0)
            Ui.dialog(this).setTitle("Translate everything you say into").setSingleChoiceItems(langs.toTypedArray(), cur) { d, i ->
                prefs.translateTo = if (i == 0) null else langs[i]
                d.dismiss(); render()
            }.setNegativeButton("Cancel", null).show()
        }
        return Ui.group(this, rows)
    }

    /** The spoken commands, so you know what to say. */
    private fun commandsCard(): View = Ui.paddedCard(this).apply {
        val w = Prefs(this@MainActivity).commandWord
        val head = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(this@MainActivity, "Command word: \"$w\"", 15f, p.ink), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(Ui.button(this@MainActivity, "Change", R.drawable.ui_edit, p.accentSoft, p.accentInk, heightDp = 38) { changeWord() })
        addView(head)
        addView(Ui.secondary(this@MainActivity, "Open the command library", R.drawable.ui_search) {
            startActivity(Intent(this@MainActivity, CommandsActivity::class.java))
        }, Ui.lp(this@MainActivity, 10))
        addView(Ui.note(this@MainActivity,
            "Say it first (or after what you dictated) to give a command:\n" +
            "• \"$w, enable numbers and dates\" / \"…disable filler remover\"\n" +
            "• \"$w, rewrite, make this more polite\" / \"…make this shorter\"\n" +
            "• \"$w, translate to Spanish\" / \"…stop translating\"\n" +
            "• \"$w, reply\" / \"…reply in gen z\" / \"…reply like Gojo, saying I'm late\"\n" +
            "• \"$w, summarise\" (the chat on screen)\n" +
            "• \"$w, make me sound like a royal\" / \"…talk like Rouxls Kaard from now on\" / \"…talk normally\"\n" +
            "• \"$w, short\" / \"…medium\" / \"…long\": how long AI text is (also after what you say)\n" +
            "• \"$w, royal mode\" (1500s royal English) / \"…offline royal\" (instant) / \"…AI royal\" / \"…back to normal\"\n" +
            "• \"$w, undo\", or just \"scratch that\"\n" +
            "Rewrite, reply, summarise and most translations need an AI key (Settings → AI). Reply, summarise and undo need the autotype version."
        ).apply { setPaddingRelative(0, dp(8), 0, 0) })
    }

    private fun changeWord() {
        val f = Ui.field(this, Commands.DEFAULT_WORD).apply { setText(Prefs(this@MainActivity).commandWord) }
        Ui.dialog(this).setTitle("Command word").setMessage("A phrase you wouldn't normally say, e.g. \"hey bubble\" or \"out of context\".")
            .setView(Ui.padded(this, f))
            .setPositiveButton("Save") { _, _ -> Prefs(this).commandWord = f.text.toString().ifBlank { Commands.DEFAULT_WORD }; render() }
            .setNeutralButton("Default") { _, _ -> Prefs(this).commandWord = Commands.DEFAULT_WORD; render() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pickPersona() {
        val prefs = Prefs(this)
        val presets = Characters.presets
        val mine = Characters.custom(this).keys.sorted()
        val all = mine + presets
        val items = (listOf("Off", "➕ Make your own character…", "🔀 Mix two characters…") +
            mine.map { "★ $it" } + presets + "Someone else…").toTypedArray()
        Ui.dialog(this).setTitle("Talk like").setItems(items) { _, i ->
            when {
                i == 0 -> { prefs.persona = null; render() }
                i == 1 -> makeCharacter()
                i == 2 -> mixCharacters(all)
                i == items.size - 1 -> {
                    val f = Ui.field(this, "e.g. Yoda, a cowboy, my grandma")
                    Ui.dialog(this).setTitle("Talk like…").setView(Ui.padded(this, f))
                        .setPositiveButton("Save") { _, _ -> prefs.persona = f.text.toString(); render() }
                        .setNegativeButton("Cancel", null).show()
                }
                else -> { prefs.persona = all[i - 3]; render() }
            }
        }.setNegativeButton("Cancel", null).show()
    }

    /** Pick two characters to blend into one voice. */
    private fun mixCharacters(all: List<String>) {
        val names = all.toTypedArray()
        val picked = BooleanArray(names.size)
        Ui.dialog(this).setTitle("Pick two (or three)").setMultiChoiceItems(names, picked) { _, i, on -> picked[i] = on }
            .setPositiveButton("Mix") { _, _ ->
                val chosen = names.filterIndexed { i, _ -> picked[i] }
                if (chosen.size < 2) { toast("Pick at least two"); return@setPositiveButton }
                Prefs(this).persona = chosen.take(3).joinToString(" + ")
                render()
            }.setNegativeButton("Cancel", null).show()
    }

    /** Your own character: a name and a few notes; the AI writes how they talk (you can edit it). */
    private fun makeCharacter() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val name = Ui.field(this, "Name, e.g. my friend Sam, Kirby, a dramatic narrator")
        val notes = Ui.field(this, "How they talk (optional): words they use, attitude…", multiLine = true)
        box.addView(name, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        box.addView(notes, Ui.lp(this, 10))
        Ui.dialog(this).setTitle("Make a character").setView(Ui.padded(this, box)).setPositiveButton("Make") { _, _ ->
            val n = name.text.toString().trim()
            if (n.isEmpty()) return@setPositiveButton
            val extra = notes.text.toString().trim()
            if (!Ai.hasKey(this)) {
                // No AI: your notes are the guide.
                if (extra.isEmpty()) { toast("Add how they talk, or an AI key to write it for you"); return@setPositiveButton }
                Characters.saveCustom(this, n, extra); Prefs(this).persona = n; render(); return@setPositiveButton
            }
            toast("Writing how $n talks…")
            val app = applicationContext
            Thread {
                val guide = runCatching { Ai.characterGuide(app, n, extra) }.getOrNull()
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (guide.isNullOrBlank()) { toast("Couldn't make it this time. Try again"); return@runOnUiThread }
                    // Show it so you can change anything before saving.
                    val edit = Ui.field(this, "", multiLine = true).apply { setText(guide) }
                    Ui.dialog(this).setTitle(n).setView(Ui.padded(this, edit)).setPositiveButton("Save") { _, _ ->
                        Characters.saveCustom(this, n, edit.text.toString().trim())
                        Prefs(this).persona = n
                        render()
                        toast("Talking like $n")
                    }.setNegativeButton("Cancel", null).show()
                }
            }.start()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun refreshBubble() {
        if (BubbleService.running) startForegroundService(Intent(this, BubbleService::class.java))
    }

    private fun toggleBubble() {
        if (BubbleService.running) {
            startService(Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_STOP))
            ticker.postDelayed({ render() }, 300)
            return
        }
        val first = Setup.steps(this).firstOrNull { it.required && !it.done }
        if (first != null) {
            toast(first.title)
            first.fix(this)
            return
        }
        startForegroundService(Intent(this, BubbleService::class.java))
        ticker.postDelayed({ render() }, 300)
    }

    // ----- setup -----

    private fun setupCard(steps: List<Setup.Step>): View {
        val card = Ui.card(this)
        val doneCount = steps.count { it.done }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(16), dp(14), dp(16), dp(10))
            addView(Ui.text(this@MainActivity, "Get set up", 17f, p.ink))
            addView(Ui.text(this@MainActivity, "$doneCount of ${steps.size} done", 13f, p.muted, bold = false))
            addView(Ui.bar(this@MainActivity, doneCount.toFloat() / steps.size, p.accent, p.track), Ui.lp(this@MainActivity, 10))
        }
        card.addView(head)
        steps.forEach { s ->
            card.addView(Ui.divider(this, 0))
            card.addView(if (s.done)
                Ui.row(this, R.drawable.ui_check, "green", s.title, sub = s.sub, chevron = false)
            else Ui.row(this, s.icon, s.tone, s.title, sub = s.sub) { s.fix(this) })
        }
        return card
    }

    // ----- stats -----

    private fun statsRow(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val items = listOf(
            Triple(R.drawable.ui_mic, "blue", Stats.todayWords(this).toString() to "words today"),
            Triple(R.drawable.ui_clock, "green", "${Stats.savedMinutes(this)} min" to "time saved"),
            Triple(R.drawable.ui_spark, "orange", Stats.streak(this).toString() to "day streak"),
        )
        items.forEachIndexed { i, (res, tone, v) ->
            val c = Ui.card(this).apply {
                setPaddingRelative(dp(12), dp(12), dp(12), dp(12))
                addView(Ui.tile(this@MainActivity, res, tone, 30, 17))
                addView(Ui.text(this@MainActivity, v.first, 20f, p.ink).apply { setPaddingRelative(0, dp(8), 0, 0); maxLines = 1 })
                addView(Ui.text(this@MainActivity, v.second, 12f, p.muted, bold = false))
            }
            row.addView(c, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { if (i > 0) marginStart = dp(10) })
        }
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(row)
        val total = Stats.total(this)
        if (total > 0) wrap.addView(Ui.note(this, "$total dictations · ${Stats.words(this)} words in total").apply {
            setPaddingRelative(dp(4), dp(8), 0, 0)
        })
        return wrap
    }

    // ----- try it -----

    private fun tryCard(): View = Ui.paddedCard(this).apply {
        addView(Ui.note(this@MainActivity, "Tap the box, then tap the bubble and talk. Your dictionary, shortcuts and the \"Other\" style apply here."))
        addView(Ui.field(this@MainActivity, "Tap here to try…", multiLine = true).apply { minLines = 3 }, Ui.lp(this@MainActivity, 10))
    }

    // ----- recent -----

    private fun recent(): View {
        val items = Stats.history(this).take(15)
        if (items.isEmpty()) {
            return Ui.paddedCard(this).apply {
                addView(Ui.note(this@MainActivity, if (Stats.historyOn(this@MainActivity))
                    "What you dictate shows up here, so you can copy it again later. It never leaves your phone."
                else "History is off (Settings → Privacy)."))
            }
        }
        val card = Ui.card(this)
        items.forEachIndexed { i, e ->
            if (i > 0) card.addView(Ui.divider(this, 16))
            val cat = Styles.categoryOf(e.app)
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
                addView(Ui.text(this@MainActivity, e.text, 15f, p.ink, bold = false).apply {
                    maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(Ui.text(this@MainActivity, "${Stats.ago(e.time)} · ${cat.title}", 12f, p.muted, bold = false).apply {
                    setPaddingRelative(0, dp(4), 0, 0)
                })
                isClickable = true
                Ui.ripple(this@MainActivity, this)
                setOnClickListener { copy(e.text); toast("Copied") }
                setOnLongClickListener {
                    Ui.dialog(this@MainActivity).setMessage("Delete this from your history?")
                        .setPositiveButton("Delete") { _, _ -> Stats.deleteEntry(this@MainActivity, e); render() }
                        .setNegativeButton("Cancel", null).show()
                    true
                }
            })
        }
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(card)
        wrap.addView(Ui.note(this, "Tap to copy · hold to delete").apply { setPaddingRelative(dp(4), dp(8), 0, 0) })
        return wrap
    }

    // ----- update -----

    private fun updateCard(r: Updates.Release): View = Ui.card(this).apply {
        background = Ui.rounded(p.accentSoft, dp(20).toFloat())
        addView(Ui.row(this@MainActivity, R.drawable.ui_download, "blue", "New version ready",
            sub = "Version ${r.version} · installs over this one, nothing is lost") { openUpdate(r) })
    }

    private fun openUpdate(r: Updates.Release) {
        // The browser downloads it; Android offers "Update" because it's the same app and signing key.
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.apkUrl))) }
            .onFailure { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.pageUrl))) } }
        toast("Open the download, then tap Update")
    }
}
