package ch.wgautoswitch.android.service

import ch.wgautoswitch.android.service.Engine.Failure
import ch.wgautoswitch.android.service.Engine.Timer
import ch.wgautoswitch.android.service.EventLog.Cause
import ch.wgautoswitch.android.service.EventLog.ErrorCode
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Mode
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Settings
import ch.wgautoswitch.decide.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val BSSID = Mac.parse("00:11:22:33:44:55")!!
private val HOME = Iface(1, Kind.WIFI, ssid = "MyWiFi", bssid = BSSID, security = Security.WPA3)
private val HOTEL = Iface(2, Kind.WIFI, ssid = "Hotel", bssid = Mac.parse("aa:aa:aa:aa:aa:aa"), security = Security.OPEN)
private val MOBILE = Iface(3, Kind.MOBILE)
private val RULES = listOf(Rule("home", Kind.WIFI, null, ssid = "MyWiFi", bssids = listOf(BSSID), security = Security.WPA3))

/** Records every effect; timers are fired by the test. */
private class FakeFx : Engine.Effects {
    val calls = mutableListOf<String>()
    val timers = mutableMapOf<Timer, Long>()
    var failBlock: Failure? = null
    var failOn: Failure? = null
    var last: Engine.Snapshot? = null
    var lastBlockAllowsPortal: Boolean = false

    override fun block(allowPortalApp: Boolean): Failure? {
        calls += "block"
        lastBlockAllowsPortal = allowPortalApp
        return failBlock
    }
    override fun on(tunnel: String): Failure? { calls += "on:$tunnel"; return failOn }
    override fun off() { calls += "off" }
    override fun schedule(timer: Timer, delayMs: Long) { timers[timer] = delayMs }
    override fun cancel(timer: Timer) { timers.remove(timer) }
    override fun publish(s: Engine.Snapshot) { last = s }
}

class EngineTest {
    private val fx = FakeFx()
    private var settings = Settings(defaultTunnel = "wg-home", tunnels = setOf("wg-home", "wg-office"))
    private var valid = true
    private var unlocked = true
    private var now = 0L
    private val log = EventLog(null)
    private val engine = Engine(fx, { Engine.Inputs(RULES, settings, valid) }, log, { now }, { now }, { unlocked })

    private fun fire(t: Timer) {
        assertTrue(t in fx.timers, "timer $t not set: ${fx.timers}")
        fx.timers.remove(t)
        engine.onTimer(t)
    }

    private val state get() = fx.last!!

    private fun startedAt(nets: List<Iface>) {
        engine.start()
        engine.onNetworks(nets)
        if (Timer.DEBOUNCE in fx.timers) fire(Timer.DEBOUNCE)     // not set if already BLOCK is right
        fx.calls.clear()
    }

    @Test fun startBlocksFirstThenDecides() {
        engine.start()
        assertEquals(listOf("block"), fx.calls)
        assertEquals(Target.BLOCK, state.current)
        assertEquals(Cause.Starting, state.cause)
        engine.onNetworks(listOf(HOTEL))
        assertEquals(Target.BLOCK, state.current)                 // nothing lowered before debouncing
        assertEquals(Settings.DEFAULT_DEBOUNCE_MS, fx.timers[Timer.DEBOUNCE])
        fire(Timer.DEBOUNCE)
        assertEquals(listOf("block", "on:wg-home"), fx.calls)
        assertEquals(Target.ON, state.current)
        assertEquals("wg-home", state.tunnel)
    }

    @Test fun startWithoutAnyNetworkEndsOff() {
        engine.start()
        fire(Timer.DEBOUNCE)
        assertEquals(Target.OFF, state.current)
        assertEquals(Cause.Decided(Reason.NO_NETWORK), state.cause)
    }

    @Test fun trustedNetworkGoesOffAfterDebounce() {
        startedAt(listOf(HOME))
        assertEquals(Target.OFF, state.current)
        assertEquals(listOf<String>(), fx.calls)
    }

