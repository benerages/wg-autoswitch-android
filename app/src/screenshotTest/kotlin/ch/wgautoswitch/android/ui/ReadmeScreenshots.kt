package ch.wgautoswitch.android.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.service.TunnelStats
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Settings
import ch.wgautoswitch.decide.Target
import ch.wgautoswitch.decide.classify
import ch.wgautoswitch.decide.suggestForNetwork
import com.android.tools.screenshot.PreviewTest

/*
 * The screenshots shown in README.md and on the project page, in the light and the dark look.
 * They are rendered like the other screenshot tests, so they cannot go stale unnoticed: a UI
 * change fails the comparison. scripts/readme-screenshots.sh puts the reference images into
 * a phone frame and writes them to docs/images.
 * Only made-up data: example names, a documentation MAC range (RFC 7042), no real keys.
 */

@Preview(name = "light", widthDp = 411, heightDp = 891, showBackground = true)
@Preview(name = "dark", widthDp = 411, heightDp = 891, uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
annotation class ReadmeLooks

@PreviewTest
@ReadmeLooks
@Composable
fun ReadmeProtected() = Screen(
    UiState(tab = Tab.STATUS, snapshot = ON_THE_MOVE, network = network(MOBILE), defaultTunnel = HOME_TUNNEL, alwaysOn = true),
    stats = TunnelStats(HOME_TUNNEL, rxBytes = 48_300_000, txBytes = 6_200_000, lastHandshakeMillis = System.currentTimeMillis()),
)

@PreviewTest
@ReadmeLooks
@Composable
fun ReadmeTrusted() = Screen(
    UiState(tab = Tab.STATUS, snapshot = AT_HOME, network = network(HOME_WIFI), rules = HOME_RULES, defaultTunnel = HOME_TUNNEL, alwaysOn = true),
)

@PreviewTest
@ReadmeLooks
@Composable
fun ReadmeTunnels() = Screen(
    UiState(tab = Tab.TUNNELS, snapshot = ON_THE_MOVE, network = network(MOBILE), defaultTunnel = HOME_TUNNEL),
    stats = TunnelStats(HOME_TUNNEL, rxBytes = 48_300_000, txBytes = 6_200_000, lastHandshakeMillis = System.currentTimeMillis()),
)

@PreviewTest
@ReadmeLooks
@Composable
fun ReadmeRules() = Screen(
    UiState(tab = Tab.RULES, snapshot = AT_HOME, network = network(HOME_WIFI), rules = HOME_RULES, defaultTunnel = HOME_TUNNEL),
)

@PreviewTest
@ReadmeLooks
@Composable
fun ReadmeLog() = Screen(UiState(tab = Tab.LOG, snapshot = AT_HOME, network = network(HOME_WIFI), log = TWO_DAYS))

@PreviewTest
@ReadmeLooks
@Composable
fun ReadmeSettings() = Screen(
    UiState(settings = true, snapshot = AT_HOME, alwaysOn = true, lockdown = false, battery = BatteryMode.UNRESTRICTED, appVersion = "0.0.0"),
)

private const val HOME_TUNNEL = "wg-home"
private val TUNNELS = setOf(HOME_TUNNEL, "wg-office", "wg-travel")

private val AT_HOME = snapshot(Target.OFF, null, Reason.TRUSTED)
private val ON_THE_MOVE = snapshot(Target.ON, HOME_TUNNEL, Reason.UNTRUSTED)

private val HOME_RULES = listOf(
    Rule(
        name = "wifi-Nordlicht",
        kind = Kind.WIFI,
        tunnel = null,
        ssid = "Nordlicht",
        bssids = listOfNotNull(Mac.parse("00:00:5e:00:53", allowPrefix = true)),
        security = Security.WPA3,
        gatewayIp = "192.168.1.1",
    ),
    Rule(name = "eth-office", kind = Kind.ETHERNET, tunnel = null, dnsSuffix = "office.example", gatewayIp = "10.20.0.1"),
)

private val HOME_WIFI = Iface(
    handle = 1,
    kind = Kind.WIFI,
    ssid = "Nordlicht",
    bssid = Mac.parse("00:00:5e:00:53:0a"),
    security = Security.WPA3,
    gatewayIp = "192.168.1.1",
)
private val MOBILE = Iface(handle = 2, kind = Kind.MOBILE, metered = true)

/** The "Current network" card as MainActivity builds it: classified by the real rules. */
private fun network(iface: Iface) = CurrentNetworkState(
    networks = listOf(
        NetworkItem(classify(iface, HOME_RULES, Settings(HOME_TUNNEL, TUNNELS)), suggestForNetwork(iface, HOME_RULES)),
    ),
    tunnels = TUNNELS,
    locationGranted = true,
)

private const val HOUR = 3_600_000L
private const val MINUTE = 60_000L

/** Midnight (UTC) of a fixed day, so the rendered times do not depend on when the test runs. */
private const val DAY1 = 1_800_000_000_000L - 8 * HOUR
private const val DAY2 = DAY1 + 24 * HOUR

private val HOME_NET = listOf(EventLog.Net(Kind.WIFI, "Nordlicht"))
private val MOBILE_NET = listOf(EventLog.Net(Kind.MOBILE, null))

private fun blocked(at: Long) = EventLog.Entry.State(at, Target.BLOCK, null, EventLog.Cause.Decided(Reason.UNTRUSTED))
private fun trusted(at: Long) = EventLog.Entry.State(at, Target.OFF, null, EventLog.Cause.Decided(Reason.TRUSTED), HOME_NET)
private fun tunnelOn(at: Long, nets: List<EventLog.Net>) =
    EventLog.Entry.State(at, Target.ON, HOME_TUNNEL, EventLog.Cause.Decided(Reason.UNTRUSTED), nets)

private val TWO_DAYS = listOf(
    blocked(DAY1 + 7 * HOUR + 12 * MINUTE),
    trusted(DAY1 + 7 * HOUR + 12 * MINUTE + 3_000),
    blocked(DAY1 + 8 * HOUR + 4 * MINUTE),
    tunnelOn(DAY1 + 8 * HOUR + 4 * MINUTE + 2_000, MOBILE_NET),
    blocked(DAY1 + 12 * HOUR + 31 * MINUTE),
    tunnelOn(DAY1 + 12 * HOUR + 31 * MINUTE + 4_000, listOf(EventLog.Net(Kind.WIFI, "Station Free WiFi"))),
    blocked(DAY1 + 13 * HOUR + 15 * MINUTE),
    tunnelOn(DAY1 + 13 * HOUR + 15 * MINUTE + 2_000, MOBILE_NET),
    blocked(DAY1 + 18 * HOUR + 26 * MINUTE),
    trusted(DAY1 + 18 * HOUR + 26 * MINUTE + 3_000),
    blocked(DAY2 + 7 * HOUR + 48 * MINUTE),
    tunnelOn(DAY2 + 7 * HOUR + 48 * MINUTE + 2_000, MOBILE_NET),
    blocked(DAY2 + 9 * HOUR + 5 * MINUTE),
    tunnelOn(DAY2 + 9 * HOUR + 5 * MINUTE + 4_000, listOf(EventLog.Net(Kind.ETHERNET, null))),
    blocked(DAY2 + 17 * HOUR + 40 * MINUTE),
    tunnelOn(DAY2 + 17 * HOUR + 40 * MINUTE + 2_000, MOBILE_NET),
    blocked(DAY2 + 18 * HOUR + 9 * MINUTE),
    trusted(DAY2 + 18 * HOUR + 9 * MINUTE + 3_000),
)
