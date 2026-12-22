package app.inferscreen.net.cockpit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeOnlyLogTest {
    @Test fun firstLineLogs() = assertTrue(ChangeOnlyLog().shouldLog("a", 0L))

    @Test fun sameLineWithinHeartbeatDoesNotLog() {
        val l = ChangeOnlyLog()
        l.shouldLog("a", 1_000L)
        assertFalse(l.shouldLog("a", 60_999L))
    }

    @Test fun sameLineAtHeartbeatLogsAndRestartsWindow() {
        val l = ChangeOnlyLog()
        l.shouldLog("a", 1_000L)
        assertTrue(l.shouldLog("a", 61_000L))
        assertFalse(l.shouldLog("a", 100_000L))
        assertTrue(l.shouldLog("a", 121_000L))
    }

    @Test fun changedLineLogsAtOnce() {
        val l = ChangeOnlyLog()
        l.shouldLog("a", 1_000L)
        assertTrue(l.shouldLog("b", 1_001L))
        assertTrue(l.shouldLog("a", 1_002L))
    }

    @Test fun resetMakesSameLineLogAgain() {
        val l = ChangeOnlyLog()
        l.shouldLog("a", 1_000L)
        l.reset()
        assertTrue(l.shouldLog("a", 1_001L))
    }

    @Test fun customHeartbeat() {
        val l = ChangeOnlyLog(heartbeatMs = 10L)
        l.shouldLog("a", 0L)
        assertFalse(l.shouldLog("a", 9L))
        assertTrue(l.shouldLog("a", 10L))
    }
}