    @Test fun leavingHomeBlocksAtOnceThenOn() {
        startedAt(listOf(HOME))
        engine.onNetworks(listOf(MOBILE))
        assertEquals(listOf("block"), fx.calls)                    // more protection at once
        fire(Timer.DEBOUNCE)
        assertEquals(listOf("block", "on:wg-home"), fx.calls)
        assertEquals(Target.ON, state.current)
    }

    @Test fun comingHomeFromOnStaysOnUntilDebounced() {
        startedAt(listOf(MOBILE))
        engine.onNetworks(listOf(HOME))
        assertEquals(listOf<String>(), fx.calls)                   // ON is already protected: no teardown
        assertEquals(Target.ON, state.current)
        fire(Timer.DEBOUNCE)
        assertEquals(listOf("off"), fx.calls)
        assertEquals(Target.OFF, state.current)
    }

    @Test fun roamingDoesNothing() {
        startedAt(listOf(HOME))
        engine.onNetworks(listOf(HOME.copy(bssid = BSSID)))         // same fingerprint
        assertEquals(listOf<String>(), fx.calls)
        assertFalse(Timer.DEBOUNCE in fx.timers)
    }

    @Test fun flappingBackBeforeDebounceCancelsTheChange() {
        startedAt(listOf(HOME))
        engine.onNetworks(listOf(MOBILE))
        engine.onNetworks(listOf(HOME))                            // back within 2.5 s
        assertTrue(Timer.DEBOUNCE in fx.timers)
        fire(Timer.DEBOUNCE)
        assertEquals(Target.OFF, state.current)
        assertEquals(listOf("block", "off"), fx.calls)             // never ON in between
    }

    @Test fun tunnelStartFailureStaysBlockAndBacksOff() {
        engine.start()
        engine.onNetworks(listOf(MOBILE))
        fx.failOn = Failure(ErrorCode.TUNNEL_START_FAILED, "x")
        fire(Timer.DEBOUNCE)
        assertEquals(Target.BLOCK, state.current)
        assertEquals(ErrorCode.TUNNEL_START_FAILED, state.lastError)
        assertEquals(30_000L, fx.timers[Timer.BACKOFF])
        fire(Timer.BACKOFF)
        assertEquals(120_000L, fx.timers[Timer.BACKOFF])
        fire(Timer.BACKOFF)
        assertEquals(600_000L, fx.timers[Timer.BACKOFF])
        fx.failOn = null
        fire(Timer.BACKOFF)
        assertEquals(Target.ON, state.current)
        assertNull(state.lastError)
        assertFalse(Timer.BACKOFF in fx.timers)
        assertTrue(fx.calls.none { it == "off" })                  // errors never lead to OFF
    }

    @Test fun unreadableTunnelStopsRetryingUntilSomethingChanges() {
        engine.start()
        engine.onNetworks(listOf(MOBILE))
        fx.failOn = Failure(ErrorCode.TUNNEL_UNREADABLE, "wg-home")
        fire(Timer.DEBOUNCE)
        for (delay in listOf(30_000L, 120_000L, 600_000L)) {
            assertEquals(delay, fx.timers[Timer.BACKOFF])
            fire(Timer.BACKOFF)
        }
        assertFalse(Timer.BACKOFF in fx.timers)                    // no more alarms
        assertEquals(Target.BLOCK, state.current)
        assertEquals(ErrorCode.TUNNEL_UNREADABLE, state.lastError)

        engine.onNetworks(listOf(HOTEL))                           // network change: full series again
        fire(Timer.DEBOUNCE)
        assertEquals(30_000L, fx.timers[Timer.BACKOFF])

        fx.failOn = null
        engine.tunnelChanged("wg-home")                            // the user repaired it
        fire(Timer.DEBOUNCE)
        assertEquals(Target.ON, state.current)
        assertFalse(Timer.BACKOFF in fx.timers)
    }

