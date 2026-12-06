package ch.wgautoswitch.android.service

import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind

/** Published when the running WireGuard tunnel sends traffic but receives no response. */
data class TunnelStall(
    val tunnel: String,
    /** An active Wi-Fi interface is currently carrying traffic (show "Switch to mobile data"). */
    val onWifi: Boolean,
    /** That active Wi-Fi is validated by Android (internet works, so Wi-Fi likely blocks WireGuard). */
    val onValidatedWifi: Boolean,
)

/**
 * Pure detector for a stalled or blocked WireGuard tunnel (e.g. Wi-Fi firewall dropping UDP 51820).
 *
 * WireGuard is lazy: it only attempts a handshake once an app sends traffic. A stall is therefore
 * reported only when outgoing traffic ([TunnelStats.txBytes]) grew since the baseline while
 * incoming traffic ([TunnelStats.rxBytes]) stayed flat and no new handshake completed.
 *
 * Frugal: driven by one background check after [BACKGROUND_CHECK_MS] plus the UI's existing
 * foreground statistics reads while the Status tab is open.
 */
class TunnelStallTracker(private val clock: () -> Long) {
    private var tunnel: String? = null
    private var baselineAt: Long = 0L
    private var baseTx: Long = 0L
    private var baseRx: Long = 0L
    private var baseHandshake: Long? = null
    private var firstUnansweredTxAt: Long? = null
    private var current: TunnelStall? = null

    val state: TunnelStall? get() = current

    /** Starts a fresh observation baseline on tunnel start or network change while ON. */
    fun reset(stats: TunnelStats?) {
        tunnel = stats?.tunnel
        baselineAt = clock()
        baseTx = stats?.txBytes ?: 0L
        baseRx = stats?.rxBytes ?: 0L
        baseHandshake = stats?.lastHandshakeMillis
        firstUnansweredTxAt = null
        current = null
    }

    /** Clears tracking when the tunnel is no longer ON. */
    fun clear() {
        tunnel = null
        firstUnansweredTxAt = null
        current = null
    }

    /**
     * Evaluates a fresh [TunnelStats] sample.
     *
     * @param backgroundCheck true for the one-shot 20 s background timer check (uses elapsed time
     *                        since [reset] because no intermediate samples were taken); false for
     *                        foreground 1 s UI polling (waits [FOREGROUND_STALL_MS] after first TX).
     * @return the updated [TunnelStall], or null if healthy / still idle / still within grace window.
     */
    fun observe(stats: TunnelStats?, ifaces: List<Iface>, backgroundCheck: Boolean = false): TunnelStall? {
        if (stats == null) {
            clear()
            return null
        }
        if (tunnel != stats.tunnel) {
            reset(stats)
            return null
        }
        val now = clock()
        val rxGrew = stats.rxBytes > baseRx
        val freshHandshake = stats.lastHandshakeMillis != null && stats.lastHandshakeMillis != baseHandshake
        if (rxGrew || freshHandshake) {
            // Healthy response received: advance baseline and clear any stall
            baselineAt = now
            baseTx = stats.txBytes
            baseRx = stats.rxBytes
            baseHandshake = stats.lastHandshakeMillis
            firstUnansweredTxAt = null
            current = null
            return null
        }

        val txGrew = stats.txBytes > baseTx
        if (!txGrew) {
            // Completely idle tunnel: WireGuard has not needed to send anything yet
            firstUnansweredTxAt = null
            current = null
            return null
        }

        val started = firstUnansweredTxAt ?: now.also { firstUnansweredTxAt = it }
        val stalled = current != null || if (backgroundCheck) {
            now - baselineAt >= BACKGROUND_MIN_ELAPSED_MS
        } else {
            now - started >= FOREGROUND_STALL_MS
        }
        if (!stalled) return null

        val relevant = ifaces.filter { it.carriesTraffic }.ifEmpty { ifaces }
        val activeWifis = relevant.filter { it.kind == Kind.WIFI }
        val onWifi = activeWifis.isNotEmpty()
        val onValidatedWifi = activeWifis.any { it.validated && !it.captive }
        val next = TunnelStall(stats.tunnel, onWifi = onWifi, onValidatedWifi = onValidatedWifi)
        current = next
        return next
    }

    companion object {
        /** One-shot background check delay after tunnel start or network change. */
        const val BACKGROUND_CHECK_MS = 20_000L
        /** Minimum elapsed time since baseline before the background check may report a stall. */
        const val BACKGROUND_MIN_ELAPSED_MS = 15_000L
        /** Continuous TX-without-RX window required during foreground UI polling. */
        const val FOREGROUND_STALL_MS = 10_000L
    }
}
