package ch.wgautoswitch.android.ui

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.theme.ThemeMode

/**
 * Settings page behind the gear on the status tab: captive-portal handling, Always-on VPN and
 * battery, backup and move to a new phone, appearance, language (Android 13+) and "About".
 * The title bar with the back arrow is [SettingsTopBar], so it stays put while the list scrolls.
 */
fun LazyListScope.settingsScreen(
    themeMode: ThemeMode,
    autoPortalLogin: Boolean,
    strict: Boolean,
    alwaysOn: Boolean?,
    lockdown: Boolean?,
    battery: BatteryMode,
    rulesDamaged: Boolean,
    message: Message?,
    version: String,
    actions: MainActions,
) {
    message?.let { m -> item(key = "settings-message") { MessageHint(m) } }
    item(key = "portal-title") { SettingsGroupTitle(stringResource(R.string.settings_portal_title)) }
    item(key = "portal") {
        SettingsCard {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val autoEnabled = !strict && !rulesDamaged
                val autoChecked = autoPortalLogin && !strict
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = autoChecked,
                            enabled = autoEnabled,
                            role = Role.Switch,
                            onValueChange = actions::setAutoPortalLogin,
                        ),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.settings_auto_portal_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            stringResource(R.string.settings_auto_portal_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoChecked,
                        onCheckedChange = null,
                        enabled = autoEnabled,
                    )
                }
                if (strict) {
                    Text(
                        stringResource(R.string.settings_auto_portal_strict),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    stringResource(R.string.settings_portal_default_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    item(key = "always-on-title") { SettingsGroupTitle(stringResource(R.string.settings_always_on_title)) }
    item(key = "always-on") { BackgroundCard(alwaysOn, lockdown, battery, actions) }
    item(key = "data-title") { SettingsGroupTitle(stringResource(R.string.settings_data_title)) }
    item(key = "data") { DataCard(rulesDamaged, actions) }
    item(key = "appearance-title") { SettingsGroupTitle(stringResource(R.string.appearance_title)) }
    item(key = "appearance") { AppearanceCard(themeMode, actions::setThemeMode) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        item(key = "language-title") { SettingsGroupTitle(stringResource(R.string.settings_language_title)) }
        item(key = "language") {
            SettingsCard {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.settings_language_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = actions::openAppLanguage) {
                        Text(stringResource(R.string.action_change_language))
                    }
                }
            }
        }
    }
    item(key = "about-title") { SettingsGroupTitle(stringResource(R.string.about_title)) }
    item(key = "about") { AboutCard(version, actions::openSourceCode) }
}

/**
 * Title bar of the settings page, outside the list so the way back never scrolls away. A
 * hairline appears once the list is scrolled, so the bar stays apart from the content.
 */
@Composable
internal fun SettingsTopBar(scrolled: Boolean, onBack: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 4.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(BACK_ICON, contentDescription = stringResource(R.string.action_back))
                }
                Text(
                    stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (scrolled) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** Group title as in Android's own settings: small and in the accent colour, the cards carry the weight. */
@Composable
private fun SettingsGroupTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp).semantics { heading() },
    )
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

/**
 * Always-on VPN and battery usage as two status rows, each leading to the Android page where
 * it is changed; the longer explanation folds open on request.
 */
