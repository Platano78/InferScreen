package app.inferscreen.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 🔴 The 421px gate.
 *
 *  The panel is a 960x480 display whose USABLE window is 960x421 -- 59px is system chrome. A
 *  previous slice in this repo laid a form out against 480 and its last child silently collapsed
 *  to one pixel tall; nothing caught it because nothing measured. This class is the measurement:
 *  it calls the layout at the device's real window size and density and asserts that everything
 *  it places is inside it, is not degenerate, and does not collide with its neighbours.
 *
 *  Device truth used here: 960x421 usable, density 195dpi, i.e. a scale factor of 195/160 =
 *  1.21875 (the unpublished device-truth notes). */
class VoiceInstrumentLayoutTest {

    private val widthPx = 960f
    private val heightPx = 421f
    private val density = 1.21875f

    private fun panel() = VoiceInstrumentLayout.compute(widthPx, heightPx, density)

    @Test
    fun `every placed box is inside the 960x421 window`() {
        for (box in panel().all()) {
            assertTrue("left ${box.left}", box.left >= 0f)
            assertTrue("top ${box.top}", box.top >= 0f)
            assertTrue("right ${box.right} exceeds $widthPx", box.right <= widthPx)
            assertTrue("bottom ${box.bottom} exceeds $heightPx", box.bottom <= heightPx)
        }
    }

    @Test
    fun `no placed box collapses -- the one-pixel-tall failure this gate exists for`() {
        for (box in panel().all()) {
            assertTrue("width ${box.width}", box.width >= MIN_USEFUL_PX)
            assertTrue("height ${box.height}", box.height >= MIN_USEFUL_PX)
        }
    }

    @Test
    fun `the three zones do not overlap and run left to right`() {
        val p = panel()
        assertTrue(p.inputLabel.right <= p.levelLabel.left)
        assertTrue(p.levelLabel.right <= p.outputLabel.left)
    }

    @Test
    fun `the TALK key plus its drop-shadow step clears the caption under it`() {
        val p = panel()
        val stepBottom = p.talkKey.bottom + VoiceInstrumentLayout.TALK_STEP_DP * density
        assertTrue("step at $stepBottom overlaps caption at ${p.talkCaption.top}", stepBottom <= p.talkCaption.top)
    }

    @Test
    fun `the TALK key is a legal touch target at this density`() {
        // 48dp is the Android floor. The reference's 78 "px" read as dp is what buys this; read
        // as raw pixels it would have been 40dp and unpressable at arm's length.
        val p = panel()
        assertTrue(p.talkKey.width / density >= 48f)
        assertTrue(p.talkKey.height / density >= 48f)
    }

    @Test
    fun `the INPUT cluster stays inside its own zone`() {
        val p = panel()
        assertTrue(p.talkKey.left >= p.inputLabel.left)
        assertTrue(p.armSwitch.right <= p.inputLabel.right)
        assertTrue(p.talkKey.right <= p.armSwitch.left)
    }

    @Test
    fun `the LEVEL column stacks meter over readout over lamps without overlapping`() {
        val p = panel()
        assertTrue(p.meterHousing.bottom <= p.meterReadout.top)
        assertTrue(p.meterReadout.bottom <= p.lampBank.top)
        assertTrue(p.lampBank.bottom <= p.baseplate.top)
    }

    @Test
    fun `the meter face keeps the reference's 2 point 35 aspect inside its housing`() {
        val p = panel()
        val face = VoiceInstrumentLayout.meterFace(p.meterHousing, density)
        assertEquals(VoiceInstrumentLayout.METER_ASPECT.toDouble(), (face.width / face.height).toDouble(), 0.001)
        assertTrue(face.bottom <= p.meterHousing.bottom)
    }

    @Test
    fun `the header and baseplate bracket the body without touching it`() {
        val p = panel()
        assertTrue(p.header.bottom <= p.inputLabel.top)
        assertTrue(p.lcdWindow.bottom <= p.baseplate.top)
    }

    @Test
    fun `all four screws sit in the four corners`() {
        val screws = panel().screws
        assertEquals(4, screws.size)
        assertTrue(screws[0].left < widthPx / 2f && screws[0].top < heightPx / 2f)
        assertTrue(screws[1].left > widthPx / 2f && screws[1].top < heightPx / 2f)
        assertTrue(screws[2].left > widthPx / 2f && screws[2].top > heightPx / 2f)
        assertTrue(screws[3].left < widthPx / 2f && screws[3].top > heightPx / 2f)
    }

    @Test
    fun `the header and baseplate nomenclature clears the corner screws`() {
        // Found by dumping the computed boxes at 960x421: at 16dp of plate padding the
        // right-aligned header text ended 2.4px inside the top-right screw, which on the wall is
        // a screw sitting on the last letter of the model name. The screws are the only thing on
        // this faceplate that is positioned from the CHASSIS edge rather than from the content
        // inset, so nothing but a check like this keeps the two in step.
        val p = panel()
        for (screw in p.screws) {
            for (plate in listOf(p.header, p.baseplate)) {
                val overlapsX = screw.right > plate.left && screw.left < plate.right
                val overlapsY = screw.bottom > plate.top && screw.top < plate.bottom
                assertFalse("screw $screw overlaps plate $plate", overlapsX && overlapsY)
            }
        }
    }

    @Test
    fun `laying out against the display's advertised 480 would not have caught a 421 overflow`() {
        // The point of the gate, stated as a test: the layout is proportional, so at 480 every
        // box also fits -- which is exactly why measuring at 480 proves nothing about the device.
        // This asserts the two sizes really do differ, so a future edit that hardcodes 480
        // somewhere fails here rather than at the wall.
        val at421 = VoiceInstrumentLayout.compute(widthPx, 421f, density)
        val at480 = VoiceInstrumentLayout.compute(widthPx, 480f, density)
        assertTrue(at421.lampBank.bottom < at480.lampBank.bottom)
        assertTrue(at421.baseplate.bottom <= 421f)
    }

    private companion object {
        /** Anything thinner than this is the collapsed-child defect, not a thin element. */
        const val MIN_USEFUL_PX = 4f
    }
}
