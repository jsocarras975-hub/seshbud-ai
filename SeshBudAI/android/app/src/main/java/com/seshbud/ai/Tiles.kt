package com.seshbud.ai

/**
 * 2.8.0 Stage B chunk 3 — Quick Settings tiles.
 *
 * Sesh tile reflects the real active-sesh state from the same
 * on-device prefs the persistent notification maintains. Ending a
 * sesh goes through the existing [SeshActionReceiver] path (the
 * notification action), so an offline end is queued honestly with
 * its toast instead of pretending. Starting a sesh needs method /
 * strain choices only the app can ask, so an inactive tap opens
 * the sesh screen — the tile never invents a sesh.
 *
 * Ground Me tile opens the app straight to Ground Me.
 *
 * Labels are discreet/decoy-aware at every tile update: hidden
 * mode reads "Daily Notes" and reveals nothing real.
 */

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

@SuppressLint("StartActivityAndCollapseDeprecated") // Intent overload only below API 34; PendingIntent overload on 34+
private fun TileService.openApp(action: String, requestCode: Int) {
    val intent = quickActionIntent(this, action)
    try {
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    } catch (e: Exception) {
        // Never a dead tap: say so plainly.
        val hide = SurfaceStateReader.read(this).hideRealContent
        Toast.makeText(
            this,
            if (hide) "Couldn't open — tap the app icon instead"
            else "Couldn't open SeshBud — tap the app icon instead",
            Toast.LENGTH_SHORT).show()
        DiagnosticsLog.record(
            this, "", "tile", "Tile open failed: ${e.message}")
    }
}

private fun TileService.applyState(
    state: WearSyncLogic.TileState, iconRes: Int
) {
    val tile = qsTile ?: return
    tile.label = state.label
    if (Build.VERSION.SDK_INT >= 29) tile.subtitle = state.subtitle
    tile.state = if (state.state == WearSyncLogic.TILE_STATE_ACTIVE)
        Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.icon = Icon.createWithResource(this, iconRes)
    tile.updateTile()
}

class SeshTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    private fun refresh() {
        val state = SurfaceStateReader.read(this)
        applyState(
            WearSyncLogic.seshTileState(
                seshActive = state.seshActive,
                hideRealContent = state.hideRealContent,
                startedAtMs = state.seshStartedAtMs,
                nowMs = System.currentTimeMillis()),
            R.drawable.ic_tile_sesh)
    }

    override fun onClick() {
        super.onClick()
        val state = SurfaceStateReader.read(this)
        val tile = WearSyncLogic.seshTileState(
            seshActive = state.seshActive,
            hideRealContent = state.hideRealContent,
            startedAtMs = state.seshStartedAtMs,
            nowMs = System.currentTimeMillis())
        when (tile.tap) {
            WearSyncLogic.TileTap.END_SESH -> {
                // Existing receiver path: ends online, or queues
                // the end with a plain toast when offline. The
                // tile state refreshes from WidgetUpdater once
                // the sesh actually clears.
                sendBroadcast(
                    Intent(this, SeshActionReceiver::class.java)
                        .setAction(SeshActionReceiver.ACTION_END_SESH))
                Toast.makeText(
                    this,
                    if (state.hideRealContent) "Finishing…"
                    else "Ending sesh…",
                    Toast.LENGTH_SHORT).show()
            }
            else -> openApp(QuickActionBus.OPEN_SESH, 61)
        }
        refresh()
    }
}

class GroundMeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val state = SurfaceStateReader.read(this)
        applyState(
            WearSyncLogic.groundMeTileState(state.hideRealContent),
            R.drawable.ic_tile_ground)
    }

    override fun onClick() {
        super.onClick()
        openApp(QuickActionBus.GROUND_ME, 62)
    }
}
