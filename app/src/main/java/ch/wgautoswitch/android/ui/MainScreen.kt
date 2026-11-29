package ch.wgautoswitch.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.service.TunnelStats
import ch.wgautoswitch.android.ui.theme.ThemeMode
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
    val stats: TunnelStats? = null,
    val message: Message? = null,
    val editor: EditorState? = null,
    /** Settings page (appearance, about) behind the gear on the status tab. */
    val settings: Boolean = false,
    val appVersion: String = "",
    /** true between onStart and onStop – nothing polls while the app is not visible. */
    val visible: Boolean = false,
)

interface MainActions : StatusActions, TunnelActions, RuleActions {
    fun selectTab(tab: Tab)
    fun saveTrusted(rule: Rule)
    fun grantLocation()
    fun setThemeMode(mode: ThemeMode)
    fun requestStats()
    fun saveTunnel(oldName: String, newName: String, text: String)
    fun closeEditor()
    fun closeSettings()
    fun openSourceCode()
    fun openSupport()
}

@Composable
fun MainScreen(state: UiState, actions: MainActions) {
    val editor = state.editor
    if (editor != null) {
        Scaffold { inner ->
            TunnelEditor(editor, actions::saveTunnel, actions::closeEditor, Modifier.padding(inner))
        }
        return
    }
    if (state.settings) {
        BackHandler(onBack = actions::closeSettings)
        Scaffold { inner ->
            LazyColumn(
                modifier = Modifier.padding(inner),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                settingsScreen(state.themeMode, state.appVersion, actions)
            }
        }
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                for ((tab, label, icon) in TABS) {
                    NavigationBarItem(
                        selected = state.tab == tab,
                        onClick = { actions.selectTab(tab) },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
        },
    ) { inner ->
        val content: LazyListScope.() -> Unit = {
            state.message?.let { m -> item(key = "message") { MessageHint(m) } }
            when (state.tab) {
                Tab.STATUS -> {
                    statusSection(state.snapshot, state.network.tunnels.isNotEmpty(), state.locationHint, state.stats, actions)
                    networkSection(state.network, actions::saveTrusted, actions::grantLocation)
                }
                Tab.TUNNELS -> tunnelsTab(state.network.tunnels, state.defaultTunnel, state.snapshot, state.stats, actions)
                Tab.RULES -> rulesTab(state.rules, state.defaultTunnel, state.network.rulesError, actions)
                Tab.LOG -> logSection(state.log)
            }
        }
        LazyColumn(
            modifier = Modifier.padding(inner),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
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

internal val SHIELD_ICON = outlineIcon("M12,3 L19,6 L19,11 C19,15.5 16,19.5 12,21 C8,19.5 5,15.5 5,11 L5,6 Z")
internal val SETTINGS_ICON = outlineIcon(
    "M12,9 a3,3 0 1 0 0.001,0 Z M12,2 v3 M12,19 v3 M2,12 h3 M19,12 h3 M4.9,4.9 l2.1,2.1 M17,17 l2.1,2.1 M4.9,19.1 L7,17 M17,7 l2.1,-2.1",
)
internal val BACK_ICON = outlineIcon("M15,5 L8,12 L15,19")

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
