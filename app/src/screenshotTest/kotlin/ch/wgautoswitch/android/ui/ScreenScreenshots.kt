package ch.wgautoswitch.android.ui

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.service.TunnelStats
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Decision
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Target
import com.android.tools.screenshot.PreviewTest
import java.lang.reflect.Proxy

/*
 * Screenshot tests (rendered on the JVM with layoutlib, no device): the main screens at the
 * window sizes the layout switches on – 320 dp (smallest phone), 411 dp, 411 dp with 200 %
 * font, a phone in landscape, 600 dp (navigation rail) and 840 dp (two columns) – plus the
 * dark look. CI renders and compares them against the reference images in
 * src/screenshotTestDebug/reference; ./gradlew :app:updateDebugScreenshotTest renews them.
 * Only made-up data: example names, documentation addresses, no real keys.
 */

@Preview(name = "320dp", widthDp = 320, heightDp = 640, showBackground = true)
@Preview(name = "411dp", widthDp = 411, heightDp = 891, showBackground = true)
@Preview(name = "411dp-font200", widthDp = 411, heightDp = 891, fontScale = 2f, showBackground = true)
@Preview(name = "landscape", widthDp = 891, heightDp = 411, showBackground = true)
@Preview(name = "600dp", widthDp = 600, heightDp = 960, showBackground = true)
@Preview(name = "840dp", widthDp = 840, heightDp = 1200, showBackground = true)
@Preview(name = "411dp-dark", widthDp = 411, heightDp = 891, uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
annotation class WindowSizes

@PreviewTest
@WindowSizes
@Composable
fun StatusTrustedScreenshot() = Screen(UiState(tab = Tab.STATUS, snapshot = TRUSTED, network = NETWORK, defaultTunnel = "wg-home"))

@PreviewTest
@WindowSizes
@Composable
fun StatusProtectedScreenshot() = Screen(
    UiState(tab = Tab.STATUS, snapshot = PROTECTED, network = NETWORK, defaultTunnel = "wg-home", alwaysOn = false),
)

@PreviewTest
@WindowSizes
@Composable
fun TunnelsScreenshot() = Screen(UiState(tab = Tab.TUNNELS, snapshot = PROTECTED, network = NETWORK, defaultTunnel = "wg-home"))

@PreviewTest
@WindowSizes
@Composable
fun TunnelEditorScreenshot() = Screen(
    UiState(
        tab = Tab.TUNNELS,
        snapshot = PROTECTED,
        network = NETWORK,
        defaultTunnel = "wg-home",
        editor = EditorState.open("wg-travel", EXAMPLE_CONFIG),
    ),
)

@PreviewTest
@WindowSizes
@Composable
fun RulesScreenshot() = Screen(UiState(tab = Tab.RULES, snapshot = TRUSTED, network = NETWORK, rules = RULES, defaultTunnel = "wg-home"))

@PreviewTest
@WindowSizes
@Composable
fun LogScreenshot() = Screen(UiState(tab = Tab.LOG, snapshot = TRUSTED, network = NETWORK, log = LOG))

@PreviewTest
@WindowSizes
@Composable
fun SettingsScreenshot() = Screen(
    UiState(settings = true, snapshot = PROTECTED, alwaysOn = true, lockdown = false, battery = BatteryMode.OPTIMIZED, appVersion = "0.0.0"),
)

@Composable
internal fun Screen(state: UiState, stats: TunnelStats? = null) {
    WgasTheme(dark = isSystemInDarkTheme()) {
        MainScreen(state.copy(visible = false), statsProvider = { stats }, actions = NO_ACTIONS)
    }
}

/** Every action does nothing: the screenshots only render. */
private val NO_ACTIONS: MainActions = Proxy.newProxyInstance(
    MainActions::class.java.classLoader,
    arrayOf(MainActions::class.java),
) { _, _, _ -> null } as MainActions

private val NETWORK = CurrentNetworkState(tunnels = setOf("wg-home", "wg-travel"), locationGranted = true)

internal fun snapshot(current: Target, tunnel: String?, reason: Reason) = Engine.Snapshot(
    current = current,
    tunnel = tunnel,
    cause = EventLog.Cause.Decided(reason),
    strict = false,
    pausedUntilElapsedMs = null,
    manual = null,
    manualTunnel = null,
    captive = false,
    portalLoginActive = false,
    lastError = null,
    decision = Decision(current, tunnel, reason),
)

private val TRUSTED = snapshot(Target.OFF, null, Reason.TRUSTED)
private val PROTECTED = snapshot(Target.ON, "wg-home", Reason.UNTRUSTED)

private val RULES = listOf(
    Rule(name = "Home", kind = Kind.WIFI, tunnel = null, ssid = "Example Home", security = Security.WPA3),
    Rule(name = "Office", kind = Kind.ETHERNET, tunnel = null, dnsSuffix = "corp.example", gatewayIp = "192.0.2.1"),
    Rule(name = "Café", kind = Kind.WIFI, tunnel = "wg-travel", ssid = "Example Café", security = Security.OPEN),
)

private const val DAY = 86_400_000L
private const val T0 = 1_800_000_000_000L

private val LOG = listOf(
    EventLog.Entry.State(T0, Target.OFF, null, EventLog.Cause.Decided(Reason.TRUSTED), listOf(EventLog.Net(Kind.WIFI, "Example Home"))),
    EventLog.Entry.State(T0 + 3_600_000, Target.BLOCK, null, EventLog.Cause.Decided(Reason.UNTRUSTED)),
    EventLog.Entry.State(T0 + 3_604_000, Target.ON, "wg-home", EventLog.Cause.Decided(Reason.UNTRUSTED), listOf(EventLog.Net(Kind.MOBILE, null))),
    EventLog.Entry.Error(T0 + DAY, EventLog.ErrorCode.TUNNEL_START_FAILED, "handshake timeout"),
    EventLog.Entry.State(T0 + DAY + 60_000, Target.BLOCK, null, EventLog.Cause.Decided(Reason.NO_TUNNEL)),
)

/** Documentation addresses (RFC 5737) and an all-zero placeholder key, never a real one. */
private const val EXAMPLE_CONFIG = """[Interface]
PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
Address = 10.0.0.2/32
DNS = 192.0.2.53

[Peer]
PublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
Endpoint = vpn.example.org:51820
AllowedIPs = 0.0.0.0/0
"""
