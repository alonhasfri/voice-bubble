package com.voicebubble

import android.content.Intent

/** Settings (gear): search every setting, or browse them by category. */
class SettingsActivity : Screen() {

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = render()

    private var query = ""
    private var results: android.widget.LinearLayout? = null

    override fun render() {
        // The pencil in the quick phrases panel opens the editor right away.
        if (intent.getStringExtra("edit") == "phrases") {
            intent.removeExtra("edit"); intent.putExtra("cat", "bubble")
            window.decorView.post { if (!isFinishing) editQuickPhrases() }
        }
        val cat = intent.getStringExtra("cat")
        if (cat != null) { renderCategory(cat); return }
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, "Settings"))
        // One search for every setting in the app, wherever it lives.
        page.addView(Ui.field(this, "Search all settings").apply {
            setText(query)
            setCompoundDrawablesRelative(getDrawable(R.drawable.ui_search)?.mutate()?.apply { setTint(p.muted); setBounds(0, 0, dp(18), dp(18)) }, null, null, null)
            compoundDrawablePadding = dp(10)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) { query = e?.toString().orEmpty(); fill() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }, Ui.lp(this, 16))
        results = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        page.addView(results, Ui.lp(this, 14))
        fill()
        page.addView(Ui.note(this, "Voice Bubble ${Updates.currentName}${if (BuildConfig.AUTOTYPE) " (autotype)" else ""}")
            .apply { setPaddingRelative(dp(4), dp(16), dp(4), 0) })
        Ui.plainScreen(this, page)
    }

    // ---------------- categories ----------------

    private class Cat(val key: String, val icon: Int, val tone: String, val title: String, val sub: String)

    private val cats = listOf(
        Cat("speech", R.drawable.ui_mic, "blue", "Speech", "Engine, language, quiet voice"),
        Cat("bubble", R.drawable.ui_circle, "purple", "Bubble", "Skin, size, sounds, quick phrases"),
        Cat("writing", R.drawable.ui_type, "orange", "Writing", "Style, dictionary, shortcuts, emoji"),
        Cat("ai", R.drawable.ui_wand, "purple", "AI and characters", "AI key, talk like, translate"),
        Cat("commands", R.drawable.ui_help, "blue", "Commands and modes", "What you can say, your own commands"),
        Cat("memory", R.drawable.ui_book, "green", "Memory and privacy", "History, what it remembers"),
        Cat("permissions", R.drawable.ui_shield, "red", "Permissions", "Microphone, typing into apps"),
        Cat("appearance", R.drawable.ui_sun, "gold", "Appearance", "Light or dark"),
        Cat("devices", R.drawable.ui_share, "teal", "Your computer", "Move everything to Windows"),
        Cat("about", R.drawable.ui_help, "gray", "Help and updates", "Tour, how to use, updates"),
    )

    private fun openCat(key: String) = startActivity(Intent(this, SettingsActivity::class.java).putExtra("cat", key))
    private fun section(name: String) = startActivity(Intent(this, MainActivity::class.java).putExtra("section", name))
    private fun open(c: Class<*>) = startActivity(Intent(this, c))

    // ---------------- search ----------------

    /** A setting anywhere in the app: its name, other words for it, where it is, how to get there. */
    private class Item(val title: String, val words: String, val cat: String, val go: () -> Unit)

    private fun index(): List<Item> = listOf(
        Item("Speech engine", "mega model whisper google gboard engine recognition accuracy speed", "speech") { open(ModelActivity::class.java) },
        Item("Mega and Double-check", "mega best auto double check noise learn", "speech") { open(ModelActivity::class.java) },
        Item("Deepgram key", "deepgram key api secret nova", "speech") { open(ModelActivity::class.java) },
        Item("Groq key", "groq key api cloud whisper gsk", "speech") { open(ModelActivity::class.java) },
        Item("Parakeet (offline, calls)", "parakeet offline no internet call phone call download", "speech") { open(ModelActivity::class.java) },
        Item("Language I speak", "language hebrew english keyboard speak auto", "speech") { openCat("speech") },
        Item("Quiet voice", "quiet whisper whispering soft low voice night boost louder hear", "speech") { openCat("speech") },
        Item("Notice whispering", "whisper automatic auto detect quiet", "speech") { openCat("speech") },
        Item("Extra accuracy", "accuracy slower careful", "speech") { section("options") },
        Item("Live text", "live text words while talking preview", "speech") { section("options") },
        Item("Test my phone", "test benchmark fastest model", "speech") { open(PhoneTestActivity::class.java) },
        Item("Recording to text", "voice note recording audio file transcribe", "speech") { open(VoiceNoteActivity::class.java) },
        Item("Bubble skin", "skin look theme character icon", "bubble") { open(SkinsActivity::class.java) },
        Item("Bubble size", "size big small bigger smaller", "bubble") { openCat("bubble") },
        Item("Sounds", "sound chime beep blip", "bubble") { openCat("bubble") },
        Item("Vibrate", "vibrate haptic buzz", "bubble") { openCat("bubble") },
        Item("Quick phrases", "quick phrases swipe up gg brb", "bubble") { openCat("bubble") },
        Item("Reset bubble position", "position move reset lost", "bubble") { openCat("bubble") },
        Item("Only while typing", "keyboard show hide only while typing always", "bubble") { section("options") },
        Item("Sit above the keyboard", "dock keyboard above position", "bubble") { section("options") },
        Item("Caps lock", "caps capital letters uppercase", "writing") { section("options") },
        Item("Writing style per app", "style formal casual gen z excited per app", "writing") { open(StylesActivity::class.java) },
        Item("Emoji by voice", "emoji fire skull", "writing") { section("writing") },
        Item("Filler remover", "filler um uh", "writing") { section("writing") },
        Item("Numbers and dates", "numbers dates percent", "writing") { section("writing") },
        Item("Voice punctuation", "new line question mark comma punctuation", "writing") { section("writing") },
        Item("Dictionary", "dictionary words names spelling", "writing") { open(DictionaryActivity::class.java) },
        Item("Word packs", "jjk deltarune undertale gen z slang pack words", "writing") { open(DictionaryActivity::class.java) },
        Item("Shortcuts and callouts", "shortcut callout say type phrase", "writing") { open(ShortcutsActivity::class.java) },
        Item("Length limit", "limit characters roblox message long", "writing") { section("options") },
        Item("Roblox-safe words", "roblox filter hashtags ####", "writing") { openCat("writing") },
        Item("Learn how I talk", "learn adapt names fixes", "writing") { section("options") },
        Item("AI key", "ai key openrouter claude gemini sk-or api", "ai") { openCat("ai") },
        Item("Talk like a character", "character persona talk like spamton sans royal", "ai") { section("writing") },
        Item("Character strength", "strength intensity low extreme", "ai") { section("writing") },
        Item("Instant characters", "instant offline character no ai", "ai") { openCat("ai") },
        Item("Instant Royal English", "royal shakespeare 1500s instant", "ai") { openCat("ai") },
        Item("Translate", "translate translation language english hebrew spanish", "ai") { section("writing") },
        Item("AI text length", "short medium long length auto", "ai") { section("options") },
        Item("AI fixes mistakes", "ai fix mistakes misheard", "ai") { section("options") },
        Item("Fast Claude", "claude fast haiku", "ai") { openCat("ai") },
        Item("What can I say?", "commands help list voice command", "commands") { open(CommandsActivity::class.java) },
        Item("My commands", "custom command create if i say", "commands") { open(ExploreActivity::class.java) },
        Item("Community and packs", "explore community marketplace packs share download", "commands") { open(ExploreActivity::class.java) },
        Item("Modes", "modes school gaming", "commands") { open(ModesActivity::class.java) },
        Item("Command word", "command word out of context trigger", "commands") { section("writing") },
        Item("Conversation memory", "memory remember context chat", "memory") { open(MemoryActivity::class.java) },
        Item("Keep history", "history recent", "memory") { openCat("memory") },
        Item("Clear history", "history delete clear", "memory") { openCat("memory") },
        Item("Forget what it learned", "forget learned reset", "memory") { openCat("memory") },
        Item("Learn from my fixes", "learn fixes corrections dictionary", "memory") { openCat("memory") },
        Item("Microphone permission", "microphone permission mic", "permissions") { openCat("permissions") },
        Item("Show over other apps", "overlay permission draw over", "permissions") { openCat("permissions") },
        Item("Type into apps", "accessibility autotype type into apps", "permissions") { openCat("permissions") },
        Item("Theme", "theme dark light mode night", "appearance") { openCat("appearance") },
        Item("Move to your computer", "windows pc computer transfer code", "devices") { open(TransferActivity::class.java) },
        Item("Take the tour", "tutorial tour help start", "about") { openCat("about") },
        Item("Check for updates", "update version new", "about") { openCat("about") },
    )

    private fun fill() {
        val l = results ?: return
        l.removeAllViews()
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) {
            l.addView(Ui.group(this, cats.map { c -> Ui.row(this, c.icon, c.tone, c.title, sub = c.sub) { openCat(c.key) } }))
            return
        }
        val found = index().filter { i -> words.all { w -> (i.title + " " + i.words).lowercase().contains(w) } }
        if (found.isEmpty()) { l.addView(Ui.paddedCard(this).apply { addView(Ui.note(this@SettingsActivity, "No setting matches \"$query\".")) }); return }
        l.addView(Ui.group(this, found.take(25).map { i ->
            val c = cats.first { it.key == i.cat }
            Ui.row(this, c.icon, c.tone, i.title, sub = "In ${c.title}") { i.go() }
        }))
    }

    // ---------------- one category ----------------

    private fun renderCategory(key: String) {
        val prefs = Prefs(this)
        val c = cats.firstOrNull { it.key == key } ?: cats[0]
        val page = Ui.page(this)
        page.addView(Ui.backHeader(this, c.title))
        fun group(rows: List<android.view.View>) = page.addView(Ui.group(this, rows), Ui.lp(this, 16))
        fun note(t: String) = page.addView(Ui.note(this, t).apply { setPaddingRelative(dp(4), dp(10), dp(4), 0) })
        when (key) {
            "speech" -> {
                group(listOf(
                    Ui.row(this, R.drawable.ui_cpu, "purple", "Speech engine", value = Mega.engineName(this),
                        sub = "Mega, Deepgram, Groq, Google, Parakeet (offline), Whisper · keys") { open(ModelActivity::class.java) },
                    Ui.row(this, R.drawable.ui_globe, "teal", "Language I speak",
                        value = Langs.all.firstOrNull { it.first == prefs.lang }?.second, sub = "\"Same as my keyboard\" follows your keyboard") {
                        val names = Langs.all.map { it.second }.toTypedArray()
                        val cur = Langs.all.indexOfFirst { it.first == prefs.lang }.coerceAtLeast(0)
                        Ui.dialog(this).setTitle("Language you speak").setSingleChoiceItems(names, cur) { d, i ->
                            prefs.lang = Langs.all[i].first; d.dismiss(); refreshBubble(); render()
                        }.setNegativeButton("Cancel", null).show()
                    },
                    Ui.switchRow(this, R.drawable.ui_quiet, "blue", "Quiet voice",
                        "Always on: boosts your voice, no start and stop sounds. Not with the Google engine", prefs.quietVoice) { on -> prefs.quietVoice = on },
                    Ui.switchRow(this, R.drawable.ui_wand, "blue", "Notice whispering",
                        "Turns quiet voice on by itself when you whisper, and off when you talk normally", prefs.quietAuto) { on -> prefs.quietAuto = on; if (!on) Quiet.noteSoft(false) },
                    Ui.row(this, R.drawable.ui_mic, "blue", "More speech options", sub = "Live text, extra accuracy, learn how I talk") { section("options") },
                    Ui.row(this, R.drawable.ui_target, "green", "Test my phone", sub = "Which model is fastest and most accurate here") { open(PhoneTestActivity::class.java) },
                    Ui.row(this, R.drawable.ui_file, "orange", "Recording to text", sub = "Voice notes and audio files, any length") { open(VoiceNoteActivity::class.java) },
                ))
            }
            "bubble" -> {
                group(listOf(
                    Ui.row(this, R.drawable.ui_star, "gold", "Bubble skin", value = Skins.byId(this, prefs.skin).title,
                        sub = "All skins, plus your own, AI-made and shared ones") { open(SkinsActivity::class.java) },
                    Ui.row(this, R.drawable.ui_circle, "purple", "Bubble size", value = "${prefs.bubbleSizeDp} dp") {
                        val sizes = listOf(52 to "Small", 72 to "Medium", 92 to "Large", 112 to "Extra large")
                        val cur = sizes.indexOfFirst { it.first >= prefs.bubbleSizeDp }.let { if (it < 0) sizes.size - 1 else it }
                        Ui.dialog(this).setTitle("Bubble size").setSingleChoiceItems(sizes.map { it.second }.toTypedArray(), cur) { d, i ->
                            prefs.bubbleSizeDp = sizes[i].first; d.dismiss(); refreshBubble(); render()
                        }.setNegativeButton("Cancel", null).show()
                    },
                    Ui.row(this, R.drawable.ui_zap, "orange", "Quick phrases", value = "${prefs.quickPhrases.size}",
                        sub = "Swipe up on the bubble, tap one to type it") { editQuickPhrases() },
                    Ui.row(this, R.drawable.ui_bell, "teal", "Sounds", value = mapOf("off" to "Off", "chime" to "Chime", "blip" to "Retro blips")[prefs.sound]) {
                        val opts = listOf("off" to "Off", "chime" to "Chime", "blip" to "Retro blips")
                        val cur = opts.indexOfFirst { it.first == prefs.sound }.coerceAtLeast(0)
                        Ui.dialog(this).setTitle("Start and stop sounds").setSingleChoiceItems(opts.map { it.second }.toTypedArray(), cur) { d, i ->
                            prefs.sound = opts[i].first; Sounds.start(prefs.sound); d.dismiss(); render()
                        }.setNegativeButton("Cancel", null).show()
                    },
                    Ui.switchRow(this, R.drawable.ui_zap, "orange", "Vibrate", "A short buzz when it starts and stops listening", prefs.haptics) { on -> prefs.haptics = on },
                    Ui.row(this, R.drawable.ui_layout, "blue", "When it shows", sub = "Only while typing, sit above the keyboard, caps lock") { section("options") },
                    Ui.row(this, R.drawable.ui_reset, "gray", "Reset bubble position", chevron = false) {
                        prefs.bubbleX = -1; prefs.bubbleY = -1; prefs.dockLift = 0
                        prefs.keyboardVerified = false; prefs.keyboardBroken = false
                        if (BubbleService.running) {
                            startService(Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_STOP))
                            window.decorView.postDelayed({ startForegroundService(Intent(this, BubbleService::class.java)) }, 400)
                        }
                        toast("Moved back to the right edge")
                    },
                ))
                note("Hold the bubble for a second to move it and to see the X that turns it off. Pinch it to resize. " +
                    "Swipe down on it for the quick menu, up for quick phrases.")
            }
            "writing" -> group(listOf(
                Ui.row(this, R.drawable.ui_type, "orange", "Writing style per app", sub = "Formal, casual, gen z… for chats, work, email") { open(StylesActivity::class.java) },
                Ui.row(this, R.drawable.ui_edit, "purple", "Writing helpers", sub = "Emoji, filler remover, numbers, voice punctuation") { section("writing") },
                Ui.row(this, R.drawable.ui_book, "teal", "Dictionary and word packs", sub = "Names and words spelled your way") { open(DictionaryActivity::class.java) },
                Ui.row(this, R.drawable.ui_zap, "gold", "Shortcuts and callouts", sub = "Say a phrase, get your text") { open(ShortcutsActivity::class.java) },
                Ui.row(this, R.drawable.ui_file, "orange", "Length limit and caps lock", sub = "One message that fits; Roblox gets 200 by itself") { section("options") },
                Ui.switchRow(this, R.drawable.ui_target, "green", "Roblox-safe words",
                    "In Roblox, swaps words its chat filter hides", prefs.robloxSafe) { on -> prefs.robloxSafe = on },
            ))
            "ai" -> {
                group(listOf(
                    Ui.row(this, R.drawable.ui_key, "purple", "AI key", value = if (Ai.hasKey(this)) Ai.provider(this) + " ✓" else "Not set",
                        sub = "OpenRouter (free), Gemini or Claude") { aiKeyDialog() },
                    Ui.row(this, R.drawable.ui_user, "orange", "Talk like and translate", value = prefs.persona ?: "Off", sub = "Characters, strength, translation") { section("writing") },
                    Ui.row(this, R.drawable.ui_wand, "blue", "AI text length and fixes", sub = "Short / medium / long; AI fixes misheard words") { section("options") },
                    Ui.switchRow(this, R.drawable.ui_book, "purple", "Instant Royal English",
                        "1500s royal talk on the phone with no AI: no waiting, but simpler", prefs.instantRoyal) { on -> prefs.instantRoyal = on },
                    Ui.switchRow(this, R.drawable.ui_zap, "gold", "Instant characters",
                        "${Instant.supported.joinToString(", ")}: done on the phone with no AI", prefs.instantChars) { on -> prefs.instantChars = on },
                    Ui.switchRow(this, R.drawable.ui_zap, "orange", "Fast Claude",
                        "With a Claude key: quicker answers from Claude Haiku 5.5 instead of Claude Opus 5.5", prefs.aiFast) { on -> prefs.aiFast = on },
                ))
                note("Only the text being rewritten or translated, or the chat on screen for replies, is sent to the AI you chose.")
            }
            "commands" -> group(listOf(
                Ui.row(this, R.drawable.ui_help, "blue", "What can I say?", sub = "Every voice command, with examples and a practice box") { open(CommandsActivity::class.java) },
                Ui.row(this, R.drawable.ui_zap, "gold", "My commands and community", value = "${CustomCommands.all(this).size}", sub = "\"If I say this → do this\"") { open(ExploreActivity::class.java) },
                Ui.row(this, R.drawable.ui_layout, "green", "Modes", value = Modes.active(this)?.let { "${it.icon} on" }, sub = "School, Gaming… several settings at once") { open(ModesActivity::class.java) },
                Ui.row(this, R.drawable.ui_edit, "purple", "Command word", value = "\"${prefs.commandWord}\"") { section("writing") },
            ))
            "memory" -> {
                group(listOf(
                    Ui.row(this, R.drawable.ui_book, "purple", "Conversation memory", value = if (Memory.isOn(this)) "On" else "Off",
                        sub = "Context for reply, summarise and \"what did I say…\"") { open(MemoryActivity::class.java) },
                    Ui.switchRow(this, R.drawable.ui_clock, "blue", "Keep history", "Recent dictations (last 50)", Stats.historyOn(this)) { on -> Stats.setHistoryOn(this, on) },
                    Ui.switchRow(this, R.drawable.ui_book, "green", "Learn from my fixes",
                        "Quietly learns how you speak from the words you correct", prefs.learnFixes) { on -> prefs.learnFixes = on },
                    Ui.row(this, R.drawable.ui_reset, "red", "Forget what it learned", chevron = false, danger = true) {
                        Ui.dialog(this).setMessage("Forget remembered fixes, the names it noticed and your recent writing?")
                            .setPositiveButton("Forget") { _, _ -> Adapt.forget(this); toast("Forgotten") }.setNegativeButton("Cancel", null).show()
                    },
                    Ui.row(this, R.drawable.ui_trash, "red", "Clear history", chevron = false, danger = true) {
                        Ui.dialog(this).setMessage("Delete all recent dictations?")
                            .setPositiveButton("Delete") { _, _ -> Stats.clearHistory(this); toast("History cleared") }.setNegativeButton("Cancel", null).show()
                    },
                ))
                note("With the phone engines (Whisper, Parakeet, Live) your voice never leaves the phone. With Google, Groq or Deepgram " +
                    "the audio goes to that service to be turned into text.")
            }
            "permissions" -> {
                val perms = mutableListOf(
                    permRow(R.drawable.ui_mic, "red", "Microphone", Setup.hasMic(this)) { Setup.askMic(this) },
                    permRow(R.drawable.ui_layout, "purple", "Show over other apps", Setup.hasOverlay(this)) { Setup.openOverlay(this) },
                    permRow(R.drawable.ui_type, "teal", "See which app you're in", AppDetector.canDetect(this), optional = true) { Setup.openUsage(this) },
                )
                if (BuildConfig.AUTOTYPE) perms += permRow(R.drawable.ui_wand, "gold", "Type into apps", InsertService.isOn, optional = true) { Setup.openAccessibility(this) }
                group(perms)
            }
            "appearance" -> {
                val themes = listOf("system" to "Same as phone", "light" to "Light", "dark" to "Dark")
                group(listOf(Ui.row(this, if (Ui.isDark(this)) R.drawable.ui_moon else R.drawable.ui_sun, "gold", "Theme",
                    value = themes.first { it.first == Ui.themeMode(this) }.second) {
                    val cur = themes.indexOfFirst { it.first == Ui.themeMode(this) }
                    Ui.dialog(this).setTitle("Theme").setSingleChoiceItems(themes.map { it.second }.toTypedArray(), cur) { d, i ->
                        Ui.setThemeMode(this, themes[i].first); d.dismiss(); render()
                    }.setNegativeButton("Cancel", null).show()
                }))
            }
            "devices" -> group(listOf(Ui.row(this, R.drawable.ui_share, "blue", "Move to your computer",
                sub = "Everything to Voice Bubble for Windows with a short code") { open(TransferActivity::class.java) }))
            else -> group(listOf(
                Ui.row(this, R.drawable.ui_play, "blue", "Take the tour again", sub = "The step-by-step tutorial") {
                    TutorialActivity.restart(this); open(TutorialActivity::class.java)
                },
                Ui.row(this, R.drawable.ui_help, "green", "How to use") { help() },
                Ui.row(this, R.drawable.ui_download, "blue", "Check for updates", value = "version ${Updates.currentName}") { checkUpdates() },
            ))
        }
        Ui.plainScreen(this, page)
    }

    private fun aiKeyDialog() {
        val f = Ui.field(this, "AIza…, sk-or-… or sk-ant-…").apply {
            setText(Ai.key(this@SettingsActivity))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        Ui.dialog(this).setTitle("AI key").setView(Ui.padded(this, f))
            .setPositiveButton("Save") { _, _ -> Ai.setKey(this, f.text.toString()); render() }
            .setNeutralButton("Get a free key") { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/apikey"))) }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun permRow(res: Int, tone: String, label: String, ok: Boolean, optional: Boolean = false, fix: () -> Unit) =
        Ui.row(this, res, tone, label, value = if (ok) "Allowed" else if (optional) "Optional" else "Needed",
            valueColor = if (ok) p.good else if (optional) p.muted else p.danger, chevron = !ok,
            onClick = if (ok) null else fix)

    /** Let a running bubble pick up new settings (size, keyboard mode). */
    private fun refreshBubble() {
        if (BubbleService.running) startForegroundService(Intent(this, BubbleService::class.java))
    }

    private fun checkUpdates() {
        toast("Checking…")
        Updates.check(this, force = true) { r ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (r == null) toast("You have the newest version (or no connection)")
                else Ui.dialog(this).setTitle("Version ${r.version} is ready")
                    .setMessage("Tap Download, open the file, then tap Update. Your model, words and settings stay.")
                    .setPositiveButton("Download") { _, _ ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(r.apkUrl))) }
                    }
                    .setNegativeButton("Later", null).show()
            }
        }
    }

    private fun help() {
        Ui.dialog(this).setTitle("How to use").setMessage(
            "• Tap the bubble and talk. Tap it again when you're done: your words are typed in " +
                (if (BuildConfig.AUTOTYPE) "(or copied, if typing into apps is off)" else "(copied: tap them in your keyboard's bar or paste)") + ".\n\n" +
            "• Hold the bubble to cancel. Drag it to move it.\n\n" +
            "• Dictionary: words it should spell your way. Shortcuts: say \"btw\", get \"by the way\".\n\n" +
            "• Style: casual for chats, formal for email, and so on.\n\n" +
            "• Everything runs on your phone. No account, no subscription."
        ).setPositiveButton("Got it", null).show()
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

}
