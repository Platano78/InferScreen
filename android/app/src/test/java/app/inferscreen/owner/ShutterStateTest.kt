package app.inferscreen.owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ShutterStateTest {
    @Before fun fresh() = ShutterState.reset()

    @Test fun nothingKnownIsNotClosed() = assertFalse(ShutterState.knownClosed())

    @Test fun closedProbeThenIntentOpenIsNotClosed() {
        ShutterState.recordProbe(closed = true, tMs = 100)
        assertTrue(ShutterState.knownClosed())
        ShutterState.recordIntentOpen(200)
        assertFalse(ShutterState.knownClosed())
    }

    @Test fun intentOpenThenClosedProbeIsClosed() {
        ShutterState.recordIntentOpen(100)
        ShutterState.recordProbe(closed = true, tMs = 200)
        assertTrue(ShutterState.knownClosed())
    }

    @Test fun openProbeAfterClosedClears() {
        ShutterState.recordProbe(true, 100)
        ShutterState.recordProbe(false, 200)
        assertFalse(ShutterState.knownClosed())
    }

    @Test fun probeStartedBeforeTheIntentCannotOverrideIt() {
        ShutterState.recordIntentOpen(200)
        ShutterState.recordProbe(closed = true, tMs = 150) // finished late, started before the open
        assertFalse(ShutterState.knownClosed())
    }

    @Test fun replyMutedTable() {
        assertTrue(replyMuted(null))
        assertTrue(replyMuted(0.4))
        assertTrue(replyMuted(2.99))
        assertFalse(replyMuted(3.0))
        assertFalse(replyMuted(108.8))
    }

    @Test fun firstChunkStartsProbeAndHoldsUntilOpenAnswer() {
        val g = ReplyGate()
        assertTrue(g.onChunk(0))          // new reply: probe
        assertFalse(g.isOpen())           // held muted while the probe runs
        assertFalse(g.onChunk(150))       // no second probe
        assertFalse(g.isOpen())
        assertEquals(false, g.onProbe(100.0))
        assertTrue(g.isOpen())
        assertFalse(g.onChunk(300))       // same reply keeps playing
        assertTrue(g.isOpen())
    }

    @Test fun closedOrUnknownAnswerMutesTheWholeReply() {
        for (answer in listOf(0.4, null)) {
            val g = ReplyGate()
            g.onChunk(0)
            assertEquals(true, g.onProbe(answer))
            assertFalse(g.onChunk(200)); assertFalse(g.isOpen())
        }
    }

    @Test fun silenceStartsANewReplyWithANewProbe() {
        val g = ReplyGate()
        g.onChunk(0); g.onProbe(100.0)
        assertFalse(g.onChunk(1_999)); assertTrue(g.isOpen())
        assertTrue(g.onChunk(1_999 + 2_000))  // 2 s of quiet: new reply
        assertFalse(g.isOpen())               // muted again until it answers
        g.onProbe(0.4)
        assertFalse(g.isOpen())
    }

    @Test fun probeStillRunningDecidesTheNextReplyWithoutASecondProbe() {
        val g = ReplyGate()
        assertTrue(g.onChunk(0))
        assertFalse(g.onChunk(2_500))         // new reply, probe still running
        assertEquals(false, g.onProbe(90.0))
        assertTrue(g.isOpen())
    }

    @Test fun lateAnswerAfterResetIsIgnored() {
        val g = ReplyGate()
        g.onChunk(0)
        g.reset()
        assertNull(g.onProbe(100.0))
        assertFalse(g.isOpen())
        assertTrue(g.onChunk(10))             // next chunk is a fresh reply
    }
}
