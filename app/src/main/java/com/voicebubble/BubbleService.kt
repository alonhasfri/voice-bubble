package com.voicebubble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Keeps the floating microphone on screen.
 * Tap: start listening · tap again: stop and type it in · tap while it writes: cancel.
 * Hold 1 s (it buzzes): move it, and an X appears to turn it off. Pinch: make it bigger or smaller.
 * Saying "out of context, …" gives it a command instead of typing.
 */
class BubbleService : Service() {

    companion object {
        const val ACTION_STOP = "com.voicebubble.STOP"
        /** Started from the tile: no "open the app" message if it can't start this way. */
        const val EXTRA_QUIET = "quiet"
        private const val CHANNEL = "bubble"
        private const val HOLD_MS = 900L
        @Volatile var running = false
        @Volatile var instance: BubbleService? = null
        /** Whether the bubble is currently drawn on top of the keyboard (autotype version with typing on). */
        @Volatile var drawnOverKeyboard = false
        /** For the main screen's "keyboard detection" status line. */
        @Volatile var keyboardNow = false
        /** For the tutorial: when the quick menu / quick phrases were last opened. */
        @Volatile var quickMenuAt = 0L
        @Volatile var quickPhrasesAt = 0L
    }

    // ---------------- tutorial tips next to the bubble ----------------

    private var tipView: TextView? = null