    @Test fun goingOffCancelsThePendingRetry() {
        engine.start()
        engine.onNetworks(listOf(MOBILE))
        fx.failOn = Failure(ErrorCode.TUNNEL_START_FAILED, "x")
        fire(Timer.DEBOUNCE)
        assertTrue(Timer.BACKOFF in fx.timers)
        engine.pause(60_000L)
        assertEquals(Target.OFF, state.current)
        assertFalse(Timer.BACKOFF in fx.timers)
        engine.resume()
        fire(Timer.DEBOUNCE)
        assertEquals(30_000L, fx.timers[Timer.BACKOFF])            // the series starts over
    }

    @Test fun tunnelStartThatTookBlockDownRaisesBlockAgain() {
        startedAt(listOf(HOTEL))
        engine.pause(60_000L)
        fx.failOn = Failure(ErrorCode.TUNNEL_START_FAILED, "GO_ACTIVATION_ERROR_CODE", blockLost = true)
        fx.calls.clear()
        engine.resume()
        fire(Timer.DEBOUNCE)
        assertEquals(listOf("block", "on:wg-home", "block"), fx.calls)
        assertEquals(Target.BLOCK, state.current)
        assertEquals(ErrorCode.TUNNEL_START_FAILED, state.lastError)
        assertEquals(30_000L, fx.timers[Timer.BACKOFF])
        fx.calls.clear()
        fire(Timer.BACKOFF)                                        // every retry can take it down again
        assertEquals(listOf("on:wg-home", "block"), fx.calls)
        fx.failOn = null
        fire(Timer.BACKOFF)
        assertEquals(Target.ON, state.current)
        assertNull(state.lastError)
    }

    @Test fun ordinaryTunnelStartFailureLeavesBlockAlone() {
        engine.start()
        engine.onNetworks(listOf(MOBILE))
        fx.failOn = Failure(ErrorCode.TUNNEL_START_FAILED, "DNS_RESOLUTION_FAILURE")
        fx.calls.clear()
        fire(Timer.DEBOUNCE)
        assertEquals(listOf("on:wg-home"), fx.calls)
        assertEquals(Target.BLOCK, state.current)
    }

    @Test fun lostBlockThatCannotBeRaisedIsShownAsOffAndRetried() {
        engine.start()
        engine.onNetworks(listOf(MOBILE))
        fx.failOn = Failure(ErrorCode.TUNNEL_START_FAILED, "GO_ACTIVATION_ERROR_CODE", blockLost = true)
        fx.failBlock = Failure(ErrorCode.BLOCK_FAILED, "transient")
        fire(Timer.DEBOUNCE)
        assertEquals(Target.OFF, state.current)                    // never "Blocked" without an interface
        assertEquals(ErrorCode.BLOCK_FAILED, state.lastError)
        assertEquals(30_000L, fx.timers[Timer.BACKOFF])
        fx.failOn = null
        fx.failBlock = null
        fx.calls.clear()
        fire(Timer.BACKOFF)
        assertEquals(listOf("block", "on:wg-home"), fx.calls)
        assertEquals(Target.ON, state.current)
        assertNull(state.lastError)
    }

    @Test fun pauseUnderNewLockdownTurnsTheTunnelOnInsteadOfStayingOff() {
        startedAt(listOf(HOME))
        assertEquals(Target.OFF, state.current)
        settings = settings.copy(mode = Mode.STRICT)               // switched on in the system settings
        engine.pause(60_000L)
        assertEquals(Target.BLOCK, state.current)
        assertNull(state.pausedUntilElapsedMs)
        fire(Timer.DEBOUNCE)
        assertEquals(Target.ON, state.current)
    }

    @Test fun pauseIsOffUntilItEnds() {
        startedAt(listOf(MOBILE))
        engine.pause(15 * 60_000L)
        assertEquals(Target.OFF, state.current)
        assertEquals(Cause.Paused, state.cause)
        assertEquals(15 * 60_000L, state.pausedUntilElapsedMs)
        now += 15 * 60_000L
        fire(Timer.PAUSE_END)
        assertEquals(Target.BLOCK, state.current)                  // protection back at once
        fire(Timer.DEBOUNCE)
        assertEquals(Target.ON, state.current)
    }

