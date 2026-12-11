package ch.wgautoswitch.android.ui

import ch.wgautoswitch.android.service.EventLog.Entry
import ch.wgautoswitch.decide.Target

/**
 * What the log screen shows. Every network change first blocks, then decides a few seconds
 * later; shown as two lines this doubled the log. A BLOCK followed within [MERGE_WINDOW_MS]
 * by the decided state becomes one line showing the decided state: "Protected – wg-fiji · Hotel".
 *
 * Pure Kotlin without Android imports, unit-tested on the JVM. The stored log is unchanged.
 */
internal sealed interface LogLine {
    val atMillis: Long

    /**
     * [from] is the BLOCK that preceded [to] on the same network change, if merged. Only [to]
     * is shown, so the line carries its time: "Protected" is not dated before the tunnel was up.
     */
    data class State(val to: Entry.State, val from: Entry.State? = null) : LogLine {
        override val atMillis get() = to.atMillis
    }

    data class Error(val entry: Entry.Error) : LogLine {
        override val atMillis get() = entry.atMillis
    }
}

/** Debounce (2.5 s) plus a slow tunnel start; a later state is a separate event. */
internal const val MERGE_WINDOW_MS = 15_000L

/** [entries] oldest first, as stored; the result is oldest first too. */
internal fun logLines(entries: List<Entry>): List<LogLine> {
    val out = ArrayList<LogLine>(entries.size)
    var i = 0
    while (i < entries.size) {
        when (val e = entries[i]) {
            is Entry.Error -> out += LogLine.Error(e)
            is Entry.State -> {
                val next = entries.getOrNull(i + 1) as? Entry.State
                if (e.target == Target.BLOCK && next != null && next.target != Target.BLOCK &&
                    next.atMillis - e.atMillis in 0..MERGE_WINDOW_MS
                ) {
                    out += LogLine.State(to = next, from = e)
                    i++
                } else {
                    out += LogLine.State(e)
                }
            }
        }
        i++
    }
    return out
}
