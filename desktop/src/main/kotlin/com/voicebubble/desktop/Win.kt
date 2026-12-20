package com.voicebubble.desktop

import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference

/**
 * The window you're typing in. Voice Bubble keeps track of the last window that isn't its own, so
 * clicking the bubble (which takes the focus for a moment) still types into the right place.
 */
object Win {
    private val ourPid = ProcessHandle.current().pid().toInt()
    @Volatile private var target: HWND? = null

    /** Watches which window is in front (Windows only). */
    fun startTracking() {
        if (!App.isWindows) return
        Thread({
            while (true) {
                runCatching {
                    val h = User32.INSTANCE.GetForegroundWindow()
                    // Not our own bubble or messages; our main window is fine (its "Try it" box).
                    if (h != null && (pidOf(h) != ourPid || com.sun.jna.Pointer.nativeValue(h.pointer) == mainWindowId())) target = h
                }
                Thread.sleep(200)
            }
        }, "window-tracker").apply { isDaemon = true }.start()
    }

    private fun mainWindowId(): Long = runCatching { MainWindow.frameRef?.let { if (it.isDisplayable) Native.getComponentID(it) else 0L } ?: 0L }.getOrDefault(0L)

    private fun pidOf(h: HWND): Int {
        val pid = IntByReference()
        User32.INSTANCE.GetWindowThreadProcessId(h, pid)
        return pid.value
    }

    /** Puts the window you were typing in back in front (after you clicked the bubble). */
    fun focusTarget() {
        if (!App.isWindows) return
        val t = target ?: return
        runCatching {
            if (User32.INSTANCE.GetForegroundWindow() != t) {
                User32.INSTANCE.SetForegroundWindow(t)
                Thread.sleep(120)
            }
        }
    }

    /** The program's name without ".exe", lower case (e.g. "discord"), or null. */
    fun targetExe(): String? {
        if (!App.isWindows) return null
        val t = target ?: return null
        return runCatching {
            val h = Kernel32.INSTANCE.OpenProcess(0x1000, false, pidOf(t)) ?: return null
            try {
                val buf = CharArray(1024)
                val len = IntByReference(buf.size)
                if (!Kernel32.INSTANCE.QueryFullProcessImageName(h, 0, buf, len)) return null
                String(buf, 0, len.value).substringAfterLast('\\').removeSuffix(".exe").removeSuffix(".EXE").lowercase()
            } finally { Kernel32.INSTANCE.CloseHandle(h) }
        }.getOrNull()
    }

    /** The keyboard language of the window you're typing in ("en", "he"…), for "Same as my keyboard". */
    fun keyboardLang(): String? {
        if (!App.isWindows) return null
        val t = target ?: return null
        return runCatching {
            val thread = User32.INSTANCE.GetWindowThreadProcessId(t, null)
            val hkl = User32.INSTANCE.GetKeyboardLayout(thread)
            val langId = (com.sun.jna.Pointer.nativeValue(hkl.pointer) and 0xFFFF).toInt()
            when (langId and 0x3FF) {
                0x09 -> "en"; 0x0D -> "he"; 0x07 -> "de"; 0x0C -> "fr"; 0x0A -> "es"; 0x10 -> "it"; 0x16 -> "pt"
                0x01 -> "ar"; 0x19 -> "ru"; 0x13 -> "nl"; 0x1F -> "tr"; 0x15 -> "pl"; 0x22 -> "uk"
                else -> null
            }
        }.getOrNull()
    }

    fun targetTitle(): String? {
        if (!App.isWindows) return null
        val t = target ?: return null
        return runCatching {
            val buf = CharArray(512)
            val n = User32.INSTANCE.GetWindowText(t, buf, buf.size)
            String(buf, 0, n)
        }.getOrNull()
    }

}
