package com.voicebubble

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView

/** Pick the speech model and download it (once). */
class ModelActivity : Screen() {

    companion object {
        // Download state survives leaving and reopening the screen.
        @Volatile private var downloadingId: String? = null
        @Volatile private var progress = 0f
        @Volatile private var lastError: String? = null
    }

    private var progressText: TextView? = null
    private var progressBarHolder: LinearLayout? = null

    override fun render() {
        val prefs = Prefs(this)
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, "Speech model"))
        page.addView(Ui.note(this, "The model turns your voice into text, right on your phone. It's downloaded once; after that it works offline. " +
                "If you speak English, pick an English model: they're more accurate and never mistake your language.")
            .apply { setPaddingRelative(dp(4), dp(14), dp(4), 0) })

        // Mega: picks the best engine by itself.
        page.addView(Ui.sectionTitle(this, "Easiest"))
        page.addView(engineCard(prefs, "mega", R.drawable.ui_star, "gold", "Mega · picks the best (recommended)",
            "Uses the best engine for each dictation by itself: Deepgram → Groq → Google, and Parakeet with no internet. " +
                "Skips one that can't work right now (a call, no internet, credit used up). Add the keys below for the best results.") {
            prefs.engine = "mega"; refreshBubble(); render()
        }, Ui.lp(this, 4))
        if (prefs.engine == "mega") page.addView(Ui.group(this, listOf(
            Ui.switchRow(this, R.drawable.ui_shield, "green", "Double-check in noise",
                "When it's noisy, Groq checks Deepgram's text too (only then, so quiet dictations stay fast)",
                with(Mega) { this@ModelActivity.doubleCheckInNoise }) { on -> with(Mega) { this@ModelActivity.doubleCheckInNoise = on } },
            Ui.switchRow(this, R.drawable.ui_book, "teal", "Learn which engine works best for me",
                "An undo or correction right after a dictation counts against that engine" +
                    (Mega.lastWhy.takeIf { it.isNotEmpty() }?.let { ". Last time: $it" } ?: ""),
                with(Mega) { this@ModelActivity.megaLearn }) { on -> with(Mega) { this@ModelActivity.megaLearn = on }; if (!on) Mega.forget(this) },
            Ui.switchRow(this, R.drawable.ui_target, "purple", "Double-check (Mega Best)",
                if (Deepgram.hasKey(this) && Cloud.hasKey(this)) "Deepgram and Groq both hear it; the better text wins. About a second slower"
                else "Needs both a Deepgram and a Groq key", with(Mega) { this@ModelActivity.megaBest }) { on ->
                with(Mega) { this@ModelActivity.megaBest = on }
            },
        )), Ui.lp(this, 10))

        // The fast, accurate engines (they use the internet).
        page.addView(Ui.sectionTitle(this, "Fastest and most accurate"))
        val gOk = GoogleSpeech.available(this)
        page.addView(engineCard(prefs, "google", R.drawable.ui_zap, "gold", "Google · like Gboard (recommended)",
            if (gOk) "Google's speech service, the same kind Gboard voice typing uses. Words appear as you talk, any language, " +
                "punctuation on Android 13+. Free. Your voice goes to Google (unless your phone has the offline pack)."
            else "Not on this phone: install or turn on the \"Google\" app / \"Speech Services by Google\".", enabled = gOk) {
            prefs.engine = "google"; refreshBubble(); render()
        }, Ui.lp(this, 4))
        page.addView(engineCard(prefs, "cloud", R.drawable.ui_target, "purple", "Cloud Whisper · Groq",
            "Whisper large-v3 turbo, far more accurate than phone models, back in about a second. Needs a free Groq key" +
                (if (Cloud.hasKey(this)) " (saved ✓)." else ". Your voice goes to Groq. Falls back to the phone model if it can't.")) {
            if (!Cloud.hasKey(this)) askGroqKey { prefs.engine = "cloud"; refreshBubble(); render() }
            else { prefs.engine = "cloud"; refreshBubble(); render() }
        }, Ui.lp(this, 12))
        page.addView(engineCard(prefs, "deepgram", R.drawable.ui_spark, "teal", "Deepgram · Nova-3",
            "The fastest: words appear as you talk, very accurate. Needs a Deepgram key" +
                (if (Deepgram.hasKey(this)) " (saved ✓)." else " ($200 free credit, then paid). Your voice goes to Deepgram.")) {
            if (!Deepgram.hasKey(this)) askDeepgramKey { prefs.engine = "deepgram"; refreshBubble(); render() }
            else { prefs.engine = "deepgram"; refreshBubble(); render() }
        }, Ui.lp(this, 12))
        val keyRows = listOfNotNull(
            if (Cloud.hasKey(this)) Ui.row(this, R.drawable.ui_key, "purple", "Groq key", value = "Saved ✓") { askGroqKey { render() } } else null,
            if (Deepgram.hasKey(this)) Ui.row(this, R.drawable.ui_key, "teal", "Deepgram key", value = "Saved ✓") { askDeepgramKey { render() } } else null,
        )
        if (keyRows.isNotEmpty()) page.addView(Ui.group(this, keyRows), Ui.lp(this, 12))
        // Parakeet: the offline backup (and the engine for phone calls).
        page.addView(Ui.sectionTitle(this, "No internet or on a call"))
        run {
            val pm = Parakeet.model
            val have = Parakeet.ready(this)
            val chosen = prefs.engine == "parakeet"
            val card = Ui.paddedCard(this)
            (card.background as GradientDrawable).setStroke(dp(if (chosen) 2 else 1), if (chosen) p.accent else p.border)
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(Ui.tile(this, R.drawable.ui_shield, "green"))
            head.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(12), 0, dp(8), 0)
                addView(Ui.text(this@ModelActivity, pm.title, 16f, p.ink))
                addView(Ui.note(this@ModelActivity, pm.detail + ". Used by itself when there's no internet, or on a phone call " +
                    "(Google speech can't listen during calls). Tap to use it all the time.").apply { setPaddingRelative(0, dp(3), 0, 0) })
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            head.addView(RadioButton(this).apply { isChecked = chosen; isClickable = false })
            card.addView(head)
            card.addView(Ui.text(this, if (have) "✓ Downloaded · ready as your backup" else "Not downloaded · ${pm.bytes / 1_000_000} MB (download on Wi-Fi)", 13f,
                if (have) p.good else p.muted).apply { setPaddingRelative(dp(46), dp(6), 0, 0) })
            if (!have) {
                if (downloadingId == "live:${pm.id}") {
                    val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    progressBarHolder = holder
                    holder.addView(Ui.bar(this, progress, p.accent, p.track))
                    card.addView(holder, Ui.lp(this, 12))
                    progressText = Ui.note(this, "Downloading… ${(progress * 100).toInt()}%")
                    card.addView(progressText, Ui.lp(this, 6))
                    card.addView(Ui.secondary(this, "Cancel", R.drawable.ui_x) { Downloader.cancelled = true }, Ui.lp(this, 12))
                } else {
                    if (downloadingId == null) lastError?.let { card.addView(Ui.text(this, it, 13f, p.danger, bold = false), Ui.lp(this, 8)) }
                    card.addView(Ui.primary(this, "Download (${pm.bytes / 1_000_000} MB)", R.drawable.ui_download) { downloadLive(pm) }, Ui.lp(this, 12))
                }
            }
            if (have && !chosen) { card.isClickable = true; Ui.ripple(this, card)
                card.setOnClickListener { prefs.engine = "parakeet"; refreshBubble(); render() } }
            page.addView(card, Ui.lp(this, 4))
        }

        page.addView(Ui.note(this, "Below: models that run on the phone with no internet (slower, less accurate).")
            .apply { setPaddingRelative(dp(6), dp(14), dp(6), 0) })

        // Slower phone: Whisper waits until you stop, so point to the Live engine.
        if (!Cpu.hasI8mm()) page.addView(Ui.paddedCard(this).apply {
            addView(Ui.text(this@ModelActivity, "Fastest on your phone: Live · English", 16f, p.ink))
            addView(Ui.note(this@ModelActivity, "Your phone doesn't have the newest fast-maths chip, so Whisper models need a few " +
                    "seconds after you stop. The Live engine (below) writes while you talk, so your text is ready the moment " +
                    "you stop. Use Whisper for other languages or translating.").apply { setPaddingRelative(0, dp(6), 0, 0) })
        }, Ui.lp(this, 16))

        page.addView(Ui.group(this, listOf(Ui.row(this, R.drawable.ui_target, "green", "Test my phone",
            sub = "Read one sentence: see which model is fastest and most accurate here") {
            startActivity(android.content.Intent(this, PhoneTestActivity::class.java))
        })), Ui.lp(this, 16))

        page.addView(Ui.sectionTitle(this, "Whisper (all languages, translation)"))
        Models.shown().forEach { m ->
            val chosen = prefs.engine == "whisper" && prefs.modelId == m.id
            val have = Models.isDownloaded(this, m)
            val card = Ui.paddedCard(this)
            (card.background as GradientDrawable).setStroke(dp(if (chosen) 2 else 1), if (chosen) p.accent else p.border)
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val accurate = m.id.startsWith("small")
            head.addView(when {
                m.id.startsWith("large") -> Ui.tile(this, R.drawable.ui_target, "red")
                m.id.startsWith("turbo") -> Ui.tile(this, R.drawable.ui_spark, "red")
                accurate -> Ui.tile(this, R.drawable.ui_target, "purple")
                else -> Ui.tile(this, R.drawable.ui_zap, "orange")
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(12), 0, dp(8), 0)
                addView(Ui.text(this@ModelActivity, m.title, 16f, p.ink))
                addView(Ui.text(this@ModelActivity, m.detail, 13f, p.muted, bold = false))
            }
            head.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            head.addView(RadioButton(this).apply { isChecked = chosen; isClickable = false })
            card.addView(head)
            card.addView(Ui.text(this, if (have) "✓ Downloaded" else "Not downloaded · ${m.bytes / 1_000_000} MB", 13f,
                if (have) p.good else p.muted).apply { setPaddingRelative(dp(46), dp(6), 0, 0) })

            if (chosen && !have) {
                if (downloadingId == m.id) {
                    val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    progressBarHolder = holder
                    holder.addView(Ui.bar(this, progress, p.accent, p.track))
                    card.addView(holder, Ui.lp(this, 12))
                    progressText = Ui.note(this, progressLabel(m))
                    card.addView(progressText, Ui.lp(this, 6))
                    card.addView(Ui.secondary(this, "Cancel", R.drawable.ui_x) { Downloader.cancelled = true }, Ui.lp(this, 12))
                } else {
                    lastError?.let { card.addView(Ui.text(this, it, 13f, p.danger, bold = false), Ui.lp(this, 8)) }
                    card.addView(Ui.primary(this, "Download (${m.bytes / 1_000_000} MB)", R.drawable.ui_download) { download(m) }, Ui.lp(this, 12))
                    card.addView(Ui.note(this, "Wi-Fi recommended."), Ui.lp(this, 6))
                }
            }
            card.isClickable = true
            Ui.ripple(this, card)
            card.setOnClickListener {
                if (downloadingId == null && !chosen) {
                    prefs.modelId = m.id
                    prefs.engine = "whisper"
                    refreshBubble()
                    lastError = null
                    render()
                }
            }
            page.addView(card, Ui.lp(this, 14))
        }

        // The Live engine: streaming, text appears while you talk.
        page.addView(Ui.sectionTitle(this, "Live engine (types as you talk)"))
        page.addView(Ui.note(this, "Turns speech into text while you're still talking, so it's ready the moment you stop. " +
                "English only: for other languages or translating, it uses your Whisper model.")
            .apply { setPaddingRelative(dp(4), 0, dp(4), dp(4)) })
        // Did it work the last time you dictated?
        if (prefs.engine == "live" && prefs.liveStatus.isNotEmpty()) {
            val ok = prefs.liveStatus == "ok"
            page.addView(Ui.text(this, if (ok) "Live engine: working ✓" else "Live engine couldn't start: ${prefs.liveStatus}",
                14f, if (ok) p.good else p.danger).apply { setPaddingRelative(dp(4), dp(4), dp(4), dp(4)) })
        }
        Live.models.forEach { lm ->
            val chosen = prefs.engine == "live" && prefs.liveModelId == lm.id
            val have = Live.isDownloaded(this, lm)
            val card = Ui.paddedCard(this)
            (card.background as GradientDrawable).setStroke(dp(if (chosen) 2 else 1), if (chosen) p.accent else p.border)
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(Ui.tile(this, R.drawable.ui_zap, if (lm.id == "kroko") "green" else "red"))
            head.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(12), 0, dp(8), 0)
                addView(Ui.text(this@ModelActivity, lm.title, 16f, p.ink))
                addView(Ui.text(this@ModelActivity, lm.detail + when {
                    Cpu.hasI8mm() -> ""
                    lm.id == "kroko" -> " · best for your phone"
                    else -> " · too heavy for your phone"
                }, 13f, p.muted, bold = false))
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            head.addView(RadioButton(this).apply { isChecked = chosen; isClickable = false })
            card.addView(head)
            card.addView(Ui.text(this, if (have) "✓ Downloaded" else "Not downloaded · ${lm.bytes / 1_000_000} MB", 13f,
                if (have) p.good else p.muted).apply { setPaddingRelative(dp(46), dp(6), 0, 0) })
            val key = "live:${lm.id}"
            if (chosen && !have) {
                if (downloadingId == key) {
                    val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    progressBarHolder = holder
                    holder.addView(Ui.bar(this, progress, p.accent, p.track))
                    card.addView(holder, Ui.lp(this, 12))
                    progressText = Ui.note(this, "Downloading… ${(progress * 100).toInt()}%")
                    card.addView(progressText, Ui.lp(this, 6))
                    card.addView(Ui.secondary(this, "Cancel", R.drawable.ui_x) { Downloader.cancelled = true }, Ui.lp(this, 12))
                } else {
                    lastError?.let { card.addView(Ui.text(this, it, 13f, p.danger, bold = false), Ui.lp(this, 8)) }
                    card.addView(Ui.primary(this, "Download (${lm.bytes / 1_000_000} MB)", R.drawable.ui_download) { downloadLive(lm) }, Ui.lp(this, 12))
                }
            }
            card.isClickable = true
            Ui.ripple(this, card)
            card.setOnClickListener {
                if (downloadingId == null && !chosen) {
                    prefs.liveModelId = lm.id
                    prefs.engine = "live"
                    lastError = null
                    refreshBubble()
                    render()
                }
            }
            page.addView(card, Ui.lp(this, 14))
        }

        // Free up space from a model you no longer use.
        val unused = Models.all.filter { it.id != prefs.modelId && Models.isDownloaded(this, it) }
        val unusedLive = Live.models.filter { !(prefs.engine == "live" && it.id == prefs.liveModelId) && Live.isDownloaded(this, it) }
        if (unused.isNotEmpty() || unusedLive.isNotEmpty() || (prefs.engine != "parakeet" && Parakeet.ready(this))) {
            page.addView(Ui.sectionTitle(this, "Storage"))
            page.addView(Ui.group(this, unused.map { m ->
                Ui.row(this, R.drawable.ui_trash, "red", "Delete ${m.title.substringBefore(" (")}", value = "${m.bytes / 1_000_000} MB",
                    chevron = false, danger = true) {
                    Models.file(this, m).delete()
                    Whisper.release()
                    render()
                }
            } + (if (prefs.engine != "parakeet" && Parakeet.ready(this)) listOf(Ui.row(this, R.drawable.ui_trash, "red",
                "Delete Parakeet (offline backup)", value = "${Parakeet.model.bytes / 1_000_000} MB", chevron = false, danger = true) {
                Parakeet.release(); Live.dir(this, Parakeet.model).deleteRecursively(); render()
            }) else emptyList()) + unusedLive.map { lm ->
                Ui.row(this, R.drawable.ui_trash, "red", "Delete ${lm.title.substringBefore(" (")}", value = "${lm.bytes / 1_000_000} MB",
                    chevron = false, danger = true) {
                    Live.release()
                    Live.dir(this, lm).deleteRecursively()
                    render()
                }
            }))
        }
        Ui.plainScreen(this, page)
    }

    private fun engineCard(prefs: Prefs, id: String, icon: Int, tone: String, title: String, sub: String,
                           enabled: Boolean = true, pick: () -> Unit): View {
        val chosen = prefs.engine == id
        val card = Ui.paddedCard(this)
        (card.background as GradientDrawable).setStroke(dp(if (chosen) 2 else 1), if (chosen) p.accent else p.border)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.tile(this, icon, tone))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(12), 0, dp(8), 0)
            addView(Ui.text(this@ModelActivity, title, 16f, if (enabled) p.ink else p.muted))
            addView(Ui.note(this@ModelActivity, sub).apply { setPaddingRelative(0, dp(3), 0, 0) })
        }
        head.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(RadioButton(this).apply { isChecked = chosen; isClickable = false; isEnabled = enabled })
        card.addView(head)
        if (enabled) { card.isClickable = true; Ui.ripple(this, card); card.setOnClickListener { if (!chosen) pick() } }
        return card
    }

    private fun askGroqKey(done: () -> Unit) {
        val f = Ui.field(this, "gsk_…").apply { setText(Cloud.key(this@ModelActivity)) }
        Ui.dialog(this).setTitle("Groq key (free)")
            .setMessage("Sign in at console.groq.com → API Keys → Create. Copy it and paste it here. It stays on your phone.")
            .setView(Ui.padded(this, f))
            .setPositiveButton("Save") { _, _ -> Cloud.setKey(this, f.text.toString()); if (Cloud.hasKey(this)) done() else render() }
            .setNeutralButton("Get a key") { _, _ ->
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://console.groq.com/keys")))
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun askDeepgramKey(done: () -> Unit) {
        val f = Ui.field(this, "Deepgram API key").apply { setText(Deepgram.key(this@ModelActivity)) }
        Ui.dialog(this).setTitle("Deepgram key")
            .setMessage("Sign up at console.deepgram.com (free, $200 credit) → API Keys → Create a New API Key. Copy it and paste it here. It stays on your phone.")
            .setView(Ui.padded(this, f))
            .setPositiveButton("Save") { _, _ -> Deepgram.setKey(this, f.text.toString()); if (Deepgram.hasKey(this)) done() else render() }
            .setNeutralButton("Get a key") { _, _ ->
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://console.deepgram.com/signup")))
            }
            .setNegativeButton("Cancel", null).show()
    }

    /** Lets a running bubble pick up the new engine/model. */
    private fun refreshBubble() {
        if (BubbleService.running) startForegroundService(android.content.Intent(this, BubbleService::class.java))
    }

    /** Downloads a Live model's files one after another, with one progress bar for all of them. */
    private fun downloadLive(lm: Live.LiveModel) {
        if (downloadingId != null) return
        downloadingId = "live:${lm.id}"
        progress = 0f
        lastError = null
        render()
        val app = applicationContext
        Thread {
            var err: String? = null
            var doneBytes = 0L
            for ((name, size) in lm.files) {
                val target = Live.file(app, lm, name)
                if (target.exists() && target.length() == size) { doneBytes += size; continue }
                val before = doneBytes
                err = Downloader.download(lm.url(name), target, size) { f ->
                    progress = (before + f * size) / lm.bytes
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        progressText?.text = "Downloading… ${(progress * 100).toInt()}% (${(progress * lm.bytes / 1_000_000).toInt()} of ${lm.bytes / 1_000_000} MB)"
                        progressBarHolder?.let { h -> h.removeAllViews(); h.addView(Ui.bar(this, progress, p.accent, p.track)) }
                    }
                }
                if (err != null) break
                doneBytes += size
            }
            downloadingId = null
            lastError = if (err == null || err == "Cancelled") null else err
            if (err == null) refreshBubble()
            runOnUiThread { if (!isFinishing) render() }
        }.start()
    }

    private fun progressLabel(m: Model) =
        "Downloading… ${(progress * 100).toInt()}% (${(progress * m.bytes / 1_000_000).toInt()} of ${m.bytes / 1_000_000} MB)"

    private fun download(m: Model) {
        if (downloadingId != null) return
        downloadingId = m.id
        progress = 0f
        lastError = null
        render()
        val app = applicationContext
        Thread {
            val err = Downloader.download(m.url, Models.file(app, m), m.bytes) { f ->
                progress = f
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    progressText?.text = progressLabel(m)
                    progressBarHolder?.let { h -> h.removeAllViews(); h.addView(Ui.bar(this, f, p.accent, p.track)) }
                }
            }
            downloadingId = null
            lastError = if (err == null || err == "Cancelled") null else err
            runOnUiThread { if (!isFinishing) render() }
        }.start()
    }
}
