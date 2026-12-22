package app.inferscreen.ui.presence

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.ElapsedClock
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FixedClock(val ms: Long) : ElapsedClock { override fun elapsedRealtimeMs() = ms }
private val anchor = AgeAnchor(FixedClock(0), receivedAtElapsedMs = 0)
private const val THRESHOLD = 15.0

// Generic fixture labels on purpose -- real host/seat names are on this repo's banned-string
// list (see HostsPresenterTest's own note) and would fail the public-cut check.
private fun seat(id: String, state: SeatState = SeatState.EMPTY) = FleetSeat(
    id = id, label = id, port = null, state = state, httpOk = true, ready = null, readyGate = null,
    reason = null, occupant = null, busy = null, busySlots = null, slots = null, decodesPerS = null,
    windowS = null, requestsProcessing = null, requestsDeferred = null, tasksDelta = null,
    checkedAtEpoch = null, ageS = null,
)

private fun host(id: String, reachable: Boolean = true, seats: List<FleetSeat> = emptyList(), role: String? = null) = FleetHost(
    id = id, label = id, addr = null, role = role, reachable = reachable, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = seats, aux = emptyList(),
)

class HostAttentionRankingTest {

    @Test
    fun `no hosts -- no detail`() {
        assertNull(rankHostForDetail(emptyList(), anchor, THRESHOLD))
    }

