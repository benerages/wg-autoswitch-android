package ch.wgautoswitch.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.store.BackupCrypto
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import kotlinx.coroutines.delay
import kotlin.math.floor

/**
 * Dialogs of the full backup (all tunnels with private keys + rules, password-encrypted).
 * Passwords live only in local, non-saveable composition state (plain remember, not
 * rememberTextFieldState) and in memory: never in a Bundle, so they cannot end up in Binder
 * IPC or on disk.
 */
sealed interface BackupDialog {
    /** "Export everything": password file or QR transfer to the new phone. */
    data object ExportChoice : BackupDialog

    /** "Import everything": password file or QR transfer from the old phone. */
    data object ImportChoice : BackupDialog

    /** Export: choose the password (shown after the user confirmed it is them). */
    data object ExportPassword : BackupDialog

    /** Import: the password of the selected file; [wrong] after a failed attempt. */
    data class ImportPassword(val wrong: Boolean = false) : BackupDialog

    /** Import: decrypted and checked, waiting for confirmation. */
    data class ImportConfirm(val tunnels: List<String>, val replaced: Set<String>, val rules: Int) : BackupDialog

    /** Key derivation runs (a few seconds); not dismissable. */
    data object Working : BackupDialog

    /** QR transfer, new phone: shows its one-time public key ([keyText]) for the old phone to scan. */
    data class ReceiveKey(val keyText: String) : BackupDialog

    /** QR transfer, old phone: explains that the new phone's receive code is scanned first. */
    data object SendIntro : BackupDialog

    /** QR transfer, old phone: many tunnels – recommend the file before scanning anything. */
    data object QrManyTunnels : BackupDialog

    /** QR transfer, old phone: the encrypted backup as data codes, shown one after another. */
    data class SendCodes(val frames: List<String>) : BackupDialog
}

@Composable
internal fun BackupDialogHost(dialog: BackupDialog, actions: MainActions) {
    when (dialog) {
        BackupDialog.ExportChoice -> ChoiceDialog(
            title = stringResource(R.string.action_export_backup),
            fileText = stringResource(R.string.transfer_export_file_desc),
            qrText = stringResource(R.string.transfer_export_qr_desc),
            onFile = actions::exportBackup,
            onQr = actions::sendTransfer,
            onDismiss = actions::dismissBackup,
        )
        BackupDialog.ImportChoice -> ChoiceDialog(
            title = stringResource(R.string.action_import_backup),
            fileText = stringResource(R.string.transfer_import_file_desc),
            qrText = stringResource(R.string.transfer_import_qr_desc),
            onFile = actions::importBackup,
            onQr = actions::receiveTransfer,
            onDismiss = actions::dismissBackup,
        )
        BackupDialog.ExportPassword -> ExportPasswordDialog(actions::chooseBackupPassword, actions::dismissBackup)
        is BackupDialog.ImportPassword -> ImportPasswordDialog(dialog.wrong, actions::openBackup, actions::dismissBackup)
        is BackupDialog.ImportConfirm -> ImportConfirmDialog(dialog, actions::confirmBackupImport, actions::dismissBackup)
        BackupDialog.Working -> WorkingDialog()
        is BackupDialog.ReceiveKey -> ReceiveKeyDialog(dialog.keyText, actions::scanTransfer, actions::dismissBackup)
        is BackupDialog.SendCodes -> SendCodesDialog(dialog.frames, actions::dismissBackup)
        BackupDialog.SendIntro -> SendIntroDialog(actions::scanReceiveCode, actions::dismissBackup)
        BackupDialog.QrManyTunnels -> QrManyTunnelsDialog(actions::exportBackup, actions::sendTransferAnyway, actions::dismissBackup)
    }
}

