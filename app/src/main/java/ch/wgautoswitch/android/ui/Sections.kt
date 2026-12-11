package ch.wgautoswitch.android.ui

import android.os.SystemClock
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.service.TunnelStall
import ch.wgautoswitch.android.service.TunnelStats
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Target
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.delay

/** Why Wi-Fi rules cannot work for the background service right now. */
enum class LocationHint { NEED_ALWAYS, LOCATION_OFF }

/** User actions of the status section; MainActivity turns them into service commands. */
interface StatusActions {
    fun fixLocation(hint: LocationHint)
    fun start()
    fun stop()
    fun pause(minutes: Int)
    fun resume()
    fun manual(on: Boolean)
    fun openSettings()
    /** End manual switching. */
    fun auto()
    fun portalLogin()
    fun openInternetPanel()
    /** Switch directly to [tunnel], or open the Tunnels tab if null (more than one alternative). */
    fun tryOtherTunnel(tunnel: String?)
    /** Restart the active tunnel cleanly through BLOCK (e.g. fresh DNS for DynDNS). */
    fun reconnect()
    fun openVpnSettings()
    /** App info, where Android keeps the app's battery setting. */
    fun openBatterySettings()
    /** Close the "Always-on VPN is off" hint for good (Settings keeps showing the state). */
    fun dismissAlwaysOnHint()
}

/**
 * Status tab (design "1 · status card"): one coloured card with state, reason, the
 * counters of a running tunnel and exactly one main action; rarely used actions (pause,
 * stop protection) sit below in a quiet list. [stats] is only fetched while visible.
 */
fun LazyListScope.statusSection(
    s: Engine.Snapshot?,
    tunnels: Set<String>,
    stall: TunnelStall?,
    locationHint: LocationHint?,
    /** Always-on VPN is known to be off and the user has not closed the hint. */
    alwaysOnOff: Boolean,
    battery: BatteryMode,
    statsProvider: () -> TunnelStats?,
    visible: Boolean,
    actions: StatusActions,
    afterTitle: LazyListScope.() -> Unit = {},
) {
    item(key = "status-header") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.tab_status),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
            )
            IconButton(onClick = actions::openSettings) {
                Icon(SETTINGS_ICON, contentDescription = stringResource(R.string.settings_title))
            }
        }
    }
    afterTitle()
    item(key = "status") { StatusCard(s, statsProvider, visible, actions) }
    if (s?.strict == true) {
        item(key = "status-strict-hint") {
            Hint(stringResource(R.string.hint_strict_mode), warn = true) {
                OutlinedButton(onClick = actions::openVpnSettings) {
                    Text(stringResource(R.string.action_open_vpn_settings))
                }
            }
        }
    }
    // Known off from Android itself (so no lockdown either); the app's strict mode does not matter
    if (s != null && alwaysOnOff) {
        item(key = "status-always-on-hint") {
            CompactHint(
                text = stringResource(R.string.hint_always_on_short),
                actionLabel = stringResource(R.string.action_turn_on),
                onAction = actions::openVpnSettings,
                onDismiss = actions::dismissAlwaysOnHint,
            )
        }
    }
    if (battery == BatteryMode.RESTRICTED) {
        item(key = "status-battery-hint") {
            Hint(stringResource(R.string.hint_battery_restricted), warn = true) {
                OutlinedButton(onClick = actions::openBatterySettings) {
                    Text(stringResource(R.string.action_open_battery_settings))
                }
            }
        }
    }
    if (s != null && s.current == Target.ON && stall != null && stall.tunnel == s.tunnel) {
        val others = tunnels.filter { it != s.tunnel }.sorted()
        item(key = "status-stall") {
            TunnelStallCard(
                stall = stall,
                strict = s.strict,
                otherTunnels = others,
                actions = actions,
            )
        }
    }
    if (s == null && tunnels.isEmpty()) {
        item(key = "status-no-tunnel") { Hint(stringResource(R.string.hint_no_tunnel), warn = true) }
    }
    // Manual switching itself is shown in the card (one main action "Back to automatic");
    // a separate card only for the dangerous case: switched off where protection is due
    if (s != null && s.manual != null && isUnprotectedManual(s)) {
        item(key = "status-manual") { ManualBanner(s, onAuto = null) }
    }
    if (locationHint != null) {
        item(key = "status-location") {
            val (text, button) = when (locationHint) {
                LocationHint.NEED_ALWAYS -> R.string.hint_background_location to R.string.action_allow_always
                LocationHint.LOCATION_OFF -> R.string.hint_location_off to R.string.action_location_settings
            }
            Hint(stringResource(text), warn = true) {
                OutlinedButton(onClick = { actions.fixLocation(locationHint) }) { Text(stringResource(button)) }
            }
        }
    }
    if (s != null) {
        item(key = "status-more") { MoreActions(s, actions) }
    }
}