@Composable
private fun BackgroundCard(alwaysOn: Boolean?, lockdown: Boolean?, battery: BatteryMode, actions: MainActions) {
    var whyOpen by rememberSaveable { mutableStateOf(false) }
    val chevronTurn by animateFloatAsState(
        targetValue = if (whyOpen) 180f else 0f,
        animationSpec = if (rememberReduceMotion()) snap() else tween(durationMillis = 200),
        label = "why-chevron",
    )
    SettingsCard {
        StatusLinkRow(
            title = stringResource(R.string.settings_always_on_row),
            value = stringResource(
                // Android's own state only: the app's strict mode (rules) says nothing about it
                when (alwaysOn) {
                    null -> R.string.settings_always_on_unknown
                    false -> R.string.settings_always_on_off
                    true -> if (lockdown == true) R.string.settings_always_on_lockdown else R.string.settings_always_on_on
                },
            ),
            warn = false,
            clickLabel = stringResource(R.string.action_open_vpn_settings),
            onClick = actions::openVpnSettings,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        StatusLinkRow(
            title = stringResource(R.string.settings_battery_row),
            value = stringResource(
                when (battery) {
                    BatteryMode.UNRESTRICTED -> R.string.settings_battery_unrestricted
                    BatteryMode.OPTIMIZED -> R.string.settings_battery_optimized
                    BatteryMode.RESTRICTED -> R.string.settings_battery_restricted
                },
            ),
            warn = battery == BatteryMode.RESTRICTED,
            clickLabel = stringResource(R.string.action_open_battery_settings),
            onClick = actions::openBatterySettings,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        TextButton(
            onClick = { whyOpen = !whyOpen },
            shape = RectangleShape,
            contentPadding = PaddingValues(horizontal = 18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .semantics {
                    if (whyOpen) {
                        collapse {
                            whyOpen = false
                            true
                        }
                    } else {
                        expand {
                            whyOpen = true
                            true
                        }
                    }
                },
        ) {
            Text(stringResource(R.string.settings_why_title), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Icon(
                CHEVRON_DOWN,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(chevronTurn),
            )
        }
        if (whyOpen) {
            Column(
                Modifier.padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.settings_always_on_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.settings_battery_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One setting and its current value; the whole row opens the Android page that changes it. */
@Composable
private fun StatusLinkRow(title: String, value: String, warn: Boolean, clickLabel: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(CHEVRON_RIGHT, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Backup and moving in one place: everything (tunnels with their keys, rules, settings) or the
 * rules alone. Export and import share each row equally.
 */
@Composable
private fun DataCard(rulesDamaged: Boolean, actions: MainActions) {
    SettingsCard {
        DataPart(
            title = stringResource(R.string.settings_data_all_title),
            desc = stringResource(R.string.settings_transfer_desc),
        ) {
            TransferButton(stringResource(R.string.action_export_backup), actions::chooseExport, enabled = !rulesDamaged)
            TransferButton(stringResource(R.string.action_import_backup), actions::chooseImport)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        DataPart(
            title = stringResource(R.string.settings_data_rules_title),
            desc = stringResource(R.string.settings_backup_desc),
        ) {
            TransferButton(stringResource(R.string.action_export_rules), actions::exportRules, enabled = !rulesDamaged)
            TransferButton(stringResource(R.string.action_import_rules), actions::importRules)
        }
    }
}

@Composable
private fun DataPart(title: String, desc: String, buttons: @Composable RowScope.() -> Unit) {
    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = buttons,
        )
    }
}

/** Export or import: both share the row equally and keep the same height when a label wraps. */
@Composable
private fun RowScope.TransferButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = CompactButtonPadding,
        modifier = Modifier.weight(1f).fillMaxHeight(),
    ) { Text(label, textAlign = TextAlign.Center) }
}

/** Light / dark / follow the system as one segmented control; the chosen one carries a check. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceCard(mode: ThemeMode, onChange: (ThemeMode) -> Unit) {
    val options = listOf(
        ThemeMode.SYSTEM to R.string.theme_system,
        ThemeMode.LIGHT to R.string.theme_light,
        ThemeMode.DARK to R.string.theme_dark,
    )
    SettingsCard {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(18.dp)) {
            options.forEachIndexed { i, (m, label) ->
                SegmentedButton(
                    selected = m == mode,
                    onClick = { onChange(m) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                ) { Text(stringResource(label), textAlign = TextAlign.Center) }
            }
        }
    }
}

@Composable
private fun AboutCard(version: String, onOpenSourceCode: () -> Unit) {
    var showLicenses by remember { mutableStateOf(false) }
    SettingsCard {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Property(stringResource(R.string.about_version), version)
            Property(stringResource(R.string.about_license), stringResource(R.string.about_license_value))
            Property(stringResource(R.string.about_contributors), CONTRIBUTORS.joinToString(", "))
            Text(
                stringResource(R.string.about_no_network),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.about_trademark),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ButtonFlow {
                OutlinedButton(
                    onClick = onOpenSourceCode,
                    contentPadding = CompactButtonPadding,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.action_source_code)) }
                OutlinedButton(
                    onClick = { showLicenses = true },
                    contentPadding = CompactButtonPadding,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.action_open_source_licenses)) }
            }
        }
    }
    if (showLicenses) {
        AlertDialog(
            onDismissRequest = { showLicenses = false },
            title = { Text(stringResource(R.string.licenses_title)) },
            text = { DialogText(OPEN_SOURCE_NOTICES) },
            confirmButton = {
                TextButton(onClick = { showLicenses = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** GitHub accounts that contributed; shown in "About" and listed in the README. */
private val CONTRIBUTORS = listOf("benerages")

private const val OPEN_SOURCE_NOTICES = """WG-AutoSwitch for Android
Copyright © 2026 Cornel Ackermann (benerages)
Licensed under the MIT License.

WireGuard Tunnel Library (com.wireguard.android:tunnel)
Copyright © WireGuard LLC
Licensed under the Apache License, Version 2.0.
https://www.apache.org/licenses/LICENSE-2.0

ZXing & ZXing Android Embedded (com.journeyapps:zxing-android-embedded)
Copyright © ZXing authors & Journey Mobile
Licensed under the Apache License, Version 2.0.
https://www.apache.org/licenses/LICENSE-2.0

AndroidX, Jetpack Compose & Kotlin Standard Library
Copyright © The Android Open Source Project & JetBrains s.r.o.
Licensed under the Apache License, Version 2.0.
https://www.apache.org/licenses/LICENSE-2.0"""
