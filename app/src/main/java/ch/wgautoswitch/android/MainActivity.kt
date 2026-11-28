package ch.wgautoswitch.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.ui.theme.WgasTheme

/**
 * Einstieg. Vorläufig nur ein Platzhalter, damit das Gerüst baut und startet;
 * die Bildschirme Status, Tunnel, Regeln und Protokoll folgen in Meilenstein 2/3.
 * Die Oberfläche ist nur aktiv, solange sie sichtbar ist (keine Hintergrundarbeit hier).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            WgasTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        modifier = Modifier.safeDrawingPadding().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("WG-AutoSwitch", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Gerüst steht. Dienst und Bildschirme folgen.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