    /** A coach-mark next to the bubble (null hides it). Used by the tutorial. */
    fun showTip(text: String?) = main.post {
        if (text == null) { tipView?.let { runCatching { wm.removeView(it) } }; tipView = null; return@post }
        val v = tipView ?: TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dpx(14), dpx(10), dpx(14), dpx(10))
            background = GradientDrawable().apply { cornerRadius = dpx(16).toFloat(); setColor(Color.rgb(117, 100, 245)); setStroke(dpx(2), Color.WHITE) }
        }.also { tv ->
            val p = overlayParams(minOf(resources.displayMetrics.widthPixels - dpx(24), dpx(300)), WindowManager.LayoutParams.WRAP_CONTENT)
            runCatching { wm.addView(tv, p) }.onSuccess { tipView = tv }
        }
        v.text = "👉 $text"
        val p = v.layoutParams as? WindowManager.LayoutParams ?: return@post
        val dm = resources.displayMetrics
        val bubbleOnRight = lp.x + size / 2 > dm.widthPixels / 2
        p.x = if (bubbleOnRight) (lp.x - p.width - dpx(8)).coerceAtLeast(dpx(8)) else (lp.x + size + dpx(8)).coerceAtMost(dm.widthPixels - p.width - dpx(8))
        p.y = (lp.y + size / 2 - dpx(28)).coerceAtLeast(dpx(8))
        runCatching { wm.updateViewLayout(v, p) }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager       // the bubble's window manager (app, or accessibility service)
    private lateinit var appWm: WindowManager    // the app's own (for the keyboard detector)
    /** True when the bubble is shown by the accessibility service, which draws it on top of the keyboard. */
    private var onTopOfKeyboard = false
    private lateinit var prefs: Prefs
    private var view: BubbleView? = null
    private lateinit var lp: WindowManager.LayoutParams
    private val recorder = Recorder()
    @Volatile private var working = false
    @Volatile private var cancelled = false     // tapped again while it was writing the text out
    private var watcher: KeyboardWatcher? = null
    private var keyboardOpen = false
    private var keyboardTop: Int? = null
    private var homeY = 0          // where you put the bubble when no keyboard is open
    private var lastKbTop: Int? = null  // last known keyboard top, in case a reading lacks it
    private var touchDragging = false   // don't move the bubble under your finger
    private var screenOffset = 0   // window y -> screen y
    private var size = 0
    /** The text of the last dictation, for "rewrite". */
    private var lastText: String? = null

    // Small extra windows around the bubble.
    private var capsChip: TextView? = null
    /** "✕ Normal" under the bubble while a character or translation is on: back to your own words, now. */
    private var normalChip: TextView? = null
    private var normalLp: WindowManager.LayoutParams? = null
    private var capsLp: WindowManager.LayoutParams? = null
    private var closeChip: TextView? = null
    private var closeLp: WindowManager.LayoutParams? = null
    private var undoChip: TextView? = null
    private var undoLp: WindowManager.LayoutParams? = null
    private var replyPanel: View? = null
    private val hideClose = Runnable { closeChip?.visibility = View.GONE }
    private val hideUndo = Runnable { undoChip?.visibility = View.GONE }

    private var leavingFor = 0     // turning off: the start this belongs to
    private var fading = false     // hiding because the keyboard closed
    private var closing: View? = null   // a pop-up on its way out
    private var burst: View? = null

    /** The bubble shrinks away, then the service stops (unless it was turned on again meanwhile). */
    private fun leave(startId: Int) {
        val v = view
        if (v == null || v.visibility != View.VISIBLE) { stopSelf(startId); leavingFor = 0; return }
        val first = leavingFor == 0
        leavingFor = startId
        if (first) v.vanish { if (leavingFor != 0) stopSelf(leavingFor) }
    }

    /** Rings around the bubble, in a small window of their own that touches go through. */
    private fun burst(color: Int, sparks: Int) {
        if (!Motion.on || view?.visibility != View.VISIBLE) return
        endBurst()
        val side = (size * 2.3f).toInt()
        val b = Motion.Burst(this, color, size / 2f - dpx(8), sparks)
        val p = overlayParams(side, side).apply {
            x = lp.x + (size - side) / 2; y = lp.y + (size - side) / 2
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            alpha = 0.78f   // Android blocks touches under see-through windows that are more solid than 80%
        }
        if (runCatching { wm.addView(b, p) }.isFailure) return
        burst = b
        b.play { if (burst === b) main.post { endBurst() } }
    }
    private fun endBurst() { burst?.let { runCatching { wm.removeView(it) } }; burst = null }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            leave(startId)
            return START_NOT_STICKY
        }
        // Turned on again while it was still shrinking away.
        if (leavingFor != 0) { leavingFor = 0; fading = false; view?.appear() }
        // Must be started while the app is on screen: that is what gives the bubble microphone access.
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(1, notification())
            }
        } catch (e: Exception) {
            // From the tile, it quietly tries the other way (a see-through screen) instead.
            if (intent?.getBooleanExtra(EXTRA_QUIET, false) != true)
                Toast.makeText(this, "Open Voice Bubble and press Start", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        instance = this
        prefs = Prefs(this)
        Commands.modeNames = { Modes.all(this).map { it.name } }
        Commands.customPhrases = { CustomCommands.all(this).map { it.phrase } }
        // Screen off: forget the chats in memory (short-term memory is for the conversation you're in).
        if (screenOff == null) screenOff = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) { Memory.clearChats() }
        }.also { registerReceiver(it, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)) }
        appWm = getSystemService(WINDOW_SERVICE) as WindowManager
        val fresh = view == null
        if (fresh) {
            addBubble()
            watcher = KeyboardWatcher(this, appWm) { open, top ->
                keyboardOpen = open
                keyboardTop = top
                keyboardNow = open
                if (open && !prefs.keyboardSeen) prefs.keyboardSeen = true
                updateBubble()
            }.also { it.start() }
        }
        applySize()
        refreshLook()
        updateBubble()
        if (fresh && view?.visibility == View.VISIBLE) {
            view?.appear()
            main.postDelayed({ burst(Color.rgb(140, 124, 255), 12) }, 90)
        }
        tileChanged()
        // Load the model now so the first transcription doesn't wait for it.
        if (prefs.engine == "live") Thread { Live.ensureLoaded(this, Live.byId(prefs.liveModelId)) }.start()
        Thread {
            val m = Models.byId(prefs.modelId)
            val path = Models.file(this, m).path
            Whisper.ensureLoaded(path)
            // Once per phone and model: find the fastest number of processor threads.
            val known = prefs.threadsFor(m.file)
            if (known > 0) Whisper.threads = known
            else if (Models.isDownloaded(this, m)) prefs.setThreadsFor(m.file, Whisper.benchmark(path))
        }.start()
        // Not sticky: if Android kills it, it can't get the microphone back without the app anyway.
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Floating microphone", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Voice Bubble is on")
            .setContentText("Tap the floating microphone to talk")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Hide bubble", stop).build())
            .setOngoing(true)
            .build()
    }

    private fun tileChanged() {
        runCatching { TileService.requestListeningState(this, ComponentName(this, BubbleTile::class.java)) }
    }

    /** Skin and caps badge from the current settings. */
    private var skinApp: String? = null

    /** The skin for the app you're in (its own, if you gave it one), else your usual one. */
    private fun skinFor(app: String?) = Skins.byId(this, app?.let { Styles.appSkins(this)[it] } ?: prefs.skin)

    private fun refreshLook() {
        view?.skin = skinFor(skinApp)
        view?.animated = prefs.animSkins
        view?.detailed = prefs.skinDetail
        view?.micOnAll = prefs.micOnAll
        view?.caps = prefs.capsLock
        view?.persona = prefs.persona != null
        styleCapsChip()
    }

    // ---------------- windows ----------------

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(w, h, lp.type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }

    private fun addBubble() {
        // Normal apps' floating windows are always drawn under the keyboard. Only an accessibility
        // service may draw on top of it, so when "Type into apps" is on, the bubble is shown through it.
        val acc = InsertService.instance
        val accWm = acc?.let { runCatching { it.getSystemService(WINDOW_SERVICE) as WindowManager }.getOrNull() }
        onTopOfKeyboard = accWm != null
        drawnOverKeyboard = onTopOfKeyboard
        wm = accWm ?: appWm
        val dm = resources.displayMetrics
        size = wantedSize()
        lp = WindowManager.LayoutParams(
            size, size,
            if (onTopOfKeyboard) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Not focusable: the keyboard and the text box you're typing in stay as they are.
            // (No FLAG_SPLIT_TOUCH: a second finger outside the bubble still reaches it, for pinching.)
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.bubbleX.takeIf { it >= 0 } ?: (dm.widthPixels - size)
            y = prefs.bubbleY.takeIf { it >= 0 } ?: (dm.heightPixels / 3)
        }
        homeY = lp.y
        val v = BubbleView(this)
        attachTouch(v)
        v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> measureOffset() }
        try {
            wm.addView(v, lp)
        } catch (e: Exception) {
            if (!onTopOfKeyboard) throw e
            // The accessibility service went away in the meantime: fall back to a normal floating window.
            onTopOfKeyboard = false
            drawnOverKeyboard = false
            wm = appWm
            lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            wm.addView(v, lp)
        }
        view = v
        addCapsChip()
        addCloseChip()
        addNormalChip()
        addUndoChip()
        refreshLook()
    }

    private fun removeExtras() {
        endBurst()
        listOf<View?>(capsChip, closeChip, undoChip, replyPanel, normalChip, closing).forEach { it?.let { x -> runCatching { wm.removeView(x) } } }
        capsChip = null; closeChip = null; undoChip = null; replyPanel = null; normalChip = null; closing = null
    }

    private fun chip(label: String, sizeDp: Int, desc: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        contentDescription = desc
        visibility = View.GONE
        setOnClickListener { onClick() }
    }

    private fun dpx(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** The ABC button next to the bubble while you speak: caps lock for dictation. */
    private fun addCapsChip() {
        val c = chip("ABC", 44, "Caps lock") {
            prefs.capsLock = !prefs.capsLock
            refreshLook()
            buzz(15)
        }
        val p = overlayParams(dpx(44), dpx(44))
        capsChip = c; capsLp = p
        styleCapsChip()
        runCatching { wm.addView(c, p) }.onFailure { capsChip = null; capsLp = null }
    }

    private fun styleCapsChip() {
        val chip = capsChip ?: return
        val on = prefs.capsLock
        chip.setTextColor(if (on) Color.rgb(117, 100, 245) else Color.WHITE)
        chip.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (on) Color.WHITE else Color.argb(220, 32, 38, 58))
            setStroke(dpx(2), Color.rgb(117, 100, 245))
        }
    }

    private fun addNormalChip() {
        val c = chip("✕ Normal", 32, "Back to your normal voice") { backToNormal() }.apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dpx(12), 0, dpx(12), 0)
            background = GradientDrawable().apply { cornerRadius = dpx(16).toFloat(); setColor(Color.rgb(117, 100, 245)); setStroke(dpx(2), Color.WHITE) }
        }
        val p = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, dpx(32))
        normalChip = c; normalLp = p
        runCatching { wm.addView(c, p) }.onFailure { normalChip = null; normalLp = null }
    }

    /**
     * The "✕ Normal" button: character and translation off. If it's still working on the AI step,
     * your own words are typed right away instead of waiting for the AI.
     */
    private fun backToNormal() {
        prefs.persona = null
        prefs.translateTo = null
        refreshLook()
        buzz(20)
        val s = session
        s?.plainOnly = true
        val plain = s?.plain
        if (s != null && working && plain != null) {
            endSession()          // the AI's answer, when it comes, is ignored
            working = false
            setState(BubbleView.State.IDLE)
            val (t, _) = fitToLimit(if (s.app == Limit.ROBLOX && prefs.robloxSafe) RobloxSafe.clean(plain).text else plain, s.limit)
            deliverFinal(s, t)
            Stats.record(this, t, 0f, s.app)
            toast("Normal voice ✓")
        } else toast("Back to your normal voice")
        positionChips()
    }

    /** The X in the bubble's corner (after holding it): turns the bubble off. */
    private fun addCloseChip() {
        val c = chip("✕", 30, "Turn the bubble off") {
            toast("Bubble off. Turn it on in the app or from Quick Settings")
            startService(Intent(this, BubbleService::class.java).setAction(ACTION_STOP))
        }.apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(222, 48, 56)); setStroke(dpx(2), Color.WHITE) }
        }
        val p = overlayParams(dpx(30), dpx(30))
        closeChip = c; closeLp = p
        runCatching { wm.addView(c, p) }.onFailure { closeChip = null; closeLp = null }
    }

    /** "Undo" for a few seconds after it typed something (autotype version). */
    private fun addUndoChip() {
        // Two taps to undo, so a stray tap never deletes what you said: the first asks, the second undoes.
        var armed = false
        val disarm = Runnable { armed = false; undoChip?.text = "Undo" }
        val c = chip("Undo", 0, "Undo the last dictation (tap twice)") {
            if (!armed) {
                armed = true
                undoChip?.text = "Tap again to undo"
                buzz(10)
                positionChips()
                main.removeCallbacks(disarm); main.postDelayed(disarm, 2500)
                main.removeCallbacks(hideUndo); main.postDelayed(hideUndo, 4000)
                return@chip
            }
            main.removeCallbacks(disarm); disarm.run()
            if (InsertService.instance?.undo() == true) { buzz(15); toast("Undone"); Mega.corrected(this) } else toast("Can't undo any more")
            undoChip?.visibility = View.GONE
        }.apply {
            setTextColor(Color.WHITE)
            setPadding(dpx(14), 0, dpx(14), 0)
            background = GradientDrawable().apply { cornerRadius = dpx(16).toFloat(); setColor(Color.argb(240, 27, 31, 50)) }
        }
        val p = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, dpx(32))
        undoChip = c; undoLp = p
        runCatching { wm.addView(c, p) }.onFailure { undoChip = null; undoLp = null }
    }

    private fun showUndo() {
        view?.celebrate()
        val c = undoChip ?: return
        c.text = "Undo"
        c.visibility = View.VISIBLE
        positionChips()
        main.removeCallbacks(hideUndo)
        main.postDelayed(hideUndo, 5000)
    }

    /** Keeps the little buttons next to the bubble. */
    private fun positionChips() {
        val bubble = view ?: return
        val visible = bubble.visibility == View.VISIBLE
        val dm = resources.displayMetrics
        val gap = dpx(8)
        val onRight = lp.x + size / 2 > dm.widthPixels / 2

        capsChip?.let { c ->
            val p = capsLp ?: return@let
            val show = listening && visible
            c.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                p.x = if (onRight) lp.x - p.width - gap else lp.x + size + gap
                p.y = lp.y + (size - p.height) / 2
                runCatching { wm.updateViewLayout(c, p) }
            }
        }
        normalChip?.let { c ->
            val p = normalLp ?: return@let
            val show = visible && (listening || working) && (prefs.persona != null || prefs.translateTo != null)
            c.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                val w = if (c.width > 0) c.width else dpx(90)
                p.x = (lp.x + size / 2 - w / 2).coerceIn(0, maxOf(0, dm.widthPixels - w))
                p.y = if (lp.y + size + dpx(40) < dm.heightPixels) lp.y + size + dpx(6) else lp.y - dpx(38)
                runCatching { wm.updateViewLayout(c, p) }
            }
        }
        closeChip?.let { c ->
            val p = closeLp ?: return@let
            if (!visible) c.visibility = View.GONE
            p.x = lp.x + size - p.width + dpx(2)
            p.y = lp.y - dpx(2)
            runCatching { wm.updateViewLayout(c, p) }
        }
        undoChip?.let { c ->
            val p = undoLp ?: return@let
            if (!visible) c.visibility = View.GONE
            val w = if (c.width > 0) c.width else dpx(64)
            p.x = (lp.x + size / 2 - w / 2).coerceIn(0, maxOf(0, dm.widthPixels - w))
            p.y = if (lp.y > dpx(60)) lp.y - p.height - dpx(4) else lp.y + size + dpx(4)
            runCatching { wm.updateViewLayout(c, p) }
        }
        positionLive()
    }

    /** Rotated: use the position you chose for this orientation (portrait and landscape are separate). */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        main.postDelayed({
            val v = view ?: return@postDelayed
            val dm = resources.displayMetrics
            lp.x = (prefs.bubbleX.takeIf { it >= 0 } ?: (dm.widthPixels - size)).coerceIn(0, maxOf(0, dm.widthPixels - size))
            homeY = (prefs.bubbleY.takeIf { it >= 0 } ?: (dm.heightPixels / 3)).coerceIn(0, maxOf(0, dm.heightPixels - size))
            lp.y = homeY
            lastKbTop = null
            runCatching { wm.updateViewLayout(v, lp) }
            updateBubble()
        }, 150)
    }

    /** Called by the accessibility service when windows change (keyboard opened/closed). */
    fun keyboardMayHaveChanged() = watcher?.poke()

    /** Re-creates the bubble when "Type into apps" is switched on or off, so it moves over or under the keyboard. */
    fun reattach() {
        main.post {
            if (!running || listening || working) return@post
            val old = view ?: return@post
            val wantOnTop = InsertService.instance != null
            if (wantOnTop == onTopOfKeyboard) return@post
            runCatching { wm.removeView(old) }
            removeExtras()
            view = null
            addBubble()
            updateBubble()
        }
    }

    // ---------------- touch: tap, hold to move, pinch to resize ----------------

    private fun attachTouch(v: BubbleView) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var moveMode = false; var held = false; var slid = false; var pinched = false
        val hold = Runnable {
            held = true
            when {
                listening -> cancelRecording()
                working -> cancelWork()
                else -> {
                    // Held for a second: it buzzes, can be moved, and shows the X to turn it off.
                    moveMode = true
                    touchDragging = true
                    v.moving = true
                    buzz(40)
                    main.removeCallbacks(hideClose)
                    closeChip?.visibility = View.VISIBLE
                    positionChips()
                }
            }
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                    v.isPressed = true
                    moveMode = false; held = false; slid = false; pinched = false
                    main.postDelayed(hold, HOLD_MS)
                }
                MotionEvent.ACTION_POINTER_DOWN -> main.removeCallbacks(hold)
                MotionEvent.ACTION_MOVE -> {
                    if (pinched || e.pointerCount > 1) return@setOnTouchListener true
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (moveMode) {
                        lp.x = (startX + dx).toInt().coerceAtLeast(0)
                        lp.y = (startY + dy).toInt().coerceAtLeast(0)
                        runCatching { wm.updateViewLayout(v, lp) }
                        positionChips()
                    } else if (!slid && (abs(dx) > slop || abs(dy) > slop)) {
                        // Moved before the hold finished: not a tap, and not a move (hold first to move).
                        slid = true
                        main.removeCallbacks(hold)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(hold)
                    v.isPressed = false
                    v.moving = false
                    touchDragging = false
                    if (moveMode) {
                        savePosition(v)
                        // The X stays a moment so you can tap it.
                        main.postDelayed(hideClose, 3000)
                    } else if (!held && !slid && !pinched) onTap()
                    else if (slid && !held && !pinched && !listening && !working &&
                        e.rawY - downY < -dpx(36) && abs(e.rawY - downY) > abs(e.rawX - downX)) {
                        showQuickPhrases()   // swiped up
                    } else if (slid && !held && !pinched && !listening && !working &&
                        e.rawY - downY > dpx(36) && abs(e.rawY - downY) > abs(e.rawX - downX)) {
                        showQuickMenu()   // swiped down
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(hold); v.isPressed = false; v.moving = false; touchDragging = false; updateBubble()
                }
            }
            true
        }
    }

    private fun savePosition(v: BubbleView) {
        prefs.bubbleX = lp.x
        val dockY = dockedY()
        if (dockY != null && prefs.dockAboveKeyboard) {
            // Docked above the keyboard: remember how high above it you put it.
            // Drawn on top of the keyboard, it may sit on the keys; otherwise only above them.
            val lift = (dockY - lp.y).coerceAtLeast(if (onTopOfKeyboard) -resources.displayMetrics.heightPixels else 0)
            prefs.dockLift = lift
            lp.y = dockY - lift
            runCatching { wm.updateViewLayout(v, lp) }
        } else { prefs.bubbleY = lp.y; homeY = lp.y }
        positionChips()
    }

    /** Resizes around the bubble's centre (pinching). */
    private fun resizeTo(px: Int) {
        val v = view ?: return
        if (px == size) return
        val delta = (size - px) / 2
        size = px
        lp.width = px; lp.height = px
        lp.x = (lp.x + delta).coerceAtLeast(0)
        lp.y = (lp.y + delta).coerceAtLeast(0)
        homeY = lp.y
        runCatching { wm.updateViewLayout(v, lp) }
        positionChips()
    }

    private val ticker = object : Runnable {
        override fun run() {
            val v = view ?: return
            if (googleOn) {
                v.level = googleLevel
                v.seconds = ((System.currentTimeMillis() - googleStart) / 1000).toInt()
                main.postDelayed(this, 50)
                return
            }
            if (!recorder.isRecording) return
            v.level = recorder.level
            if (!whisperTold && recorder.whispering) { whisperTold = true; toast("You're whispering: quiet voice on") }
            v.seconds = recorder.seconds
            main.postDelayed(this, 50)
        }
    }

    private fun onTap() {
        when {
            // While it's working, a tap does nothing (no accidental cancels); hold the bubble to cancel.
            working -> toast("Still working… hold the bubble to cancel")
            listening -> finishRecording()
            else -> startRecording()
        }
    }

    private fun cancelRecording() {
        if (session?.typed == true) InsertService.instance?.undo()
        session?.google?.cancel(); googleOn = false
        main.removeCallbacks(chunker)
        endSession()
        Whisper.abort()
        recorder.cancel()
        setState(BubbleView.State.IDLE)
        buzz(60)
        toast("Cancelled")
    }

    /** Stops turning speech into text: nothing gets typed. */
    private fun cancelWork() {
        if (cancelled) return
        cancelled = true
        if (session?.typed == true) InsertService.instance?.undo()
        endSession()          // drops the dictation still being worked on
        Whisper.abort()
        working = false
        setState(BubbleView.State.IDLE)
        buzz(60)
        toast("Cancelled")
    }

    // ---------------- dictation ----------------

    /** Everything about one dictation, worked out when you start talking. */
    private class Session(
        val token: Int, val app: String?, val cat: Styles.Category, val style: Styles.Style,
        val modelPath: String, val lang: String, val extra: Boolean, val prompt: String,
        val toEnglish: Boolean, val aiTarget: String?, val word: String,
    ) {
        /** Set when the Live (streaming) engine is used: text grows while you talk. */
        var live: Live.Session? = null
        var typed = false                   // Live + autotype: words already typed into the text box
        var whisperFinal = true             // Live: Whisper writes the final text (more accurate)
        var limit: Int? = null              // longest message for this app (null = none)
        var fed = 0                         // Live: samples already given to it
        var cutAt = 0                       // audio before this sample is already being turned into text
        val parts = ArrayList<String?>()    // text of each part (null = still working on it)
        var failed = false
        // Translating while you talk: what has been translated so far, so only the end is left when you stop.
        @Volatile var preSrc: String? = null
        @Volatile var preOut: String? = null
        @Volatile var preBusy = false
        @Volatile var preWanted: String? = null
        /** "✕ Normal" was tapped: no character or translation for this one. */
        @Volatile var plainOnly = false
        /** Your words before the AI step, ready to type if you tap "✕ Normal" while the AI works. */
        @Volatile var plain: String? = null
        var preWords = 0                    // words in the last text sent off (only send again once it grew)
        /** Translating while you talk, piece by piece. */
        @Volatile var pre: PreTranslate? = null
        /** The Google engine (Android's speech recognizer), when it's the one listening. */
        var google: GoogleSpeech? = null
        /** The Cloud engine (Whisper on Groq) turns the parts into text, in this language. */
        var cloud = false
        /** Parakeet (offline) turns the parts into text. */
        var parakeet = false
        /** The Deepgram engine: audio streamed, words back as you talk. */
        var deepgram: Deepgram.Stream? = null
        /** Mega Best: Groq also turns the whole recording into text, and the better one is kept. */
        var doubleCheck = false
        /** Which engine this dictation used (for Mega's learning), and when you tapped stop. */
        var engineUsed = ""
        var stoppedAt = 0L
        /** The chat's name (for Conversation Memory), when memory is on. */
        var chatTitle: String? = null
        /** This recording sounded noisy (Smart Mega). */
        var noisy = false
        var micWarned = false
        var cloudLang = "auto"
        var cloudToEnglish = false
    }

    /** Internet that actually works right now. */
    private fun online(): Boolean = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(true)

    /** On a phone (or app) call: Google's recognizer can't use the microphone then, our own recorder can. */
    private fun inCall(): Boolean = runCatching {
        getSystemService(android.media.AudioManager::class.java).mode.let {
            it == android.media.AudioManager.MODE_IN_CALL || it == android.media.AudioManager.MODE_IN_COMMUNICATION
        }
    }.getOrDefault(false)

    /** Listening right now (our own recorder, or Google's). */
    private var googleOn = false
    private var screenOff: android.content.BroadcastReceiver? = null
    private var googleLevel = 0f
    private var quietGoogleTold = false
    private var whisperTold = false
    private var googleStart = 0L
    private val listening get() = recorder.isRecording || googleOn

    private var session: Session? = null
    @Volatile private var sessionToken = 0
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** The Live engine has its own queue, so live typing never waits behind Whisper. */
    private val liveWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** Translating while you talk runs here, so it never holds up the speech engine. */
    private val aiWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var liveAnnounced = false
    private var liveView: TextView? = null

    private fun startRecording() {
        // A mode for this app or this time of day turns itself on (or off).
        val autoApp = AppDetector.current(this)
        val before = Modes.activeId(this)
        val auto = Modes.autoCheck(this, autoApp)
        if (auto != null) { toast("${auto.icon} ${auto.name} on"); refreshLook() }
        else if (before != null && Modes.activeId(this) == null) { toast("Mode off"); refreshLook() }
        var chosen = Models.byId(prefs.modelId)
        // Mega picks the engine for this dictation; otherwise the one you chose.
        val net = online()
        val call = inCall()
        val mega = prefs.engine == "mega"
        // "Same as my keyboard": the keyboard's language right now.
        val myLang = KeyboardLang.resolve(this, prefs.lang)
        if (prefs.engine in listOf("mega", "deepgram", "cloud")) Mega.probe()
        val quiet = prefs.quietVoice || Quiet.softLately()
        val short = mega && Mega.expectShort(this, autoApp, InsertService.instance?.fieldIsOneLine() == true)
        val engine = if (mega) Mega.pick(this, Styles.langFor(this, AppDetector.current(this))?.let { KeyboardLang.resolve(this, it) } ?: myLang, net, call,
            Models.isDownloaded(this, chosen), short, quiet) else prefs.engine
        if (!Setup.modelReady(this) && !(engine == "cloud" && Cloud.hasKey(this)) &&
            !(engine == "deepgram" && Deepgram.hasKey(this)) && !Parakeet.ready(this)) {
            toast("Open Voice Bubble and download the speech model first")
            return
        }
        hideReplies()
        // The app you're typing in decides the style and (if you set one) the language.
        val app = AppDetector.current(this)
        val appLang = Styles.langFor(this, app)?.let { KeyboardLang.resolve(this, it) }
        var lang = appLang ?: if (chosen.englishOnly && myLang == "auto") "en" else myLang
        if (lang != "en" && lang != "auto" && chosen.englishOnly && engine in listOf("whisper", "live")) {
            // English-only model, but this app is set to another language: use an all-languages model if you have one.
            val alt = Models.all.firstOrNull { !it.englishOnly && Models.isDownloaded(this, it) }
            if (alt != null) chosen = alt
            else { toast("Download an \"all languages\" model to dictate in that language here"); lang = "en" }
        }
        // Translation: into English, Whisper does it on the phone; anything else goes through the AI key.
        val target = prefs.translateTo
        val toEnglish = target.equals("English", true) && !chosen.englishOnly
        val aiTarget = target?.takeIf { !toEnglish && !(it.equals("English", true) && !Ai.hasKey(this)) }
        val s = Session(++sessionToken, app, Styles.categoryOf(app), Styles.forApp(this, app),
            Models.file(this, chosen).path, lang, prefs.extraAccuracy,
            // Your command word first, so Whisper writes it right; then your words and style.
            listOf(prefs.commandWord + ".", Words.prompt(this), Adapt.prompt(this)).filter { it.isNotBlank() }.joinToString(" "),
            toEnglish, aiTarget, prefs.commandWord)
        // No internet, or on a call: the online engines can't be used, so the offline backup (Parakeet) takes over.
        val wantOnline = engine == "google" || engine == "cloud" || engine == "deepgram"
        val spokenLang = appLang ?: myLang
        val backupNeeded = wantOnline && (!net || (call && engine == "google"))
        if (engine == "parakeet" || backupNeeded) {
            if (Parakeet.ready(this) && Parakeet.supports(spokenLang)) {
                s.parakeet = true
                s.cloudLang = spokenLang
                if (backupNeeded) toast(if (!net) "No internet: using Parakeet (offline)" else "On a call: using Parakeet")
            } else if (backupNeeded && !java.io.File(s.modelPath).exists()) {
                toast(if (!net) "No internet, and no offline model yet: download Parakeet in Speech model" else
                    "On a call, Google speech can't listen: download Parakeet in Speech model for calls")
                return
            } else if (backupNeeded) toast(if (!net) "No internet: using the phone's Whisper model" else "On a call: using the phone's Whisper model")
        }
        // Google engine: Android's own recognizer listens (not our recorder).
        if (!backupNeeded && engine == "google" && GoogleSpeech.available(this)) {
            if (toEnglish && !Ai.hasKey(this)) toast("Translating into English with Google speech needs an AI key: typing as said")
            val gs = Session(s.token, app, s.cat, s.style, s.modelPath, spokenLang, false, s.prompt, false,
                target?.takeIf { Ai.hasKey(this) }, s.word)
            startGoogle(gs, spokenLang)
            return
        }
        // Cloud engine: Whisper on Groq turns the parts into text (more accurate than the phone).
        if (!backupNeeded && engine == "cloud" && Cloud.hasKey(this)) {
            s.cloud = true
            // Mixing Hebrew and English: let Whisper hear both instead of forcing one language.
            s.cloudLang = if (mega && Mega.mixingNow()) "auto" else spokenLang
            s.cloudToEnglish = target.equals("English", true)
        }
        // Deepgram: stream the audio, the words come back while you talk.
        if (!backupNeeded && engine == "deepgram" && Deepgram.hasKey(this)) {
            Deepgram.keyterms = (listOf(prefs.commandWord) + Words.dictionary(this).take(20) + Adapt.fixes(this).map { it.write }.take(20)).distinct()
            val d = Deepgram.Stream(Deepgram.key(this), spokenLang) { t -> main.post { if (s.token == sessionToken) typeLive(s, t) } }
            runCatching { d.start() }.onSuccess { s.deepgram = d; s.whisperFinal = false; s.cloudLang = spokenLang }
            // Mega Best: Groq hears the same recording too, and the better text wins.
            s.doubleCheck = mega && (with(Mega) { megaBest } || ((Mega.noisyNow() || quiet) && with(Mega) { doubleCheckInNoise })) && Mega.canDoubleCheck(this)
        }
        // Live engine: English, no on-phone translation (Whisper does that), model downloaded and loaded.
        // Live engine: English (anything unless this app is set to another language), no on-phone translation.
        if (engine == "live" && (appLang == null || appLang == "en") && !toEnglish) {
            val lm = Live.byId(prefs.liveModelId)
            when {
                !Live.isDownloaded(this, lm) -> { prefs.liveStatus = "model not downloaded"; toast("Live model not downloaded: using Whisper") }
                Live.ensureLoaded(this, lm) -> {
                    s.live = Live.start()
                    prefs.liveStatus = if (s.live != null) "ok" else "couldn't open a stream"
                    if (s.live != null && !liveAnnounced) { liveAnnounced = true; toast("Live engine on ✓") }
                }
                else -> {
                    prefs.liveStatus = Live.lastError ?: "unknown problem"
                    toast("Live engine couldn't start (${Live.lastError ?: "unknown"}): using Whisper")
                }
            }
            s.whisperFinal = s.live == null || prefs.liveFinalWhisper
        }
        s.limit = Limit.forApp(this, app)
        if (Memory.isOn(this)) s.chatTitle = runCatching { InsertService.instance?.chatTitle() }.getOrNull()
        s.engineUsed = when { s.deepgram != null -> "deepgram"; s.cloud -> "cloud"; s.parakeet -> "parakeet"; s.live != null -> "live"; else -> "whisper" }
        try {
            recorder.onMaxReached = { main.post { if (recorder.isRecording) finishRecording() } }
            recorder.start(prefs.quietVoice, prefs.quietAuto)
            whisperTold = quiet
        } catch (e: Exception) {
            s.live?.cancel()
            toast("Can't use the microphone. Open Voice Bubble and press Start again")
            return
        }
        session = s
        buzz(30)
        if (!quiet) Sounds.start(prefs.sound)
        setState(BubbleView.State.RECORDING)
        main.post(ticker)
        main.postDelayed(chunker, if (s.deepgram != null) 100 else if (s.live != null) 150 else 1000)
    }

    private fun startGoogle(s: Session, lang: String) {
        s.limit = Limit.forApp(this, s.app)
        s.whisperFinal = false
        s.engineUsed = "google"
        val g = GoogleSpeech(this, lang, listOf(prefs.commandWord) + Words.dictionary(this).take(20) + Adapt.fixes(this).map { it.write }.take(20),
            onText = { t -> if (s.token == sessionToken && googleOn) typeLive(s, t) },
            onLevel = { googleLevel = it })
        s.google = g
        session = s
        googleOn = true
        if (prefs.quietVoice && prefs.engine == "google" && !quietGoogleTold) { quietGoogleTold = true; toast("Quiet voice can't boost Google. Mega or Groq hears soft speech better") }
        googleStart = System.currentTimeMillis()
        try { g.start() } catch (e: Exception) {
            googleOn = false; session = null
            toast("Google speech couldn't start: ${e.message}")
            return
        }
        buzz(30)
        if (!prefs.quietVoice) Sounds.start(prefs.sound)
        setState(BubbleView.State.RECORDING)
        main.post(ticker)
    }

    /** You tapped stop with the Google engine: its last words, then the usual steps. */
    private fun finishGoogle(s: Session) {
        val g = s.google ?: return
        buzz(30)
        if (!prefs.quietVoice) Sounds.stop(prefs.sound)
        cancelled = false
        working = true
        googleOn = false
        setState(BubbleView.State.WORKING)
        val seconds = (System.currentTimeMillis() - googleStart) / 1000f
        val caps = prefs.capsLock
        g.stop { text, err ->
            main.post {
                s.google = null
                if (s.token != sessionToken) return@post
                val said = clean(text).takeIf { it.isNotEmpty() }
                if (said == null) {
                    endSession(); working = false; setState(BubbleView.State.IDLE)
                    // Google may have missed a whisper (its sound can't be boosted): Mega uses another engine next time.
                    if (err == null && prefs.engine == "mega" && prefs.quietAuto) { Quiet.noteSoft(true); toast("Didn't hear you. Try again: I'll listen closer") }
                    else toast(err?.let { "Google speech: $it" } ?: "Didn't hear anything")
                    return@post
                }
                worker.execute { if (s.token == sessionToken) afterSpeech(s, said, false, seconds, caps) }
            }
        }
    }

    /**
     * While you talk: at each pause, the part said so far goes off to be turned into text, so when you
     * tap stop only the last bit is left. Very long stretches without a pause are cut at the quietest moment.
     */
    private val chunker = object : Runnable {
        override fun run() {
            val s = session ?: return
            if (!recorder.isRecording) return
            // Nothing at all after 3 seconds: the mic is covered, or another app has it.
            if (!s.micWarned && recorder.seconds >= 3) {
                s.micWarned = true
                if (recorder.rawPeak < 0.0012f)
                    toast("Can't hear you: is the microphone covered, or used by another app?")
            }
            s.deepgram?.let { d ->
                val total = recorder.sampleCount
                if (total > s.fed && !(recorder.unsure && total < Recorder.RATE * 4)) { d.feed(recorder.copy(s.fed, total)); s.fed = total }
                main.postDelayed(this, 100)
                return
            }
            s.live?.let { live ->
                // Live: hand over the new audio; the words appear as it goes.
                val total = recorder.sampleCount
                if (total > s.fed) {
                    val chunk = recorder.copy(s.fed, total)
                    s.fed = total
                    liveWorker.execute {
                        if (s.token != sessionToken) return@execute
                        val text = live.feed(chunk)
                        main.post { if (s.token == sessionToken) typeLive(s, text) }
                    }
                }
                if (!s.whisperFinal) { main.postDelayed(this, 150); return }
            }
            val total = recorder.sampleCount
            // Cut at pauses often, so when you stop only a little is left to turn into text.
            // Cloud: few, long parts (each is a request, and the free plan counts them).
            if (total - s.cutAt > Recorder.RATE * (if (s.cloud) 20 else 2)) {
                val seg = recorder.copy(s.cutAt, total)
                var cut = Audio.findCut(seg, minSpeechSec = if (s.cloud) 18.0 else 1.4, minPauseSec = if (s.cloud) 0.4 else 0.25)
                if (cut < 0 && seg.size > Recorder.RATE * 26) cut = quietestCut(seg)
                if (cut > 0) {
                    s.cutAt += cut
                    transcribePart(s, seg.copyOf(cut))
                }
            }
            main.postDelayed(this, if (s.live != null) 150 else 400)
        }
    }

    /** Was anything said? Soft speech counts too, as long as it stands out from the room. */
    private fun heard(audio: FloatArray) =
        if (prefs.quietVoice || recorder.whispering || recorder.rawPeak < 0.02f) Quiet.hasSoftSpeech(audio) else hasSpeech(audio)

    /** The quietest 100 ms between 15 and 26 seconds in. */
    private fun quietestCut(seg: FloatArray): Int {
        val rms = Audio.frameRms(seg)
        val from = 150.coerceAtMost(rms.size - 1)
        val to = 260.coerceAtMost(rms.size - 1)
        var best = from
        for (f in from..to) if (rms[f] < rms[best]) best = f
        return best * Audio.FRAME + Audio.FRAME / 2
    }

    /** Turns one part into text in the background (parts run one after another, in order). */
    private fun transcribePart(s: Session, audio: FloatArray) {
        val idx = synchronized(s) { s.parts.add(null); s.parts.size - 1 }
        worker.execute {
            if (s.token != sessionToken) return@execute
            val trimmed = Mega.louder(Audio.trimSilence(audio))
            // The part before helps Whisper carry on the sentence correctly.
            val prev = synchronized(s) { s.parts.take(idx).filterNotNull().lastOrNull().orEmpty() }.takeLast(200)
            val prompt = (s.prompt + " " + prev).trim()
            val whisperLocal = { runCatching { Whisper.transcribe(s.modelPath, trimmed, s.lang, prompt, s.extra, s.toEnglish) }.getOrNull() }
            val txt = if (!heard(audio)) "" else if (s.cloud) {
                try { Cloud.transcribe(this, trimmed, s.cloudLang, prompt, s.cloudToEnglish) } catch (e: Cloud.Failure) {
                    if (e.message?.contains("limit") == true) Mega.rest(this, "cloud", 1.0)
                    if (e.message?.contains("key") == true) Mega.rest(this, "cloud", 6.0)
                    // Can't reach Groq: Parakeet (offline), else the phone's Whisper model.
                    val p = Parakeet.ready(this) && Parakeet.supports(s.cloudLang)
                    val local = java.io.File(s.modelPath).exists()
                    main.post { toast("Cloud: ${e.message}" + if (p) ". Used Parakeet" else if (local) ". Used the phone model" else "") }
                    (if (p) Parakeet.transcribe(this, trimmed) else null) ?: if (local) whisperLocal() else null
                }
            } else if (s.parakeet) {
                Parakeet.transcribe(this, trimmed) ?: if (java.io.File(s.modelPath).exists()) whisperLocal() else null
            } else runCatching {
                Whisper.transcribe(s.modelPath, trimmed, s.lang, prompt, s.extra, s.toEnglish)
            }.getOrNull()
            synchronized(s) {
                if (txt == null) s.failed = true
                s.parts[idx] = txt?.let { clean(it) } ?: ""
            }
            main.post {
                if (s.token != sessionToken) return@post
                if (s.live == null) showLive(s)
                pretranslate(s, synchronized(s) { s.parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" ") })
            }
        }
    }

    private fun finishRecording() {
        val s = session
        if (s?.google != null) { finishGoogle(s); return }
        main.removeCallbacks(chunker)
        val audio = recorder.stop()
        buzz(30)
        if (!prefs.quietVoice && !recorder.whispering) Sounds.stop(prefs.sound)
        if (s == null || !heard(audio)) {
            endSession()
            setState(BubbleView.State.IDLE)
            toast("Didn't hear anything")
            return
        }
        cancelled = false
        working = true
        setState(BubbleView.State.WORKING)
        // Smart Mega: how the room sounded.
        val room = Mega.room(audio)
        Mega.noteRoom(room)
        s.noisy = room?.noisy == true
        // You whispered: the next recordings expect it, until you talk normally again.
        Quiet.noteSoft(prefs.quietAuto && recorder.whispering)
        if (s.deepgram != null && recorder.whispering && prefs.engine == "mega" && with(Mega) { doubleCheckInNoise } && Mega.canDoubleCheck(this)) s.doubleCheck = true
        if (s.deepgram != null && !s.doubleCheck && s.noisy && prefs.engine == "mega" && with(Mega) { doubleCheckInNoise } && Mega.canDoubleCheck(this)) {
            s.doubleCheck = true; toast("Noisy here: double-checking with Groq")
        }
        val caps = prefs.capsLock
        val seconds = audio.size / Recorder.RATE.toFloat()
        val live = s.live
        if (s.whisperFinal && s.cutAt < audio.size) transcribePart(s, audio.copyOfRange(s.cutAt, audio.size))
        // Runs after every part is done (one worker, in order).
        worker.execute {
            if (s.token != sessionToken) return@execute
            val said: String?
            val failed: Boolean
            // Live's draft (finished off with the last bit of audio).
            val liveText = live?.let { l ->
                if (audio.size > s.fed) l.feed(audio.copyOfRange(s.fed, audio.size))
                clean(l.finish()).takeIf { it.isNotEmpty() }
            }
            val dg = s.deepgram
            if (dg != null) {
                if (audio.size > s.fed) dg.feed(audio.copyOfRange(s.fed, audio.size))
                // Mega Best: Groq works on the same recording at the same time.
                val trimmedAll = Mega.louder(Audio.trimSilence(audio))
                val groqJob = if (s.doubleCheck && trimmedAll.size < Recorder.RATE * 600) java.util.concurrent.FutureTask {
                    try { Cloud.transcribe(this, trimmedAll, s.cloudLang, s.prompt) } catch (e: Cloud.Failure) {
                        if (e.message?.contains("limit") == true) Mega.rest(this, "cloud", 1.0); null
                    }
                }.also { Thread(it).start() } else null
                var streamed = dg.finish()?.let { clean(it) }?.takeIf { it.isNotEmpty() }
                if (streamed == null) Mega.failed(this, "deepgram", s.noisy)
                dg.error?.let { e ->
                    when {
                        "credit" in e || "key" in e -> Mega.rest(this, "deepgram", 6.0)
                        "language" in e -> Mega.deepgramBadLang(this, s.cloudLang)
                    }
                }
                if (groqJob != null) {
                    val groq = runCatching { groqJob.get(8, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()?.let { clean(it) }
                    streamed = Mega.choose(this, streamed, groq)?.takeIf { it.isNotEmpty() }
                }
                // Streaming didn't work: the whole recording to Deepgram at once, else Parakeet, else the phone model.
                said = streamed ?: Deepgram.transcribe(this, trimmedAll, s.cloudLang)?.let { clean(it) }?.takeIf { it.isNotEmpty() }
                    ?: (if (Parakeet.ready(this)) Parakeet.transcribe(this, trimmedAll) else null)?.let { clean(it) }?.takeIf { it.isNotEmpty() }
                    ?: (if (java.io.File(s.modelPath).exists()) runCatching { Whisper.transcribe(s.modelPath, trimmedAll, s.lang, s.prompt, s.extra, s.toEnglish) }.getOrNull() else null)?.let { clean(it) }
                if (streamed == null) dg.error?.let { e -> main.post { toast("Deepgram: $e") } }
                failed = said == null
            } else if (s.whisperFinal) {
                // Whisper's text is the final one (more accurate); Live's draft only if Whisper got nothing.
                val parts = synchronized(s) { s.parts.map { it.orEmpty() } }
                val whisper = parts.filter { it.isNotBlank() }.joinToString(" ").trim().takeIf { it.isNotEmpty() }
                // Whisper lost words or wrote nonsense, but Live heard them: Live's text is the better one.
                said = if (whisper == null || (liveText != null && (looksBroken(whisper) ||
                        letterCount(whisper) < letterCount(liveText) * 0.6))) liveText ?: whisper else whisper
                failed = said == null && synchronized(s) { s.failed }
            } else {
                said = liveText
                failed = false
            }
            afterSpeech(s, said, failed, seconds, caps)
        }
    }

    /**
     * After the words are in, the same for every engine: commands, your dictionary and style, AI fixes, character,
     * translation, Roblox and the length limit, then typed in. Runs on the worker.
     */
    private fun afterSpeech(s: Session, said: String?, failed: Boolean, seconds: Float, caps: Boolean) {
        if (said != null) Adapt.observe(this, said)
        // Just "scratch that" on its own: take back the last dictation.
        val split = said?.let { if (Commands.isScratch(it)) Commands.Split("", Commands.Cmd.Undo) else Commands.split(it, s.word) }
        if (split != null) {
            // Text said before the command gets the usual treatment first.
            val before = split.before.takeIf { it.isNotEmpty() }?.let { process(it, s.style, s.cat) }
            main.post {
                if (s.token != sessionToken) return@post
                endSession()
                working = false
                setState(BubbleView.State.IDLE)
                val cmd = split.cmd
                CommandLibrary.note(this, cmd)
                if (s.typed) InsertService.instance?.undo()   // the command words were typed while talking
                when {
                    before == null -> runCommand(cmd)
                    // "…text…, out of context, make this longer": rewrite what you just said, then type it.
                    cmd is Commands.Cmd.Rewrite -> rewrite(cmd.instruction, before, s.limit)
                    // "…text…, out of context, correction, author": fixed before it's typed.
                    cmd is Commands.Cmd.Correct -> correct(cmd.what, before, s.limit)
                    cmd is Commands.Cmd.Custom -> CustomCommands.find(this, cmd.phrase)?.let { runCustom(it, before, s.limit) } ?: deliver(before, s.limit)
                    // "…text…, out of context, short": that length from now on, starting with this text.
                    cmd is Commands.Cmd.Length && Ai.hasKey(this) && (cmd.length.isNotEmpty() || prefs.persona != null) -> {
                        runCommand(cmd)
                        val p = prefs.persona
                        rewrite(if (p != null) "Make me sound like $p" else "Keep what I said, in my own voice", before, s.limit)
                    }
                    else -> { deliver(before, s.limit); Stats.record(this, before, seconds, s.app); runCommand(cmd) }
                }
            }
            return
        }
        // One of your commands set to work on its own (no command word): the whole dictation is its phrase.
        said?.let { CustomCommands.findBare(this, it) }?.let { cc ->
            main.post {
                if (s.token != sessionToken) return@post
                endSession(); working = false; setState(BubbleView.State.IDLE)
                if (s.typed) InsertService.instance?.undo()
                CommandLibrary.note(this, Commands.Cmd.Custom(cc.phrase))
                runCustom(cc, null, s.limit)
            }
            return
        }
        // Gaming callouts: the whole thing you said is one of your shortcuts → typed right away, no AI steps.
        said?.let { Words.exactShortcut(this, it) }?.let { out ->
            Mega.noteSpeech(said!!, seconds); Mega.noteLength(this, s.app, said)
            main.post {
                if (s.token != sessionToken) return@post
                endSession(); working = false; setState(BubbleView.State.IDLE)
                deliverFinal(s, out); Stats.record(this, out, seconds, s.app)
            }
            return
        }
        said?.let { Mega.noteSpeech(it, seconds); Mega.noteLength(this, s.app, it) }
        var text = said?.let { process(it, s.style, s.cat) }
        var problem: String? = null
        // "Talk like …" mode: every dictation rewritten in that voice.
        val persona = if (s.plainOnly) null else prefs.persona
        // AI fixes misheard words (not needed when the AI rewrites or translates it anyway).
        if (text != null && prefs.aiFix && persona == null && s.aiTarget == null && Ai.hasKey(this) &&
            text.split(" ").size >= 3) {
            text = runCatching { Ai.fixMistakes(this, text!!, Words.prompt(this).trimEnd('.')) }.getOrDefault(text)
        }
        s.plain = text
        if (text != null && Royal.wanted(persona) && !Characters.isMix(persona!!) && (prefs.instantRoyal || !Ai.hasKey(this))) {
            text = Royal.apply(text, prefs.charIntensity)   // instant, no AI
        } else if (text != null && Instant.has(persona) && !Characters.isMix(persona!!) && (prefs.instantChars || !Ai.hasKey(this))) {
            text = Instant.apply(persona!!, text, prefs.charIntensity) ?: text   // instant character, no AI
        } else if (text != null && persona != null && Ai.hasKey(this)) {
            text = try { Ai.rewrite(this, text, Royal.instruction(persona, this), s.limit, who = persona) } catch (e: Ai.Failure) {
                // The AI went wrong: the instant version of the character if there is one, else your own words.
                val instant = if (!Characters.isMix(persona)) Instant.apply(persona, text!!, prefs.charIntensity) else null
                problem = if (instant != null) "AI character didn't work this time, used the instant one" else e.message
                instant ?: text
            }
        }
        if (text != null && s.aiTarget != null && !s.plainOnly) {
            text = try { finishTranslation(s, text, usePre = persona == null) } catch (e: Ai.Failure) { problem = e.message; text }
        }
        if (caps) text = text?.uppercase()
        // Roblox: words its filter hides are swapped, and anything too long is shortened into one message.
        if (text != null) text = finishForApp(s.app, text, s.limit)
        main.post {
            if (s.token != sessionToken) return@post
            endSession()
            working = false
            setState(BubbleView.State.IDLE)
            problem?.let { toast("AI step skipped: $it") }
            when {
                failed -> { Mega.failed(this, s.engineUsed, s.noisy); toast("Couldn't turn that into text") }
                text.isNullOrEmpty() -> toast("Didn't catch any words")
                else -> {
                    deliverFinal(s, text!!)
                    Memory.noteDictation(this, s.app, s.chatTitle, text!!)
                    Mega.used(this, s.engineUsed, s.noisy)
                    Stats.record(this, text!!, seconds, s.app)
                }
            }
        }
    }

    /**
     * Translating while you talk, piece by piece (see [PreTranslate]): finished sentences are translated while you
     * say the next ones. Shown next to the bubble, never typed until you stop.
     */
    private fun pretranslate(s: Session, raw: String) {
        val target = s.aiTarget ?: return
        if (prefs.persona != null || !Ai.hasKey(this) || s.plainOnly) return
        val pre = s.pre ?: PreTranslate(applicationContext, target) {
            main.post { val t = s.pre?.preview().orEmpty(); if (s.token == sessionToken && t.isNotEmpty()) showLiveText("→ $t …") }
        }.also { s.pre = it }
        if (s.preBusy) { s.preWanted = raw; return }
        s.preBusy = true
        aiWorker.execute {
            var next: String? = raw
            while (next != null && s.token == sessionToken) {
                pre.feed(runCatching { process(next!!, s.style, s.cat) }.getOrDefault(next!!))
                next = s.preWanted?.takeIf { it != next }
                s.preWanted = null
            }
            s.preBusy = false
        }
    }

    /** The final translation: the pieces translated while you talked, plus the last one. */
    private fun finishTranslation(s: Session, text: String, usePre: Boolean): String {
        val target = s.aiTarget!!
        if (usePre) {
            val until = System.currentTimeMillis() + 3000
            while (s.preBusy && System.currentTimeMillis() < until) Thread.sleep(30)
            s.pre?.finish(text)?.let { return it }
        }
        return Ai.translate(this, text, target, s.limit)
    }

    /** Forget the current dictation: anything still being worked on is dropped. */
    private fun endSession() {
        session?.live?.let { l -> worker.execute { l.cancel() } }
        session?.google?.cancel(); googleOn = false
        session?.pre?.close()
        session?.deepgram?.let { d -> if (!working) d.cancel() }
        session = null
        sessionToken++
        hideLive()
    }

    // ----- live text next to the bubble -----

    /** Live engine: put the words so far straight into the text box (autotype), or in the live box. */
    private fun typeLive(s: Session, raw: String) {
        // Emoji, your dictionary and word packs right away, not only when you stop.
        fun shape(r: String) = runCatching {
            var t = r
            if (Features.isOn(this, Commands.Feature.EMOJI)) t = TextTools.emoji(t)
            Words.apply(this, t, capitalize = s.style != Styles.Style.VERY_CASUAL && s.style != Styles.Style.GEN_Z)
        }.getOrDefault(r)
        val text = shape(raw)
        // The words the engine is sure of (the rest is shown in grey: it may still change).
        val settledRaw = s.deepgram?.settled ?: s.google?.settled ?: ""
        val settled = if (settledRaw.isNotEmpty() && raw.startsWith(settledRaw)) shape(settledRaw) else ""
        // Translating: the words aren't typed (they'd be in the wrong language); the translation so far is shown instead.
        if (s.aiTarget != null) {
            if (!s.whisperFinal) pretranslate(s, raw)
            showLiveText(s.pre?.preview()?.takeIf { it.isNotEmpty() }?.let { "→ $it …" } ?: text)
            return
        }
        val svc = InsertService.instance
        if (!prefs.typeWhileTalking || svc == null) { showLiveText(text, settled); return }
        if (text.isBlank()) return
        if (!s.typed) {
            if (svc.insert(text)) s.typed = true else showLiveText(text)
        } else if (!svc.replaceLast(text)) {
            showLiveText(text)   // you moved the cursor or edited: show it here instead
        }
    }

    /** The finished text: swaps out what was typed while you talked, or types it now. */
    private fun deliverFinal(s: Session, text: String) {
        if (s.typed) {
            val (first, rest) = fitToLimit(text, s.limit)
            if (InsertService.instance?.replaceLast(first) == true) {
                lastText = first; buzz(15); showUndo()
                rest?.let { copyRest(it, s.limit) }
                return
            }
        }
        deliver(text, s.limit)
    }

    /** Always one message: anything still too long is shortened to fit (never split into two). */
    private fun fitToLimit(text: String, limit: Int?): Pair<String, String?> =
        if (limit == null || text.length <= limit) text to null else Limit.squeeze(text, limit) to null

    /** Too long for one message: the rest goes on the clipboard for the next one. */
    private fun copyRest(rest: String, limit: Int?) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Voice Bubble", rest))
        toast("Longer than $limit characters: the rest is copied for your next message")
    }

    private fun showLive(s: Session) =
        showLiveText(synchronized(s) { s.parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" ") })

    /** Live text with the part the engine is still unsure of in grey (it may still change). */
    private fun showLiveText(text: String, settled: String) {
        if (!settled.isNotEmpty() || !text.startsWith(settled) || settled.length >= text.length) { showLiveText(text); return }
        showLiveText(text)
        val sp = android.text.SpannableString(liveView?.text ?: return)
        val start = settled.length.coerceAtMost(sp.length)
        val end = text.length.coerceAtMost(sp.length)
        if (end > start) {
            sp.setSpan(android.text.style.ForegroundColorSpan(Color.argb(150, 255, 255, 255)), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(android.text.style.StyleSpan(Typeface.ITALIC), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            liveView?.text = sp
        }
    }

    private fun showLiveText(text: String) {
        if (!prefs.liveText) return
        if (text.isBlank()) return
        val v = liveView ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.START
            setPadding(dpx(14), dpx(10), dpx(14), dpx(10))
            background = GradientDrawable().apply { cornerRadius = dpx(16).toFloat(); setColor(Color.argb(240, 27, 31, 50)) }
        }.also { tv ->
            val dm = resources.displayMetrics
            val p = overlayParams(minOf(dm.widthPixels - dpx(24), dpx(340)), WindowManager.LayoutParams.WRAP_CONTENT)
            runCatching { wm.addView(tv, p) }.onSuccess { liveView = tv }
        }
        v.text = text + if (listening) " …" else ""
        positionLive()
    }

    private fun positionLive() {
        val v = liveView ?: return
        val p = v.layoutParams as? WindowManager.LayoutParams ?: return
        val dm = resources.displayMetrics
        p.x = (lp.x + size / 2 - p.width / 2).coerceIn(dpx(12), maxOf(dpx(12), dm.widthPixels - p.width - dpx(12)))
        val h = if (v.height > 0) v.height else dpx(70)
        p.y = if (lp.y > h + dpx(16)) lp.y - h - dpx(10) else lp.y + size + dpx(10)
        runCatching { wm.updateViewLayout(v, p) }
    }

    private fun hideLive() {
        liveView?.let { runCatching { wm.removeView(it) } }
        liveView = null
    }

    // ----- Learning how you speak, quietly (no "add to dictionary?" pop-up) -----

    /**
     * You fixed words it typed ([heard] → [meant]). Learned without asking: a correction you said out loud
     * ([sure], "correction, …") at once; one you made by hand the second time you make the same fix, so a typo
     * you fixed for another reason isn't learned.
     */
    fun offerWord(heard: String, meant: String, sure: Boolean = false) {
        val seen = getSharedPreferences("learn", MODE_PRIVATE)
        val key = "fix_" + heard.lowercase() + "→" + meant
        val times = seen.getInt(key, 0) + 1
        seen.edit().putInt(key, times).apply()
        if (!sure && times < 2) return
        if (Adapt.fixes(this).any { it.say.equals(heard, true) && it.write == meant }) return
        if (meant.split(' ').size <= 2 && Words.dictionary(this).none { it == meant })
            Words.saveDictionary(this, Words.dictionary(this) + meant)
        Adapt.addFix(this, heard, meant)
    }

    /** Voice commands, emoji, fillers, numbers → style → your dictionary and shortcuts. */
    private fun process(said: String, style: Styles.Style, cat: Styles.Category): String {
        var t = said
        if (Features.isOn(this, Commands.Feature.COMMANDS)) t = TextTools.voiceCommands(t)
        if (Features.isOn(this, Commands.Feature.EMOJI)) t = TextTools.emoji(t)
        if (Features.isOn(this, Commands.Feature.FILLER)) t = TextTools.removeFillers(t)
        if (Features.isOn(this, Commands.Feature.NUMBERS)) t = TextTools.numbersAndDates(t)
        t = Styles.apply(t, style, cat)
        return Words.apply(this, t, capitalize = style != Styles.Style.VERY_CASUAL && style != Styles.Style.GEN_Z)
    }

    /** Types it into the selected text box; otherwise puts it on the clipboard. */
    private fun deliver(full: String, limit: Int? = null) {
        val (text, rest) = fitToLimit(full, limit)
        lastText = text
        val typed = InsertService.instance?.let { runCatching { it.insert(text) }.getOrDefault(false) } ?: false
        if (typed) {
            buzz(15)
            showUndo()
            // Typed the part that fits; the rest goes on the clipboard for the next message.
            rest?.let { copyRest(it, limit) }
            return
        }
        copyOut(text)
        if (rest != null) {
            toast("First $limit characters copied. The rest is in Recent on the Home screen")
            return
        }
        toast(when {
            !BuildConfig.AUTOTYPE -> "Copied: tap it in your keyboard's bar, or long-press → Paste"
            InsertService.isOn -> "No text box selected. Copied: long-press a text box → Paste"
            else -> "Copied: long-press a text box → Paste"
        })
    }

    private fun copyOut(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Voice Bubble", text))
        buzz(15)
    }

    // ---------------- "out of context, …" commands ----------------

    private fun runCommand(cmd: Commands.Cmd) {
        buzz(20)
        when (cmd) {
            is Commands.Cmd.Toggle -> {
                Features.set(this, cmd.feature, cmd.on)
                refreshLook()
                updateBubble()
                toast("${cmd.feature.title} ${if (cmd.on) "on ✓" else "off"}")
            }
            is Commands.Cmd.Translate -> {
                val lang = cmd.language?.split(' ')?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
                prefs.translateTo = lang
                toast(when {
                    lang == null -> "Translation off"
                    lang.equals("English", true) -> "Translating everything into English"
                    !Ai.hasKey(this) -> "Translating into $lang needs an AI key (Settings → AI)"
                    else -> "Translating everything into $lang"
                })
            }
            Commands.Cmd.Undo -> {
                Mega.corrected(this)
                if (InsertService.instance?.undo() == true) toast("Undone")
                else toast(if (BuildConfig.AUTOTYPE) "Nothing to undo" else "Undo needs the autotype version")
            }
            is Commands.Cmd.Rewrite -> rewrite(cmd.instruction)
            is Commands.Cmd.Reply -> reply(cmd.instruction)
            is Commands.Cmd.Summarize -> summarize(cmd.instruction)
            is Commands.Cmd.RoyalMode -> {
                prefs.persona = Royal.NAME
                cmd.instant?.let { prefs.instantRoyal = it }
                refreshLook()
                toast(when {
                    prefs.instantRoyal -> "Royal English on (instant): \"${prefs.commandWord}, talk normally\" to stop"
                    !Ai.hasKey(this) -> "AI Royal English needs an AI key, so it's the instant one for now"
                    else -> "AI Royal English on: \"${prefs.commandWord}, talk normally\" to stop"
                })
            }
            is Commands.Cmd.Persona -> {
                prefs.persona = cmd.who
                refreshLook()
                toast(when {
                    cmd.who == null -> "Back to your normal voice"
                    !Ai.hasKey(this) -> "Talking like ${cmd.who} needs an AI key (Settings → AI)"
                    else -> "Talking like ${cmd.who} until you say \"${prefs.commandWord}, talk normally\""
                })
            }
            is Commands.Cmd.Length -> {
                prefs.aiLength = cmd.length
                toast(when {
                    cmd.length.isEmpty() -> "AI text: as long as you said it"
                    !Ai.hasKey(this) -> "${Ai.lengthName(cmd.length)} AI text needs an AI key (Settings → AI)"
                    else -> "AI text: ${Ai.lengthName(cmd.length).lowercase()} from now on"
                })
            }
            is Commands.Cmd.Correct -> { Mega.corrected(this); correct(cmd.what) }
            Commands.Cmd.Help -> showSummary(CommandLibrary.quickHelp(this))
            is Commands.Cmd.Custom -> CustomCommands.find(this, cmd.phrase)?.let { runCustom(it, null, null) }
            is Commands.Cmd.Remember -> {
                if (!Memory.isOn(this)) toast("Turn on Conversation Memory first (Settings → Memory & privacy)")
                else if (cmd.fact.isBlank()) toast("Say what to remember")
                else { Memory.remember(this, cmd.fact); toast("I'll remember: ${cmd.fact.take(60)}") }
            }
            is Commands.Cmd.Forget -> when (cmd.scope) {
                "chat" -> { val app = AppDetector.current(this); Memory.forgetChat(app, runCatching { InsertService.instance?.chatTitle() }.getOrNull()); toast("Forgot this chat") }
                "all" -> { Memory.forgetAll(this); toast("Forgot everything") }
                else -> toast(Memory.forgetLastFact(this)?.let { "Forgot: ${it.take(60)}" } ?: "Nothing to forget")
            }
            is Commands.Cmd.Recall -> recall(cmd.topic)
            is Commands.Cmd.Mode -> {
                val m = cmd.name?.let { Modes.find(this, it) }
                if (cmd.on && m != null) { Modes.activate(this, m); toast("${m.icon} ${m.name} on") }
                else { Modes.deactivate(this); toast("Mode off: your normal settings") }
                refreshLook(); updateBubble()
            }
            is Commands.Cmd.Unknown -> toast("Didn't get that command: \"${cmd.said.take(40)}\"")
        }
    }

    /**
     * A correction taught us something: the words that changed ("Go Joe" → "Gojo", 1 to 3 words) are learned quietly.
     */
    private fun learnFrom(before: String, after: String) {
        val a = before.split(Regex("\\s+")); val b = after.split(Regex("\\s+"))
        var i = 0
        while (i < a.size && i < b.size && a[i] == b[i]) i++
        var ea = a.size - 1; var eb = b.size - 1
        while (ea >= i && eb >= i && a[ea] == b[eb]) { ea--; eb-- }
        if (ea < i || eb < i) return
        val heard = a.subList(i, ea + 1).joinToString(" ").trim(',', '.', '!', '?')
        val meant = b.subList(i, eb + 1).joinToString(" ").trim(',', '.', '!', '?')
        if (heard.isEmpty() || meant.isEmpty() || heard.equals(meant, true)) return
        if (ea - i + 1 > 3 || eb - i + 1 > 3) return   // a whole rewrite, not one misheard word
        offerWord(heard, meant, sure = true)
    }

    /** Runs one of your own commands, action by action. [fresh] = text you said before it (typed or changed by it). */
    private fun runCustom(cmd: CustomCommands.Cmd, fresh: String?, limit: Int?) {
        var pending = fresh
        for (a in cmd.actions) {
            when (a.kind) {
                "type" -> { pending?.let { deliver(it, limit) }; pending = null; deliver(a.value, limit) }
                "ai" -> { rewrite(a.value, pending, limit ?: Limit.forApp(this, AppDetector.current(this))); pending = null }
                "reply" -> reply(a.value)
                "translate" -> prefs.translateTo = a.value.trim().ifEmpty { null }
                "persona" -> prefs.persona = a.value.trim().ifEmpty { null }
                "mode" -> {
                    val m = a.value.trim().takeIf { it.isNotEmpty() }?.let { Modes.find(this, it) }
                    if (m != null) Modes.activate(this, m) else Modes.deactivate(this)
                }
                "feature" -> a.value.split(':').let { p ->
                    Commands.Feature.values().firstOrNull { it.name == p[0] }?.let { f -> Features.set(this, f, p.getOrNull(1) == "1") }
                }
                "open" -> packageManager.getLaunchIntentForPackage(a.value.substringBefore('|'))?.let {
                    runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
        }
        pending?.let { deliver(it, limit) }
        refreshLook(); updateBubble()
        toast("✓ ${cmd.phrase}")
    }

    /** "what did I say about …": from your own dictations in this chat (Conversation Memory). */
    private fun recall(topic: String) {
        if (!Memory.isOn(this)) { toast("Turn on Conversation Memory first (Settings → Memory & privacy)"); return }
        val app = AppDetector.current(this)
        val title = runCatching { InsertService.instance?.chatTitle() }.getOrNull()
        val mine = Memory.mine(this, app, title)
        if (mine.isEmpty()) { toast("Nothing remembered in this chat yet"); return }
        if (!Ai.hasKey(this)) {
            val words = topic.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
            val hits = mine.filter { m -> words.isEmpty() || words.any { m.lowercase().contains(it) } }
            showSummary(if (hits.isEmpty()) "Nothing about \"$topic\" in this chat." else hits.joinToString("\n\n") { "• $it" })
            return
        }
        aiJob({ Ai.recall(this, mine, topic) }) { out -> showSummary(out) }
    }

    /** What Conversation Memory knows for this chat, added to AI requests ("" when off). */
    private fun memoryContext(): String {
        if (!Memory.isOn(this)) return ""
        val app = AppDetector.current(this)
        val title = runCatching { InsertService.instance?.chatTitle() }.getOrNull()
        val ctx = Memory.contextFor(this, app, title)
        return (if (ctx.isNotEmpty()) "\n\nEarlier in this chat (from memory):\n$ctx" else "") + Memory.factsNote(this)
    }

    /** "what can I say?": the command library. */
    private fun openCommands() {
        runCatching { startActivity(Intent(this, CommandsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { toast("Open Voice Bubble → Commands") }
    }

    /** "out of context, correction, author (like the author of a book)": fixes the misheard word in the last text. */
    private fun correct(what: String, fresh: String? = null, limit: Int? = null) {
        val text = fresh ?: lastText ?: run { toast("Dictate something first, then say the correction"); return }
        // Without AI: "X not Y" / "Y instead of X" / "X to Y" swap the word.
        val simple = Regex("(?i)^(.+?)\\s+(?:not|instead of)\\s+(.+)$").find(what)?.let { m -> m.groupValues[2].trim() to m.groupValues[1].trim() }
            ?: Regex("(?i)^(.+?)\\s+(?:to|into|should be|with)\\s+(.+)$").find(what)?.let { m -> m.groupValues[1].trim() to m.groupValues[2].trim() }
        val swapped = simple?.let { (wrong, right) ->
            Regex("(?i)\\b" + Regex.escape(wrong) + "\\b").takeIf { it.containsMatchIn(text) }?.replace(text, right)
        }
        fun apply(out: String) {
            learnFrom(text, out)
            if (fresh != null) { deliver(out, limit); return }
            lastText = out
            if (InsertService.instance?.replaceLast(out) == true) { buzz(15); toast("Corrected ✓"); showUndo() }
            else { copyOut(out); toast("Corrected text copied: paste it over the old one") }
        }
        if (swapped != null) { apply(swapped); return }
        if (!Ai.hasKey(this)) {
            toast("Say it as \"correction, author not offer\" (or add an AI key for smarter corrections)")
            fresh?.let { deliver(it, limit) }
            return
        }
        aiJob({
            val out = Ai.correctMisheard(this, text, what)
            // Only a word or two may change.
            val a = text.split(Regex("\\s+")); val b = out.split(Regex("\\s+"))
            if (out.isBlank() || Math.abs(a.size - b.size) > 3) throw Ai.Failure("the AI changed too much, so nothing was changed")
            out
        }, onFail = { fresh?.let { deliver(it, limit) } }) { out -> apply(out) }
    }

    /** "rewrite, make this more polite": the AI rewrites your last dictation and swaps it in. */
    /**
     * "rewrite, make this more polite". With [fresh] text (said in the same breath) it rewrites that and
     * types the result; otherwise it rewrites your last dictation and swaps it in.
     */
    private fun rewrite(instruction: String, fresh: String? = null, limit: Int? = Limit.forApp(this, AppDetector.current(this))) {
        val text = fresh ?: lastText ?: run { toast("Dictate something first, then ask to rewrite it"); return }
        // Royal English can be done instantly on the phone.
        if (Royal.wanted(instruction) && (prefs.instantRoyal || !Ai.hasKey(this))) {
            val out = Royal.apply(text, prefs.charIntensity)
            if (fresh != null) deliver(out)
            else if (InsertService.instance?.replaceLast(out) == true) { lastText = out; buzz(15); showUndo() }
            else { lastText = out; copyOut(out); toast("Copied: paste it over the old one") }
            return
        }
        // Instant characters, no AI ("make me sound like Spamton" with no key, or instant characters on).
        val who = Regex("(?i)^make me sound like\\s+(.+)$").find(instruction.trim())?.groupValues?.get(1)
        if (who != null && Instant.has(who) && !Characters.isMix(who) && (prefs.instantChars || !Ai.hasKey(this))) {
            val out = Instant.apply(who, text, prefs.charIntensity) ?: text
            if (fresh != null) deliver(out, limit)
            else if (InsertService.instance?.replaceLast(out) == true) { lastText = out; buzz(15); showUndo() }
            else { lastText = out; copyOut(out); toast("Copied: paste it over the old one") }
            return
        }
        if (!Ai.hasKey(this)) {
            toast("Rewriting needs an AI key (Settings → AI)")
            fresh?.let { deliver(it) }   // don't lose what you said
            return
        }
        // "…like I said earlier": the chat's memory helps (only plain rewrites, never characters).
        val mem = if (who == null && Regex("(?i)\\b(earlier|before|previous|we (?:talked|discussed)|i said|that person|them|him|her)\\b").containsMatchIn(instruction)) memoryContext() else ""
        aiJob({ Ai.rewrite(this, text, instructionFor(instruction) + mem, limit, who = who) }, onFail = { fresh?.let { deliver(it, limit) } }) { out ->
            if (fresh != null) { deliver(out, limit); return@aiJob }
            lastText = out
            if (InsertService.instance?.replaceLast(out) == true) { buzz(15); toast("Rewritten ✓"); showUndo() }
            else { copyOut(out); toast("Rewritten text copied: paste it over the old one") }
        }
    }

    /** "Make me sound like Spamton" gets Spamton's full guide; the royal style its own; anything else as said. */
    private fun instructionFor(instruction: String): String {
        val who = Regex("(?i)^make me sound like\\s+(.+)$").find(instruction.trim())?.groupValues?.get(1)
        if (who != null && (Characters.isMix(who) || Characters.guideFor(who, this) != null)) return Characters.instruction(who, this)
        if (Royal.wanted(instruction)) return Royal.AI
        return instruction
    }

    /**
     * The last step before typing (off the main thread): in Roblox, words its filter would hide are swapped;
     * a message over the app's limit is shortened into ONE message that fits (by the AI when there's a key,
     * otherwise by dropping filler words and cutting at the end of a sentence or word).
     */
    private fun finishForApp(app: String?, text: String, limit: Int?): String {
        // Your dictionary once more, at the very end: the AI steps (characters, fixes, translation) can respell names.
        var t = runCatching { Words.applyDictionary(text, Words.dictionary(this), Words.shortcuts(this)) }.getOrDefault(text)
        if (app == Limit.ROBLOX && prefs.robloxSafe) {
            val r = RobloxSafe.clean(t)
            if (r.changed > 0) main.post { toast("Made it Roblox-safe: ${r.changed} word${if (r.changed == 1) "" else "s"} changed") }
            t = r.text
        }
        if (limit != null && t.length > limit) {
            if (Ai.hasKey(this)) runCatching { Ai.shorten(this, t, limit) }.getOrNull()
                ?.takeIf { it.isNotBlank() && it.length <= limit }?.let { t = it }
            if (t.length > limit) t = Limit.squeeze(t, limit)
            if (app == Limit.ROBLOX && prefs.robloxSafe) t = RobloxSafe.clean(t).text
        }
        return t
    }

    /** "reply": reads the chat on screen and offers 3 replies to tap. */
    private fun reply(instruction: String) {
        val svc = InsertService.instance ?: run {
            toast(if (BuildConfig.AUTOTYPE) "Reply suggestions need \"Type into apps\" on" else "Reply suggestions need the autotype version")
            return
        }
        if (!Ai.hasKey(this)) { toast("Reply suggestions need an AI key (Settings → AI)"); return }
        val screen = svc.screenText()
        if (screen.isBlank()) { toast("Couldn't read this screen"); return }
        val mem = memoryContext()
        if (Memory.isOn(this)) Memory.noteScreen(this, AppDetector.current(this), runCatching { svc.chatTitle() }.getOrNull(), screen)
        aiJob({ Ai.replies(this, screen + mem, instruction).joinToString("\n") }) { out ->
            val options = out.lines().filter { it.isNotBlank() }
            if (options.isEmpty()) toast("No suggestions this time") else showReplies(options)
        }
    }

    /** "summarise": a short summary of the chat on screen, with a Copy button. */
    private fun summarize(instruction: String) {
        val svc = InsertService.instance ?: run {
            toast(if (BuildConfig.AUTOTYPE) "Summaries need \"Type into apps\" on" else "Summaries need the autotype version")
            return
        }
        if (!Ai.hasKey(this)) { toast("Summaries need an AI key (Settings → AI)"); return }
        val screen = svc.screenText()
        if (screen.isBlank()) { toast("Couldn't read this screen"); return }
        val mem = memoryContext()
        if (Memory.isOn(this)) Memory.noteScreen(this, AppDetector.current(this), runCatching { InsertService.instance?.chatTitle() }.getOrNull(), screen)
        aiJob({ Ai.summary(this, screen + mem, instruction) }) { out -> showSummary(out) }
    }

    private fun showSummary(text: String) {
        val c = Popup.themed(this)
        val body = Popup.MaxScroll(c, (resources.displayMetrics.heightPixels * 0.55).toInt())
        body.addView(Ui.text(c, text, 16f, Ui.pal(c).ink, bold = false).apply { setPadding(dpx(4), 0, dpx(4), dpx(4)); setLineSpacing(0f, 1.25f) })
        showPanel(Popup.panel(c, "Summary", body, listOf(
            Popup.action(c, R.drawable.ui_copy, "Copy") { copyOut(text); toast("Copied"); hideReplies() },
            Popup.action(c, R.drawable.ui_x, "Close") { hideReplies() })), atTop = true)
    }

    /** Puts a panel right above the keyboard (or the bubble), growing out of it. [outside] = a tap anywhere else closes it. */
    private fun showPanel(panel: View, outside: Boolean = false, atTop: Boolean = false) {
        hideReplies()
        val dm = resources.displayMetrics
        val w = minOf(dm.widthPixels - dpx(16), dpx(480))
        panel.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val p = overlayParams(w, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            x = (dm.widthPixels - w) / 2
            y = if (atTop) dpx(60) else maxOf(dpx(32), panelBottom() - panel.measuredHeight)
            if (outside) flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        if (outside) panel.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { hideReplies(); true } else false }
        replyPanel = panel
        runCatching { wm.addView(panel, p) }.onFailure { replyPanel = null; return }
        panel.pivotX = (lp.x + size / 2 - p.x).toFloat().coerceIn(0f, w.toFloat())
        panel.pivotY = if (atTop) 0f else panel.measuredHeight.toFloat()
        panel.alpha = 0f; panel.scaleX = 0.7f; panel.scaleY = 0.7f
        // Grows out of the bubble.
        panel.animate().alpha(1f).setDuration(120).start()
        Motion.run(0.7f, 1f, 280, android.view.animation.OvershootInterpolator(1.1f)) { panel.scaleX = it; panel.scaleY = it }
    }

    /** Window y just above the keyboard (or the bubble when no keyboard was seen yet). */
    private fun panelBottom() = (keyboardTop ?: lastKbTop ?: (lp.y + screenOffset)) - dpx(8) - screenOffset

    /** Runs an AI request with the bubble spinning; tap the bubble to cancel. */
    private fun aiJob(work: () -> String, onFail: (() -> Unit)? = null, done: (String) -> Unit) {
        cancelled = false
        working = true
        setState(BubbleView.State.WORKING)
        Thread {
            val result = try { Result.success(work()) } catch (e: Ai.Failure) { Result.failure(e) }
            main.post {
                working = false
                setState(BubbleView.State.IDLE)
                if (cancelled) { cancelled = false; return@post }
                result.onSuccess(done).onFailure { toast(it.message ?: "Something went wrong"); onFail?.invoke() }
            }
        }.start()
    }

    /** Swipe down on the bubble: the quick menu (character, length, model, every switch), in four tabs. */
    private fun showQuickMenu() {
        quickMenuAt = System.currentTimeMillis()
        hideReplies()
        buzz(20)
        val dm = resources.displayMetrics
        // As tall as fits between the top of the screen and the keyboard (title and tabs need about 135 dp).
        val h = (panelBottom() - dpx(40) - dpx(135)).coerceIn(dpx(220), maxOf(dpx(220), (dm.heightPixels * 0.5).toInt()))
        showPanel(QuickMenu(this, h, changed = { msg -> refreshLook(); msg?.let { toast(it) } }, close = { hideReplies() }).view(), outside = true)
    }

    /** Swipe up on the bubble: your quick phrases, one tap to type. */
    private fun showQuickPhrases() {
        quickPhrasesAt = System.currentTimeMillis()
        val list = prefs.quickPhrases
        buzz(20)
        val c = Popup.themed(this)
        val edit = {
            hideReplies()
            runCatching { startActivity(Intent(this, SettingsActivity::class.java).putExtra("edit", "phrases").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            Unit
        }
        // Short phrases sit side by side; a long one takes its own line.
        val flow = Popup.Flow(c)
        list.forEach { o -> flow.addView(Popup.pill(c, o, false) { hideReplies(); deliver(o, Limit.forApp(this, AppDetector.current(this))) }) }
        if (list.isEmpty()) flow.addView(Ui.secondary(c, "Add your first phrase", R.drawable.ui_plus) { edit() })
        val body = Popup.MaxScroll(c, (resources.displayMetrics.heightPixels * 0.35).toInt()).apply { addView(flow) }
        showPanel(Popup.panel(c, "Quick phrases", body, listOf(
            Popup.action(c, R.drawable.ui_edit, "Edit phrases") { edit() },
            Popup.action(c, R.drawable.ui_x, "Close") { hideReplies() })), outside = true)
    }

    private fun showReplies(options: List<String>, title: String = "Pick a reply") {
        val c = Popup.themed(this)
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { i, o ->
            col.addView(Popup.pill(c, o, false) { hideReplies(); deliver(o, Limit.forApp(this, AppDetector.current(this))) }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL; maxLines = 8; setLineSpacing(0f, 1.15f)
            }, Ui.lp(c, if (i == 0) 0 else 8))
        }
        val body = Popup.MaxScroll(c, (resources.displayMetrics.heightPixels * 0.42).toInt()).apply { addView(col) }
        showPanel(Popup.panel(c, title, body, listOf(Popup.action(c, R.drawable.ui_x, "Close") { hideReplies() })))
    }

    private fun hideReplies() {
        val v = replyPanel ?: return
        replyPanel = null
        closing?.let { runCatching { wm.removeView(it) } }
        closing = v
        // Back into the bubble; touches already go through it.
        (v.layoutParams as? WindowManager.LayoutParams)?.let { p ->
            p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm.updateViewLayout(v, p) }
        }
        Motion.run(1f, 0f, 130, android.view.animation.AccelerateInterpolator(), end = {
            main.post { if (closing === v) { runCatching { wm.removeView(v) }; closing = null } }
        }) { v.alpha = it; v.scaleX = 0.8f + 0.2f * it; v.scaleY = v.scaleX }
    }

    // ---------------- bubble placement ----------------

    private fun setState(s: BubbleView.State) {
        val started = s == BubbleView.State.RECORDING && view?.state != s
        view?.state = s
        updateBubble()
        if (started) burst(Color.rgb(255, 84, 92), 0)
        // A switch of "Type into apps" during a recording is applied once it's done.
        if (s == BubbleView.State.IDLE) reattach()
    }

    /**
     * Window y that puts the bubble right above the open keyboard (before your own lift),
     * or null when no keyboard is open or docking is off.
     */
    private fun dockedY(): Int? {
        if (!keyboardOpen) return null
        keyboardTop?.let { lastKbTop = it }
        // Keyboard height unknown for this reading: use the last one, or a typical keyboard.
        val top = keyboardTop ?: lastKbTop ?: (resources.displayMetrics.heightPixels * 0.58f).toInt()
        val gap = dpx(8)
        val atKeyboard = top - gap - size - screenOffset
        return if (prefs.dockAboveKeyboard) maxOf(0, atKeyboard)
        // Docking off: drawn on top of the keyboard it can stay put; otherwise move up only if it would be covered.
        else if (!onTopOfKeyboard && homeY > atKeyboard) maxOf(0, atKeyboard) else null
    }

    /** Bubble size in pixels (pinch it, or Settings → Bubble size). */
    private fun wantedSize(): Int = dpx(prefs.bubbleSizeDp)

    /** Picks up a size changed in Settings while the bubble is running. */
    private fun applySize() {
        val v = view ?: return
        val want = wantedSize()
        if (want == size) return
        size = want
        lp.width = want
        lp.height = want
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun measureOffset() {
        val v = view ?: return
        if (v.visibility != View.VISIBLE || !v.isAttachedToWindow) return
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        screenOffset = loc[1] - lp.y
    }

    /** Shows the bubble only while typing (if that's on), and keeps it above the keyboard. */
    private fun updateBubble() {
        val v = view ?: return
        // Only a recording keeps it on screen without a keyboard: AI and text work finish in the background.
        val busy = listening
        // Hide only when keyboard detection is confirmed to work on this phone (the accessibility
        // service sees the keyboard directly; otherwise Home verifies it). Otherwise always show.
        val verified = InsertService.isOn || (prefs.keyboardVerified && !prefs.keyboardBroken)
        val show = !prefs.onlyWithKeyboard || !verified || keyboardOpen || busy
        val vis = if (show) View.VISIBLE else View.GONE
        if (vis == View.VISIBLE && v.visibility != vis && Styles.appSkins(this).isNotEmpty()) {
            // Just appeared: wear this app's skin, if it has one.
            val app = AppDetector.current(this)
            if (app != skinApp) { skinApp = app; v.skin = skinFor(app) }
        }
        if (show) {
            if (v.visibility != View.VISIBLE || fading) { fading = false; v.visibility = View.VISIBLE; if (leavingFor == 0) v.appear(300) }
        } else if (v.visibility == View.VISIBLE && !fading && leavingFor == 0) {
            // Just made (started without a keyboard open): simply hidden, nothing to fade.
            if (!v.isLaidOut) v.visibility = View.GONE
            else { fading = true; v.vanish(130) { if (fading) { fading = false; v.visibility = View.GONE; positionChips() } } }
        }
        liveView?.visibility = vis

        val dock = dockedY()
        val y = when {
            dock == null -> homeY
            prefs.dockAboveKeyboard -> (dock - prefs.dockLift).coerceIn(0, maxOf(0, resources.displayMetrics.heightPixels - size))
            else -> dock
        }
        if (!touchDragging && lp.y != y) {
            lp.y = y
            runCatching { wm.updateViewLayout(v, lp) }
        }
        positionChips()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun buzz(ms: Long) {
        if (!prefs.haptics) return
        val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        runCatching { vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    override fun onDestroy() {
        running = false
        instance = null
        // Conversation Memory's short-term part never outlives the bubble.
        Memory.clearChats()
        runCatching { screenOff?.let { unregisterReceiver(it) } }
        drawnOverKeyboard = false
        keyboardNow = false
        main.removeCallbacksAndMessages(null)
        watcher?.stop()
        if (recorder.isRecording) recorder.cancel()
        session?.google?.cancel(); googleOn = false
        if (working) Whisper.abort()
        view?.let { runCatching { wm.removeView(it) } }
        removeExtras()
        hideLive()
        worker.shutdownNow()
        liveWorker.shutdownNow()
        view = null
        tileChanged()
        // Free the model's memory (a few hundred MB) once the bubble is gone.
        Thread { Whisper.release() }.start()
        super.onDestroy()
    }
}
