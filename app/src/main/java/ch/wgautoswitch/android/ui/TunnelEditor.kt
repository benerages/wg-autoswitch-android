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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.store.TunnelImport

/** What the editor works on. [text] is the full wg-quick text including the private key. */
data class EditorState(
    val originalName: String,
    val text: String,
    /** Set by the activity after a failed save. */
    val failure: TunnelImport.Failure? = null,
    val failureDetail: String? = null,
    val nameError: Boolean = false,
)

/**
 * Masks the value of every `PrivateKey = …` line, so the key is not on screen unless the
 * user asks for it. [unmask] puts the original back for lines the user did not touch.
 */
internal object KeyMask {
    const val MASK = "••••••••••••••••"
    private val LINE = Regex("""(?im)^(\s*PrivateKey\s*=\s*)(\S+)\s*$""")

    fun privateKey(text: String): String? = LINE.find(text)?.groupValues?.get(2)
    fun mask(text: String): String = LINE.replace(text) { it.groupValues[1] + MASK }
    fun unmask(text: String, original: String?): String =
        if (original == null) text else text.replace(MASK, original)
}

/**
 * Tunnel editor (A11). Saving runs the same strict checks as an import; the activity
 * sets FLAG_SECURE while this is shown, so the key cannot end up in screenshots or the
 * recent-apps preview.
 */
@Composable
fun TunnelEditor(
    state: EditorState,
    onSave: (oldName: String, newName: String, text: String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val originalKey = remember(state.originalName) { KeyMask.privateKey(state.text) }
    // The key behind the mask: the original, or what the user typed before hiding it again
    var hiddenKey by remember(state.originalName) { mutableStateOf(originalKey) }
    var name by remember(state.originalName) { mutableStateOf(state.originalName) }
    var revealed by remember(state.originalName) { mutableStateOf(false) }
    var text by remember(state.originalName) { mutableStateOf(KeyMask.mask(state.text)) }

    BackHandler(onBack = onCancel)

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
            Button(onClick = {
                val full = if (revealed) text else KeyMask.unmask(text, hiddenKey)
                onSave(state.originalName, name.trim(), full)
            }) { Text(stringResource(R.string.action_save)) }
        }
        Text(
            stringResource(R.string.editor_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(15) },
            label = { Text(stringResource(R.string.editor_name)) },
            supportingText = { Text(stringResource(if (state.nameError) R.string.editor_name_invalid else R.string.editor_name_rules)) },
            isError = state.nameError,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(stringResource(R.string.editor_config)) },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp),
        )
        if (originalKey != null) {
            TextButton(onClick = {
                if (revealed) {
                    hiddenKey = KeyMask.privateKey(text)
                    text = KeyMask.mask(text)
                } else {
                    text = KeyMask.unmask(text, hiddenKey)
                }
                revealed = !revealed
            }) {
                Text(stringResource(if (revealed) R.string.editor_hide_key else R.string.editor_show_key))
            }
        }
        state.failure?.let {
            Hint(listOfNotNull(stringResource(it.label()), state.failureDetail).joinToString(" – "), warn = true)
        }
        Text(
            stringResource(R.string.editor_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
