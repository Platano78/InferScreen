package app.inferscreen.ui

import app.inferscreen.model.FleetAux
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import org.junit.Assert.assertEquals
import org.junit.Test

// Generic fixture labels on purpose: real host names are on this repo's banned-string list and
// would fail the public-cut check.
private fun seat(label: String, state: SeatState) = FleetSeat(
    id = label, label = label, port = null, state = state, httpOk = true, ready = null,
    readyGate = null, reason = null, occupant = null, busy = null, busySlots = null, slots = null,
    decodesPerS = null, windowS = null, requestsProcessing = null, requestsDeferred = null,
    tasksDelta = null, checkedAtEpoch = null, ageS = null,
)

private fun aux(label: String, state: SeatState) = FleetAux(
    id = label, label = label, port = null, kind = null, state = state, occupant = null,
    unit = null, unitActive = null, checkedAtEpoch = null, ageS = null,
)

private fun livenessHost(
    reachable: Boolean,
    seats: List<FleetSeat> = emptyList(),
    aux: List<FleetAux> = emptyList(),
    role: String? = null,
    error: String? = null,
) = FleetHost(
    id = "host-a", label = "host-a", addr = null, role = role, reachable = reachable,
    error = error, checkedAtEpoch = null, ageS = null, leaf = null, activity = null,
    thermals = null, seats = seats, aux = aux,
)

class HostsPresentationTest {

    @Test
    fun `a reachable host with a serving seat is ALIVE`() {
        val host = livenessHost(
            reachable = true,
            seats = listOf(seat("seat-a", SeatState.SERVING), seat("seat-b", SeatState.EMPTY)),
        )
        assertEquals(HostLiveness.ALIVE, hostLiveness(host))
        assertEquals(HostNameTone.ALIVE, hostNameTone(host))
    }

    @Test
    fun `an unreachable host with no serving lane is DEAD, and only DEAD is alarm`() {
        val host = livenessHost(
            reachable = false,
            seats = listOf(seat("seat-a", SeatState.UNREACHABLE)),
            aux = listOf(aux("aux-a", SeatState.UNKNOWN)),
            error = "no seat answered",
        )
        assertEquals(HostLiveness.DEAD, hostLiveness(host))
        assertEquals(HostNameTone.ALARM, hostNameTone(host))
    }

    @Test
    fun `an unreachable host with one serving lane is PARTIAL, not dead`() {
        // The 5080 bench host case: the host itself does not answer, but its forge lane is
        // serving and lit. Rendering that dead was the whole point of this slice.
        val host = livenessHost(
            reachable = false,
            seats = listOf(seat("router", SeatState.UNREACHABLE)),
            aux = listOf(aux("forge-comfy", SeatState.SERVING)),
            error = "no seat answered",
        )
        assertEquals(HostLiveness.PARTIAL, hostLiveness(host))
        assertEquals(HostNameTone.WARN, hostNameTone(host))
    }

    @Test
    fun `a reachable host with a serving seat and a down seat is ALIVE`() {
        val host = livenessHost(
            reachable = true,
            seats = listOf(seat("seat-a", SeatState.SERVING), seat("seat-b", SeatState.LOADING)),
        )
        assertEquals(HostLiveness.ALIVE, hostLiveness(host))
    }

    @Test
    fun `a reachable host whose lanes are all down is ALIVE, never PARTIAL or DEAD`() {
        // An idle but reachable host is not degraded: it still answers, so it stays in the
        // normal register rather than going amber.
        val host = livenessHost(
            reachable = true,
            seats = listOf(seat("seat-a", SeatState.UNREACHABLE)),
            aux = listOf(aux("aux-a", SeatState.EMPTY)),
        )
        assertEquals(HostLiveness.ALIVE, hostLiveness(host))
        assertEquals(HostNameTone.ALIVE, hostNameTone(host))
    }

