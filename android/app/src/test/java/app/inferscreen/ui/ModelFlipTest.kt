package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetOccupant
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun seat(id: String, state: SeatState, occ: String?, display: String? = occ) = FleetSeat(
    id = id, label = id, port = null, state = state, httpOk = false, ready = null,
    readyGate = null, reason = null,
    occupant = if (occ == null && display == null) null else FleetOccupant(occ, display, null, emptyList()),
    busy = null, busySlots = null, slots = null, decodesPerS = null, windowS = null,
    requestsProcessing = null, requestsDeferred = null, tasksDelta = null, checkedAtEpoch = null, ageS = null,
)

private fun host(id: String, vararg seats: FleetSeat) = FleetHost(
    id = id, label = id, addr = null, role = null, reachable = true, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = seats.toList(), aux = emptyList(),
)

private fun doc(epoch: Long?, vararg hosts: FleetHost) = FleetDoc(
    schema = null, generatedAtEpoch = epoch, pollIntervalS = 8.0, intensity = 0.1,
    tier = null, hosts = hosts.toList(), warnings = emptyList(), relay = null, stale = null,
)

private fun serving(id: String, occ: String?) = seat(id, SeatState.SERVING, occ)

class ModelFlipDetectorTest {
    @Test fun `first document is a baseline`() {
        val d = ModelFlipDetector()
        assertTrue(d.onDoc(doc(1, host("mb", serving("senior", "A")))).isEmpty())
    }

    @Test fun `direct A to B flips once`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", serving("senior", "A"))))
        val f = d.onDoc(doc(2, host("mb", serving("senior", "B"))))
        assertEquals(listOf(ModelFlip("mb", "senior", "A", "B", "B")), f)
        assertTrue(d.onDoc(doc(3, host("mb", serving("senior", "B")))).isEmpty())
    }

    @Test fun `A to empty to B is one flip on B`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", serving("senior", "A"))))
        assertTrue(d.onDoc(doc(2, host("mb", seat("senior", SeatState.EMPTY, null)))).isEmpty())
        assertTrue(d.onDoc(doc(3, host("mb", seat("senior", SeatState.LOADING, null)))).isEmpty())
        val f = d.onDoc(doc(4, host("mb", serving("senior", "B"))))
        assertEquals(1, f.size)
        assertEquals("A", f[0].from); assertEquals("B", f[0].to)
    }

    @Test fun `A to empty to A is none`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", serving("senior", "A"))))
        d.onDoc(doc(2, host("mb", seat("senior", SeatState.EMPTY, null))))
        assertTrue(d.onDoc(doc(3, host("mb", serving("senior", "A")))).isEmpty())
    }

    @Test fun `two seats flipping in one document give two flips`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", serving("senior", "A")), host("ai", serving("coder", "C"))))
        val f = d.onDoc(doc(2, host("mb", serving("senior", "B")), host("ai", serving("coder", "D"))))
        assertEquals(listOf("mb/senior", "ai/coder"), f.map { "${it.hostId}/${it.seatId}" })
    }

    @Test fun `the rig router seat flips`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("router-5080", serving("router", "Q38-MTP"))))
        val f = d.onDoc(doc(2, host("router-5080", seat("router", SeatState.SERVING, "gemma-x", "GEMMA X"))))
        assertEquals(ModelFlip("router-5080", "router", "Q38-MTP", "gemma-x", "GEMMA X"), f.single())
    }

    @Test fun `a seat first seen serving after the baseline is not a flip`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", seat("senior", SeatState.EMPTY, null))))
        assertTrue(d.onDoc(doc(2, host("mb", serving("senior", "A")))).isEmpty())
    }

    @Test fun `occupant null while serving is ignored and keeps the last served model`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", serving("senior", "A"))))
        assertTrue(d.onDoc(doc(2, host("mb", seat("senior", SeatState.SERVING, null)))).isEmpty())
        assertTrue(d.onDoc(doc(3, host("mb", serving("senior", "A")))).isEmpty())
        assertEquals(1, d.onDoc(doc(4, host("mb", serving("senior", "B")))).size)
    }

    @Test fun `same epoch is ignored and a null epoch cannot double fire`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", serving("senior", "A"))))
        assertEquals(1, d.onDoc(doc(2, host("mb", serving("senior", "B")))).size)
        assertTrue(d.onDoc(doc(2, host("mb", serving("senior", "C")))).isEmpty())
        val n = ModelFlipDetector()
        n.onDoc(doc(null, host("mb", serving("senior", "A"))))
        assertEquals(1, n.onDoc(doc(null, host("mb", serving("senior", "B")))).size)
        assertTrue(n.onDoc(doc(null, host("mb", serving("senior", "B")))).isEmpty())
    }

    @Test fun `display falls back to short then id`() {
        val d = ModelFlipDetector()
        d.onDoc(doc(1, host("mb", serving("s", "A"))))
        val noDisplay = FleetSeat(
            id = "s", label = "s", port = null, state = SeatState.SERVING, httpOk = false, ready = null,
            readyGate = null, reason = null, occupant = FleetOccupant("B-id", null, "B short", emptyList()),
            busy = null, busySlots = null, slots = null, decodesPerS = null, windowS = null,
            requestsProcessing = null, requestsDeferred = null, tasksDelta = null, checkedAtEpoch = null, ageS = null,
        )
        assertEquals("B short", d.onDoc(doc(2, host("mb", noDisplay))).single().display)
    }

    @Test fun `log line`() {
        assertEquals("model_flip host=mb seat=senior from=A to=B", ModelFlipDetector.logLine(ModelFlip("mb", "senior", "A", "B", "B")))
    }
}

