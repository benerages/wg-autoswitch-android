package ch.wgautoswitch.android.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import kotlinx.coroutines.CancellationException

/*
 * Layout pieces that hold up on small screens (320 dp wide, "display size" at maximum)
 * and with large text (font size up to 200 %): nothing is squeezed to zero width, no
 * word is broken in the middle, every text stays readable in full.
 */

/** Window width from which navigation switches from bottom bar to rail (Material Medium class). */
internal val MEDIUM_BREAKPOINT = 600.dp

/** Readable maximum column width on tablets, foldables and desktop windows. */
internal val ADAPTIVE_MAX_WIDTH = 640.dp

/** Window width from which a page gets two columns (Material Expanded class). */
internal val EXPANDED_BREAKPOINT = 840.dp

/** Both columns together; beyond this the page stays centred. */
internal val EXPANDED_MAX_WIDTH = 1200.dp

/**
 * Buttons side by side while they fit, otherwise on the next line. Children use
 * `Modifier.weight(1f)`, so one line is filled evenly; a line breaks only between words.
 */
@Composable
internal fun ButtonFlow(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** Less side padding than Material's 24 dp, so short choices ("15 min", "Dark") keep one line. */
internal val CompactButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/**
 * Label left, value right; if both do not fit on one line, the value moves below the label
 * instead of being squeezed (a Row would give the second text whatever is left, down to zero).
 */
@Composable
internal fun LabelValue(
    label: String,
    value: String,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    labelStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    valueStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    valueWeight: FontWeight = FontWeight.Medium,
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = labelColor, style = labelStyle, modifier = Modifier.padding(end = 12.dp))
        Text(value, fontWeight = valueWeight, style = valueStyle)
    }
}

/**
 * Tunnel counters (received, sent, last handshake): three columns while each gets enough
 * room for its label at the current font scale, otherwise one label–value line each.
 * Decided by width, not by content, so the layout does not jump while the values change.
 */
@Composable
internal fun StatsBlock(
    stats: List<Pair<String, String>>,
    labelColor: Color,
    labelStyle: TextStyle,
    valueStyle: TextStyle,
    valueWeight: FontWeight,
    modifier: Modifier = Modifier,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth >= MIN_STAT_COLUMN * stats.size * fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                for ((label, value) in stats) {
                    Column(Modifier.weight(1f)) {
                        Text(label, color = labelColor, style = labelStyle)
                        Text(value, style = valueStyle.tabular(), fontWeight = valueWeight)
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((label, value) in stats) {
                    LabelValue(label, value, labelColor, MaterialTheme.typography.bodyMedium, valueStyle.tabular(), valueWeight)
                }
            }
        }
    }
}

/** Width one counter column needs at font scale 1 ("Last handshake" on two lines at most). */
private val MIN_STAT_COLUMN = 84.dp

/**
 * Dialog body that scrolls: Material's AlertDialog clips a long text, which with large
 * fonts on a small screen would cut off e.g. the location disclosure Google Play requires.
 */
@Composable
internal fun DialogText(text: String) {
    Text(text, modifier = Modifier.verticalScroll(rememberScrollState()))
}

/** Digits of equal width ("tnum"): counters that change every second do not jitter. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/**
 * true when the user turned animations off ("Remove animations" sets the animator
 * duration scale to 0): motion then jumps to its end state. Observes live system changes.
 */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var reduced by remember(resolver) {
        mutableStateOf(Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f)
    }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

/**
 * Predictive back container for in-app sub-screens (Settings, RuleEditor, TunnelEditor).
 * Animates scale, horizontal shift and alpha in the draw phase (graphicsLayer) during the
 * system back swipe, respecting [rememberReduceMotion].
 */
@Composable
internal fun PredictiveBackContainer(
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    var progress by remember { mutableFloatStateOf(0f) }
    var swipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler { backEvents ->
        try {
            backEvents.collect { event ->
                progress = event.progress
                swipeEdge = event.swipeEdge
            }
            onBack()
        } catch (e: CancellationException) {
            progress = 0f
            throw e
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                if (!reduceMotion && progress > 0f) {
                    val scale = 1f - (progress * 0.05f)
                    scaleX = scale
                    scaleY = scale
                    val dir = if (swipeEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                    translationX = dir * progress * 24.dp.toPx()
                    alpha = 1f - (progress * 0.12f)
                }
            },
    ) {
        content()
    }
}

/** "just now" for the first 10 s (instead of "0 seconds ago"), then Android's relative time. */
@Composable
internal fun handshakeText(lastHandshakeMillis: Long?): String {
    if (lastHandshakeMillis == null) return stringResource(R.string.stats_handshake_never)
    val now = System.currentTimeMillis()
    return if (now - lastHandshakeMillis < 10_000) {
        stringResource(R.string.stats_handshake_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(lastHandshakeMillis, now, DateUtils.SECOND_IN_MILLIS).toString()
    }
}
