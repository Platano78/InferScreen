package app.inferscreen.ui.arbiter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VolumeKeyPagerTest {
    private val three = listOf(Surface.OVERVIEW, Surface.DECK, Surface.COCKPIT)
    private val up = VolumeKeyPager.KEYCODE_VOLUME_UP
    private val down = VolumeKeyPager.KEYCODE_VOLUME_DOWN

    private fun t(key: Int, cur: Surface, order: List<Surface> = three, dash: Boolean = true, ask: Boolean = false) =
        VolumeKeyPager.volumeKeyTarget(key, cur, order, dash, ask)

    @Test fun `up is next, down is previous`() {
        assertEquals(Surface.DECK, t(up, Surface.OVERVIEW))
        assertEquals(Surface.COCKPIT, t(up, Surface.DECK))
        assertEquals(Surface.OVERVIEW, t(down, Surface.DECK))
        assertEquals(Surface.DECK, t(down, Surface.COCKPIT))
    }

    @Test fun `wraps at both ends`() {
        assertEquals(Surface.OVERVIEW, t(up, Surface.COCKPIT))
        assertEquals(Surface.COCKPIT, t(down, Surface.OVERVIEW))
    }

    @Test fun `cycle of one does nothing`() {
        assertNull(t(up, Surface.OVERVIEW, listOf(Surface.OVERVIEW)))
        assertNull(t(down, Surface.OVERVIEW, listOf(Surface.OVERVIEW)))
    }

    @Test fun `not the dashboard is not consumed`() {
        assertNull(t(up, Surface.OVERVIEW, dash = false))
        assertNull(t(down, Surface.DECK, dash = false))
    }

    @Test fun `off-cycle pages are not consumed`() {
        for (s in listOf(Surface.VOICE, Surface.ASK, Surface.ART)) {
            assertNull(t(up, s))
            assertNull(t(down, s))
        }
    }

    @Test fun `approval card up is not consumed`() {
        assertNull(t(up, Surface.OVERVIEW, ask = true))
        assertNull(t(down, Surface.COCKPIT, ask = true))
    }

    @Test fun `other keys are not consumed`() {
        assertNull(t(4, Surface.OVERVIEW))
        assertNull(t(164, Surface.OVERVIEW))
    }

    @Test fun `only first key-down acts`() {
        assert(VolumeKeyPager.actsOnDown(0))
        assert(!VolumeKeyPager.actsOnDown(1))
        assert(!VolumeKeyPager.actsOnDown(5))
    }
}

class VolumeKeyPairingTest {
    private val up = VolumeKeyPager.KEYCODE_VOLUME_UP
    private val down = VolumeKeyPager.KEYCODE_VOLUME_DOWN

    @Test fun `first down acts, repeats are swallowed, up is consumed`() {
        val p = VolumeKeyPager.KeyPairing()
        assertEquals(VolumeKeyPager.Down.ACT, p.onDown(up, 0, owns = true))
        assertEquals(VolumeKeyPager.Down.SWALLOW, p.onDown(up, 1, owns = true))
        assertEquals(VolumeKeyPager.Down.SWALLOW, p.onDown(up, 2, owns = true))
        assertEquals(true, p.onUp(up))
        assertEquals(false, p.onUp(up))
    }

    @Test fun `overlapping up and down pair independently`() {
        val p = VolumeKeyPager.KeyPairing()
        assertEquals(VolumeKeyPager.Down.ACT, p.onDown(up, 0, owns = true))
        assertEquals(VolumeKeyPager.Down.ACT, p.onDown(down, 0, owns = true))
        assertEquals(true, p.onUp(up))
        assertEquals(true, p.onUp(down))
    }

    @Test fun `a down that was not consumed leaves its up unconsumed`() {
        val p = VolumeKeyPager.KeyPairing()
        assertEquals(VolumeKeyPager.Down.NONE, p.onDown(up, 0, owns = false))
        assertEquals(false, p.onUp(up))
    }

    @Test fun `repeat of an unconsumed down does not start acting`() {
        val p = VolumeKeyPager.KeyPairing()
        assertEquals(VolumeKeyPager.Down.NONE, p.onDown(up, 0, owns = false))
        assertEquals(VolumeKeyPager.Down.NONE, p.onDown(up, 1, owns = true))
        assertEquals(false, p.onUp(up))
    }

    @Test fun `a consumed hold stays swallowed even if the rule stops owning the key`() {
        val p = VolumeKeyPager.KeyPairing()
        p.onDown(down, 0, owns = true)
        assertEquals(VolumeKeyPager.Down.SWALLOW, p.onDown(down, 1, owns = false))
        assertEquals(true, p.onUp(down))
    }

    @Test fun `clear drops stale entries`() {
        val p = VolumeKeyPager.KeyPairing()
        p.onDown(up, 0, owns = true)
        p.onDown(down, 0, owns = true)
        p.clear()
        assertEquals(false, p.onUp(up))
        assertEquals(false, p.onUp(down))
    }
}
