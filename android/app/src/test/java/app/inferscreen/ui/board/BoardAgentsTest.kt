package app.inferscreen.ui.board

import app.inferscreen.net.cockpit.CockpitSessionSummary
import app.inferscreen.net.cockpit.CockpitSnapshot
import app.inferscreen.net.cockpit.CockpitUsage
import app.inferscreen.net.cockpit.CockpitUsageLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Agents not set up" is a state the Board is told (no cockpit URL, or the public build): it then draws no
 *  tiles, session text or usage. With agents available the Board is what it was, including unknown for null. */
class BoardAgentsTest {
    private fun sess(id: String, state: String) = CockpitSessionSummary(
        id = id, name = id, state = state, lastActivityTs = 1_000L, tokensIn = null, tokensOut = null,
        context = null, pendingPermission = false, permissionMode = null, ended = false,
    )
    private val snap = CockpitSnapshot(listOf(sess("a", "working"), sess("b", "attention")), null, null, null, null)
    private val usage = CockpitUsage(listOf(CockpitUsageLimit("k", "week", 0.5, null, null, null)), false, null)

    @Test fun `not available means no strip, no lines, no usage, even with data`() {
        val a = BoardModel.agents(false, snap, usage, 2_000L, ambient = false)
        assertFalse(a.shown)
        assertNull(a.strip)
        assertTrue(a.sessionLines.isEmpty())
        assertNull(a.usage)
    }

    @Test fun `available with a null snapshot is still unknown, not hidden`() {
        val a = BoardModel.agents(true, null, null, 2_000L, ambient = false)
        assertTrue(a.shown)
        assertNull(a.strip)
        assertNull(a.usage)
    }

    @Test fun `available matches the old rules`() {
        val a = BoardModel.agents(true, snap, usage, 2_000L, ambient = false)
        assertEquals(BoardModel.stripCounts(snap, 2_000L), a.strip)
        assertEquals(BoardModel.sessionLines(snap, 2_000L), a.sessionLines)
        assertEquals(BoardModel.usageRows(usage, 2_000L), a.usage)
    }

    @Test fun `ambient drops lines and usage but keeps the counts`() {
        val a = BoardModel.agents(true, snap, usage, 2_000L, ambient = true)
        assertTrue(a.sessionLines.isEmpty())
        assertNull(a.usage)
        assertEquals(BoardModel.stripCounts(snap, 2_000L), a.strip)
    }

    @Test fun `the frame defaults to agents shown`() {
        val f = BoardFrame(BoardStatus.ALL_QUIET, null, false, emptyList(), null, emptyList(), null)
        assertTrue(f.agents)
    }
}
