package ch.wgautoswitch.android.service

import ch.wgautoswitch.android.service.EventLog.Cause
import ch.wgautoswitch.android.service.EventLog.Entry
import ch.wgautoswitch.android.service.EventLog.ErrorCode
import ch.wgautoswitch.decide.Decision
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mode
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Settings
import ch.wgautoswitch.decide.Target
import ch.wgautoswitch.decide.backoffMs
import ch.wgautoswitch.decide.decide
import ch.wgautoswitch.decide.netFingerprint
import ch.wgautoswitch.decide.plan

/**
 * State machine of the service (milestone 3): OFF / BLOCK / ON with the asymmetric rule,
 * debouncing, backoff, pause, manual switching and captive-portal sign-in.
 *
 * Pure logic: every side effect (TUN, WireGuard, timers, UI) goes through [Effects], so
 * the whole machine is unit-testable on the JVM. All methods must be called on one thread
 * (the service's HandlerThread). Nothing runs unless an event, a timer the engine set
 * itself, or a user action calls in – no polling (guideline: frugal).
 */
class Engine(
    private val fx: Effects,
    private val inputs: () -> Inputs,
    private val log: EventLog,
    /** Monotonic clock (SystemClock.elapsedRealtime) for pause/portal deadlines. */
    private val clock: () -> Long,
    /** Wall clock for log entries. */
    private val wall: () -> Long,
    /** true when the screen is on and the device is unlocked (guards automatic portal login). */
    private val deviceUnlocked: () -> Boolean = { true },
) {
    /** What the engine needs from storage, read fresh on every evaluation (files are tiny). */
    data class Inputs(val rules: List<Rule>, val settings: Settings, val valid: Boolean)

    enum class Timer { DEBOUNCE, BACKOFF, PAUSE_END, PORTAL_END }

    /**
     * [blockLost]: the failed step took the blocking interface down with it. Nothing blocks any
     * more, although the engine's state still says BLOCK.
     */
    data class Failure(val code: ErrorCode, val detail: String?, val blockLost: Boolean = false)

    interface Effects {
        /**
         * Make the blocking TUN the active interface, then stop WireGuard if it runs.
         * When [allowPortalApp] is true, Android's system CaptivePortalLogin app bypasses BLOCK
         * while every other app stays blocked.
         */
        fun block(allowPortalApp: Boolean = false): Failure?
        /** Start [tunnel]; called only while BLOCK is active, so the switch is gapless. */
        fun on(tunnel: String): Failure?
        /** Stop WireGuard and close the blocking TUN: no VPN interface left. */
        fun off()
        fun schedule(timer: Timer, delayMs: Long)
        fun cancel(timer: Timer)
        fun publish(s: Snapshot)
    }

    /** Read-only view for UI, notification and tile. */
    data class Snapshot(
        val current: Target,
        val tunnel: String?,
        val cause: Cause,
        val strict: Boolean,
        /** Monotonic deadline (SystemClock.elapsedRealtime) of an active pause, or null. */
        val pausedUntilElapsedMs: Long?,
        val manual: Target?,
        /** Tunnel the user started explicitly, or null for the default tunnel. */
        val manualTunnel: String?,
        /** A captive portal holds the tunnel back; the user may allow sign-in. */
        val captive: Boolean,
        val portalLoginActive: Boolean,
        val lastError: ErrorCode?,
        val decision: Decision?,
        /** true while a captive portal is waiting on device unlock for automatic portal sign-in. */
        val autoPortalWaitingUnlock: Boolean = false,
    )

    private var current = Target.OFF
    private var tunnel: String? = null
    private var cause: Cause = Cause.Starting
    private var ifaces: List<Iface> = emptyList()
    private var fingerprint: Long? = null
    private var manual: Target? = null
    private var manualTunnel: String? = null
    private var pausedUntil: Long? = null
    private var portalUntil: Long? = null
    private var autoPortalUsed = false
    private var autoPortalEnabled = false
    private var blockAllowsPortal = false
    private var backoffAttempt = 0
    private var lastError: ErrorCode? = null
    private var lastDecision: Decision? = null
    private var strict = false
    private var started = false

    // ------------------------------------------------------------ events

    /** Service start (also by Always-on after a reboot): BLOCK first, then assess. */
    fun start() {
        if (started) return
        started = true
        setBlock(Cause.Starting)
        // If no network exists, no callback will ever arrive: assess once after debouncing.
        fx.schedule(Timer.DEBOUNCE, inputs().settings.debounceMs)
        publish()
    }

    /** User turns protection off completely, or the VPN permission was revoked. */
    fun stop(cause: Cause = Cause.Stopped) {
        Timer.entries.forEach(fx::cancel)
        portalUntil = null
        autoPortalUsed = false
        blockAllowsPortal = false
        if (current != Target.OFF) {
            fx.off()
            transition(Target.OFF, null, cause)
        } else {
            this.cause = cause                       // already OFF (e.g. paused): record why it stays off
            log.add(Entry.State(wall(), Target.OFF, null, cause, logNets()))
        }
        started = false
        publish()
    }

    fun onNetworks(list: List<Iface>) {
        ifaces = list
        val fp = netFingerprint(list)
        val changed = fp != fingerprint
        if (changed) {
            fingerprint = fp
            manual = null              // manual switching holds until the next real network change
            manualTunnel = null
            portalUntil = null
            autoPortalUsed = false
            fx.cancel(Timer.PORTAL_END)
            backoffAttempt = 0
        }
        evaluate(changed)
    }

    /** Device was unlocked while a captive portal was held back in BLOCK. */
    fun onDeviceUnlocked() {
        if (!started || autoPortalUsed || lastDecision?.reason != Reason.CAPTIVE) return
        evaluate(networkChanged = false)
    }

    /** Re-checks pause and portal deadlines (e.g. on screen-on after Doze sleep). */
    fun checkDeadlines() {
        if (!started) return
        val now = clock()
        var expired = false
        if (pausedUntil?.let { it <= now } == true) {
            pausedUntil = null
            fx.cancel(Timer.PAUSE_END)
            expired = true
        }
        if (portalUntil?.let { it <= now } == true) {
            portalUntil = null
            fx.cancel(Timer.PORTAL_END)
            expired = true
        }
        if (expired) evaluate(networkChanged = false)
    }

    fun onTimer(timer: Timer) {
        if (!started) return
        when (timer) {
            Timer.DEBOUNCE, Timer.BACKOFF -> apply(desired())
            Timer.PAUSE_END -> {
                val until = pausedUntil ?: return
                val rem = until - clock()
                if (rem > 0) {
                    fx.schedule(Timer.PAUSE_END, rem)
                    return
                }
                pausedUntil = null
                evaluate(networkChanged = false)
            }
            Timer.PORTAL_END -> {
                val until = portalUntil ?: return
                val rem = until - clock()
                if (rem > 0) {
                    fx.schedule(Timer.PORTAL_END, rem)
                    return
                }
                portalUntil = null
                evaluate(networkChanged = false)
            }
        }
    }

    /** Rules or tunnels changed in the UI. */
    fun reload() = evaluate(networkChanged = false)

    /** A tunnel's config was edited or renamed; restarts the active tunnel cleanly through BLOCK. */
    fun tunnelChanged(oldName: String, newName: String = oldName) {
        if (!started) return
        if (manualTunnel == oldName) manualTunnel = newName
        if (current == Target.ON && tunnel == oldName) {
            val w = desired()
            if (w.target == Target.ON && w.tunnel == newName) {
                setBlock(w.cause)
                apply(w)
                return
            }
        }
        evaluate(networkChanged = false)
    }

    /** Restarts the running tunnel gaplessly through BLOCK (re-resolves dynamic hostnames). */
    fun reconnect() {
        if (!started || current != Target.ON) return
        val active = tunnel ?: return
        val w = desired()
        if (w.target == Target.ON && w.tunnel == active) {
            setBlock(w.cause)
            apply(w)
        } else {
            evaluate(networkChanged = false)
        }
    }

    /**
     * Strict mode never lowers protection. It may be news to the engine ("Block connections without
     * VPN" was just switched on), so decide again: on a trusted network the tunnel is still off,
     * and Android now blocks everything.
     */
    private fun refuseUnderStrict() = evaluate(networkChanged = false)

    /** User actions apply at once – the user asked for exactly this state. */
    fun pause(durationMs: Long) {
        if (!started) return
        if (inputs().settings.mode == Mode.STRICT) {
            refuseUnderStrict()
            return
        }
        pausedUntil = clock() + durationMs
        fx.schedule(Timer.PAUSE_END, durationMs)
        apply(desired())
    }

    fun resume() {
        pausedUntil = null
        fx.cancel(Timer.PAUSE_END)
        evaluate(networkChanged = false)
    }

    /** [tunnel]: start this tunnel instead of the default one (only with [Target.ON]). */
    fun manual(target: Target, tunnel: String? = null) {
        if (!started) return
        if (target == Target.OFF && inputs().settings.mode == Mode.STRICT) {
            refuseUnderStrict()
            return
        }
        if (pausedUntil != null) {
            pausedUntil = null
            fx.cancel(Timer.PAUSE_END)
        }
        manual = target
        manualTunnel = if (target == Target.ON) tunnel else null
        apply(desired())
    }

    /**
     * Ends manual switching now instead of at the next network change. The network is
     * already known and stable, so the automatic decision applies at once (no debounce).
     */
    fun auto() {
        if (manual == null) return
        manual = null
        manualTunnel = null
        apply(desired())
    }

    fun allowPortalLogin(durationMs: Long) {
        if (!started) return
        if (inputs().settings.mode == Mode.STRICT) {
            refuseUnderStrict()
            return
        }
        autoPortalUsed = true
        portalUntil = clock() + durationMs
        fx.schedule(Timer.PORTAL_END, durationMs)
        apply(desired())
    }

    // ------------------------------------------------------------ decision

    private data class Desired(
        val target: Target,
        val tunnel: String?,
        val cause: Cause,
        val debounceMs: Long,
        val allowPortalApp: Boolean = false,
    )

    private fun desired(): Desired {
        val inp = inputs()
        val now = clock()
        if (pausedUntil?.let { it <= now } == true) pausedUntil = null   // timers may be late in Doze
        if (portalUntil?.let { it <= now } == true) portalUntil = null
        strict = inp.settings.mode == Mode.STRICT
        autoPortalEnabled = inp.settings.autoPortalLogin
        if (strict) {
            if (pausedUntil != null) {
                pausedUntil = null
                fx.cancel(Timer.PAUSE_END)
            }
            if (portalUntil != null) {
                portalUntil = null
                fx.cancel(Timer.PORTAL_END)
            }
            if (manual == Target.OFF) manual = null
        }

        val previous = lastDecision?.reason
        val d = decide(ifaces, inp.rules, inp.settings, stateKnown = inp.valid, portalLoginAllowed = portalUntil != null)
        lastDecision = d
        // "Portal gone" only after 8 s of stability: validation flaps while signing in
        val portalResolved = (previous == Reason.CAPTIVE || previous == Reason.CAPTIVE_LOGIN) &&
            d.reason != Reason.CAPTIVE && d.reason != Reason.CAPTIVE_LOGIN
        val delay = if (portalResolved) PORTAL_STABLE_MS else inp.settings.debounceMs

        val m = manual
        return when {
            pausedUntil != null && !strict -> Desired(Target.OFF, null, Cause.Paused, delay)
            m == Target.OFF && !strict -> Desired(Target.OFF, null, Cause.Manual, delay)
            m == Target.ON -> {
                val t = (manualTunnel ?: inp.settings.defaultTunnel)?.takeIf { it in inp.settings.tunnels }
                Desired(if (t != null) Target.ON else Target.BLOCK, t, Cause.Manual, delay)
            }
            else -> Desired(
                target = d.target,
                tunnel = d.tunnel,
                cause = Cause.Decided(d.reason),
                debounceMs = delay,
                allowPortalApp = d.target == Target.BLOCK && d.reason == Reason.CAPTIVE && !strict,
            )
        }
    }

    /** Network-driven: asymmetric rule via decide's plan(). */
    private fun evaluate(networkChanged: Boolean) {
        if (!started) return
        var w = desired()
        if (w.cause == Cause.Decided(Reason.CAPTIVE) && autoPortalEnabled && !strict &&
            manual == null && pausedUntil == null && portalUntil == null && !autoPortalUsed && deviceUnlocked()
        ) {
            autoPortalUsed = true
            portalUntil = clock() + AUTO_PORTAL_LOGIN_MS
            fx.schedule(Timer.PORTAL_END, AUTO_PORTAL_LOGIN_MS)
            w = desired()
        }
        val p = plan(current, w.target, networkChanged)
        p.now?.let { if (it == Target.BLOCK) setBlock(w.cause, allowPortalApp = w.allowPortalApp) }
        val blockFailed = p.now == Target.BLOCK && current != Target.BLOCK
        val tunnelSwitch = w.target == Target.ON && current == Target.ON && w.tunnel != tunnel
        if (p.later != null || tunnelSwitch) {
            if (current == Target.BLOCK && blockAllowsPortal && !w.allowPortalApp) {
                setBlock(cause, allowPortalApp = false)
            }
            fx.schedule(Timer.DEBOUNCE, w.debounceMs)
        } else {
            fx.cancel(Timer.DEBOUNCE)
            if (blockFailed) {
                // Transient BLOCK failure from OFF with no later debounce step: retry with backoff
                fx.schedule(Timer.BACKOFF, backoffMs(backoffAttempt++))
            } else if (w.target == Target.BLOCK && current == Target.BLOCK) {
                // Keep cause and CaptivePortalLogin bypass in sync when already in BLOCK
                setBlock(w.cause, allowPortalApp = w.allowPortalApp)
            } else if (w.target == current && w.tunnel == tunnel) {
                cause = w.cause
            }
        }
        publish()
    }

    /** Applies [w] now (after debouncing, a timer or a user action). */
    private fun apply(w: Desired) {
        if (!started) return
        fx.cancel(Timer.DEBOUNCE)
        when (w.target) {
            Target.BLOCK -> {
                setBlock(w.cause, allowPortalApp = w.allowPortalApp)
                if (current == Target.BLOCK) {
                    backoffAttempt = 0
                    fx.cancel(Timer.BACKOFF)
                    if (lastError == ErrorCode.BLOCK_FAILED || lastError == ErrorCode.VPN_NOT_PREPARED) lastError = null
                } else {
                    fx.schedule(Timer.BACKOFF, backoffMs(backoffAttempt++))
                }
            }
            Target.OFF -> {
                // Nothing left to retry; its alarm would only wake the phone
                fx.cancel(Timer.BACKOFF)
                backoffAttempt = 0
                if (current != Target.OFF) {
                    fx.off()
                    transition(Target.OFF, null, w.cause)
                } else {
                    cause = w.cause
                }
            }
            Target.ON -> {
                val name = w.tunnel ?: run {
                    setBlock(w.cause)
                    if (current != Target.BLOCK) fx.schedule(Timer.BACKOFF, backoffMs(backoffAttempt++))
                    return publish()
                }
                if (current == Target.ON && tunnel == name) {
                    cause = w.cause
                    return publish()
                }
                // Gapless: BLOCK takes over the interface before WireGuard (re)starts
                if (current != Target.BLOCK) setBlock(w.cause)
                if (current != Target.BLOCK) {
                    // BLOCK failed (e.g. transient establish() error): retry with backoff
                    fx.schedule(Timer.BACKOFF, backoffMs(backoffAttempt++))
                    return publish()
                }
                val failure = fx.on(name)
                if (failure == null) {
                    backoffAttempt = 0
                    fx.cancel(Timer.BACKOFF)
                    lastError = null
                    transition(Target.ON, name, w.cause)
                } else {
                    // Errors never lead to OFF: stay in BLOCK and retry later (30 s, 2 min, 10 min)
                    error(failure)
                    if (failure.blockLost) restoreBlock(w.cause)
                    // A config that cannot be read does not heal by waiting. After three retries only
                    // an event tries again: network change, edited tunnel or rules, user action
                    val giveUp = failure.code == ErrorCode.TUNNEL_UNREADABLE && backoffAttempt >= UNREADABLE_RETRIES
                    if (giveUp) fx.cancel(Timer.BACKOFF) else fx.schedule(Timer.BACKOFF, backoffMs(backoffAttempt++))
                }
            }
        }
        publish()
    }

    /**
     * Raises BLOCK again after a tunnel start took it down. [setBlock] would do nothing here:
     * for the engine, BLOCK never ended. If it fails too, no interface is left – then the state
     * must say OFF, not "Blocked", until the retry.
     */
    private fun restoreBlock(c: Cause) {
        val failure = fx.block(allowPortalApp = false)
        if (failure == null) {
            blockAllowsPortal = false
        } else {
            error(failure)
            transition(Target.OFF, null, c)
        }
    }

    private fun setBlock(c: Cause, allowPortalApp: Boolean = false) {
        if (current == Target.BLOCK && blockAllowsPortal == allowPortalApp) {
            cause = c
            return
        }
        val failure = fx.block(allowPortalApp)
        if (failure != null) {
            error(failure)
            return
        }
        blockAllowsPortal = allowPortalApp
        if (current == Target.BLOCK) {
            cause = c
        } else {
            transition(Target.BLOCK, null, c)
        }
    }

    private fun transition(target: Target, name: String?, c: Cause) {
        if (target == current && name == tunnel) return
        if (target != Target.BLOCK) blockAllowsPortal = false
        if (target == Target.ON || (target == Target.OFF && c != Cause.Decided(Reason.CAPTIVE_LOGIN))) {
            portalUntil = null
            autoPortalUsed = false
            fx.cancel(Timer.PORTAL_END)
        }
        current = target
        tunnel = name
        cause = c
        log.add(Entry.State(wall(), target, name, c, logNets()))
    }

    /** Networks carrying traffic, for the log: Wi-Fi by SSID, Ethernet by its DNS domain. */
    private fun logNets(): List<EventLog.Net> = ifaces.filter { it.carriesTraffic }.map { i ->
        EventLog.Net(
            i.kind,
            when (i.kind) {
                Kind.WIFI -> i.ssid
                Kind.ETHERNET -> i.dnsDomains.firstOrNull()
                else -> null
            },
        )
    }

    private fun error(f: Failure) {
        lastError = f.code
        log.add(Entry.Error(wall(), f.code, f.detail))
    }

    private fun publish() {
        val captive = lastDecision?.captiveHold == true
        val waitingUnlock = lastDecision?.reason == Reason.CAPTIVE && autoPortalEnabled &&
            !strict && manual == null && pausedUntil == null && portalUntil == null && !autoPortalUsed
        fx.publish(
            Snapshot(
                current = current, tunnel = tunnel, cause = cause, strict = strict,
                pausedUntilElapsedMs = pausedUntil?.takeIf { !strict },
                manual = manual,
                manualTunnel = manualTunnel,
                captive = captive,
                portalLoginActive = portalUntil != null && captive,
                lastError = lastError,
                decision = lastDecision,
                autoPortalWaitingUnlock = waitingUnlock,
            ),
        )
    }

    companion object {
        private const val UNREADABLE_RETRIES = 3
        const val PORTAL_STABLE_MS = 8_000L
        const val PORTAL_LOGIN_MS = 5 * 60_000L
        const val AUTO_PORTAL_LOGIN_MS = 3 * 60_000L
    }
}
