package app.inferscreen.ui

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.ElapsedClock
import app.inferscreen.model.FleetAux
import app.inferscreen.model.FleetOccupant
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FixedClock(val ms: Long) : ElapsedClock { override fun elapsedRealtimeMs() = ms }

private fun seat(
    state: SeatState,
    busy: Boolean? = null,
    ageS: Double? = 1.0,
    occupant: FleetOccupant? = null,
    slots: Int? = null,
    busySlots: Int? = null,
) = FleetSeat(
    id = "worker", label = "worker", port = 8081, state = state, httpOk = true, ready = null,
    readyGate = null, reason = null, occupant = occupant, busy = busy, busySlots = busySlots,
    slots = slots, decodesPerS = null, windowS = null, requestsProcessing = null,
    requestsDeferred = null, tasksDelta = null, checkedAtEpoch = null, ageS = ageS,
)

class SeatPresenterTest {
    private val anchor = AgeAnchor(FixedClock(0), receivedAtElapsedMs = 0)
    // Arbitrary fixed threshold for tests that don't care about its derivation -- see
    // StaleThresholdTest for coverage of staleThresholdS() itself.
    private val threshold = 15.0

    @Test
    fun `empty seat renders SEAT EMPTY, never a blank or an error`() {
        assertEquals("SEAT EMPTY", SeatPresenter.bodyText(seat(SeatState.EMPTY)))
        assertEquals(SeatTone.NEUTRAL, SeatPresenter.tone(seat(SeatState.EMPTY), anchor, threshold))
    }

    @Test
    fun `unrecognised state renders dashes, never crashes`() {
        assertEquals("--", SeatPresenter.bodyText(seat(SeatState.UNKNOWN)))
        assertEquals(SeatTone.UNKNOWN, SeatPresenter.tone(seat(SeatState.UNKNOWN), anchor, threshold))
    }

    @Test
    fun `busy false and busy null both suppress channeling identically`() {
        val busyFalse = seat(SeatState.SERVING, busy = false)
        val busyNull = seat(SeatState.SERVING, busy = null)
        assertNull(SeatPresenter.channelingText(busyFalse, anchor, threshold))
        assertNull(SeatPresenter.channelingText(busyNull, anchor, threshold))
    }

    @Test
    fun `busy null on a serving seat is flagged unknown, not idle`() {
        assertTrue(SeatPresenter.busyUnknown(seat(SeatState.SERVING, busy = null)))
        assertFalse(SeatPresenter.busyUnknown(seat(SeatState.SERVING, busy = false)))
    }

    @Test
    fun `channeling shows the busy slot ratio when multi-slot`() {
        val s = seat(SeatState.SERVING, busy = true, slots = 4, busySlots = 2)
        assertEquals("CHANNELING 2/4", SeatPresenter.channelingText(s, anchor, threshold))
    }

    @Test
    fun `a stale reading overrides busy=true -- the past is not the present`() {
        val staleAnchor = AgeAnchor(FixedClock(0), receivedAtElapsedMs = 0)
        val s = seat(SeatState.SERVING, busy = true, ageS = threshold + 1.0)
        assertNull(SeatPresenter.channelingText(s, staleAnchor, threshold))
    }

    @Test
    fun `boundary -- an age exactly at the threshold is not stale, one above it is`() {
        val atThreshold = seat(SeatState.SERVING, ageS = threshold)
        val overThreshold = seat(SeatState.SERVING, ageS = threshold + 0.001)
        assertEquals(SeatTone.NORMAL, SeatPresenter.tone(atThreshold, anchor, threshold))
        assertEquals(SeatTone.STALE, SeatPresenter.tone(overThreshold, anchor, threshold))
    }

    @Test
    fun `occupant basename is clipped, not the whole path`() {
        val occ = FleetOccupant(id = "x", shortDisplay = null, short = "/srv/very-long-name.gguf", capabilities = emptyList())
        val text = SeatPresenter.bodyText(seat(SeatState.SERVING, occupant = occ))
        assertTrue(text.endsWith("…"))
        assertFalse(text.contains("/"))
    }

    @Test
    fun `a 12-char shortDisplay survives truncateOccupant intact -- no ellipsis`() {
        assertEquals("QWEN38-FLASH", SeatPresenter.truncateOccupant("QWEN38-FLASH"))
    }

    @Test
    fun `a 13-char name still clips to 12`() {
        val clipped = SeatPresenter.truncateOccupant("QWEN38-FLASHY")
        assertEquals(12, clipped.length)
        assertTrue(clipped.endsWith("…"))
    }

    private fun aux(state: SeatState, ageS: Double? = 1.0) = FleetAux(
        id = "aux", label = "aux", port = 8090, kind = "tts-pocket", state = state,
        occupant = null, unit = null, unitActive = null, checkedAtEpoch = null, ageS = ageS,
    )

    @Test
    fun `auxTone -- EMPTY is NEUTRAL, never a fault tone`() {
        assertEquals(SeatTone.NEUTRAL, SeatPresenter.auxTone(aux(SeatState.EMPTY), anchor, threshold))
    }

    @Test
    fun `auxTone -- UNREACHABLE aux is UNREACHABLE`() {
        assertEquals(SeatTone.UNREACHABLE, SeatPresenter.auxTone(aux(SeatState.UNREACHABLE), anchor, threshold))
    }

    @Test
    fun `auxTone -- a SERVING aux older than the threshold is STALE`() {
        val a = aux(SeatState.SERVING, ageS = threshold + 1.0)
        assertEquals(SeatTone.STALE, SeatPresenter.auxTone(a, anchor, threshold))
    }
}
