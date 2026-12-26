package com.adsilence

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** The Quick Settings button. */
class ShieldTile : TileService() {
    override fun onStartListening() {
        listening = this
        render()
    }

    override fun onStopListening() {
        listening = null
    }

    override fun onDestroy() {
        if (listening === this) listening = null
        super.onDestroy()
    }

    override fun onClick() {
        when {
            AdVpnService.running -> AdVpnService.stop(this)
            VpnService.prepare(this) == null -> AdVpnService.start(this)
            else -> askForPermission()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun askForPermission() {
        val intent = Intent(this, TurnOnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 3, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(intent)
        }
    }

    fun render() {
        val tile = qsTile ?: return
        val state = Protection.now(this)
        // Lit up only while ads are really blocked. A tap still turns it off when it is on.
        tile.state = if (state == Protection.BLOCKING) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val subtitle = when {
            state == Protection.BLOCKING -> R.string.tile_on
            state == Protection.PAUSED -> R.string.widget_paused
            state.needsAttention -> R.string.tile_not_blocking
            else -> R.string.tile_off
        }
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = getString(subtitle)
        tile.updateTile()
    }

    companion object {
        /** Set only while the Quick Settings panel is open. */
        @SuppressLint("StaticFieldLeak")
        var listening: ShieldTile? = null
    }
}
