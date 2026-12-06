package ch.wgautoswitch.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.theme.ThemeMode

/**
 * Settings page behind the gear on the status tab: captive-portal handling, appearance
 * (set once, rarely touched) and "About" with version, licence and contributors.
 */
fun LazyListScope.settingsScreen(
    themeMode: ThemeMode,
    autoPortalLogin: Boolean,
    strict: Boolean,
    rulesDamaged: Boolean,
    version: String,
    actions: MainActions,
) {
    item(key = "settings-header") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = actions::closeSettings) {
                Icon(BACK_ICON, contentDescription = stringResource(R.string.action_back))
            }
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
    item(key = "portal-title") { SectionTitle(stringResource(R.string.settings_portal_title)) }
    item(key = "portal") {
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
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
                        checked = autoPortalLogin && !strict,
                        onCheckedChange = actions::setAutoPortalLogin,
                        enabled = !strict && !rulesDamaged,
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
    appearanceSection(themeMode, actions::setThemeMode)
    item(key = "about-title") { SectionTitle(stringResource(R.string.about_title)) }
    item(key = "about") {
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
                OutlinedButton(onClick = actions::openSourceCode) { Text(stringResource(R.string.action_source_code)) }
            }
        }
    }
    item(key = "support") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
            Text(
                stringResource(R.string.about_support),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Official Buy Me a Coffee button (545 × 153 px), opens the page in the browser
            Image(
                painter = painterResource(R.drawable.bmc_button),
                contentDescription = stringResource(R.string.action_buy_me_a_coffee),
                modifier = Modifier
                    .height(48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Button, onClick = actions::openSupport),
            )
        }
    }
}

/** GitHub accounts that contributed; shown in "About" and listed in the README. */
private val CONTRIBUTORS = listOf("benerages")
