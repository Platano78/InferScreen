package app.inferscreen.owner

import app.inferscreen.owner.OwnerPresenceTracker.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerPresenceTrackerTest {
    private val min = 60_000L

    /** Reports of [rssi] every [stepMs] from [fromMs] to [toMs]; returns every Change seen. */
    private fun feed(t: OwnerPresenceTracker, fromMs: Long, toMs: Long, rssi: Int, stepMs: Long = 500): List<OwnerPresenceTracker.Change> {
        val out = ArrayList<OwnerPresenceTracker.Change>()
        var x = fromMs
        while (x <= toMs) { t.onReport(x, rssi)?.let(out::add); x += stepMs }
        return out
    }

    /** Ticks every 5 s over [fromMs, toMs]. */
    private fun ticks(t: OwnerPresenceTracker, fromMs: Long, toMs: Long): List<OwnerPresenceTracker.Change> {
        val out = ArrayList<OwnerPresenceTracker.Change>()
        var x = fromMs
        while (x <= toMs) { t.tick(x)?.let(out::add); x += 5_000 }
        return out
    }

    /** Owner heard, then gone: AWAY entered by silence at 60 s after the last report, seen by the 5 s tick. */
    private fun awayTracker(): OwnerPresenceTracker {
        val t = OwnerPresenceTracker()
        feed(t, 0, 5_000, -60)
        assertEquals(State.AWAY, ticks(t, 10_000, 70_000).single().state)
        return t
    }

    @Test fun startWhileSittingDoesNotFireArrival() {
        val t = OwnerPresenceTracker()
        val ch = feed(t, 0, 20_000, -55)
        assertEquals(1, ch.size)
        assertEquals(State.NEAR, ch[0].state)
        assertFalse(ch[0].arrival)
    }

    @Test fun idlePhoneAtMinus84ReadsNearWithinTenSecondsAndStays() {
        val t = OwnerPresenceTracker()
        val ch = feed(t, 0, 10 * min, -84, stepMs = 700) // about 1.4 reports/s
        assertEquals(1, ch.size)
        assertEquals(State.NEAR, ch[0].state)
        assertTrue(ch[0].medianDbm == -84 && ch[0].reports >= 3)
        assertFalse(ch[0].arrival)
        assertTrue(ch[0].reports >= OwnerPresenceTracker.NEAR_MIN_REPORTS)
        assertEquals(State.NEAR, t.state)
        assertTrue(ticks(t, 10 * min + 1_000, 10 * min + 4_000).isEmpty())
        // the first Change came inside 10 s
        val u = OwnerPresenceTracker()
        assertEquals(State.NEAR, feed(u, 0, 10_000, -84, stepMs = 1_000).single().state)
    }

    @Test fun reportsBelowTheFloorAreSilenceAndGoAwayAfterSixtySeconds() {
        val t = OwnerPresenceTracker()
        feed(t, 0, 5_000, -60)
        assertEquals(State.NEAR, t.state)
        assertTrue(feed(t, 5_500, 5_000 + 59_000, -97).isEmpty())
        assertEquals(State.NEAR, t.state)
        val c = t.onReport(5_000 + 60_000, -97)
        assertNotNull(c)
        assertEquals(State.AWAY, c!!.state)
        assertNull(c.medianDbm)
        assertEquals(0, c.reports)
        assertEquals(0, t.retained)
    }

    @Test fun belowFloorFromStartNeverGoesNear() {
        val t = OwnerPresenceTracker()
        assertTrue(feed(t, 0, 50_000, -96).isEmpty())
        assertEquals(State.UNKNOWN, t.state)
        assertEquals(State.AWAY, t.tick(60_000)!!.state)
    }

    @Test fun reportAtTheFloorCounts() {
        val t = OwnerPresenceTracker()
        assertEquals(State.NEAR, feed(t, 0, 3_000, OwnerPresenceTracker.FLOOR_DBM).single().state)
    }

    @Test fun silenceMeansAway() {
        val t = OwnerPresenceTracker()
        feed(t, 0, 10_000, -55)
        assertNull(t.tick(69_999))
        assertEquals(State.NEAR, t.state)
        val c = t.tick(70_000)
        assertNotNull(c)
        assertEquals(State.AWAY, c!!.state)
        assertNull(c.medianDbm)
    }

    @Test fun silenceFromStartWithNoReportsGoesAway() {
        val t = OwnerPresenceTracker()
        assertNull(t.tick(1_000))
        assertNull(t.tick(60_000))
        assertEquals(State.AWAY, t.tick(61_000)!!.state)
    }

    @Test fun twoReportsInTenSecondsDoNotMakeNear() {
        val t = OwnerPresenceTracker()
        assertNull(t.onReport(0, -60))
        assertNull(t.onReport(9_000, -60))
        assertEquals(State.UNKNOWN, t.state)
        // the first has aged out by the time the third arrives: still only two in the window
        assertNull(t.onReport(10_500, -60))
        assertEquals(State.UNKNOWN, t.state)
        // a third inside the window flips it
        assertEquals(State.NEAR, t.onReport(11_000, -60)!!.state)
    }

    @Test fun sparseReportsKeepNearOnceNear() {
        val t = OwnerPresenceTracker()
        feed(t, 0, 3_000, -60)
        assertEquals(State.NEAR, t.state)
        // one report every 20 s: below the NEAR rule but well inside the silence rule, state held
        assertTrue(feed(t, 20_000, 120_000, -80, stepMs = 20_000).isEmpty())
        assertEquals(State.NEAR, t.state)
    }

    @Test fun arrivalFiresOnceAfterTenMinutesAway() {
        val t = awayTracker()
        assertTrue(ticks(t, 75_000, 12 * min).isEmpty())
        val back = feed(t, 12 * min + 1_000, 12 * min + 60_000, -84)
        assertEquals(1, back.size)
        assertTrue(back[0].arrival)
        assertTrue(back[0].awayMs >= OwnerPresenceTracker.MIN_AWAY_FOR_ARRIVAL_MS)
        // sitting on: no second arrival, ever
        assertTrue(feed(t, 12 * min + 61_000, 14 * min, -84).isEmpty())
    }

    @Test fun nineMinutesAwayDoesNotFire() {
        val t = awayTracker() // AWAY entered at 65 s
        ticks(t, 75_000, 9 * min)
        val back = feed(t, 9 * min + 1_000, 9 * min + 10_000, -55)
        assertEquals(1, back.size)
        assertEquals(State.NEAR, back[0].state)
        assertFalse(back[0].arrival)
    }

    @Test fun tenMinutesExactlyFires() {
        val t = awayTracker() // AWAY entered at 65_000
        t.onReport(65_000 + 10 * min, -50)
        t.onReport(65_000 + 10 * min + 500, -50)
        val c = t.onReport(65_000 + 10 * min + 1_000, -50)
        assertNotNull(c)
        assertTrue(c!!.arrival)
        assertEquals(10 * min + 1_000, c.awayMs)
    }

    @Test fun belowFloorWhileAwayDoesNotReturn() {
        val t = awayTracker()
        assertTrue(feed(t, 11 * min, 11 * min + 20_000, -97).isEmpty())
        assertEquals(State.AWAY, t.state)
    }

    @Test fun oldReportsAreDropped() {
        val t = OwnerPresenceTracker()
        feed(t, 0, 20_000, -55)
        assertTrue(t.retained > 0)
        t.tick(20_000 + OwnerPresenceTracker.NEAR_WINDOW_MS + 1)
        assertEquals(0, t.retained)
        // memory stays bounded under a long stream
        val u = OwnerPresenceTracker()
        feed(u, 0, 300_000, -55)
        assertTrue(u.retained <= 2 * (OwnerPresenceTracker.NEAR_WINDOW_MS / 1000) + 2)
    }

    @Test fun customFloorIsHonoured() {
        val t = OwnerPresenceTracker(floorDbm = -80)
        assertTrue(feed(t, 0, 20_000, -84).isEmpty())
        assertEquals(State.UNKNOWN, t.state)
        assertEquals(State.NEAR, feed(t, 21_000, 25_000, -79).single().state)
    }
}
