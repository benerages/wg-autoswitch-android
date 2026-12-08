package ch.wgautoswitch.android.ui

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.store.TunnelImport

/** What the editor works on. Secrets stay masked in [text] unless [revealed] is true. */
data class EditorState(
    val originalName: String,
    val name: String,
    val text: String,
    val revealed: Boolean = false,
    /** PrivateKey and PresharedKey values behind the masks, in order of appearance. */
    val hiddenSecrets: List<String> = emptyList(),
    /** Set by the activity after a failed save. */
    val failure: TunnelImport.Failure? = null,
    val failureDetail: String? = null,
    val nameError: Boolean = false,
) {
    companion object {
        fun open(name: String, fullText: String) = EditorState(
            originalName = name,
            name = name,
            text = KeyMask.mask(fullText),
            revealed = false,
            hiddenSecrets = KeyMask.secrets(fullText),
        )
    }
}

/**
 * Masks the value of every `PrivateKey = …` and `PresharedKey = …` line, so secrets are
 * not on screen unless the user asks for them. [unmask] restores masked key lines only.
 */
internal object KeyMask {
    const val MASK = "••••••••••••••••"
    private val PRIVATE = Regex("""(?im)^([ \t]*PrivateKey[ \t]*=[ \t]*)(\S+)[ \t]*$""")
    private val SECRET = Regex("""(?im)^([ \t]*(?:PrivateKey|PresharedKey)[ \t]*=[ \t]*)(\S+)[ \t]*$""")

    fun privateKey(text: String): String? = PRIVATE.find(text)?.groupValues?.get(2)
    fun secrets(text: String): List<String> = SECRET.findAll(text).map { it.groupValues[2] }.toList()
    fun mask(text: String): String = SECRET.replace(text) { it.groupValues[1] + MASK }
    fun unmask(text: String, original: String?): String =
        if (original == null) text else unmask(text, listOf(original))

    fun unmask(text: String, originals: List<String>): String {
        if (originals.isEmpty()) return text
        var idx = 0
        return SECRET.replace(text) { m ->
            val prefix = m.groupValues[1]
            val value = m.groupValues[2]
            val orig = originals.getOrNull(idx++)
            if (value == MASK && orig != null) prefix + orig else m.value
        }
    }
}

/**
 * Tunnel editor (A11). Saving runs the same strict checks as an import; the activity
 * sets FLAG_SECURE while this is shown, so the key cannot end up in screenshots or the
 * recent-apps preview.
 */
@Composable
fun TunnelEditor(
    state: EditorState,
    onChange: (EditorState) -> Unit,
    onSave: (oldName: String, newName: String, text: String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
            Button(onClick = {
                val full = if (state.revealed) state.text else KeyMask.unmask(state.text, state.hiddenSecrets)
                onSave(state.originalName, state.name.trim(), full)
            }) { Text(stringResource(R.string.action_save)) }
        }
        Text(
            stringResource(R.string.editor_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        OutlinedTextField(
            value = state.name,
            onValueChange = { onChange(state.copy(name = it.take(15), nameError = false)) },
            label = { Text(stringResource(R.string.editor_name)) },
            supportingText = { Text(stringResource(if (state.nameError) R.string.editor_name_invalid else R.string.editor_name_rules)) },
            isError = state.nameError,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.text,
            onValueChange = { onChange(state.copy(text = it)) },
            label = { Text(stringResource(R.string.editor_config)) },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp),
        )
        if (state.hiddenSecrets.isNotEmpty() || KeyMask.secrets(state.text).isNotEmpty()) {
            TextButton(onClick = {
                if (state.revealed) {
                    val current = KeyMask.secrets(state.text)
                    onChange(
                        state.copy(
                            hiddenSecrets = current.ifEmpty { state.hiddenSecrets },
                            text = KeyMask.mask(state.text),
                            revealed = false,
                        ),
                    )
                } else {
                    onChange(
                        state.copy(
                            text = KeyMask.unmask(state.text, state.hiddenSecrets),
                            revealed = true,
                        ),
                    )
                }
            }) {
                Text(stringResource(if (state.revealed) R.string.editor_hide_key else R.string.editor_show_key))
            }
        }
        if (TunnelImport.hasPositiveKeepalive(state.text)) {
            OutlinedButton(
                onClick = { onChange(state.copy(text = TunnelImport.stripKeepalive(state.text))) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.action_remove_keepalive)) }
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