    @Test
    fun `a host with an escalated-ALARM seat -- host itself unreachable -- outranks a fully normal host`() {
        val alarmHost = host("host-b", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)))
        val normalHost = host("host-a", reachable = true, seats = listOf(seat("s1", SeatState.SERVING)))
        assertEquals(alarmHost, rankHostForDetail(listOf(normalHost, alarmHost), anchor, THRESHOLD))
    }

    @Test
    fun `no alarm anywhere -- tie-break by seat count descending`() {
        val small = host("host-a", seats = listOf(seat("s1")))
        val big = host("host-b", seats = listOf(seat("s1"), seat("s2"), seat("s3")))
        assertEquals(big, rankHostForDetail(listOf(small, big), anchor, THRESHOLD))
    }

    @Test
    fun `equal seat counts, no alarm -- tie-break by host label ascending, deterministically`() {
        val zeta = host("zeta", seats = listOf(seat("s1")))
        val alpha = host("alpha", seats = listOf(seat("s1")))
        assertEquals(alpha, rankHostForDetail(listOf(zeta, alpha), anchor, THRESHOLD))
        // Order-independent -- the ranking, not input order, decides.
        assertEquals(alpha, rankHostForDetail(listOf(alpha, zeta), anchor, THRESHOLD))
    }

    @Test
    fun `a per-seat UNREACHABLE on an otherwise reachable host is NOT alarm -- normal, everyday`() {
        // SeatSemantics: one seat not answering on a reachable host is QUIET_FAULT, not ALARM --
        // it must not out-rank a host with more seats just because one seat looks unreachable.
        val quietFault = host("host-a", reachable = true, seats = listOf(seat("s1", SeatState.UNREACHABLE)))
        val biggerNormal = host("host-b", reachable = true, seats = listOf(seat("s1"), seat("s2")))
        assertEquals(biggerNormal, rankHostForDetail(listOf(quietFault, biggerNormal), anchor, THRESHOLD))
    }

    // anyHostAlarm -- the surface arbiter's (idea 22) whole-fleet gate, routed through the exact
    // same hasAlarm classifier as rankHostForDetail above (see that function's own KDoc).

    @Test
    fun `anyHostAlarm -- no hosts -- false`() {
        assertFalse(anyHostAlarm(emptyList(), anchor, THRESHOLD))
    }

    @Test
    fun `anyHostAlarm -- every host normal -- false`() {
        val hosts = listOf(host("host-a", seats = listOf(seat("s1"))), host("host-b", seats = listOf(seat("s1"))))
        assertFalse(anyHostAlarm(hosts, anchor, THRESHOLD))
    }

    @Test
    fun `anyHostAlarm -- one escalated-ALARM host among several normal ones -- true`() {
        val alarmHost = host("host-b", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)))
        val normalHost = host("host-a", reachable = true, seats = listOf(seat("s1", SeatState.SERVING)))
        assertTrue(anyHostAlarm(listOf(normalHost, alarmHost), anchor, THRESHOLD))
    }

    @Test
    fun `anyHostAlarm -- a per-seat UNREACHABLE on an otherwise reachable host is NOT alarm`() {
        val quietFault = host("host-a", reachable = true, seats = listOf(seat("s1", SeatState.UNREACHABLE)))
        assertFalse(anyHostAlarm(listOf(quietFault), anchor, THRESHOLD))
    }

    // ---- owner ruling 2026-08-30: an expected-absent bench host must not capture attention ------
    // Both of these were permanently true before the ruling landed: the bench host is unreachable
    // by design, so its one seat escalated to ALARM forever -- it won rankHostForDetail on every
    // poll (the walk-up view parked on its near-empty page) and held anyHostAlarm true for good.
    // Neither is fixed here: they fall out of SeatSemantics.escalate, with no case in the ranker.

    @Test
    fun `a bench host that is merely absent does NOT outrank a host with a genuine alarm`() {
        val bench = host("host-bench", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "bench")
        val realAlarm = host("host-z", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "lifeline")
        assertEquals(realAlarm, rankHostForDetail(listOf(bench, realAlarm), anchor, THRESHOLD))
        assertEquals(realAlarm, rankHostForDetail(listOf(realAlarm, bench), anchor, THRESHOLD))
    }

    @Test
    fun `a bench host does not take first place merely for being absent -- seat count decides`() {
        val bench = host("a-bench", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "bench")
        val bigger = host("z-normal", reachable = true, seats = listOf(seat("s1"), seat("s2")))
        assertEquals(bigger, rankHostForDetail(listOf(bench, bigger), anchor, THRESHOLD))
    }

    @Test
    fun `a bench host that IS reachable is ranked exactly like any other host`() {
        val benchUp = host("a-bench", reachable = true, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "bench")
        val bigger = host("z-normal", reachable = true, seats = listOf(seat("s1"), seat("s2")))
        assertEquals(bigger, rankHostForDetail(listOf(benchUp, bigger), anchor, THRESHOLD))
        assertFalse(anyHostAlarm(listOf(benchUp, bigger), anchor, THRESHOLD))
    }

    @Test
    fun `anyHostAlarm -- a fleet whose only unreachable host is a bench is NOT alarming`() {
        val bench = host("host-bench", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "bench")
        val normal = host("host-a", reachable = true, seats = listOf(seat("s1", SeatState.SERVING)))
        assertFalse(anyHostAlarm(listOf(normal, bench), anchor, THRESHOLD))
    }

    @Test
    fun `anyHostAlarm -- an unreachable LIFELINE still alarms, bench or not`() {
        val bench = host("host-bench", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "bench")
        val lifeline = host("host-l", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "lifeline")
        assertTrue(anyHostAlarm(listOf(bench, lifeline), anchor, THRESHOLD))
    }

    // ---- owner ruling 2026-08-30: "topology unless something needs attention" -----------------
    // The walk-up detail used to open on EVERY approach, because rankHostForDetail always returns
    // a host. While the bench host alarmed permanently that looked considered; once it correctly
    // stopped alarming, the tie-breaks were left deciding the quiet case and walking up switched
    // to the biggest host every single time. rankHostForPresenceDetail is the gate.

    @Test
    fun `presence with nothing alarming -- no walk-up host, the panel stays on topology`() {
        val small = host("host-a", seats = listOf(seat("s1")))
        val big = host("host-b", seats = listOf(seat("s1"), seat("s2"), seat("s3")))
        // rankHostForDetail would answer `big` here purely on seat count -- that is the defect.
        assertEquals(big, rankHostForDetail(listOf(small, big), anchor, THRESHOLD))
        assertNull(rankHostForPresenceDetail(listOf(small, big), anchor, THRESHOLD))
    }

    @Test
    fun `presence with a host genuinely alarming -- opens on THAT host`() {
        val alarmHost = host("host-b", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)))
        val normalHost = host("host-a", reachable = true, seats = listOf(seat("s1"), seat("s2"), seat("s3")))
        assertEquals(alarmHost, rankHostForPresenceDetail(listOf(normalHost, alarmHost), anchor, THRESHOLD))
    }

    @Test
    fun `presence -- an expected-absent bench host is not attention, so nothing opens`() {
        // The two rulings compose: the bench host does not alarm, therefore walking up to a fleet
        // whose only absence is the bench opens nothing at all.
        val bench = host("host-bench", reachable = false, seats = listOf(seat("s1", SeatState.UNREACHABLE)), role = "bench")
        val normal = host("host-a", reachable = true, seats = listOf(seat("s1", SeatState.SERVING)))
        assertNull(rankHostForPresenceDetail(listOf(normal, bench), anchor, THRESHOLD))
    }

    @Test
    fun `presence -- no hosts at all opens nothing`() {
        assertNull(rankHostForPresenceDetail(emptyList(), anchor, THRESHOLD))
    }

    @Test
    fun `the TOUCH path is unchanged -- a tap on a quiet fleet still resolves a host`() {
        // Owner ruling D-1161c6ac (2026-08-29): presence decides WHETHER, touch decides WHICH.
        // PatchbayPresenter.onRootTapped calls rankHostForDetail directly and must keep getting an
        // answer on a fleet where nothing whatsoever is wrong -- this is the regression guard for
        // the ruling above not leaking into the tap path.
        val quiet = listOf(
            host("host-a", seats = listOf(seat("s1", SeatState.SERVING))),
            host("host-b", seats = listOf(seat("s1", SeatState.SERVING), seat("s2", SeatState.SERVING))),
        )
        assertFalse(anyHostAlarm(quiet, anchor, THRESHOLD))
        assertEquals(quiet[1], rankHostForDetail(quiet, anchor, THRESHOLD))
    }
}