    @Test fun lateTimerInDozeStillEndsPause() {
        startedAt(listOf(MOBILE))
        engine.pause(60_000L)
        now += 10 * 60_000L                                        // timer delayed, but a network event comes
        engine.onNetworks(listOf(MOBILE, HOTEL))
        assertEquals(Target.BLOCK, state.current)
        assertNull(state.pausedUntilElapsedMs)
    }

    @Test fun manualHoldsUntilRealNetworkChange() {
        startedAt(listOf(MOBILE))
        engine.manual(Target.OFF)
        assertEquals(Target.OFF, state.current)
        engine.onNetworks(listOf(MOBILE.copy(validated = false)))  // not a network change
        assertEquals(Target.OFF, state.current)
        engine.onNetworks(listOf(HOTEL))                           // real change: manual ends
        assertEquals(Target.BLOCK, state.current)
        assertNull(state.manual)
    }

    @Test fun manualOnAtHome() {
        startedAt(listOf(HOME))
        engine.manual(Target.ON)
        assertEquals(listOf("block", "on:wg-home"), fx.calls)
        assertEquals(Cause.Manual, state.cause)
    }

    @Test fun manualStartOfASpecificTunnel() {
        startedAt(listOf(MOBILE))                                  // ON with wg-home
        engine.manual(Target.ON, "wg-office")
        assertEquals(listOf("block", "on:wg-office"), fx.calls)   // switch goes through BLOCK
        assertEquals("wg-office", state.tunnel)
        assertEquals("wg-office", state.manualTunnel)
        engine.onNetworks(listOf(HOTEL))                           // real change: automatic again
        fire(Timer.DEBOUNCE)
        assertEquals("wg-home", state.tunnel)
        assertNull(state.manualTunnel)
    }

    @Test fun backToAutomaticAtHomeTurnsOff() {
        startedAt(listOf(HOME))
        engine.manual(Target.ON, "wg-office")
        assertEquals(Target.ON, state.current)
        engine.auto()
        assertEquals(Target.OFF, state.current)                    // trusted network: automatic says OFF
        assertNull(state.manual)
        assertNull(state.manualTunnel)
        assertEquals(Cause.Decided(Reason.TRUSTED), state.cause)
        assertTrue(Timer.DEBOUNCE !in fx.timers)
    }

    @Test fun backToAutomaticOnUntrustedNetworkProtectsAtOnce() {
        startedAt(listOf(MOBILE))
        engine.manual(Target.OFF)
        assertEquals(Target.OFF, state.current)
        fx.calls.clear()
        engine.auto()
        assertEquals(listOf("block", "on:wg-home"), fx.calls)      // gapless through BLOCK
        assertEquals(Target.ON, state.current)
        assertNull(state.manual)
    }

    @Test fun backToAutomaticWithoutManualDoesNothing() {
        startedAt(listOf(MOBILE))
        fx.calls.clear()
        engine.auto()
        assertTrue(fx.calls.isEmpty())
    }

    @Test fun manualStartOfAMissingTunnelBlocks() {
        startedAt(listOf(HOME))
        engine.manual(Target.ON, "gone")
        assertEquals(Target.BLOCK, state.current)
    }

    @Test fun strictModeIgnoresPauseAndManualOff() {
        settings = settings.copy(mode = Mode.STRICT)
        startedAt(listOf(HOME))
        assertEquals(Target.ON, state.current)                     // strict: trusted network still ON
        engine.pause(60_000L)
        engine.manual(Target.OFF)
        assertEquals(Target.ON, state.current)
        assertTrue(state.strict)
        assertNull(state.pausedUntilElapsedMs)
        assertNull(state.manual)
        assertTrue(fx.calls.none { it == "off" })
    }

