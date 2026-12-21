package com.voicebubble

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * The quick tour: short steps you actually do (turn the bubble on, dictate into a practice box, a command, the swipe
 * menus, characters). A tip appears next to the real bubble for each step. Progress is saved; restart it from Settings.
 */
class TutorialActivity : Screen() {
    companion object {
        private const val STEPS = 7
        fun done(c: android.content.Context) = c.getSharedPreferences("voice", MODE_PRIVATE).getBoolean("tutDone", false)
        fun restart(c: android.content.Context) = c.getSharedPreferences("voice", MODE_PRIVATE).edit()
            .putInt("tutStep", 0).putBoolean("tutDone", false).apply()
    }

    private val sp get() = getSharedPreferences("voice", MODE_PRIVATE)
    private var step: Int
        get() = sp.getInt("tutStep", 0).coerceIn(0, STEPS - 1)
        set(v) { sp.edit().putInt("tutStep", v.coerceIn(0, STEPS - 1)).apply() }

    private var practice: EditText? = null
    private var status: TextView? = null
    private var enteredAt = 0L
    private var baseline = 0
    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { updateStatus(); ticker.postDelayed(this, 700) }
    }

    override fun onResume() { super.onResume(); ticker.post(tick) }
    override fun onPause() { super.onPause(); ticker.removeCallbacks(tick); BubbleService.instance?.showTip(null) }

    private fun cmdCount(key: String) = runCatching { JSONObject(sp.getString("cmdUse", "{}")!!).optInt(key) }.getOrDefault(0)

    private class Step(val title: String, val text: String, val tip: String?)

    private fun steps(): List<Step> {
        val w = Prefs(this).commandWord
        return listOf(
            Step("🎤 The floating microphone", "Voice Bubble puts a small microphone on top of your apps. Tap it, talk, tap again: " +
                "your words are typed for you, in any app. Let's try it for real.", null),
            Step("1. Turn it on", "The bubble shows up while a keyboard is open (or always, if you choose).", "This is me! You'll tap me to talk"),
            Step("2. Say something", "Tap the box below, tap the bubble, say \"Hello, this is my first message\", then tap the bubble again.",
                "Tap me, talk, tap me again"),
            Step("3. A voice command", "Commands start with your command word. Say \"$w, undo\" (or just \"scratch that\") to take the text back.",
                "Tap me and say \"scratch that\""),
            Step("4. The quick menu", "Swipe DOWN on the bubble: characters, translation, the speech engine and every switch, in one place.",
                "Swipe down on me"),
            Step("5. Quick phrases", "Swipe UP on the bubble, then tap a phrase: it's typed at once. Change them in Home → Quick phrases.",
                "Swipe up on me"),
            Step("6. Characters and more", "Say \"$w, talk like a pirate\", dictate something, then \"$w, talk normally\". " +
                "More when you want it: Modes, Commands (what you can say), Explore (packs and your own commands).",
                "Tap me and try a character"),
        )
    }

    /** Has the current step been done? */
    private fun stepDone(i: Int): Boolean = when (i) {
        0 -> true
        1 -> BubbleService.running
        2 -> (practice?.text?.toString()?.split(Regex("\\s+"))?.count { it.isNotBlank() } ?: 0) >= 2
        3 -> cmdCount("Undo") > baseline
        4 -> BubbleService.quickMenuAt > enteredAt
        5 -> BubbleService.quickPhrasesAt > enteredAt
        else -> cmdCount("Persona") > baseline
    }

    private fun enter(i: Int) {
        step = i
        enteredAt = System.currentTimeMillis()
        baseline = when (i) { 3 -> cmdCount("Undo"); 6 -> cmdCount("Persona"); else -> 0 }
        if (i == 5 && Prefs(this).quickPhrases.isEmpty()) Prefs(this).quickPhrases = listOf("gg", "brb", "on my way!", "thanks!")
        render()
    }

    override fun render() {
        val i = step
        val s = steps()[i]
        if (enteredAt == 0L) enteredAt = System.currentTimeMillis()
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, "Quick tour"))
        page.addView(Ui.text(this, "Step ${i + 1} of $STEPS", 13f, p.muted, bold = false).apply { setPaddingRelative(dp(4), dp(14), 0, dp(6)) })
        page.addView(Ui.bar(this, (i + 1) / STEPS.toFloat(), p.accent, p.track))

        val card = Ui.paddedCard(this)
        card.addView(Ui.text(this, s.title, 22f, p.ink))
        card.addView(Ui.text(this, s.text, 15f, p.muted, bold = false).apply { setPaddingRelative(0, dp(8), 0, 0); setLineSpacing(0f, 1.25f) })
        when (i) {
            1 -> card.addView(if (Setup.readyToStart(this)) Ui.primary(this, "Turn on the bubble", R.drawable.ui_play) {
                startForegroundService(Intent(this, BubbleService::class.java))
            } else Ui.secondary(this, "Finish setup first (model, microphone, bubble permission)", R.drawable.ui_check) {
                startActivity(Intent(this, MainActivity::class.java))
            }, Ui.lp(this, 14))
            2, 3 -> {
                val box = practice ?: Ui.field(this, "Practice box: tap here first", multiLine = true).apply { minLines = 3 }.also { practice = it }
                (box.parent as? LinearLayout)?.removeView(box)
                card.addView(box, Ui.lp(this, 14))
            }
            6 -> card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(Ui.secondary(this@TutorialActivity, "What can I say? (all commands)", R.drawable.ui_help) {
                    startActivity(Intent(this@TutorialActivity, CommandsActivity::class.java)) })
                addView(Ui.secondary(this@TutorialActivity, "Modes", R.drawable.ui_layout) {
                    startActivity(Intent(this@TutorialActivity, ModesActivity::class.java)) }, Ui.lp(this@TutorialActivity, 8))
                addView(Ui.secondary(this@TutorialActivity, "Explore", R.drawable.ui_search) {
                    startActivity(Intent(this@TutorialActivity, ExploreActivity::class.java)) }, Ui.lp(this@TutorialActivity, 8))
            }, Ui.lp(this, 14))
        }
        status = Ui.text(this, "", 15f, p.good).apply { setPaddingRelative(0, dp(14), 0, 0) }
        card.addView(status)
        page.addView(card, Ui.lp(this, 16))

        // Back · Skip · Continue
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (i > 0) row.addView(Ui.secondary(this, "Back") { enter(i - 1) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(Ui.secondary(this, "Skip") { next(i) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { if (i > 0) marginStart = dp(8) })
        row.addView(Ui.primary(this, if (i == STEPS - 1) "Finish" else "Continue") { next(i) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1.3f).apply { marginStart = dp(8) })
        page.addView(row, Ui.lp(this, 16))
        page.addView(Ui.text(this, "Skip the whole tour", 14f, p.accentInk).apply {
            setPaddingRelative(dp(4), dp(18), 0, 0)
            setOnClickListener { finishTour() }
        })
        Ui.plainScreen(this, page)
        updateStatus()
    }

    private fun updateStatus() {
        val i = step
        val ok = stepDone(i)
        status?.text = when {
            i == 0 -> ""
            ok -> "✓ Nice! Tap Continue."
            else -> "Waiting for you to try it…"
        }
        status?.setTextColor(if (ok) p.good else p.muted)
        // The tip next to the real bubble, until the step is done.
        BubbleService.instance?.showTip(if (!ok) steps()[i].tip else null)
    }

    private fun next(i: Int) { if (i >= STEPS - 1) finishTour() else enter(i + 1) }

    private fun finishTour() {
        sp.edit().putBoolean("tutDone", true).putInt("tutStep", 0).apply()
        BubbleService.instance?.showTip(null)
        toast("You're all set! Commands and Explore are on Home whenever you want more.")
        finish()
    }
}
