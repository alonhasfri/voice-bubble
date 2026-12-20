package com.voicebubble

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile (swipe down from the top): turns the floating microphone on or off. */
class BubbleTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (BubbleService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= 29) subtitle = if (BubbleService.running) "On" else "Off"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (BubbleService.running) {
            startService(Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_STOP))
            qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
            return
        }
        if (!Setup.readyToStart(this)) { openApp(StartBubbleActivity::class.java); return }
        // Straight on, without opening anything (Android allows it from a tile tap on most phones).
        runCatching { startForegroundService(Intent(this, BubbleService::class.java).putExtra(BubbleService.EXTRA_QUIET, true)) }
        android.os.Handler(mainLooper).postDelayed({
            if (BubbleService.running) {
                qsTile?.apply { state = Tile.STATE_ACTIVE; if (Build.VERSION.SDK_INT >= 29) subtitle = "On"; updateTile() }
            } else {
                // This phone wants one of the app's screens open to give the bubble the microphone: a see-through one
                // opens for a moment, starts it and closes.
                openApp(StartBubbleActivity::class.java)
            }
        }, 700)
    }

    private fun openApp(c: Class<*>) {
        val i = Intent(this, c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(i)
        }
    }
}