    @Test fun manualOnEndsActivePause() {
        startedAt(listOf(MOBILE))
        engine.pause(60_000L)
        assertEquals(Target.OFF, state.current)
        assertEquals(60_000L, state.pausedUntilElapsedMs)
        engine.manual(Target.ON, "wg-office")
        assertEquals(Target.ON, state.current)
        assertEquals("wg-office", state.tunnel)
        assertNull(state.pausedUntilElapsedMs)
        assertFalse(Timer.PAUSE_END in fx.timers)
    }

    @Test fun startOnCaptivePortalOrWithoutTunnelUpdatesCause() {
        val portal = HOTEL.copy(captive = true, validated = false)
        startedAt(listOf(portal))
        assertEquals(Target.BLOCK, state.current)
        assertEquals(Cause.Decided(Reason.CAPTIVE), state.cause)
    }

    @Test fun backToAutomaticOnSameTunnelUpdatesCause() {
        startedAt(listOf(MOBILE))
        engine.manual(Target.ON, "wg-home")
        assertEquals(Cause.Manual, state.cause)
        engine.auto()
        assertEquals(Target.ON, state.current)
        assertEquals("wg-home", state.tunnel)
        assertEquals(Cause.Decided(Reason.UNTRUSTED), state.cause)
    }

    @Test fun blockFailureSchedulesBackoffAndRecovers() {
        fx.failBlock = Failure(ErrorCode.BLOCK_FAILED, "transient")
        engine.start()
        engine.onNetworks(listOf(MOBILE))
        fire(Timer.DEBOUNCE)
        assertEquals(Target.OFF, state.current)
        assertEquals(30_000L, fx.timers[Timer.BACKOFF])
        fx.failBlock = null
        fire(Timer.BACKOFF)
        assertEquals(Target.ON, state.current)
        assertNull(state.lastError)
        assertFalse(Timer.BACKOFF in fx.timers)
    }

    @Test fun tunnelChangedRestartsActiveTunnelAndFollowsRename() {
        startedAt(listOf(MOBILE))
        fx.calls.clear()
        engine.tunnelChanged("wg-home")
        assertEquals(listOf("block", "on:wg-home"), fx.calls)
        assertEquals(Target.ON, state.current)

        engine.manual(Target.ON, "wg-office")
        settings = settings.copy(tunnels = setOf("wg-home", "wg-work"))
        fx.calls.clear()
        engine.tunnelChanged("wg-office", "wg-work")
        assertEquals(listOf("block", "on:wg-work"), fx.calls)
        assertEquals("wg-work", state.tunnel)
        assertEquals("wg-work", state.manualTunnel)
    }

    @Test fun reconnectRestartsActiveTunnelGaplesslyThroughBlock() {
        startedAt(listOf(MOBILE))
        fx.calls.clear()
        engine.reconnect()
        assertEquals(listOf("block", "on:wg-home"), fx.calls)
        assertEquals(Target.ON, state.current)
        assertEquals("wg-home", state.tunnel)
    }

    @Test fun reconnectDoesNothingWhenOff() {
        startedAt(listOf(HOME))
        fx.calls.clear()
        engine.reconnect()
        assertTrue(fx.calls.isEmpty())
    }

    @Test fun captivePortalBlocksThenSignInThenOnAfterStability() {
        val portal = HOTEL.copy(captive = true, validated = false)
        startedAt(listOf(portal))
        assertEquals(Target.BLOCK, state.current)
        assertTrue(state.captive)
        engine.allowPortalLogin(Engine.PORTAL_LOGIN_MS)
        assertEquals(Target.OFF, state.current)                    // sign-in possible
        assertTrue(state.portalLoginActive)
        engine.onNetworks(listOf(portal.copy(captive = false, validated = true)))
        assertEquals(Target.BLOCK, state.current)                  // OFF → ON: block at once
        assertEquals(Engine.PORTAL_STABLE_MS, fx.timers[Timer.DEBOUNCE])
        fire(Timer.DEBOUNCE)
        assertEquals(Target.ON, state.current)
    }

