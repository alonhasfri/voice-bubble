package com.voicebubble

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.voicebubble.Commands.Feature

/**
 * Swipe down on the bubble: everything you can switch or choose, right there (no app, no voice command). The first tab
 * has what changes from message to message (four round switches, who you talk like, translation); then Speech (engine,
 * language), Writing (helpers, modes, word packs) and Bubble (skins as pictures, sounds…).
 */
class QuickMenu(
    base: Context,
    private val maxHeight: Int,
    /** Something changed: [msg] is a short note to show (or null). */
    private val changed: (msg: String?) -> Unit,
    private val close: () -> Unit,
) {
    companion object {
        var lastTab = 0
        private var skinTab: String? = null
    }

    private val c = Popup.themed(base)
    private val prefs = Prefs(c)
    private val p = Ui.pal(c)
    private fun dp(v: Int) = Ui.dp(c, v)
    private val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(c).apply { addView(body); isVerticalScrollBarEnabled = false }
    private val tabsBox = FrameLayout(c)
    private val tabs = listOf("Voice", "Speech", "Writing", "Bubble")
    /** Lists you opened with "Show all", and how far each row was scrolled. */
    private val open = HashSet<String>()
    private val slid = HashMap<String, Int>()

    fun view(): View {
        val content = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(tabsBox)
            addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, maxHeight).apply { topMargin = dp(4) })
        }
        render()
        Motion.rise(body, dy = 14, gap = 28, ms = 220, first = 40)
        return Popup.panel(c, "Quick menu", content, listOf(
            Popup.action(c, R.drawable.ui_gear, "All settings") { launch(SettingsActivity::class.java) },
            Popup.action(c, R.drawable.ui_x, "Close") { close() },
        ))
    }

    private fun launch(cls: Class<*>) {
        close()
        runCatching { c.startActivity(Intent(c, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun render() {
        tabsBox.removeAllViews()
        tabsBox.addView(Ui.segmented(c, tabs, lastTab) { val dir = if (it > lastTab) 1 else -1
            lastTab = it; render(); scroll.scrollTo(0, 0)
            // The new tab slides in from the side you went to.
            if (Motion.on) { body.alpha = 0f; body.translationX = dir * dp(36).toFloat(); body.animate().alpha(1f).translationX(0f).setDuration(200).start() }
        })
        body.removeAllViews()
        when (lastTab) {
            0 -> voice()
            1 -> speech()
            2 -> writing()
            else -> bubble()
        }
    }

    private fun did() { changed(null); render() }

    // ---------------- building blocks ----------------

    private fun title(t: String, link: String? = null, onLink: () -> Unit = {}) {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(40) }
        row.addView(Ui.text(c, t, 14f, p.muted, bold = false).apply { setPaddingRelative(dp(4), 0, 0, 0) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (link != null) row.addView(Ui.text(c, link, 14f, p.accentInk).apply {
            gravity = Gravity.CENTER_VERTICAL; minHeight = dp(40); setPaddingRelative(dp(12), 0, dp(4), 0)
            isClickable = true; Ui.ripple(c, this); setOnClickListener { onLink() }
        })
        body.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
    }

    /** One line of pills you slide sideways, with the chosen one in view; "Show all" opens the whole list. */
    private fun <T> choices(name: String, items: List<Pair<T, String>>, chosen: T, pick: (T) -> Unit) {
        val long = items.size > 6
        val all = name in open
        title(name, if (!long) null else if (all) "Show less" else "Show all") { if (all) open -= name else open += name; render() }
        val pills = items.map { (v, label) -> Popup.pill(c, label, v == chosen) { pick(v); did() } }
        if (items.size <= 4 || all) {
            body.addView(Popup.Flow(c).apply { pills.forEach { addView(it) } }, Ui.lp(c))
            return
        }
        val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        pills.forEachIndexed { i, v -> line.addView(v, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { if (i > 0) marginStart = dp(8) }) }
        val h = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(dp(28)); addView(line)
            setOnScrollChangeListener { _, x, _, _, _ -> slid[name] = x }
        }
        body.addView(h, Ui.lp(c))
        val at = items.indexOfFirst { it.first == chosen }
        val was = slid[name]
        h.post { h.scrollTo(was ?: if (at > 1) (line.getChildAt(at).left - dp(40)) else 0, 0) }
    }

    /** On/off rows together in one box. */
    private fun switches(vararg rows: Triple<String, Boolean, (Boolean) -> Unit>) = box(rows.map { (label, on, set) ->
        LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(52)
            setPaddingRelative(dp(16), dp(6), dp(12), dp(6))
            addView(Ui.text(c, label, 15f, p.ink, bold = false), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            val sw = Ui.switch(c, label, on) { set(it); changed(null) }
            addView(sw)
            isClickable = true; Ui.ripple(c, this); setOnClickListener { sw.toggle() }
        }
    })

    private fun box(rows: List<View>) = body.addView(LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(p.track, dp(20).toFloat()); clipToOutline = true
        rows.forEachIndexed { i, r ->
            if (i > 0) addView(View(c).apply { setBackgroundColor(p.card) }, LinearLayout.LayoutParams(Ui.MATCH, dp(1)).apply { marginStart = dp(16) })
            addView(r, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
    }, Ui.lp(c))

    private fun feature(f: Feature, label: String = f.title) =
        Triple<String, Boolean, (Boolean) -> Unit>(label, Features.isOn(c, f)) { Features.set(c, f, it) }
    private fun switch(label: String, on: Boolean, set: (Boolean) -> Unit) = Triple(label, on, set)

    /** A round switch with its name under it, like the phone's own quick settings. */
    private fun round(res: Int, label: String, on: Boolean, set: (Boolean) -> Unit): View = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        addView(FrameLayout(c).apply {
            background = Ui.rounded(if (on) p.accent else if (Ui.isDark(c)) 0xFF2D3350.toInt() else p.track, dp(28).toFloat())
            addView(Ui.icon(c, res, if (on) Color.WHITE else p.muted), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(Ui.text(c, label, 13f, if (on) p.ink else p.muted, bold = false).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
        isClickable = true; contentDescription = "$label, ${if (on) "on" else "off"}"
        setOnClickListener { set(!on); did() }
    }

    // ---------------- tabs ----------------

    private fun voice() {
        val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            round(R.drawable.ui_quiet, "Quiet voice", prefs.quietVoice || Quiet.softLately()) { prefs.quietVoice = it; if (!it) Quiet.noteSoft(false) },
            round(R.drawable.ui_wand, "Fix mistakes", prefs.aiFix) { prefs.aiFix = it },
            round(R.drawable.ui_type, "Caps lock", prefs.capsLock) { prefs.capsLock = it },
            round(R.drawable.ui_bell, "Sounds", Features.isOn(c, Feature.SOUNDS)) { Features.set(c, Feature.SOUNDS, it) },
        ).forEach { line.addView(it, LinearLayout.LayoutParams(0, Ui.WRAP, 1f)) }
        body.addView(line, Ui.lp(c, 14))

        val mine = Characters.custom(c).keys.sorted()
        val all = (prefs.recentPersonas + mine + Characters.presets).distinct()
        choices("Talk like", listOf<Pair<String?, String>>(null to "Normal") + all.map { it to it }, prefs.persona) { prefs.persona = it }
        if (prefs.persona != null) choices("How strong", listOf(0 to "Low", 1 to "Medium", 2 to "Intense", 3 to "Extreme"), prefs.charIntensity) { prefs.charIntensity = it }
        val langs = listOf(null, "English", "Hebrew", "Spanish", "French", "German", "Arabic", "Russian", "Portuguese", "Italian", "Japanese")
        choices("Translate into", langs.map { it to (it ?: "Off") }, prefs.translateTo) { prefs.translateTo = it }
        choices("AI text length", Ai.lengths.map { it.first to it.second.replace(" (AI decides)", "") }, prefs.aiLength) { prefs.aiLength = it }
        title("Without AI")
        switches(
            switch("Instant characters", prefs.instantChars) { prefs.instantChars = it },
            switch("Instant Royal English", prefs.instantRoyal) { prefs.instantRoyal = it },
        )
    }

    private fun speech() {
        val whisper = Models.shown().filter { Models.isDownloaded(c, it) }
        val live = Live.models.filter { Live.isDownloaded(c, it) }
        title("Engine", "Set up") { launch(ModelActivity::class.java) }
        val engines = listOfNotNull(
            Triple("mega", "Mega", "Picks the best one for each message"),
            Triple("deepgram", "Deepgram", "Text appears as you talk").takeIf { Deepgram.hasKey(c) },
            Triple("cloud", "Groq", "Very accurate, mixes languages").takeIf { Cloud.hasKey(c) },
            Triple("google", "Google", "Fast, like Gboard").takeIf { GoogleSpeech.available(c) },
            Triple("parakeet", "Parakeet", "Works offline").takeIf { Parakeet.ready(c) },
            Triple("whisper", "Whisper", "Stays on the phone").takeIf { whisper.isNotEmpty() },
            Triple("live", "Live", "Types as you talk, on the phone").takeIf { live.isNotEmpty() },
        )
        box(engines.map { (id, name, about) ->
            val on = prefs.engine == id
            LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(58)
                setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
                if (on) setBackgroundColor(p.accentSoft)
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(Ui.text(c, name, 15f, if (on) p.accentInk else p.ink))
                    addView(Ui.text(c, about, 13f, p.muted, bold = false))
                }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                if (on) addView(Ui.icon(c, R.drawable.ui_check, p.accentInk), LinearLayout.LayoutParams(dp(22), dp(22)))
                isClickable = true; isSelected = on; Ui.ripple(c, this)
                setOnClickListener { prefs.engine = id; did() }
            }
        })
        choices("Language you speak", Langs.all.take(10), prefs.lang) { prefs.lang = it }
        if (prefs.engine == "whisper" && whisper.isNotEmpty())
            choices("Whisper model", whisper.map { it.id to it.title.substringBefore(" (") }, prefs.modelId) { prefs.modelId = it }
        if (prefs.engine == "live" && live.isNotEmpty())
            choices("Live model", live.map { it.id to it.title }, prefs.liveModelId) { prefs.liveModelId = it }
        title("Accuracy")
        switches(*listOfNotNull(
            switch("Whisper checks the final text", prefs.liveFinalWhisper) { prefs.liveFinalWhisper = it }.takeIf { prefs.engine == "live" },
            switch("Type while I talk", prefs.typeWhileTalking) { prefs.typeWhileTalking = it }.takeIf { prefs.engine == "live" },
            switch("Double-check every message", with(Mega) { c.megaBest }) { on -> with(Mega) { c.megaBest = on } }.takeIf { prefs.engine == "mega" },
            feature(Feature.EXTRA, "Extra accuracy (slower)"),
        ).toTypedArray())
    }

    private fun writing() {
        body.addView(Ui.secondary(c, "What can I say?", R.drawable.ui_help) { launch(CommandsActivity::class.java) }, Ui.lp(c, 12))
        val modes = Modes.all(c)
        if (modes.isNotEmpty()) choices("Mode", listOf<Pair<String?, String>>(null to "Off") + modes.map { it.id to "${it.icon} ${it.name}" }, Modes.activeId(c)) { id ->
            val m = Modes.byId(c, id)
            if (m == null) Modes.deactivate(c) else Modes.activate(c, m)
        }
        title("While you talk")
        switches(feature(Feature.COMMANDS, "\u201cNew line\u201d, \u201ccomma\u201d and other commands"), feature(Feature.EMOJI, "Emoji by name"),
            feature(Feature.FILLER, "Remove um and uh"), feature(Feature.NUMBERS, "Numbers and dates as digits"),
            switch("Roblox-safe words", prefs.robloxSafe) { prefs.robloxSafe = it })
        choices("Longest message", listOf(0 to "No limit", 100 to "100", 150 to "150", 200 to "200", 280 to "280", 500 to "500"), prefs.maxChars) { prefs.maxChars = it }
        title("Word packs")
        switches(feature(Feature.PACK_JJK, "Jujutsu Kaisen"), feature(Feature.PACK_TOBY, "Deltarune and Undertale"), feature(Feature.PACK_GENZ, "Gen Z slang"))
    }

    private fun bubble() {
        val all = Skins.all(c)
        val now = Skins.byId(c, prefs.skin)
        val kinds = listOf("characters" to "Characters", "themes" to "Themes", "fun" to "Fun", "basic" to "Basic", "mine" to "Mine")
            .filter { k -> all.any { it.category == k.first } }
        val kind = skinTab?.takeIf { t -> kinds.any { it.first == t } } ?: now.category.takeIf { t -> kinds.any { it.first == t } } ?: kinds.first().first
        choices("Skin", kinds, kind) { skinTab = it }
        val list = all.filter { it.category == kind }
        list.chunked(4).forEach { four ->
            val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            four.forEach { s ->
                val on = s.id == now.id
                line.addView(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(2), dp(8), dp(2), dp(8))
                    if (on) background = Ui.rounded(p.accentSoft, dp(18).toFloat())
                    addView(BubbleView(c).apply { animated = false; skin = s; alpha = 1f }, LinearLayout.LayoutParams(dp(58), dp(58)))
                    addView(Ui.text(c, s.title, 12f, if (on) p.accentInk else p.muted, bold = false).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    isClickable = true; isSelected = on; contentDescription = "${s.title} skin"
                    Ui.ripple(c, this); setOnClickListener { prefs.skin = s.id; did() }
                }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            }
            repeat(4 - four.size) { line.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f)) }
            body.addView(line, Ui.lp(c, 6))
        }
        title("Look")
        switches(switch("Detailed skins", prefs.skinDetail) { prefs.skinDetail = it }, switch("Animated skins", prefs.animSkins) { prefs.animSkins = it },
            switch("Mic on every skin", prefs.micOnAll) { prefs.micOnAll = it })
        title("Behaviour")
        switches(switch("Show my words as I talk", prefs.liveText) { prefs.liveText = it }, feature(Feature.VIBRATION),
            feature(Feature.ONLY_TYPING, "Hide when I'm not typing"),
            switch("Sit right above the keyboard", prefs.dockAboveKeyboard) { prefs.dockAboveKeyboard = it; prefs.dockLift = 0 })
    }
}
