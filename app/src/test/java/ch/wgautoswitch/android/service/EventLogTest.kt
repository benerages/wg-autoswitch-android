package ch.wgautoswitch.android.service

import ch.wgautoswitch.android.service.EventLog.Cause
import ch.wgautoswitch.android.service.EventLog.Entry
import ch.wgautoswitch.android.service.EventLog.ErrorCode
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Target
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EventLogTest {

    private fun tmpFile(): File = Files.createTempDirectory("wgas").toFile().resolve("events.log")

    @Test fun keepsAtMostCapacityNewestLast() {
        val log = EventLog(null)
        repeat(EventLog.CAPACITY + 25) { log.add(Entry.Error(it.toLong(), ErrorCode.BLOCK_FAILED, null)) }
        val all = log.all()
        assertEquals(EventLog.CAPACITY, all.size)
        assertEquals(25L, all.first().atMillis)
        assertEquals((EventLog.CAPACITY + 24).toLong(), all.last().atMillis)
    }

    @Test fun survivesRestart() {
        val f = tmpFile()
        val a = EventLog(f)
        val entries = listOf(
            Entry.State(1, Target.BLOCK, null, Cause.Starting),
            Entry.State(2, Target.ON, "wg-home", Cause.Decided(Reason.UNTRUSTED)),
            Entry.State(3, Target.OFF, null, Cause.Paused),
            Entry.State(4, Target.ON, "wg-home", Cause.Manual),
            Entry.Error(5, ErrorCode.TUNNEL_START_FAILED, "DNS_RESOLUTION_FAILURE\tvpn.example.org\n"),
            Entry.State(6, Target.OFF, null, Cause.Stopped),
        )
        entries.forEach(a::add)
        val b = EventLog(f)
        assertEquals(entries.dropLast(2) + Entry.Error(5, ErrorCode.TUNNEL_START_FAILED, "DNS_RESOLUTION_FAILURE vpn.example.org ") + entries.last(), b.all())
    }

    @Test fun damagedLinesAreSkipped() {
        val f = tmpFile()
        f.writeText("garbage\n12\tS\tON\twg\tR:UNTRUSTED\n13\tS\tMAYBE\t\tR:TRUSTED\n14\tE\tNOPE\t\n15\tS\tOFF\t\tR:WHAT")
        assertEquals(listOf<Entry>(Entry.State(12, Target.ON, "wg", Cause.Decided(Reason.UNTRUSTED))), EventLog(f).all())
    }

    @Test fun networksSurviveRestartAndSeparatorsInNamesAreNeutralised() {
        val f = tmpFile()
        EventLog(f).add(
            Entry.State(
                7, Target.ON, "wg", Cause.Decided(Reason.UNTRUSTED),
                listOf(EventLog.Net(Kind.WIFI, "Café\tA\u001FB\u001EC"), EventLog.Net(Kind.ETHERNET, null), EventLog.Net(Kind.MOBILE, null)),
            ),
        )
        val nets = (EventLog(f).all().single() as Entry.State).nets
        assertEquals(
            listOf(EventLog.Net(Kind.WIFI, "Café A B C"), EventLog.Net(Kind.ETHERNET, null), EventLog.Net(Kind.MOBILE, null)),
            nets,
        )
    }

    @Test fun linesWithoutNetworksStillDecode() {
        assertEquals(Entry.State(9, Target.OFF, null, Cause.Decided(Reason.TRUSTED)), EventLog.decode("9\tS\tOFF\t\tR:TRUSTED"))
    }

    @Test fun decodeRejectsWrongFieldCount() {
        assertNull(EventLog.decode("1\tS\tON"))
        assertNull(EventLog.decode("1\tE\tBLOCK_FAILED"))
    }

    @Test fun clearEmptiesTheFile() {
        val f = tmpFile()
        val log = EventLog(f)
        log.add(Entry.Error(1, ErrorCode.VPN_REVOKED, null))
        log.clear()
        assertEquals(emptyList(), EventLog(f).all())
    }
}