class SplitFlapTest {
    @Test fun `ends are exact`() {
        assertEquals("OLD", SplitFlap.frame("OLD", "NEW", 0.0))
        assertEquals("NEW", SplitFlap.frame("OLD", "NEW", 1.0))
        assertEquals("NEW", SplitFlap.frame("OLD", "NEW", 1.5))
    }

    @Test fun `characters settle left to right`() {
        // find the first progress at which each position equals its target; they must be non-decreasing
        val from = "AAAAAA"; val to = "ZZZZZZ"
        val settled = IntArray(6) { -1 }
        for (k in 0..1000) {
            val s = SplitFlap.frame(from, to, k / 1000.0).padEnd(6)
            for (i in 0 until 6) if (settled[i] < 0 && s[i] == 'Z') settled[i] = k
        }
        for (i in 1 until 6) assertTrue("pos $i settles after pos ${i - 1}", settled[i] > settled[i - 1])
    }

    @Test fun `unchanged positions never move and the result stays within the longer length`() {
        for (k in 1 until 100) {
            val s = SplitFlap.frame("AXB", "AYBCD", k / 100.0)
            assertEquals('A', s[0])
            assertTrue(s.length <= 5)
        }
    }

    @Test fun `intermediate characters come from the ring`() {
        for (k in 1 until 100) for (c in SplitFlap.frame("ABC", "XYZ", k / 100.0)) assertTrue(c in SplitFlap.RING)
    }

    @Test fun `shorter target pads with blanks and trims`() {
        assertEquals("AB", SplitFlap.frame("ABCDEF", "AB", 1.0))
        assertEquals("ABCD", SplitFlap.frame("AB", "ABCD", 1.0))
    }

    @Test fun `timeline flips in holds then flips back then ends`() {
        val t = FlipTimeline
        assertEquals("HOST", t.text("HOST", "MODEL", "HOST", 0, true))
        assertTrue(t.text("HOST", "MODEL", "HOST", t.FLIP_MS / 2, true) != null)
        assertEquals("MODEL", t.text("HOST", "MODEL", "HOST", t.FLIP_MS, true))
        assertEquals("MODEL", t.text("HOST", "MODEL", "HOST", t.FLIP_MS + t.HOLD_MS - 1, true))
        assertTrue(t.text("HOST", "MODEL", "HOST", t.TOTAL_MS - 1, true) != null)
        assertNull(t.text("HOST", "MODEL", "HOST", t.TOTAL_MS, true))
    }

    @Test fun `reduce motion swaps text with no intermediate frames`() {
        val t = FlipTimeline
        for (e in 0L until t.HOLD_MS step 250) assertEquals("MODEL", t.text("HOST", "MODEL", "HOST", e, false))
        assertNull(t.text("HOST", "MODEL", "HOST", t.HOLD_MS, false))
    }

    @Test fun `board name is uppercased and capped to the sign`() {
        assertEquals("QWEN3.6-35B-", FlipTimeline.boardName("qwen3.6-35b-a3b-mtp"))
        assertEquals(12, FlipTimeline.boardName("a-very-long-model-name").length)
    }
}
