package com.voicebubble

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.graphics.Rect

/**
 * Optional helper that types the text into whatever text box is selected in any app.
 * It only acts when you finish a recording; it reads nothing else.
 */
class InsertService : AccessibilityService() {

    companion object {
        @Volatile var instance: InsertService? = null
        val isOn get() = instance != null
    }

    private var lastEditable: AccessibilityNodeInfo? = null

    // The bubble moves on top of the keyboard while this service is on (see BubbleService.addBubble).
    override fun onServiceConnected() { instance = this; runCatching { Adapt.forgetHints(this) }; BubbleService.instance?.reattach() }
    override fun onDestroy() { instance = null; BubbleService.instance?.reattach(); super.onDestroy() }
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        BubbleService.instance?.reattach()
        return super.onUnbind(intent)
    }
    override fun onInterrupt() {}

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val checkFix = Runnable { checkForFix() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Remember the last text box that got focus, in case the app doesn't report focus later.
        // The keyboard window opening or closing: tell the bubble straight away.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            BubbleService.instance?.keyboardMayHaveChanged()
        val src = event?.source ?: return
        if (src.isEditable) lastEditable = src
        // You edited the text box it just typed into: once you pause, see if you corrected a word.
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED && last?.node == src) {
            main.removeCallbacks(checkFix)
            main.postDelayed(checkFix, 1500)
        }
    }

    /** "Go Joe" fixed by hand to "Gojo": learned quietly (the second time you make the same fix). */
    private fun checkForFix() {
        val l = last ?: return
        if (!Prefs(this).learnFixes) return
        if (!runCatching { l.node.refresh() }.getOrDefault(false)) return
        val now = textIn(l.node)
        if (now.isBlank()) return   // sent or cleared: nothing was corrected
        val (heard, meant) = Learn.correctionPair(l.newText, now, l.at, l.at + l.piece.length) ?: return
        last = null   // one offer per dictation (and undo no longer applies to edited text)
        if (Adapt.fixes(this).any { it.say.equals(heard, true) && it.write == meant }) return
        BubbleService.instance?.offerWord(heard, meant)
    }

    /** Screen y of the keyboard's top edge, or -1 when no keyboard is open. */
    fun keyboardTop(): Int {
        // The biggest one: the balloon over a key you tap can be a little keyboard window of its own.
        val r = windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .map { w -> Rect().also { w.getBoundsInScreen(it) } }
            .maxByOrNull { it.width().toLong() * it.height() } ?: return -1
        return if (r.height() > 0) r.top else -1
    }

    /** The text box you're in is a one-line box (search bars, game chats): what you say there is usually short. */
    fun fieldIsOneLine(): Boolean = runCatching { focusedEditable()?.let { !it.isMultiLine } }.getOrNull() ?: false

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val f = runCatching { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (f != null && f.isEditable) return f
        // Some apps keep the text box in another window (e.g. a dialog).
        for (w in runCatching { windows }.getOrNull().orEmpty()) {
            val n = runCatching { w.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            if (n != null && n.isEditable) return n
        }
        return lastEditable?.takeIf { it.refresh() && it.isEditable && it.isFocused }
    }

    /** What the last dictation changed, so it can be undone or replaced (rewrite). */
    private class LastInsert(val node: AccessibilityNodeInfo, val oldText: String, val newText: String,
                             val at: Int, val piece: String)
    private var last: LastInsert? = null

    private fun setText(node: AccessibilityNodeInfo, text: String, cursor: Int): Boolean {
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
        if (ok) node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        })
        if (ok) { main.postDelayed({ showCursor(node, text, cursor) }, 120); main.postDelayed({ showCursor(node, text, cursor) }, 450) }
        return ok
    }

    /**
     * Some apps (YouTube's comments) resize the box after its text is replaced but stay scrolled to where the text was, so
     * it looks empty. Moving the cursor one step and back makes the box scroll to it. Not once you've typed or moved it.
     */
    private fun showCursor(node: AccessibilityNodeInfo, text: String, cursor: Int) {
        if (cursor < 1 || !runCatching { node.refresh() }.getOrDefault(false)) return
        if (!node.isFocused || node.text?.toString() != text || node.textSelectionStart != cursor || node.textSelectionEnd != cursor) return
        for (at in intArrayOf(cursor - 1, cursor)) node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, at)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, at)
        })
    }

    /** The keyboard's own line to this text box (Android 13+), or null. */
    private fun keyboardLine(node: AccessibilityNodeInfo): android.accessibilityservice.InputMethod.AccessibilityInputConnection? {
        if (android.os.Build.VERSION.SDK_INT < 33) return null
        // Our own practice boxes: they share this thread, so an answer would only arrive after waiting for it.
        if (node.packageName?.toString() == packageName || !node.isFocused) return null
        val ime = inputMethod?.takeIf { it.currentInputStarted } ?: return null
        // Only when the keyboard is in this very app.
        if (ime.currentInputEditorInfo?.packageName != node.packageName?.toString()) return null
        return ime.currentInputConnection
    }

    /** Is there real text in the box, or only its grey hint (see [BoxHint])? */
    private fun look(node: AccessibilityNodeInfo): BoxHint.Box {
        if (node.isShowingHintText) return BoxHint.Box.EMPTY
        val shown = node.text?.toString().orEmpty()
        // Hints are short: no need to ask about longer text.
        val typed = if (shown.isEmpty() || shown.length > 60) null else runCatching {
            if (android.os.Build.VERSION.SDK_INT < 33) null else keyboardLine(node)?.getSurroundingText(100, 100, 0)?.text?.toString()
        }.getOrNull()
        return BoxHint.check(shown, node.hintText?.toString(), node.packageName?.toString(), typed)
    }

    private fun textIn(node: AccessibilityNodeInfo) = if (look(node) == BoxHint.Box.TEXT) node.text?.toString().orEmpty() else ""

    /**
     * Types [piece] at the cursor the way a keyboard does (Android 13+), so the app scrolls and redraws as if you typed it.
     * True once the text box really changed; false = not possible here, use "set text".
     */
    private fun typeLikeKeyboard(node: AccessibilityNodeInfo, piece: String): Boolean {
        val before = node.text?.toString().orEmpty()
        return runCatching {
            val typing = keyboardLine(node) ?: return false
            typing.commitText(piece, 1, null)
            // It arrives a moment later. If it never does, "set text" puts the same result in, so nothing is typed twice.
            repeat(15) {
                Thread.sleep(20)
                if (node.refresh() && node.text?.toString().orEmpty() != before) return true
            }
            false
        }.getOrDefault(false)
    }

    /** The text box still holds exactly what the last dictation left in it. */
    private fun lastStillThere(): LastInsert? {
        val l = last ?: return null
        if (!runCatching { l.node.refresh() }.getOrDefault(false)) return null
        val now = textIn(l.node)
        return if (now == l.newText) l else null
    }

    val canUndo get() = lastStillThere() != null

    /** Takes the last dictation back out. */
    fun undo(): Boolean {
        val l = lastStillThere() ?: return false
        val ok = setText(l.node, l.oldText, l.at)
        if (ok) last = null
        return ok
    }

    /** Swaps the last dictation for a new version (after "rewrite" or translate). */
    fun replaceLast(text: String): Boolean {
        val l = lastStillThere() ?: return false
        val lead = if (l.piece.startsWith(" ")) " " else ""
        val trail = if (l.piece.endsWith(" ") && l.piece.isNotBlank()) " " else ""
        val piece = lead + text + trail
        val newText = l.oldText.substring(0, l.at) + piece + l.newText.substring(l.at + l.piece.length)
        if (!setText(l.node, newText, l.at + piece.length)) return false
        last = LastInsert(l.node, l.oldText, newText, l.at, piece)
        return true
    }

    /** The text you can see on screen (for reply suggestions), newest last, trimmed to a sensible size. */
    fun screenText(): String {
        val lines = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || lines.size > 400) return
            if (!n.isEditable && !n.isPassword) {
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty() && t.length > 1) lines += t
            }
            for (i in 0 until n.childCount) walk(runCatching { n.getChild(i) }.getOrNull(), depth + 1)
        }
        walk(rootInActiveWindow, 0)
        val sb = StringBuilder()
        for (l in lines.asReversed()) {
            if (sb.length + l.length > 2500) break
            sb.insert(0, l + "\n")
        }
        return sb.toString().trim()
    }

    /**
     * The chat's name, as shown at the top of the screen (a contact or channel name), so memory is kept per chat.
     * Null when there isn't a clear one.
     */
    fun chatTitle(): String? {
        val root = rootInActiveWindow ?: return null
        val h = resources.displayMetrics.heightPixels
        var found: String? = null
        val r = android.graphics.Rect()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || found != null || depth > 25) return
            n.getBoundsInScreen(r)
            val t = n.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && !n.isEditable && r.top in 1 until (h * 0.16).toInt() && t.length in 2..40 &&
                n.className?.toString()?.contains("TextView") == true) { found = t; return }
            for (i in 0 until n.childCount) walk(runCatching { n.getChild(i) }.getOrNull(), depth + 1)
        }
        walk(root, 0)
        return found
    }

    /** Puts [text] at the cursor of the selected text box. False when there is no text box. */
    fun insert(text: String): Boolean {
        val node = focusedEditable() ?: return false
        val box = look(node)
        val current = if (box == BoxHint.Box.TEXT) node.text?.toString().orEmpty() else ""
        var start = node.textSelectionStart
        var end = node.textSelectionEnd
        val cursorKnown = current.isEmpty() || (start in 0..current.length && end in 0..current.length)
        if (start < 0 || end < 0 || start > current.length || end > current.length) { start = current.length; end = current.length }
        if (start > end) { val t = start; start = end; end = t }

        val before = current.substring(0, start)
        val after = current.substring(end)
        var piece = text
        if (before.isNotEmpty() && !before.last().isWhitespace()) piece = " $piece"
        if (after.isNotEmpty() && !after.first().isWhitespace()) piece = "$piece "
        val newText = before + piece + after

        if ((cursorKnown && typeLikeKeyboard(node, piece)) || (box != BoxHint.Box.PROBABLY_EMPTY && setText(node, newText, before.length + piece.length))) {
            last = LastInsert(node, current, newText, before.length, piece)
            return true
        }
        // Fallback for text boxes that refuse "set text": paste instead.
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Voice Bubble", piece))
        return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }
}
