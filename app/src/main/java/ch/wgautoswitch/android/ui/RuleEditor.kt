package ch.wgautoswitch.android.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import ch.wgautoswitch.decide.TlsPin

enum class TlsProbeError { INVALID_HOST, NO_NETWORK, UNREACHABLE, TLS_FAILED }

/** What the rule editor works on. [originalName] null = new rule (appended at the end). */
data class RuleEditorState(
    val originalName: String?,
    val form: RuleForm,
    /** Existing tunnels, offered as the rule's action. */
    val tunnels: List<String>,
    /** Set by the activity after a failed save. */
    val errors: Set<Error> = emptySet(),
    /** Host[:port] typed into the TLS pin helper field. */
    val tlsHost: String = "",
    val tlsProbing: Boolean = false,
    val tlsError: TlsProbeError? = null,
    /** Feedback after clicking "Find visible APs". */
    val scanNote: ScanNote? = null,
    val saving: Boolean = false,
) {
    sealed interface ScanNote {
        data class Added(val count: Int) : ScanNote
        data object NoneFound : ScanNote
        data object NoSsid : ScanNote
    }
}

/**
 * Rule editor (A12): every property of a rule, checked with exactly the same rules as
 * rules.json (decide's validate()). A trusted rule must keep its required properties,
 * so the editor cannot weaken the safety rule.
 */
@Composable
fun RuleEditor(
    state: RuleEditorState,
    onChange: (RuleForm) -> Unit,
    onScanAps: () -> Unit,
    onTlsHostChange: (String) -> Unit,
    onProbeTls: () -> Unit,
    onSave: (originalName: String?, form: RuleForm) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val f = state.form
    val errors = state.errors
    val sc = WgasTheme.state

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
                stringResource(if (state.originalName == null) R.string.rule_editor_new else R.string.rule_editor_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
        }

        Field(
            label = stringResource(R.string.rule_field_name),
            value = f.name,
            onChange = { onChange(f.copy(name = it)) },
            error = errors.messageFor(Field.NAME),
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        )

        GroupTitle(stringResource(R.string.rule_field_kind))
        ButtonFlow(Modifier.selectableGroup()) {
            for ((k, label) in listOf(Kind.WIFI to R.string.kind_wifi, Kind.ETHERNET to R.string.kind_ethernet)) {
                val isSelected = f.kind == k
                if (isSelected) {
                    Button(
                        onClick = {},
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.weight(1f).semantics { selected = true },
                    ) {
                        Text(stringResource(label))
                    }
                } else {
                    OutlinedButton(
                        onClick = { onChange(f.copy(kind = k)) },
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.weight(1f).semantics { selected = false },
                    ) {
                        Text(stringResource(label))
                    }
                }
            }
        }

        GroupTitle(stringResource(R.string.rule_field_action))
        Column(Modifier.selectableGroup()) {
            Choice(stringResource(R.string.verdict_trusted), f.tunnel == null) { onChange(f.copy(tunnel = null)) }
            for (t in state.tunnels) {
                Choice(stringResource(R.string.rule_uses_tunnel, t), f.tunnel == t) { onChange(f.copy(tunnel = t)) }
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
                onChange = { onChange(f.copy(ssid = it)) },
                error = errors.messageFor(Field.SSID),
                keyboard = KeyboardOptions(autoCorrectEnabled = false),
            )
            Field(
                label = stringResource(R.string.rule_field_bssids),
                value = f.bssids,
                onChange = { onChange(f.copy(bssids = it)) },
                error = errors.messageFor(Field.BSSIDS),
                help = stringResource(R.string.rule_help_bssids),
                singleLine = false,
                monospace = true,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
            )
            OutlinedButton(onClick = onScanAps, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_scan_visible_aps))
            }
            state.scanNote?.let { note ->
                val res = LocalResources.current
                Text(
                    when (note) {
                        is RuleEditorState.ScanNote.Added -> res.getQuantityString(R.plurals.scan_aps_added, note.count, note.count)
                        RuleEditorState.ScanNote.NoneFound -> stringResource(R.string.scan_aps_none)
                        RuleEditorState.ScanNote.NoSsid -> stringResource(R.string.scan_aps_no_ssid)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(stringResource(R.string.label_security), style = MaterialTheme.typography.bodyMedium)
            Column(Modifier.selectableGroup()) {
                Choice(stringResource(R.string.rule_security_any), f.security == null) { onChange(f.copy(security = null)) }
                for (s in listOf(Security.WPA3, Security.WPA2, Security.ENTERPRISE, Security.OPEN)) {
                    Choice(stringResource(s.label()), f.security == s) { onChange(f.copy(security = s)) }
                }
            }
        }

        GroupTitle(stringResource(R.string.rule_group_optional))
        val ascii = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)
        Field(stringResource(R.string.label_dns), f.dnsSuffix, { onChange(f.copy(dnsSuffix = it)) }, errors.messageFor(Field.DNS), keyboard = ascii)
        Field(stringResource(R.string.label_gateway), f.gatewayIp, { onChange(f.copy(gatewayIp = it)) }, errors.messageFor(Field.GATEWAY), keyboard = ascii)
        Field(stringResource(R.string.label_dhcp), f.dhcpServer, { onChange(f.copy(dhcpServer = it)) }, errors.messageFor(Field.DHCP), keyboard = ascii)

        GroupTitle(stringResource(R.string.rule_group_tls))
        Text(
            stringResource(R.string.rule_help_tls),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        f.tlsPin?.let { pin ->
            val display = TlsPin.parse(pin)?.let { "${it.endpoint()} · ${it.shortFingerprint()}" } ?: pin
            Property(stringResource(R.string.label_tls_pin), display)
            OutlinedButton(onClick = { onChange(f.copy(tlsPin = null)) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_remove_tls_pin))
            }
        }
        Field(
            label = stringResource(R.string.rule_field_tls_host),
            value = state.tlsHost,
            onChange = onTlsHostChange,
            error = state.tlsError?.let { tlsErrorText(it) },
            help = stringResource(R.string.rule_help_tls_host),
            keyboard = ascii,
        )
        OutlinedButton(
            onClick = onProbeTls,
            enabled = !state.tlsProbing && state.tlsHost.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (state.tlsProbing) R.string.action_pinning_tls else R.string.action_pin_tls))
        }

        errors.messageFor(Field.TLS_PIN)?.let { ErrorText(it) }
        errors.messageFor(Field.STRENGTH)?.let { ErrorText(it) }
        ButtonFlow {
            TextButton(onClick = onCancel, enabled = !state.saving, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(onClick = { onSave(state.originalName, f) }, enabled = !state.saving, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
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
private fun tlsErrorText(e: TlsProbeError): String = stringResource(
    when (e) {
        TlsProbeError.INVALID_HOST -> R.string.tls_error_host
        TlsProbeError.NO_NETWORK -> R.string.tls_error_no_network
        TlsProbeError.UNREACHABLE -> R.string.tls_error_unreachable
        TlsProbeError.TLS_FAILED -> R.string.tls_error_failed
    },
)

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
            Error.TLS_PIN_INVALID -> R.string.tls_error_failed
            Error.TOO_WEAK -> R.string.rule_error_too_weak
            Error.EMPTY -> R.string.rule_error_empty
        },
    )
}
