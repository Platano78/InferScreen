package app.inferscreen.ui

import app.inferscreen.model.FleetAux
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import org.junit.Assert.assertEquals
import org.junit.Test

private fun seat(id: String) = FleetSeat(
    id = id, label = id, port = null, state = SeatState.EMPTY, httpOk = false, ready = null,
    readyGate = null, reason = null, occupant = null, busy = null, busySlots = null, slots = null,
    decodesPerS = null, windowS = null, requestsProcessing = null, requestsDeferred = null,
    tasksDelta = null, checkedAtEpoch = null, ageS = null,
)

private fun aux(id: String) = FleetAux(
    id = id, label = id, port = null, kind = null, state = SeatState.EMPTY, occupant = null,
    unit = null, unitActive = null, checkedAtEpoch = null, ageS = null,
)

private fun host(seatCount: Int, auxCount: Int = 0) = FleetHost(
    id = "h", label = "h", addr = null, role = null, reachable = true, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = (0 until seatCount).map { seat("s$it") },
    aux = (0 until auxCount).map { aux("a$it") },
)

/** Calibrated against the mockup's own numbers (the unpublished panel mockup):
 *  the GPU host's 7 jacks earn flex:2.1, the laptop's 2 (and the server's 1, router-5080's 1)
 *  earn flex:1. */
class StripWeightsTest {

    @Test
    fun `7 jacks earns 2point1, matching the mockup's GPU-host strip`() {
        assertEquals(2.1f, StripWeights.weightFor(host(seatCount = 7)), 0.001f)
    }

    @Test
    fun `2 jacks floors to the 1f minimum, matching the mockup's laptop strip`() {
        assertEquals(1f, StripWeights.weightFor(host(seatCount = 2)), 0.001f)
    }

    @Test
    fun `1 jack also floors to 1f, matching the server and router-5080`() {
        assertEquals(1f, StripWeights.weightFor(host(seatCount = 1)), 0.001f)
    }

    @Test
    fun `a host with zero jacks still earns the 1f floor, never zero height`() {
        assertEquals(1f, StripWeights.weightFor(host(seatCount = 0)), 0.001f)
    }

    @Test
    fun `aux jacks count toward the weight exactly like seats`() {
        assertEquals(StripWeights.weightFor(host(seatCount = 5)), StripWeights.weightFor(host(seatCount = 3, auxCount = 2)), 0.001f)
    }

    @Test
    fun `weights() maps a host list in order`() {
        val hosts = listOf(host(seatCount = 7), host(seatCount = 2))
        val weights = StripWeights.weights(hosts)
        assertEquals(2.1f, weights[0], 0.001f)
        assertEquals(1f, weights[1], 0.001f)
    }
}