    @Test
    fun `a reachable host with every seat empty mid-flip is ALIVE, not PARTIAL`() {
        // The GPU-host mid-flip case: reachable, lanes present, none serving. PARTIAL
        // would turn the host amber and print a long "worker down, senior down, ..." line.
        // PARTIAL is reserved for unreachable-with-something-still-serving.
        val host = livenessHost(
            reachable = true,
            seats = listOf(seat("worker", SeatState.EMPTY), seat("senior", SeatState.EMPTY)),
            aux = listOf(aux("forge", SeatState.EMPTY)),
        )
        assertEquals(HostLiveness.ALIVE, hostLiveness(host))
        assertEquals(HostNameTone.ALIVE, hostNameTone(host))
    }

    @Test
    fun `an empty but reachable host stays ALIVE -- unchanged from before`() {
        val host = livenessHost(reachable = true)
        assertEquals(emptyList<LaneReading>(), laneReadings(host))
        assertEquals(HostLiveness.ALIVE, hostLiveness(host))
        assertEquals(HostNameTone.ALIVE, hostNameTone(host))
    }

    @Test
    fun `a bench host that is really off keeps the quiet expected-absent register`() {
        val dead = livenessHost(
            reachable = false, role = "bench",
            seats = listOf(seat("seat-a", SeatState.UNREACHABLE)),
        )
        assertEquals(HostLiveness.DEAD, hostLiveness(dead))
        assertEquals(HostNameTone.ABSENT, hostNameTone(dead))
    }

    @Test
    fun `an expected-absent host with a lane still serving is WARN, not dim`() {
        // The 5080 case that motivated the fix: the bench host is expected to be off, but its
        // forge lane is serving, so the host name must not stay in the quiet ABSENT register.
        val partial = livenessHost(
            reachable = false, role = "bench",
            seats = listOf(seat("router", SeatState.UNREACHABLE)),
            aux = listOf(aux("forge-comfy", SeatState.SERVING)),
        )
        assertEquals(HostLiveness.PARTIAL, hostLiveness(partial))
        assertEquals(HostNameTone.WARN, hostNameTone(partial))
    }

    @Test
    fun `an expected-absent host that answers again is ALIVE, not dim`() {
        val alive = livenessHost(reachable = true, role = "bench")
        assertEquals(HostLiveness.ALIVE, hostLiveness(alive))
        assertEquals(HostNameTone.ALIVE, hostNameTone(alive))

        // Reachable with lanes that are all idle is still ALIVE for the same reason.
        val idle = livenessHost(
            reachable = true, role = "bench",
            seats = listOf(seat("seat-a", SeatState.EMPTY)),
        )
        assertEquals(HostLiveness.ALIVE, hostLiveness(idle))
        assertEquals(HostNameTone.ALIVE, hostNameTone(idle))
    }

    @Test
    fun `the expected-absent quieting never hides an alarm-worthy state`() {
        // A non-expected-absent host that is DEAD still alarms, so the bench rule is a quieting
        // and not a blanket downgrade.
        val other = livenessHost(
            reachable = false, role = "worker",
            seats = listOf(seat("seat-a", SeatState.UNREACHABLE)),
        )
        assertEquals(HostNameTone.ALARM, hostNameTone(other))
    }

    @Test
    fun `PARTIAL status text names the down lanes then the up ones, lowercase, ASCII hyphen`() {
        val host = livenessHost(
            reachable = false,
            seats = listOf(seat("Router", SeatState.UNREACHABLE)),
            aux = listOf(aux("Forge-Comfy", SeatState.SERVING)),
        )
        assertEquals("router down - forge-comfy up", partialStatusText(host))
    }

    @Test
    fun `PARTIAL status text lists every lane, seats before aux, and drops an empty half`() {
        val many = livenessHost(
            reachable = true,
            seats = listOf(seat("seat-a", SeatState.EMPTY), seat("seat-b", SeatState.SERVING)),
            aux = listOf(aux("aux-a", SeatState.SERVING), aux("aux-b", SeatState.UNREACHABLE)),
        )
        assertEquals("seat-a, aux-b down - seat-b, aux-a up", partialStatusText(many))

        // Nothing serving: the "up" half is omitted rather than claiming a live lane that does
        // not exist.
        val noneUp = livenessHost(
            reachable = true,
            seats = listOf(seat("seat-a", SeatState.EMPTY), seat("seat-b", SeatState.UNREACHABLE)),
        )
        assertEquals("seat-a, seat-b down", partialStatusText(noneUp))
    }
}