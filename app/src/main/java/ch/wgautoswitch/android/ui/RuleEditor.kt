package ch.wgautoswitch.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.RuleForm.Error
import ch.wgautoswitch.android.ui.RuleForm.Field
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Security

/** What the rule editor works on. [index] null = new rule (appended at the end). */
data class RuleEditorState(
    val index: Int?,
    val form: RuleForm,
    /** Existing tunnels, offered as the rule's action. */
    val tunnels: List<String>,
    /** Set by the activity after a failed save. */
    val errors: Set<Error> = emptySet(),
)

/**
 * Rule editor (A12): every property of a rule, checked with exactly the same rules as
 * rules.json (decide's validate()). A trusted rule must keep its required properties,
 * so the editor cannot weaken the safety rule.
 */
@Composable
fun RuleEditor(
    state: RuleEditorState,
    onSave: (index: Int?, form: RuleForm) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var f by remember(state.index) { mutableStateOf(state.form) }
    val errors = state.errors
    val sc = WgasTheme.state
    BackHandler(onBack = onCancel)

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) { Icon(BACK_ICON, contentDescription = stringResource(R.string.action_back)) }
            Text(
                stringResource(if (state.index == null) R.string.rule_editor_new else R.string.rule_editor_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }

        Field(
            label = stringResource(R.string.rule_field_name),
            value = f.name,
            onChange = { f = f.copy(name = it) },
            error = errors.messageFor(Field.NAME),
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        )

        GroupTitle(stringResource(R.string.rule_field_kind))
        ButtonFlow {
            for ((k, label) in listOf(Kind.WIFI to R.string.kind_wifi, Kind.ETHERNET to R.string.kind_ethernet)) {
                if (f.kind == k) {
                    Button(onClick = {}, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                        Text(stringResource(label))
                    }
                } else {
                    OutlinedButton(onClick = { f = f.copy(kind = k) }, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                        Text(stringResource(label))
                    }
                }
            }
        }

        GroupTitle(stringResource(R.string.rule_field_action))
        Column(Modifier.selectableGroup()) {
            Choice(stringResource(R.string.verdict_trusted), f.tunnel == null) { f = f.copy(tunnel = null) }
            for (t in state.tunnels) {
                Choice(stringResource(R.string.rule_uses_tunnel, t), f.tunnel == t) { f = f.copy(tunnel = t) }
            }
            // A tunnel that no longer exists stays visible, so the error can be seen and fixed
            f.tunnel?.takeIf { it !in state.tunnels }?.let { t ->
                Choice(stringResource(R.string.rule_uses_tunnel, t), true) {}
            }
        }
        errors.messageFor(Field.TUNNEL)?.let { ErrorText(it) }
        Text(
            stringResource(
                when {
                    f.tunnel != null -> R.string.rule_need_tunnel
                    f.kind == Kind.WIFI -> R.string.rule_need_trusted_wifi
                    else -> R.string.rule_need_trusted_ethernet
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = if (errors.messageFor(Field.STRENGTH) != null) sc.warnOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (f.kind == Kind.WIFI) {
            GroupTitle(stringResource(R.string.kind_wifi))
            Field(
                label = stringResource(R.string.label_ssid),
                value = f.ssid,
                onChange = { f = f.copy(ssid = it) },
                error = errors.messageFor(Field.SSID),
                keyboard = KeyboardOptions(autoCorrectEnabled = false),
            )
            Field(
                label = stringResource(R.string.rule_field_bssids),
                value = f.bssids,
                onChange = { f = f.copy(bssids = it) },
                error = errors.messageFor(Field.BSSIDS),
                help = stringResource(R.string.rule_help_bssids),
                singleLine = false,
                monospace = true,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
            )
            Text(stringResource(R.string.label_security), style = MaterialTheme.typography.bodyMedium)
            Column(Modifier.selectableGroup()) {
                Choice(stringResource(R.string.rule_security_any), f.security == null) { f = f.copy(security = null) }
                for (s in listOf(Security.WPA3, Security.WPA2, Security.ENTERPRISE, Security.OPEN)) {
                    Choice(stringResource(s.label()), f.security == s) { f = f.copy(security = s) }
                }
            }
        }

        GroupTitle(stringResource(R.string.rule_group_optional))
        val ascii = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)
        Field(stringResource(R.string.label_dns), f.dnsSuffix, { f = f.copy(dnsSuffix = it) }, errors.messageFor(Field.DNS), keyboard = ascii)
        Field(stringResource(R.string.label_gateway), f.gatewayIp, { f = f.copy(gatewayIp = it) }, errors.messageFor(Field.GATEWAY), keyboard = ascii)
        Field(stringResource(R.string.label_dhcp), f.dhcpServer, { f = f.copy(dhcpServer = it) }, errors.messageFor(Field.DHCP), keyboard = ascii)

        errors.messageFor(Field.STRENGTH)?.let { ErrorText(it) }
        ButtonFlow {
            TextButton(onClick = onCancel, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(onClick = { onSave(state.index, f) }, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun ErrorText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    error: String?,
    help: String? = null,
    singleLine: Boolean = true,
    monospace: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= MAX_FIELD) onChange(it) },
        label = { Text(label) },
        isError = error != null,
        supportingText = (error ?: help)?.let { { Text(it) } },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 2,
        textStyle = if (monospace) TextStyle(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
        keyboardOptions = keyboard,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Generous upper bound per field (the longest valid value is a 255-character domain). */
private const val MAX_FIELD = 600

@Composable
private fun Set<Error>.messageFor(field: Field): String? {
    val e = firstOrNull { it.field == field } ?: return null
    return stringResource(
        when (e) {
            Error.NAME_INVALID -> R.string.rule_error_name
            Error.NAME_TAKEN -> R.string.rule_error_name_taken
            Error.TUNNEL_MISSING -> R.string.rule_error_tunnel
            Error.SSID_INVALID -> R.string.rule_error_ssid
            Error.BSSID_INVALID -> R.string.rule_error_bssid
            Error.DNS_INVALID -> R.string.rule_error_dns
            Error.GATEWAY_INVALID, Error.DHCP_INVALID -> R.string.rule_error_ip
            Error.TOO_WEAK -> R.string.rule_error_too_weak
            Error.EMPTY -> R.string.rule_error_empty
        },
    )
}
