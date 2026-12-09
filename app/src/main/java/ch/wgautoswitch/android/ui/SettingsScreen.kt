package ch.wgautoswitch.android.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.theme.ThemeMode

/**
 * Settings page behind the gear on the status tab: captive-portal handling, Always-on VPN,
 * full backup for a new phone, rules backup, appearance, language (Android 13+) and "About".
 */
fun LazyListScope.settingsScreen(
    themeMode: ThemeMode,
    autoPortalLogin: Boolean,
    strict: Boolean,
    rulesDamaged: Boolean,
    message: Message?,
    version: String,
    actions: MainActions,
) {
    item(key = "settings-header") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = actions::closeSettings) {
                Icon(BACK_ICON, contentDescription = stringResource(R.string.action_back))
            }
            Text(
                stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
        }
    }
    message?.let { m -> item(key = "settings-message") { MessageHint(m) } }
    item(key = "portal-title") { SectionTitle(stringResource(R.string.settings_portal_title)) }
    item(key = "portal") {
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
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
    item(key = "always-on-title") { SectionTitle(stringResource(R.string.settings_always_on_title)) }
    item(key = "always-on") {
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.settings_always_on_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = actions::openVpnSettings) {
                    Text(stringResource(R.string.action_open_vpn_settings))
                }
            }
        }
    }
    item(key = "transfer-title") { SectionTitle(stringResource(R.string.settings_transfer_title)) }
    item(key = "transfer") {
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TransferPart(
                    title = stringResource(R.string.settings_transfer_file_heading),
                    text = stringResource(R.string.settings_transfer_desc),
                ) {
                    TransferButton(stringResource(R.string.action_export_backup), actions::exportBackup, enabled = !rulesDamaged)
                    TransferButton(stringResource(R.string.action_import_backup), actions::importBackup)
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                TransferPart(
                    title = stringResource(R.string.settings_transfer_qr_heading),
                    text = stringResource(R.string.settings_transfer_qr_desc),
                ) {
                    TransferButton(stringResource(R.string.action_send_qr), actions::sendTransfer, enabled = !rulesDamaged)
                    TransferButton(stringResource(R.string.action_receive_qr), actions::receiveTransfer)
                }
            }
        }
    }
    item(key = "backup-title") { SectionTitle(stringResource(R.string.settings_backup_title)) }
    item(key = "backup") {
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.settings_backup_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ButtonFlow {
                    OutlinedButton(
                        onClick = actions::exportRules,
                        enabled = !rulesDamaged,
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.action_export_rules)) }
                    OutlinedButton(
                        onClick = actions::importRules,
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.action_import_rules)) }
                }
            }
        }
    }
    appearanceSection(themeMode, actions::setThemeMode)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        item(key = "language-title") { SectionTitle(stringResource(R.string.settings_language_title)) }
        item(key = "language") {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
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
    item(key = "about-title") { SectionTitle(stringResource(R.string.about_title)) }
    item(key = "about") { AboutCard(version, actions::openSourceCode) }
    item(key = "project") {
        // Project page link (no donation button in the app: Google Play allows donations only via Play Billing)
        TextButton(
            onClick = actions::openSourceCode,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        ) { Text("github.com/benerages/wg-autoswitch-android") }
    }
}

/**
 * One way of moving to a new phone: a small heading, its explanation and two buttons side by side.
 * The buttons share the row equally and always have the same height, even when a long label wraps.
 */
@Composable
private fun TransferPart(title: String, text: String, buttons: @Composable RowScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = buttons,
    )
}

@Composable
private fun RowScope.TransferButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = CompactButtonPadding,
        modifier = Modifier.weight(1f).fillMaxHeight(),
    ) { Text(label, textAlign = TextAlign.Center) }
}

@Composable
private fun AboutCard(version: String, onOpenSourceCode: () -> Unit) {
    var showLicenses by remember { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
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