@Composable
private fun StatusCard(s: Engine.Snapshot?, statsProvider: () -> TunnelStats?, visible: Boolean, actions: StatusActions) {
    val sc = WgasTheme.state
    val res = LocalResources.current
    val (bgTarget, fgTarget) = when (s?.current) {
        null, Target.OFF -> sc.offSurface to sc.offOnSurface
        Target.BLOCK -> sc.block to sc.onBlock
        Target.ON -> sc.on to sc.onOn
    }
    // The one deliberate motion of the app: the card fades into the new state colour, so a
    // switch is noticed. "Remove animations" (animator duration scale 0) makes it jump.
    val reduceMotion = rememberReduceMotion()
    val spec: AnimationSpec<Color> = if (reduceMotion) snap() else tween(durationMillis = 250)
    val bg by animateColorAsState(bgTarget, spec, label = "status-bg")
    val fg by animateColorAsState(fgTarget, spec, label = "status-fg")
    // Exactly one main action, the one that fits the state; manual switching may add a quiet
    // second one (the opposite switch), so "Back to automatic" stays the obvious way out.
    // Filled only for what the user needs to do (start, resume, sign in, back to automatic);
    // overriding the automation ("switch on anyway", "switch off") is optional and stays outlined.
    val main: Pair<Int, () -> Unit>?
    var mainNeeded = true
    var second: Pair<Int, () -> Unit>? = null
    when {
        s == null -> main = R.string.action_start to actions::start
        s.pausedUntilElapsedMs != null && !s.strict -> main = R.string.action_resume to actions::resume
        s.captive && !s.portalLoginActive && !s.strict -> main = R.string.action_portal_login to actions::portalLogin
        s.manual != null -> {
            main = R.string.action_back_to_auto to actions::auto
            if (!s.strict) {
                second = if (s.manual == Target.ON) {
                    R.string.action_switch_off_tunnel to { actions.manual(false) }
                } else {
                    R.string.action_switch_on_anyway to { actions.manual(true) }
                }
            }
        }
        s.current == Target.OFF -> {
            main = R.string.action_switch_on_anyway to { actions.manual(true) }
            mainNeeded = false
        }
        s.current == Target.ON && !s.strict -> {
            main = R.string.action_switch_off_tunnel to { actions.manual(false) }
            mainNeeded = false
        }
        else -> main = null
    }
    val trusted = s?.isTrustedOff() == true
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Shield beside the title only; the reason runs the full width below
            // Live region: TalkBack announces a new state even while the user is elsewhere on screen
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                StateShield(s?.current, fg, bg, Modifier.size(32.dp), trusted = trusted)
                Column {
                    // "Protected" alone as the title; the tunnel goes below, so the state stays the
                    // biggest word and the title wraps well with large text
                    Text(cardTitleText(s), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    if (s?.current == Target.ON && s.tunnel != null) {
                        Text(stringResource(R.string.status_via_tunnel, s.tunnel), style = MaterialTheme.typography.titleMedium)
                    } else if (trusted) {
                        Text(stringResource(R.string.status_trusted_sub), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            Text(
                when {
                    s == null -> stringResource(R.string.status_not_running_hint)
                    trusted -> stringResource(R.string.status_trusted_text)
                    else -> stringResource(causeText(s.cause))
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            if (s?.strict == true) Text(stringResource(R.string.status_strict), style = MaterialTheme.typography.bodyMedium)
            s?.lastError?.let { Text(stringResource(it.label()), style = MaterialTheme.typography.bodyMedium) }
            val pauseDeadline = s?.pausedUntilElapsedMs?.takeIf { !s.strict }
            var nowElapsed by remember(pauseDeadline) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
            LaunchedEffect(visible, pauseDeadline) {
                while (visible && pauseDeadline != null) {
                    nowElapsed = SystemClock.elapsedRealtime()
                    delay(30_000)
                }
            }
            pauseDeadline?.let { until ->
                val rem = (until - nowElapsed).coerceAtLeast(0)
                val min = ((rem + 59_999) / 60_000).toInt().coerceAtLeast(1)
                Text(res.getQuantityString(R.plurals.status_paused_for, min, min), style = MaterialTheme.typography.bodyMedium)
            }
            StatusStats(s, statsProvider)
            if (main != null && mainNeeded) {
                Button(
                    onClick = main.second,
                    colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(stringResource(main.first), fontWeight = FontWeight.Bold) }
            } else if (main != null) {
                OutlinedButton(
                    onClick = main.second,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = fg),
                    border = BorderStroke(1.dp, fg.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(main.first)) }
            }
            second?.let { (label, onClick) ->
                TextButton(
                    onClick = onClick,
                    colors = ButtonDefaults.textButtonColors(contentColor = fg),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(label), textDecoration = TextDecoration.Underline) }
            }
        }
    }
}

/** Leaf composable so 1 Hz counter ticks only recompose the stats row, not the whole screen. */
@Composable
private fun StatusStats(s: Engine.Snapshot?, statsProvider: () -> TunnelStats?) {
    val running = statsProvider()?.takeIf { s?.current == Target.ON && it.tunnel == s.tunnel } ?: return
    val ctx = LocalContext.current
    StatsBlock(
        listOf(
            stringResource(R.string.stats_received) to Formatter.formatShortFileSize(ctx, running.rxBytes),
            stringResource(R.string.stats_sent) to Formatter.formatShortFileSize(ctx, running.txBytes),
            stringResource(R.string.stats_handshake) to handshakeText(running.lastHandshakeMillis),
        ),
        labelColor = Color.Unspecified,     // card's content colour
        labelStyle = MaterialTheme.typography.bodySmall,
        valueStyle = MaterialTheme.typography.titleMedium,
        valueWeight = FontWeight.Bold,
    )
}

/** Quiet list below the card: pause (folds open) and stopping protection (asks first). */
@Composable
private fun MoreActions(s: Engine.Snapshot, actions: StatusActions) {
    var pauseOpen by rememberSaveable { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    val chevronTurn by animateFloatAsState(
        targetValue = if (pauseOpen) 180f else 0f,
        animationSpec = if (rememberReduceMotion()) snap() else tween(durationMillis = 200),
        label = "pause-chevron",
    )
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            if (!s.strict && s.pausedUntilElapsedMs == null) {
                TextButton(
                    onClick = { pauseOpen = !pauseOpen },
                    shape = RectangleShape,
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .semantics {
                            if (pauseOpen) {
                                collapse {
                                    pauseOpen = false
                                    true
                                }
                            } else {
                                expand {
                                    pauseOpen = true
                                    true
                                }
                            }
                        },
                ) {
                    Text(stringResource(R.string.pause_label), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    // Chevron down that turns up when open: this folds open in place, it does not
                    // lead to another screen (which a "›" would promise)
                    Icon(
                        CHEVRON_DOWN,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.rotate(chevronTurn),
                    )
                }
                if (pauseOpen) {
                    Box(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 12.dp)) {
                        ButtonFlow {
                            for ((m, label) in listOf(15 to R.string.pause_15min, 60 to R.string.pause_1h, 480 to R.string.pause_8h)) {
                                OutlinedButton(
                                    onClick = {
                                        pauseOpen = false
                                        actions.pause(m)
                                    },
                                    contentPadding = CompactButtonPadding,
                                    modifier = Modifier.weight(1f),
                                ) { Text(stringResource(label)) }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            TextButton(
                onClick = { confirmStop = true },
                shape = RectangleShape,
                contentPadding = PaddingValues(horizontal = 18.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                // Neutral, not in a warning colour: the confirmation protects, and orange/amber
                // belongs to BLOCK alone
                Text(stringResource(R.string.action_stop_ellipsis), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            }
        }
    }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.confirm_stop_title)) },
            text = { DialogText(stringResource(R.string.confirm_stop_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmStop = false
                        actions.stop()
                    },
                ) { Text(stringResource(R.string.action_stop)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** Ring log, newest first (A10), grouped by day; a dot in the state colour marks each entry. */
internal fun LazyListScope.logSection(lines: List<LogLine>, onClear: () -> Unit) {
    item(key = "log-title") { LogHeader(hasEntries = lines.isNotEmpty(), onClear = onClear) }
    if (lines.isEmpty()) {
        item(key = "log-empty") { Hint(stringResource(R.string.log_empty), warn = false) }
    }
    var lastDay: Long? = null
    lines.forEachIndexed { i, line ->
        val day = dayStart(line.atMillis)
        if (day != lastDay) {
            lastDay = day
            item(key = "log-day-$i-$day") { LogDay(day) }
        }
        item(key = "log-$i-${line.atMillis}") { LogRow(line) }
    }
}

@Composable
private fun LogHeader(hasEntries: Boolean, onClear: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.log_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(start = 4.dp, top = 12.dp).semantics { heading() },
        )
        if (hasEntries) {
            TextButton(onClick = { confirmClear = true }) {
                Text(stringResource(R.string.action_clear_log))
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.confirm_clear_log_title)) },
            text = { DialogText(stringResource(R.string.confirm_clear_log_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    },
                ) { Text(stringResource(R.string.action_clear_log)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun LogDay(dayStart: Long) {
    val locale = LocalResources.current.configuration.locales[0]
    val dateFormat = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    val text = when {
        DateUtils.isToday(dayStart) -> stringResource(R.string.log_today)
        DateUtils.isToday(dayStart + DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.log_yesterday)
        else -> dateFormat.format(Date(dayStart))
    }
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
    )
}

@Composable
private fun LogRow(line: LogLine) {
    val sc = WgasTheme.state
    val locale = LocalResources.current.configuration.locales[0]
    val timeFormat = remember(locale) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
    val dateTimeFormat = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale) }
    val time = timeFormat.format(Date(line.atMillis))
    val bg = MaterialTheme.colorScheme.background
    // First line: the state reached and where; second line, quieter: why, and the brief BLOCK
    // every network change passes through first. The symbol repeats the status card's
    // shield shapes, so the states differ in shape, not only in colour.
    val head: String
    val why: String?
    val symbol: @Composable () -> Unit
    when (line) {
        is LogLine.State -> {
            val e = line.to
            val where = e.nets.map { netText(it) }.joinToString(", ")
            val state = logStateText(e)
            head = if (where.isEmpty()) state else "$state · $where"
            // The brief BLOCK before it stays visible with its own time (leak test: compare
            // packet times with the log, docs/SECURITY.md)
            // with its date if it happened the day before (the line sits under the later day)
            val blockedAt = line.from?.let {
                val format = if (dayStart(it.atMillis) == dayStart(e.atMillis)) timeFormat else dateTimeFormat
                "${stringResource(R.string.status_title_block)} ${format.format(Date(it.atMillis))}"
            }
            why = listOfNotNull(stringResource(causeText(e.cause)), blockedAt).joinToString(" · ")
            val colour = when (e.target) {
                Target.OFF -> sc.offDot
                Target.BLOCK -> sc.block
                Target.ON -> sc.on
            }
            symbol = { StateShield(e.target, colour, bg, Modifier.size(LOG_SYMBOL), trusted = isTrustedOff(e.target, e.cause)) }
        }
        // Errors in the error colour and with their own sign, never in the BLOCK colour:
        // blocked is a safe state
        is LogLine.Error -> {
            head = stringResource(line.entry.code.label())
            why = line.entry.detail
            symbol = { Icon(ERROR_ICON, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(LOG_SYMBOL)) }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            time,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.widthIn(min = 44.dp),
        )
        Box(Modifier.padding(top = 1.dp)) { symbol() }
        Column {
            Text(
                head,
                style = MaterialTheme.typography.bodyMedium,
                color = if (line is LogLine.Error) sc.warnOnSurface else MaterialTheme.colorScheme.onSurface,
            )
            if (why != null) {
                Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val LOG_SYMBOL = 18.dp

/** Circle with an exclamation mark: an error, distinct from every state shield. */
private val ERROR_ICON = outlineIcon("M12,3.5 a8.5,8.5 0 1 0 0.001,0 Z M12,7.5 v5.5 M12,16.4 v0.1")

@Composable
private fun logStateText(e: EventLog.Entry.State): String = when (e.target) {
    Target.OFF -> stringResource(if (isTrustedOff(e.target, e.cause)) R.string.status_title_trusted else R.string.status_title_off)
    Target.BLOCK -> stringResource(R.string.status_title_block)
    Target.ON -> stringResource(R.string.status_title_on, e.tunnel.orEmpty())
}

/** "Nordlicht" for Wi-Fi, "Ethernet (home.lan)", "Mobile data"; the kind alone if no name is known. */
@Composable
private fun netText(n: EventLog.Net): String {
    val kind = stringResource(n.kind.label())
    return when {
        n.name == null -> kind
        n.kind == Kind.WIFI -> n.name
        else -> "$kind (${n.name})"
    }
}

/** Local midnight of the day containing [millis]. */
private fun dayStart(millis: Long): Long = Calendar.getInstance().run {
    timeInMillis = millis
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
    timeInMillis
}

/**
 * Shown while the user switched manually: it lasts until the next network change, and one
 * tap returns to automatic now. Turned off on a network the automation would protect, it
 * says plainly that traffic flows unprotected.
 */
@Composable
internal fun ManualBanner(s: Engine.Snapshot, onAuto: (() -> Unit)?) {
    val sc = WgasTheme.state
    val unprotected = isUnprotectedManual(s)
    val bg = if (unprotected) sc.warnSurface else MaterialTheme.colorScheme.primaryContainer
    val fg = if (unprotected) sc.warnOnSurface else MaterialTheme.colorScheme.onPrimaryContainer
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (unprotected) R.string.manual_unprotected_title else R.string.manual_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(if (unprotected) R.string.manual_unprotected_text else R.string.manual_text),
                style = MaterialTheme.typography.bodyMedium,
            )
            // On the status tab the card above carries "Back to automatic"; no second button
            if (onAuto != null) {
                Button(
                    onClick = onAuto,
                    colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
                ) { Text(stringResource(R.string.action_back_to_auto)) }
            }
        }
    }
}

/** Switched off by hand on a network the automation would protect: traffic flows unprotected. */
internal fun isUnprotectedManual(s: Engine.Snapshot): Boolean =
    s.current == Target.OFF && s.decision?.target?.let { it != Target.OFF } == true

/**
 * Plain-language explanation shown when the running WireGuard tunnel gets no response
 * (e.g. a Wi-Fi firewall blocking UDP 51820), offering safe and understandable options.
 */
@Composable
private fun TunnelStallCard(
    stall: TunnelStall,
    strict: Boolean,
    otherTunnels: List<String>,
    actions: StatusActions,
) {
    val sc = WgasTheme.state
    var confirmBypass by remember { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = sc.warnSurface, contentColor = sc.warnOnSurface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(R.string.stall_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(if (stall.onValidatedWifi) R.string.stall_text_wifi else R.string.stall_text_general),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (stall.onWifi) {
                Button(
                    onClick = actions::openInternetPanel,
                    colors = ButtonDefaults.buttonColors(containerColor = sc.warnOnSurface, contentColor = sc.warnSurface),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.action_switch_mobile), fontWeight = FontWeight.Bold) }
                Text(
                    stringResource(R.string.stall_mobile_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(
                onClick = actions::reconnect,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = sc.warnOnSurface),
                border = BorderStroke(1.dp, sc.warnOnSurface.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.action_reconnect_tunnel)) }
            Text(
                stringResource(R.string.stall_reconnect_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            if (otherTunnels.isNotEmpty()) {
                val single = otherTunnels.singleOrNull()
                OutlinedButton(
                    onClick = { actions.tryOtherTunnel(single) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = sc.warnOnSurface),
                    border = BorderStroke(1.dp, sc.warnOnSurface.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (single != null) stringResource(R.string.action_try_tunnel, single)
                        else stringResource(R.string.action_try_other_tunnel),
                    )
                }
                Text(
                    stringResource(R.string.stall_other_tunnel_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (strict) {
                Text(
                    stringResource(R.string.stall_strict_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                TextButton(
                    onClick = { confirmBypass = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = sc.warnOnSurface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(if (stall.onWifi) R.string.action_continue_no_vpn_wifi else R.string.action_continue_no_vpn),
                        textDecoration = TextDecoration.Underline,
                    )
                }
            }
        }
    }
    if (confirmBypass) {
        AlertDialog(
            onDismissRequest = { confirmBypass = false },
            title = { Text(stringResource(R.string.confirm_stall_off_title)) },
            text = { DialogText(stringResource(R.string.confirm_stall_off_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmBypass = false
                        actions.manual(false)
                    },
                ) {
                    Text(stringResource(R.string.action_switch_off_until_change))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBypass = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/**
 * A recommendation, not a problem: one short line, a text button and a close button, so it
 * does not compete with the status card above.
 */
@Composable
private fun CompactHint(text: String, actionLabel: String, onAction: () -> Unit, onDismiss: () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            TextButton(onClick = onAction) { Text(actionLabel) }
            IconButton(onClick = onDismiss) {
                Icon(CLOSE_ICON, contentDescription = stringResource(R.string.action_dismiss_hint))
            }
        }
    }
}

private val CLOSE_ICON = outlineIcon("M7,7 L17,17 M17,7 L7,17")

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp).semantics { heading() },
    )
}

/** Title of the status card: the state alone; the tunnel name is shown below it. */
@Composable
private fun cardTitleText(s: Engine.Snapshot?): String = stringResource(
    when (s?.current) {
        null -> R.string.status_title_not_running
        Target.OFF -> if (s.isTrustedOff()) R.string.status_title_trusted else R.string.status_title_off
        Target.BLOCK -> R.string.status_title_block
        Target.ON -> R.string.status_title_protected
    },
)
