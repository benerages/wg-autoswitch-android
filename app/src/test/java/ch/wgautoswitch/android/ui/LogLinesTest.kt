package ch.wgautoswitch.android.ui

import ch.wgautoswitch.android.service.EventLog.Cause
import ch.wgautoswitch.android.service.EventLog.Entry
import ch.wgautoswitch.android.service.EventLog.ErrorCode
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Target
import kotlin.test.Test
import kotlin.test.assertEquals

class LogLinesTest {
    private val untrusted = Cause.Decided(Reason.UNTRUSTED)
    private fun block(at: Long) = Entry.State(at, Target.BLOCK, null, untrusted)
    private fun on(at: Long) = Entry.State(at, Target.ON, "wg", untrusted)
    private fun off(at: Long) = Entry.State(at, Target.OFF, null, Cause.Decided(Reason.TRUSTED))

    @Test fun blockThenDecisionBecomesOneLine() {
        val b = block(1_000)
        val o = on(4_000)
        assertEquals(listOf<LogLine>(LogLine.State(to = o, from = b)), logLines(listOf(b, o)))
        assertEquals(4_000L, logLines(listOf(b, o)).single().atMillis)   // shown at the time of the state reached
    }

    @Test fun lateDecisionStaysSeparate() {
        val b = block(0)
        val o = on(MERGE_WINDOW_MS + 1)
        assertEquals(listOf<LogLine>(LogLine.State(b), LogLine.State(o)), logLines(listOf(b, o)))
    }

    @Test fun errorBetweenKeepsBothLines() {
        val b = block(0)
        val err = Entry.Error(1_000, ErrorCode.TUNNEL_START_FAILED, null)
        val o = on(2_000)
        assertEquals(listOf(LogLine.State(b), LogLine.Error(err), LogLine.State(o)), logLines(listOf(b, err, o)))
    }

    @Test fun onlyBlockStartsAMerge() {
        val o = on(0)
        val f = off(1_000)
        val b = block(2_000)
        val f2 = off(3_000)
        assertEquals(listOf(LogLine.State(o), LogLine.State(f), LogLine.State(to = f2, from = b)), logLines(listOf(o, f, b, f2)))
    }
}
