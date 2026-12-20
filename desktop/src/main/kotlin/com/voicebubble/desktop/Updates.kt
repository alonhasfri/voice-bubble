package com.voicebubble.desktop

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.swing.SwingUtilities

/** Looks for a newer build (the same releases as the phone app) and offers it. */
object Updates {
    /** A newer build, when there is one (shown on Home). */
    @Volatile var available: Int? = null
    /** Its version name, e.g. "2.1". */
    @Volatile var availableName: String = ""

    const val DOWNLOAD = "https://github.com/alonhasfri/voice-bubble/releases/latest/download/VoiceBubble-Setup.exe"

    fun check(quiet: Boolean) = Thread {
        val latest = runCatching {
            val c = URL("https://api.github.com/repos/alonhasfri/voice-bubble/releases/latest").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            availableName = o.optString("name").removePrefix("Voice Bubble ")
            o.optString("tag_name").substringAfterLast('-').toIntOrNull()
        }.getOrNull()
        SwingUtilities.invokeLater {
            when {
                latest == null -> if (!quiet) Dlg.message("Updates", "Couldn't check for updates (no internet?)")
                App.version in 1 until latest && quiet -> { available = latest; MainWindow.refresh() }
                App.version in 1 until latest -> {
                    available = latest
                    Dlg.confirm("Update", "Voice Bubble ${availableName.ifEmpty { "build $latest" }} is out (you have ${App.versionName}). Download it? Run VoiceBubble-Setup.exe; your settings stay.", "Download") { Settings.browse(DOWNLOAD) }
                }
                else -> if (!quiet) Dlg.message("Updates", "You have the newest version ✓")
            }
        }
    }.apply { isDaemon = true }.start()
}
