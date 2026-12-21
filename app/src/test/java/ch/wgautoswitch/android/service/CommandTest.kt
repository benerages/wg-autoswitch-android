package ch.wgautoswitch.android.service

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandTest {
    private val timer = Command.TimerFired(Engine.Timer.BACKOFF)

    @Test fun anyStartOfANewProcessStartsProtection() {
        val commands = listOf(
            Command.Start, Command.AlwaysOnStart, timer, Command.Keep,
            Command.Pause(1L), Command.Resume, Command.PortalLogin, Command.Reload,
        )
        for (c in commands) assertTrue(startsEngine(c, running = false, stopping = false), "$c")
    }

    @Test fun runningEngineIsNeverStartedAgain() {
        for (c in listOf(Command.Start, Command.AlwaysOnStart, timer, Command.Keep)) {
            assertFalse(startsEngine(c, running = true, stopping = false), "$c")
        }
    }

    @Test fun onlyAnExplicitStartEndsStopping() {
        assertTrue(startsEngine(Command.Start, running = false, stopping = true))
        assertTrue(startsEngine(Command.AlwaysOnStart, running = false, stopping = true))
        for (c in listOf(timer, Command.Keep, Command.Resume, Command.Reload)) {
            assertFalse(startsEngine(c, running = false, stopping = true), "$c")
        }
    }

    @Test fun stopNeverStartsProtection() {
        assertFalse(startsEngine(Command.Stop, running = false, stopping = false))
    }
}
