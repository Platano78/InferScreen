package app.inferscreen.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WINDOW = TwoTapGate.ARM_WINDOW_MS

class TwoTapGateTest {

    @Test
    fun `first tap arms, does not commit`() {
        val gate = TwoTapGate()
        assertFalse(gate.onTap(0))
        assertTrue(gate.isArmed)
    }

    @Test
    fun `second tap within the window commits`() {
        val gate = TwoTapGate()
        gate.onTap(0)
        assertTrue(gate.onTap(WINDOW - 1))
        assertFalse(gate.isArmed)
    }

    @Test
    fun `second tap exactly at the window boundary does not commit -- re-arms instead`() {
        val gate = TwoTapGate()
        gate.onTap(0)
        assertFalse(gate.onTap(WINDOW))
        assertTrue(gate.isArmed)
    }

    @Test
    fun `a tap after expiry re-arms rather than committing, even without a tick in between`() {
        val gate = TwoTapGate()
        gate.onTap(0)
        assertFalse(gate.onTap(WINDOW + 5000))
        assertTrue(gate.isArmed)
    }

    @Test
    fun `tick disarms once the window elapses`() {
        val gate = TwoTapGate()
        gate.onTap(0)
        gate.tick(WINDOW - 1)
        assertTrue(gate.isArmed)
        gate.tick(WINDOW)
        assertFalse(gate.isArmed)
    }

    @Test
    fun `tick is a no-op while unarmed`() {
        val gate = TwoTapGate()
        gate.tick(WINDOW * 10)
        assertFalse(gate.isArmed)
    }

    @Test
    fun `re-arm after a commit starts a fresh window`() {
        val gate = TwoTapGate()
        gate.onTap(0)
        assertTrue(gate.onTap(100))
        assertFalse(gate.onTap(200))
        assertTrue(gate.isArmed)
        assertTrue(gate.onTap(200 + WINDOW - 1))
    }
}