@Composable
private fun ExportPasswordDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val passwordState = remember { TextFieldState() }
    val repeatState = remember { TextFieldState() }
    var visible by remember { mutableStateOf(false) }
    var generatedValue by remember { mutableStateOf<String?>(null) }
    var submitted by remember { mutableStateOf(false) }
    val password = passwordState.text.toString()
    val repeat = repeatState.text.toString()
    val generated = generatedValue != null && password == generatedValue && repeat == generatedValue
    val tooShort = !BackupCrypto.isAcceptablePassword(password)
    val mismatch = password != repeat
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.backup_password_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.backup_password_desc), style = MaterialTheme.typography.bodyMedium)
                PasswordField(
                    state = passwordState,
                    label = stringResource(R.string.backup_password_label),
                    visible = visible,
                    error = if (submitted && tooShort) {
                        stringResource(R.string.backup_password_too_short, BackupCrypto.MIN_PASSWORD_LENGTH)
                    } else {
                        null
                    },
                )
                PasswordField(
                    state = repeatState,
                    label = stringResource(R.string.backup_password_repeat_label),
                    visible = visible,
                    error = if (submitted && !tooShort && mismatch) stringResource(R.string.backup_password_mismatch) else null,
                )
                ShowPasswordToggle(visible) { visible = it }
                OutlinedButton(onClick = {
                    val p = BackupCrypto.generatePassword()
                    passwordState.setTextAndPlaceCursorAtEnd(p)
                    repeatState.setTextAndPlaceCursorAtEnd(p)
                    visible = true
                    generatedValue = p
                }) { Text(stringResource(R.string.action_generate_password)) }
                if (generated) {
                    Text(
                        stringResource(R.string.backup_password_generated_hint),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                submitted = true
                if (!tooShort && !mismatch) onConfirm(password)
            }) { Text(stringResource(R.string.action_continue)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ImportPasswordDialog(wrong: Boolean, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val passwordState = remember(wrong) { TextFieldState() }
    var visible by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.backup_open_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.backup_open_desc), style = MaterialTheme.typography.bodyMedium)
                PasswordField(
                    state = passwordState,
                    label = stringResource(R.string.backup_password_label),
                    visible = visible,
                    error = if (wrong) stringResource(R.string.backup_wrong_password) else null,
                )
                ShowPasswordToggle(visible) { visible = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(passwordState.text.toString()) }, enabled = passwordState.text.isNotEmpty()) {
                Text(stringResource(R.string.action_continue))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ImportConfirmDialog(state: BackupDialog.ImportConfirm, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val res = LocalResources.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_confirm_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.backup_confirm_counts, state.tunnels.size, state.rules),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state.tunnels.isNotEmpty()) {
                    Text(
                        state.tunnels.joinToString("\n") { name ->
                            "• " + if (name in state.replaced) res.getString(R.string.backup_confirm_replaces, name) else name
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(stringResource(R.string.backup_confirm_text), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.backup_one_device_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_import)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun WorkingDialog() {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Text(stringResource(R.string.backup_working), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun PasswordField(state: TextFieldState, label: String, visible: Boolean, error: String?) {
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ShowPasswordToggle(visible: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = visible, role = Role.Checkbox, onValueChange = onChange),
    ) {
        Checkbox(checked = visible, onCheckedChange = null)
        Text(
            stringResource(R.string.backup_password_show),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

@Composable
private fun ReceiveKeyDialog(keyText: String, onScan: () -> Unit, onDismiss: () -> Unit) {
    KeepScreenOn()
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.transfer_receive_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QrCode(keyText, Modifier.fillMaxWidth())
                Text(stringResource(R.string.transfer_receive_text), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onScan) { Text(stringResource(R.string.action_scan_codes)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SendCodesDialog(frames: List<String>, onDone: () -> Unit) {
    KeepScreenOn()
    var index by remember(frames) { mutableIntStateOf(0) }
    LaunchedEffect(frames) {
        while (frames.size > 1) {
            delay(FRAME_INTERVAL_MS)
            index = (index + 1) % frames.size
        }
    }
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.transfer_send_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QrCode(frames[index], Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.transfer_code_position, index + 1, frames.size),
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Text(stringResource(R.string.transfer_send_text), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.action_done)) } },
    )
}

/** The two ways of moving to a new phone, each as a tappable card with a short explanation. */
@Composable
private fun ChoiceDialog(
    title: String,
    fileText: String,
    qrText: String,
    onFile: () -> Unit,
    onQr: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ChoiceOption(stringResource(R.string.transfer_option_file), fileText, onFile)
                ChoiceOption(stringResource(R.string.transfer_option_qr), qrText, onQr)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ChoiceOption(title: String, text: String, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SendIntroDialog(onScan: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transfer_send_title)) },
        text = { DialogText(stringResource(R.string.transfer_send_intro_text)) },
        confirmButton = { TextButton(onClick = onScan) { Text(stringResource(R.string.action_scan_receive_code)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun QrManyTunnelsDialog(onExportFile: () -> Unit, onQrAnyway: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transfer_many_title)) },
        text = { DialogText(stringResource(R.string.transfer_many_text)) },
        confirmButton = { TextButton(onClick = onExportFile) { Text(stringResource(R.string.action_export_file)) } },
        dismissButton = { TextButton(onClick = onQrAnyway) { Text(stringResource(R.string.action_qr_anyway)) } },
    )
}

/** How long each data code stays on screen: long enough for a camera to focus and decode it. */
private const val FRAME_INTERVAL_MS = 700L

/** Keeps the display on while a code is shown (the other phone may take a moment to scan). */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Draws [text] as a QR code: always dark on white with the standard 4-module quiet zone,
 * whatever the app theme, so every camera reads it. Modules snap to whole pixels.
 */
@Composable
internal fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.M).matrix }
    Canvas(
        modifier
            .aspectRatio(1f)
            .background(Color.White),
    ) {
        val modules = matrix.width + 2 * QUIET_ZONE
        val cell = floor(size.minDimension / modules)
        val origin = (size.minDimension - cell * modules) / 2 + cell * QUIET_ZONE
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix.get(x, y).toInt() == 1) {
                    drawRect(Color.Black, topLeft = Offset(origin + x * cell, origin + y * cell), size = Size(cell, cell))
                }
            }
        }
    }
}

private const val QUIET_ZONE = 4
