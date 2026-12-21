package ch.wgautoswitch.android.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import ch.wgautoswitch.android.MainActivity
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.causeText
import ch.wgautoswitch.android.ui.isTrustedOff
import ch.wgautoswitch.android.ui.stateIcon
import ch.wgautoswitch.android.ui.stateTitle
import ch.wgautoswitch.decide.Target

/**
 * The foreground notification: current state, reason and one fitting action
 * (portal sign-in, resume or pause). Updated only when something visible changes.
 * Also posts a separate visible alert while a captive portal is blocking traffic.
 */
internal object Notifications {
    const val ID = 1
    private const val PORTAL_ID = 2
    private const val STALL_ID = 3
    private const val REVOKED_ID = 4
    private const val CHANNEL = "protection"
    private const val PORTAL_CHANNEL = "portal"
    private const val STALL_CHANNEL = "tunnel_alert"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        ch.description = context.getString(R.string.notif_channel_description)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)

        val portal = NotificationChannel(
            PORTAL_CHANNEL,
            context.getString(R.string.notif_portal_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        portal.description = context.getString(R.string.notif_portal_channel_description)
        portal.setShowBadge(false)
        nm.createNotificationChannel(portal)

        val stall = NotificationChannel(
            STALL_CHANNEL,
            context.getString(R.string.notif_stall_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        stall.description = context.getString(R.string.notif_stall_channel_description)
        stall.setShowBadge(false)
        nm.createNotificationChannel(stall)
    }

    fun build(context: Context, s: Engine.Snapshot?): android.app.Notification {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = context.stateTitle(s)
        val text = s?.let { context.getString(causeText(it.cause)) }
        val icon = stateIcon(s)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (text != null) b.setContentText(text)

        var hasSensitiveAction = false
        when {
            s == null -> Unit
            s.captive && !s.portalLoginActive && !s.strict -> {
                hasSensitiveAction = true
                b.addAction(authAction(context.getString(R.string.action_portal_login), service(context, WgasVpnService.ACTION_PORTAL_LOGIN)))
            }
            s.pausedUntilElapsedMs != null ->
                b.addAction(0, context.getString(R.string.action_resume), service(context, WgasVpnService.ACTION_RESUME))
            !s.strict -> {
                hasSensitiveAction = true
                b.addAction(authAction(context.getString(R.string.action_pause_1h), service(context, WgasVpnService.ACTION_PAUSE_1H)))
            }
        }
        // On Android 12+ setAuthenticationRequired protects the action on the lock screen.
        // On Android 10–11 hide sensitive actions on the lock screen via a public stub without actions.
        if (hasSensitiveAction && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            b.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            b.setPublicVersion(publicStub(context, CHANNEL, icon, title, text, ongoing = true))
        } else {
            b.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }
        return b.build()
    }

    fun update(context: Context, s: Engine.Snapshot) {
        context.getSystemService(NotificationManager::class.java).notify(ID, build(context, s))
    }

    /** true while a captive portal holds the tunnel in BLOCK and manual sign-in is available. */
    fun wantsPortalAlert(s: Engine.Snapshot?): Boolean =
        s != null && s.captive && !s.portalLoginActive && !s.strict && s.current == Target.BLOCK

    fun showPortalAlert(context: Context) {
        val open = PendingIntent.getActivity(
            context, 1, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = context.getString(R.string.notif_portal_title)
        val text = context.getString(R.string.notif_portal_text)
        val icon = stateIcon(Target.BLOCK)
        val b = NotificationCompat.Builder(context, PORTAL_CHANNEL)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(authAction(context.getString(R.string.action_portal_login), service(context, WgasVpnService.ACTION_PORTAL_LOGIN)))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            b.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            b.setPublicVersion(publicStub(context, PORTAL_CHANNEL, icon, title, text, ongoing = false))
        } else {
            b.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }
        context.getSystemService(NotificationManager::class.java).notify(PORTAL_ID, b.build())
    }

    fun cancelPortalAlert(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(PORTAL_ID)
    }

    fun showStallAlert(context: Context) {
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, STALL_CHANNEL)
            .setSmallIcon(stateIcon(Target.BLOCK))
            .setContentTitle(context.getString(R.string.notif_stall_title))
            .setContentText(context.getString(R.string.notif_stall_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.notif_stall_text)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(STALL_ID, n)
    }

    fun cancelStallAlert(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(STALL_ID)
    }

    /**
     * Protection ended without the user stopping it in the app. The ongoing notification just
     * disappears then, which is easy to miss. Stays until protection starts again.
     */
    fun showRevokedAlert(context: Context) {
        val open = PendingIntent.getActivity(
            context, 3, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = context.getString(R.string.error_vpn_revoked)
        val n = NotificationCompat.Builder(context, STALL_CHANNEL)
            .setSmallIcon(stateIcon(target = null))
            .setContentTitle(context.stateTitle(null))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(REVOKED_ID, n)
    }

    fun cancelRevokedAlert(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(REVOKED_ID)
    }

    /**
     * Only these fields are visible in the notification; anything else is no reason to repost.
     * "Trusted network" also depends on the current decision: a failed BLOCK after leaving a
     * trusted network changes only the decision, and the title must drop back to "Off".
     */
    fun differs(a: Engine.Snapshot?, b: Engine.Snapshot): Boolean =
        a == null || a.current != b.current || a.tunnel != b.tunnel || a.cause != b.cause ||
            a.captive != b.captive || a.portalLoginActive != b.portalLoginActive ||
            (a.pausedUntilElapsedMs == null) != (b.pausedUntilElapsedMs == null) || a.strict != b.strict ||
            a.isTrustedOff() != b.isTrustedOff()

    /** Lock-screen representation without action buttons for Android 10–11. */
    private fun publicStub(
        context: Context,
        channel: String,
        icon: Int,
        title: String,
        text: String?,
        ongoing: Boolean,
    ): android.app.Notification = NotificationCompat.Builder(context, channel)
        .setSmallIcon(icon)
        .setContentTitle(title)
        .apply { if (text != null) setContentText(text) }
        .setOngoing(ongoing)
        .setSilent(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build()

    /** Actions that lower protection require device unlock on Android 12+ (API 31+). */
    private fun authAction(title: String, intent: PendingIntent): NotificationCompat.Action =
        NotificationCompat.Action.Builder(0, title, intent)
            .setAuthenticationRequired(true)
            .build()

    /** Actions go to our own, non-exported service; immutable so nobody can alter them. */
    private fun service(context: Context, action: String): PendingIntent =
        PendingIntent.getService(
            context, action.hashCode(),
            Intent(context, WgasVpnService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
