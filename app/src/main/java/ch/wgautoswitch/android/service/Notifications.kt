package ch.wgautoswitch.android.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import ch.wgautoswitch.android.MainActivity
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.causeText
import ch.wgautoswitch.android.ui.stateIcon
import ch.wgautoswitch.android.ui.stateTitle

/**
 * The foreground notification: current state, reason and one fitting action
 * (portal sign-in, resume or pause). Updated only when something visible changes.
 */
internal object Notifications {
    const val ID = 1
    private const val CHANNEL = "protection"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        ch.description = context.getString(R.string.notif_channel_description)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    fun build(context: Context, s: Engine.Snapshot?): android.app.Notification {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(stateIcon(s?.current))
            .setContentTitle(context.stateTitle(s))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (s != null) b.setContentText(context.getString(causeText(s.cause)))

        when {
            s == null -> Unit
            s.captive && !s.portalLoginActive && !s.strict ->
                b.addAction(0, context.getString(R.string.action_portal_login), service(context, WgasVpnService.ACTION_PORTAL_LOGIN))
            s.pausedUntilElapsedMs != null ->
                b.addAction(0, context.getString(R.string.action_resume), service(context, WgasVpnService.ACTION_RESUME))
            !s.strict ->
                b.addAction(0, context.getString(R.string.action_pause_1h), service(context, WgasVpnService.ACTION_PAUSE_1H))
        }
        return b.build()
    }

    fun update(context: Context, s: Engine.Snapshot) {
        context.getSystemService(NotificationManager::class.java).notify(ID, build(context, s))
    }

    /** Only these fields are visible in the notification; anything else is no reason to repost. */
    fun differs(a: Engine.Snapshot?, b: Engine.Snapshot): Boolean =
        a == null || a.current != b.current || a.tunnel != b.tunnel || a.cause != b.cause ||
            a.captive != b.captive || a.portalLoginActive != b.portalLoginActive ||
            (a.pausedUntilElapsedMs == null) != (b.pausedUntilElapsedMs == null) || a.strict != b.strict

    /** Actions go to our own, non-exported service; immutable so nobody can alter them. */
    private fun service(context: Context, action: String): PendingIntent =
        PendingIntent.getService(
            context, action.hashCode(),
            Intent(context, WgasVpnService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