    @Test fun portalLoginExpires() {
        startedAt(listOf(HOTEL.copy(captive = true, validated = false)))
        engine.allowPortalLogin(Engine.PORTAL_LOGIN_MS)
        now += Engine.PORTAL_LOGIN_MS
        fire(Timer.PORTAL_END)
        assertEquals(Target.BLOCK, state.current)
        assertFalse(state.portalLoginActive)
    }

    @Test fun captivePortalBlockAllowsSystemPortalAppAndRevokesOnResolve() {
        val portal = HOTEL.copy(captive = true, validated = false)
        startedAt(listOf(portal))
        assertEquals(Target.BLOCK, state.current)
        assertTrue(fx.lastBlockAllowsPortal)
        // Once the portal is resolved, the system portal bypass is revoked before ON starts
        engine.onNetworks(listOf(portal.copy(captive = false, validated = true)))
        assertEquals(Target.BLOCK, state.current)
        assertFalse(fx.lastBlockAllowsPortal)
        assertEquals(Engine.PORTAL_STABLE_MS, fx.timers[Timer.DEBOUNCE])
        fire(Timer.DEBOUNCE)
        assertEquals(Target.ON, state.current)
    }

    @Test fun autoPortalLoginPausesBrieflyWhenUnlockedAndDoesNotLoop() {
        settings = settings.copy(autoPortalLogin = true)
        val portal = HOTEL.copy(captive = true, validated = false)
        startedAt(listOf(MOBILE))
        engine.onNetworks(listOf(portal))
        assertEquals(Engine.AUTO_PORTAL_LOGIN_MS, fx.timers[Timer.PORTAL_END])
        fire(Timer.DEBOUNCE)
        assertEquals(Target.OFF, state.current)
        assertEquals(Cause.Decided(Reason.CAPTIVE_LOGIN), state.cause)
        assertTrue(state.portalLoginActive)
        // After 3 min without signing in: back to BLOCK (with portal app allowed) and no re-trigger
        now += Engine.AUTO_PORTAL_LOGIN_MS
        fire(Timer.PORTAL_END)
        assertEquals(Target.BLOCK, state.current)
        assertEquals(Cause.Decided(Reason.CAPTIVE), state.cause)
        assertTrue(fx.lastBlockAllowsPortal)
        assertFalse(state.portalLoginActive)
        assertFalse(state.autoPortalWaitingUnlock)
        assertFalse(Timer.PORTAL_END in fx.timers)
        // Manual 5-min sign-in still works afterwards
        engine.allowPortalLogin(Engine.PORTAL_LOGIN_MS)
        assertEquals(Target.OFF, state.current)
        assertEquals(Engine.PORTAL_LOGIN_MS, fx.timers[Timer.PORTAL_END])
    }

    @Test fun autoPortalLoginWaitsUntilDeviceIsUnlocked() {
        settings = settings.copy(autoPortalLogin = true)
        unlocked = false
        val portal = HOTEL.copy(captive = true, validated = false)
        startedAt(listOf(portal))
        assertEquals(Target.BLOCK, state.current)
        assertTrue(state.autoPortalWaitingUnlock)
        assertFalse(state.portalLoginActive)
        assertFalse(Timer.PORTAL_END in fx.timers)
        // Unlocking triggers the 3-min window
        unlocked = true
        engine.onDeviceUnlocked()
        assertEquals(Engine.AUTO_PORTAL_LOGIN_MS, fx.timers[Timer.PORTAL_END])
        fire(Timer.DEBOUNCE)
        assertEquals(Target.OFF, state.current)
        assertEquals(Cause.Decided(Reason.CAPTIVE_LOGIN), state.cause)
        assertFalse(state.autoPortalWaitingUnlock)
    }

