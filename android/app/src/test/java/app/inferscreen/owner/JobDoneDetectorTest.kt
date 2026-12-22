package app.inferscreen.owner

import app.inferscreen.net.cockpit.CockpitSessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JobDoneDetectorTest {
    private fun s(id: String, state: String?, ended: Boolean = false, agent: String? = null) =
        CockpitSessionSummary(id, "n-$id", state, null, null, null, null, false, null, ended, agent)

    @Test fun `busy to celebrate fires once and celebrate to celebrate does not refire`() {
        val d = JobDoneDetector()
        assertTrue(d.onSnapshot(listOf(s("a", "busy")), 0).isEmpty())
        val f = d.onSnapshot(listOf(s("a", "celebrate", agent = "pi")), 1)
        assertEquals(listOf(FinishedJob("a", "n-a", "pi")), f)
        assertTrue(d.onSnapshot(listOf(s("a", "celebrate")), 2).isEmpty())
        assertTrue(d.onSnapshot(listOf(s("a", "idle")), 3).isEmpty())
    }

    @Test fun `baseline with sessions already in celebrate fires nothing`() {
        val d = JobDoneDetector()
        assertTrue(d.onSnapshot(listOf(s("a", "celebrate"), s("b", "celebrate")), 0).isEmpty())
        assertTrue(d.onSnapshot(listOf(s("a", "celebrate"), s("b", "celebrate")), 1).isEmpty())
    }

    @Test fun `new session first seen in celebrate does not fire`() {
        val d = JobDoneDetector()
        d.onSnapshot(listOf(s("a", "idle")), 0)
        assertTrue(d.onSnapshot(listOf(s("a", "idle"), s("b", "celebrate")), 1).isEmpty())
    }

    @Test fun `a session that dropped out is a first sighting when it returns`() {
        val d = JobDoneDetector()
        d.onSnapshot(listOf(s("a", "busy")), 0)
        d.onSnapshot(emptyList(), 1)
        assertTrue(d.onSnapshot(listOf(s("a", "celebrate")), 2).isEmpty())
    }

    @Test fun `ended sessions are ignored`() {
        val d = JobDoneDetector()
        d.onSnapshot(listOf(s("a", "busy")), 0)
        assertTrue(d.onSnapshot(listOf(s("a", "celebrate", ended = true)), 1).isEmpty())
    }

    @Test fun `reset makes the next snapshot a baseline`() {
        val d = JobDoneDetector()
        d.onSnapshot(listOf(s("a", "busy")), 0)
        d.reset()
        assertTrue(d.onSnapshot(listOf(s("a", "celebrate")), 1).isEmpty())
        assertEquals(1, d.onSnapshot(listOf(s("a", "busy")), 2).size + d.onSnapshot(listOf(s("a", "celebrate")), 3).size)
    }

    @Test fun `several finishing together are all reported`() {
        val d = JobDoneDetector()
        d.onSnapshot(listOf(s("a", "busy"), s("b", "attention")), 0)
        assertEquals(2, d.onSnapshot(listOf(s("a", "celebrate"), s("b", "celebrate")), 1).size)
    }

    @Test fun `rate gate allows one per 60 s`() {
        val d = JobDoneDetector()
        assertTrue(d.shouldPlay(1_000))
        assertFalse(d.shouldPlay(30_000))
        assertFalse(d.shouldPlay(60_999))
        assertTrue(d.shouldPlay(61_000))
        assertFalse(d.shouldPlay(100_000))
    }

    @Test fun `the ledger counts jobs only while open`() {
        val l = AwayLedger()
        l.onJobsDone(2)
        assertTrue(l.start(0))
        l.onJobsDone(2)
        l.onJobsDone(1)
        assertEquals(3, l.close(10 * 60_000L)!!.jobsDone)
        l.onJobsDone(5)
        assertTrue(l.start(0))
        assertEquals(0, l.close(60_000L)!!.jobsDone)
    }

    @Test fun `caption jobs segment singular plural order and ALL QUIET suppression`() {
        val m = 60_000L
        val base = AwayDigest(134 * m, 0, 0, 5, emptyList())
        assertEquals("AWAY 2H 14M · 1 JOB DONE", AwayDigestFormat.caption(base.copy(jobsDone = 1)))
        assertEquals("AWAY 2H 14M · 4 JOBS DONE", AwayDigestFormat.caption(base.copy(jobsDone = 4)))
        val three = List(3) { HostDigest("h$it", "H$it", 1, false, emptyList(), null) }
        assertEquals(
            "AWAY 2H 14M · 3 CHANGED · 2 JOBS DONE · STORM 23M · NO DATA 5M",
            AwayDigestFormat.caption(base.copy(hosts = three, jobsDone = 2, stormMs = 23 * m, noDataMs = 5 * m)),
        )
        assertTrue(AwayDigestFormat.caption(base).contains("ALL QUIET"))
        assertFalse(AwayDigestFormat.caption(base.copy(jobsDone = 1)).contains("ALL QUIET"))
        assertTrue(AwayDigestFormat.logLine(base.copy(jobsDone = 2)).contains("jobs=2"))
    }
}
