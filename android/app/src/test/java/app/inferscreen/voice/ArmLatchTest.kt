package app.inferscreen.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ARM switch's bookkeeping. Everything about WHEN the mic opens now lives in
 *  [PushToTalkController] and is gated there against the ported wake-word contract; what is left
 *  here is which position the switch is in and what the host should do about a change. */
class ArmLatchTest {

    @Test
    fun `arming asks the host to turn the server's gate on`() {
        val latch = ArmLatch()
        assertEquals(ArmAction.ARM, latch.arm(PttState.IDLE))
        assertTrue(latch.isArmed)
    }

    @Test
    fun `arming mid-turn is still an arm -- the gate is independent of the turn in flight`() {
        val latch = ArmLatch()
        assertEquals(ArmAction.ARM, latch.arm(PttState.SPEAKING))
        assertTrue(latch.isArmed)
    }

    @Test
    fun `arming is refused outright while there is no voice URL`() {
        // The inert-control defect, refused at the source: a switch that latched here would
        // render identically to one over a live channel and mean nothing.
        val latch = ArmLatch()
        assertEquals(ArmAction.NONE, latch.arm(PttState.UNCONFIGURED))
        assertFalse(latch.isArmed)
    }

    @Test
    fun `OFF kills rather than mutes`() {
        val latch = ArmLatch()
        latch.arm(PttState.IDLE)
        assertEquals(ArmAction.KILL, latch.disarm())
        assertFalse(latch.isArmed)
    }

    @Test
    fun `an unarmed latch does nothing at all`() {
        val latch = ArmLatch()
        assertEquals(ArmAction.NONE, latch.onState(PttState.IDLE))
        assertEquals(ArmAction.NONE, latch.onState(PttState.ERROR))
        assertFalse(latch.isArmed)
    }

    @Test
    fun `a fault drops the latch -- the switch never reads ARMED over a dead channel`() {
        val latch = ArmLatch()
        latch.arm(PttState.IDLE)
        assertEquals(ArmAction.KILL, latch.onState(PttState.ERROR))
        assertFalse(latch.isArmed)
    }

    @Test
    fun `returning to IDLE is no longer a re-arm -- while armed the mic never closed`() {
        // The old latch pressed again on every IDLE, which is what made it a turn-taker. The
        // server owns turns now, so IDLE is just IDLE.
        val latch = ArmLatch()
        latch.arm(PttState.IDLE)
        assertEquals(ArmAction.NONE, latch.onState(PttState.IDLE))
        assertEquals(ArmAction.NONE, latch.onState(PttState.LISTENING))
        assertEquals(ArmAction.NONE, latch.onState(PttState.SPEAKING))
        assertTrue(latch.isArmed)
    }
}
