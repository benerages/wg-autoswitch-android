package ch.wgautoswitch.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.service.ApLearner
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.service.TunnelStall
import ch.wgautoswitch.android.service.TunnelStats
import ch.wgautoswitch.android.ui.theme.ThemeMode
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Target
import kotlinx.coroutines.delay

enum class Tab { STATUS, TUNNELS, RULES, LOG }

/** Everything the screens show; built by MainActivity from the service and the stores. */
data class UiState(
    val tab: Tab = Tab.STATUS,
    val snapshot: Engine.Snapshot? = null,
    val network: CurrentNetworkState = CurrentNetworkState(),
    val defaultTunnel: String? = null,
    val rules: List<Rule> = emptyList(),
    val locationHint: LocationHint? = null,
    val log: List<EventLog.Entry> = emptyList(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoPortalLogin: Boolean = false,
    val tunnelStall: TunnelStall? = null,
    val message: Message? = null,
    val editor: EditorState? = null,
    val ruleEditor: RuleEditorState? = null,
    val apPicker: ApPickerState? = null,
    val keepaliveImport: KeepaliveImportState? = null,
    val confirmRulesImport: Boolean = false,
    /** Full backup (tunnels + rules, password-encrypted) dialog, or null. */
    val backup: BackupDialog? = null,
    val learning: ApLearner.Session? = null,
    /** Prominent disclosure before a location permission prompt (Google Play policy). */
    val locationDisclosure: LocationRequest? = null,
    /** Settings page (appearance, about) behind the gear on the status tab. */
    val settings: Boolean = false,
    val appVersion: String = "",
    /** true between onStart and onStop – nothing polls while the app is not visible. */
    val visible: Boolean = false,
    /** Always-on VPN for this app; null while the service is not running (then unknown). */
    val alwaysOn: Boolean? = null,
    /** Android's "Block connections without VPN"; null while the service is not running. */
    val lockdown: Boolean? = null,
    /** The user closed the "Always-on VPN is off" hint on the status tab. */
    val alwaysOnHintDismissed: Boolean = false,
    val battery: BatteryMode = BatteryMode.OPTIMIZED,
)

/** The app's battery setting as Android reports it ("App battery usage" on Android 12+). */
enum class BatteryMode { UNRESTRICTED, OPTIMIZED, RESTRICTED }

interface MainActions : StatusActions, TunnelActions, RuleActions {
    fun selectTab(tab: Tab)
    fun saveTrusted(rule: Rule)
    fun grantLocation()
    fun setThemeMode(mode: ThemeMode)
    fun setAutoPortalLogin(enabled: Boolean)
    fun exportRules()
    fun importRules()
    fun confirmImportRules()
    fun dismissImportRules()
    fun chooseExport()
    fun chooseImport()
    fun exportBackup()
    fun importBackup()
    fun chooseBackupPassword(password: String)
    fun openBackup(password: String)
    fun confirmBackupImport()
    fun dismissBackup()
    fun sendTransfer()
    fun sendTransferAnyway()
    fun scanReceiveCode()
    fun receiveTransfer()
    fun scanTransfer()
    fun clearLog()
    fun openAppLanguage()
    fun removeKeepalive(tunnel: String)
    fun requestStats()
    fun updateEditor(state: EditorState)
    fun saveTunnel(oldName: String, newName: String, text: String)
    fun closeEditor()
    fun updateRuleForm(form: RuleForm)
    fun scanApsForRuleEditor()
    fun updateTlsHost(host: String)
    fun probeTlsPin()
    fun saveRule(originalName: String?, form: RuleForm)
    fun closeRuleEditor()
    fun confirmApPicker(selected: Set<Mac>)
    fun dismissApPicker()
    fun confirmKeepaliveImport(removeKeepalive: Boolean)
    fun dismissKeepaliveImport()
    fun scanLearningNow()
    fun applyLearning()
    fun cancelLearning()
    fun acceptLocationDisclosure()
    fun dismissLocationDisclosure()
    fun closeSettings()
    fun openSourceCode()
}

/** Which location permission prompt follows the disclosure. */
enum class LocationRequest { WHILE_IN_USE, ALL_THE_TIME }

@Composable
fun MainScreen(state: UiState, statsProvider: () -> TunnelStats?, actions: MainActions) {
    if (state.locationDisclosure != null) {
        LocationDisclosureDialog(actions::acceptLocationDisclosure, actions::dismissLocationDisclosure)
    }
    state.apPicker?.let { picker ->
        ApPickerDialog(picker, actions::confirmApPicker, actions::dismissApPicker)
    }
    state.keepaliveImport?.let { ka ->
        KeepaliveImportDialog(ka, actions::confirmKeepaliveImport, actions::dismissKeepaliveImport)
    }
    state.backup?.let { BackupDialogHost(it, actions) }
    if (state.confirmRulesImport) {
        AlertDialog(
            onDismissRequest = actions::dismissImportRules,
            title = { Text(stringResource(R.string.confirm_import_rules_title)) },
            text = { DialogText(stringResource(R.string.confirm_import_rules_text)) },
            confirmButton = { TextButton(onClick = actions::confirmImportRules) { Text(stringResource(R.string.action_import)) } },
            dismissButton = { TextButton(onClick = actions::dismissImportRules) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    // An open editor is a full screen on phones and the right pane beside the list on wide
    // screens (list-detail); settings are always a page of their own
    val pane: EditorPane? = state.editor?.let { e ->
        EditorPane(actions::closeEditor) { m ->
            TunnelEditor(e, actions::updateEditor, actions::saveTunnel, actions::closeEditor, m)
        }
    } ?: state.ruleEditor?.let { r ->
        EditorPane(actions::closeRuleEditor) { m ->
            RuleEditor(
                r,
                actions::updateRuleForm,
                actions::scanApsForRuleEditor,
                actions::updateTlsHost,
                actions::probeTlsPin,
                actions::saveRule,
                actions::closeRuleEditor,
                m,
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val expanded = maxWidth >= EXPANDED_BREAKPOINT
        when {
            pane != null && !expanded -> FullScreenEditor(pane)
            pane == null && state.settings -> SettingsPage(state, actions)
            else -> TabsLayout(state, statsProvider, actions, rail = maxWidth >= MEDIUM_BREAKPOINT, expanded = expanded, pane = pane)
        }
    }
}

/** The tunnel or rule editor, with what closes it (back arrow, Cancel, back gesture). */
private class EditorPane(val onClose: () -> Unit, val content: @Composable (Modifier) -> Unit)

@Composable
private fun FullScreenEditor(pane: EditorPane) {
    PredictiveBackContainer(onBack = pane.onClose) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { inner ->
            Box(Modifier.padding(inner).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                pane.content(Modifier.widthIn(max = ADAPTIVE_MAX_WIDTH))
            }
        }
    }
}

@Composable
private fun SettingsPage(state: UiState, actions: MainActions) {
    val settingsList = rememberLazyListState()
    PredictiveBackContainer(onBack = actions::closeSettings) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = { SettingsTopBar(scrolled = settingsList.canScrollBackward, onBack = actions::closeSettings) },
        ) { inner ->
            Box(Modifier.padding(inner).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    state = settingsList,
                    modifier = Modifier.widthIn(max = ADAPTIVE_MAX_WIDTH).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    settingsScreen(
                        themeMode = state.themeMode,
                        autoPortalLogin = state.autoPortalLogin,
                        strict = state.snapshot?.strict == true,
                        alwaysOn = state.alwaysOn,
                        lockdown = state.lockdown,
                        battery = state.battery,
                        rulesDamaged = state.network.rulesError != null,
                        message = state.message,
                        version = state.appVersion,
                        actions = actions,
                    )
                }
            }
        }
    }
}

/**
 * The four tabs with a bottom bar (compact) or a navigation rail (from [MEDIUM_BREAKPOINT]).
 * From [EXPANDED_BREAKPOINT] the page gets a second column: an open editor, or on the
 * status tab the current network beside the status card.
 */
@Composable
private fun TabsLayout(
    state: UiState,
    statsProvider: () -> TunnelStats?,
    actions: MainActions,
    rail: Boolean,
    expanded: Boolean,
    pane: EditorPane?,
) {
    val reversedLogLines = remember(state.log) { logLines(state.log).asReversed() }
    // AP learning sits right below the tab's title, on the two tabs where it matters
    val learning: LazyListScope.() -> Unit = {
        state.learning?.let { learn ->
            item(key = "learning") {
                LearningBanner(learn, state.visible, actions::scanLearningNow, actions::applyLearning, actions::cancelLearning)
            }
        }
    }
    val network: LazyListScope.() -> Unit = { networkSection(state.network, actions::saveTrusted, actions::grantLocation) }
    /** [withNetwork] false when the current network has a column of its own. */
    fun content(withNetwork: Boolean): LazyListScope.() -> Unit = {
        state.message?.let { m -> item(key = "message") { MessageHint(m, actions::removeKeepalive) } }
        when (state.tab) {
            Tab.STATUS -> {
                statusSection(
                    state.snapshot, state.network.tunnels, state.tunnelStall, state.locationHint,
                    state.alwaysOn == false && !state.alwaysOnHintDismissed, state.battery, statsProvider, state.visible, actions,
                    afterTitle = learning,
                )
                if (withNetwork) network()
            }
            Tab.TUNNELS -> tunnelsTab(state.network.tunnels, state.defaultTunnel, state.snapshot, statsProvider, actions)
            Tab.RULES -> rulesTab(state.rules, state.defaultTunnel, state.network.rulesError, actions, afterTitle = learning)
            Tab.LOG -> logSection(reversedLogLines, actions::clearLog)
        }
    }
    val second: (@Composable (Modifier) -> Unit)? = when {
        !expanded -> null
        pane != null -> { m ->
            Box(m) { PredictiveBackContainer(onBack = pane.onClose) { pane.content(Modifier) } }
        }
        state.tab == Tab.STATUS -> { m -> ContentList(m, network) }
        else -> null
    }
    val body: @Composable (Modifier) -> Unit = { m ->
        Box(m.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            if (second == null) {
                ContentList(Modifier.widthIn(max = ADAPTIVE_MAX_WIDTH).fillMaxWidth(), content(withNetwork = true))
            } else {
                Row(Modifier.widthIn(max = EXPANDED_MAX_WIDTH).fillMaxSize()) {
                    ContentList(Modifier.weight(1f).fillMaxHeight(), content(withNetwork = pane != null))
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    second(Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }

    if (rail) {
        Row(Modifier.fillMaxSize()) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.surface,
                windowInsets = WindowInsets.systemBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
            ) {
                for ((tab, label, icon) in TABS) {
                    NavigationRailItem(
                        selected = state.tab == tab,
                        onClick = { actions.selectTab(tab) },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical),
                modifier = Modifier.weight(1f),
            ) { inner -> body(Modifier.padding(inner)) }
        }
    } else {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                // Hairline above the bar: in the dark look the bar would otherwise merge with the content
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.systemBars
                            .union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ) {
                        for ((tab, label, icon) in TABS) {
                            NavigationBarItem(
                                selected = state.tab == tab,
                                onClick = { actions.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = null) },
                                // One line: the bar has a fixed height, a second line would be cut off
                                label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
            },
        ) { inner -> body(Modifier.padding(inner)) }
    }

    // Counters of the running tunnel: once per second, ONLY while the status or tunnel tab is visible
    val pollStats = state.visible && (state.tab == Tab.STATUS || state.tab == Tab.TUNNELS) &&
        state.snapshot?.current == Target.ON
    LaunchedEffect(pollStats) {
        while (pollStats) {
            actions.requestStats()
            delay(1_000)
        }
    }
}

@Composable
private fun ContentList(modifier: Modifier, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

internal val SHIELD_ICON = outlineIcon("M12,3 L19,6 L19,11 C19,15.5 16,19.5 12,21 C8,19.5 5,15.5 5,11 L5,6 Z")
/** Gear with teeth (Android settings symbol); the old ray version read as a sun. */
internal val SETTINGS_ICON = outlineIcon(
    "M19.15,10.55 L21.42,10.77 L21.42,13.23 L19.15,13.45 L18.08,16.03 L19.53,17.79 L17.79,19.53 L16.03,18.08 L13.45,19.15 L13.23,21.42 L10.77,21.42 L10.55,19.15 L7.97,18.08 L6.21,19.53 L4.47,17.79 L5.92,16.03 L4.85,13.45 L2.58,13.23 L2.58,10.77 L4.85,10.55 L5.92,7.97 L4.47,6.21 L6.21,4.47 L7.97,5.92 L10.55,4.85 L10.77,2.58 L13.23,2.58 L13.45,4.85 L16.03,5.92 L17.79,4.47 L19.53,6.21 L18.08,7.97 Z M12,9 a3,3 0 1 0 0.001,0 Z",
)
internal val BACK_ICON = outlineIcon("M15,5 L8,12 L15,19")
internal val CHEVRON_DOWN = outlineIcon("M6,9 L12,15 L18,9")
internal val CHEVRON_RIGHT = outlineIcon("M9,6 L15,12 L9,18")

private val TABS = listOf(
    Triple(Tab.STATUS, R.string.tab_status, SHIELD_ICON),
    Triple(Tab.TUNNELS, R.string.tab_tunnels, outlineIcon("M4,7 a2,2 0 0 1 2,-2 h12 a2,2 0 0 1 2,2 v10 a2,2 0 0 1 -2,2 H6 a2,2 0 0 1 -2,-2 Z M8,10 h8 M8,14 h5")),
    Triple(Tab.RULES, R.string.tab_rules, outlineIcon("M5,6 h14 M5,12 h14 M5,18 h9")),
    Triple(Tab.LOG, R.string.tab_log, outlineIcon("M12,4 a8,8 0 1 0 0.001,0 Z M12,8 v4 l3,2")),
)

/** 24 dp stroke icon from SVG path data; tinted by Icon via its colour filter. */
internal fun outlineIcon(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes(path),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

/**
 * Prominent disclosure required by Google Play before asking for location: what is read,
 * that it happens in the background, and what it is for. Shown before both prompts
 * ("while in use" and "all the time"); declining asks for nothing.
 */
@Composable
private fun LocationDisclosureDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.location_disclosure_title)) },
        text = { DialogText(stringResource(R.string.location_disclosure_text)) },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(R.string.action_continue)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_not_now)) } },
    )
}