    @Test fun strictModeNeverAllowsPortalBypassOrAutoLogin() {
        settings = settings.copy(mode = Mode.STRICT, autoPortalLogin = true)
        val portal = HOTEL.copy(captive = true, validated = false)
        startedAt(listOf(portal))
        assertEquals(Target.BLOCK, state.current)
        assertFalse(fx.lastBlockAllowsPortal)
        assertFalse(state.autoPortalWaitingUnlock)
        assertFalse(Timer.PORTAL_END in fx.timers)
        engine.allowPortalLogin(Engine.PORTAL_LOGIN_MS)
        assertEquals(Target.BLOCK, state.current)
        assertFalse(state.portalLoginActive)
    }

    @Test fun switchingTunnelGoesThroughBlock() {
        startedAt(listOf(MOBILE))
        settings = settings.copy(defaultTunnel = "wg-office")
        engine.reload()
        assertTrue(Timer.DEBOUNCE in fx.timers)
        fire(Timer.DEBOUNCE)
        assertEquals(listOf("block", "on:wg-office"), fx.calls)
        assertEquals("wg-office", state.tunnel)
    }

    @Test fun invalidConfigIsFailSafe() {
        valid = false
        startedAt(listOf(HOME))
        assertEquals(Target.ON, state.current)
        assertEquals(Cause.Decided(Reason.STATE_UNKNOWN), state.cause)
    }

    @Test fun stopTurnsEverythingOff() {
        startedAt(listOf(MOBILE))
        engine.pause(60_000L)
        engine.stop()
        assertEquals(Target.OFF, state.current)
        assertEquals(Cause.Stopped, state.cause)
        assertTrue(fx.timers.isEmpty())
        engine.onNetworks(listOf(HOTEL))                           // stopped: ignores events
        assertEquals(Target.OFF, state.current)
    }

    @Test fun logHasOnlyStateChanges() {
        startedAt(listOf(MOBILE))
        engine.onNetworks(listOf(MOBILE.copy(validated = false)))
        engine.onNetworks(listOf(MOBILE))
        val states = log.all().filterIsInstance<EventLog.Entry.State>().map { it.target }
        assertEquals(listOf(Target.BLOCK, Target.ON), states)
    }

    @Test fun logNamesTheNetworksThatCarryTraffic() {
        startedAt(listOf(HOME, MOBILE.copy(carriesTraffic = false)))
        val last = log.all().filterIsInstance<EventLog.Entry.State>().last()
        assertEquals(Target.OFF, last.target)
        assertEquals(listOf(EventLog.Net(Kind.WIFI, "MyWiFi")), last.nets)   // backup mobile data is left out
    }

    @Test fun offToBlockFailureRetriesWithBackoff() {
        startedAt(listOf(HOME))
        val portal = HOTEL.copy(captive = true, validated = false)
        fx.failBlock = Failure(ErrorCode.BLOCK_FAILED, "transient")
        engine.onNetworks(listOf(portal))
        assertEquals(Target.OFF, state.current)
        assertEquals(30_000L, fx.timers[Timer.BACKOFF])
        fx.failBlock = null
        fire(Timer.BACKOFF)
        assertEquals(Target.BLOCK, state.current)
        assertNull(state.lastError)
        assertFalse(Timer.BACKOFF in fx.timers)
    }

    @Test fun checkDeadlinesEndsExpiredPauseAfterDoze() {
        startedAt(listOf(MOBILE))
        engine.pause(60_000L)
        assertEquals(Target.OFF, state.current)
        now += 120_000L
        engine.checkDeadlines()
        assertEquals(Target.BLOCK, state.current)
        assertNull(state.pausedUntilElapsedMs)
    }

    @Test fun earlyPauseTimerReschedulesRemainingTime() {
        startedAt(listOf(MOBILE))
        engine.pause(60_000L)
        now += 20_000L
        fire(Timer.PAUSE_END)
        assertEquals(Target.OFF, state.current)
        assertEquals(40_000L, fx.timers[Timer.PAUSE_END])
    }
}
