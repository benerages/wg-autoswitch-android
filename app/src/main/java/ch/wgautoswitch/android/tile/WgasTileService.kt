package ch.wgautoswitch.android.tile

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import ch.wgautoswitch.android.MainActivity
import ch.wgautoswitch.android.service.Command
import ch.wgautoswitch.android.service.ServiceState
import ch.wgautoswitch.android.service.WgasVpnService
import ch.wgautoswitch.android.ui.stateIcon
import ch.wgautoswitch.android.ui.stateTitle
import ch.wgautoswitch.decide.Target

/**
 * Quick Settings tile (A12). Active tile: Android only binds it when we ask
 * (requestListeningState) or the user opens the panel – it never polls.
 *
 * Tap: switches manually until the next real network change – OFF if protected,
 * ON if off. If the service is not running, the app opens instead (starting a VPN
 * needs the user's consent screen).
 */
class WgasTileService : TileService() {

    override fun onStartListening() = update()

    override fun onClick() {
        val running = WgasVpnService.instance
        val s = ServiceState.snapshot
        if (running == null || s == null) {
            openApp()
            return
        }
        when {
            s.pausedUntilElapsedMs != null && !s.strict -> running.command(Command.Resume)
            s.captive && !s.portalLoginActive && !s.strict -> running.command(Command.PortalLogin)
            s.manual != null -> running.command(Command.Auto)
            s.strict && s.current != Target.OFF -> Unit
            else -> running.command(Command.Manual(on = s.current == Target.OFF))
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        val s = ServiceState.snapshot
        tile.state = when (s?.current) {
            null -> Tile.STATE_INACTIVE
            Target.OFF -> Tile.STATE_INACTIVE
            Target.BLOCK, Target.ON -> Tile.STATE_ACTIVE
        }
        tile.subtitle = stateTitle(s)
        tile.icon = Icon.createWithResource(this, stateIcon(s?.current))
        tile.updateTile()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
