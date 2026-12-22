package app.inferscreen.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ported dial, checked against the reference's own numbers -- and against the one thing the
 *  reference itself gets wrong (its printed scale and its needle's sweep are a quarter-turn
 *  apart, and its red zone sits where the needle cannot reach). See [VuMeterGeometry]'s class
 *  doc; these tests are what keep the correction from silently drifting back. */
class VuMeterGeometryTest {

    @Test
    fun `the viewBox, pivot and radius are the reference's, unchanged`() {
        assertEquals(280f, VuMeterGeometry.VIEWBOX_W, 0f)
        assertEquals(120f, VuMeterGeometry.VIEWBOX_H, 0f)
        assertEquals(140f, VuMeterGeometry.PIVOT_X, 0f)
        assertEquals(104f, VuMeterGeometry.PIVOT_Y, 0f)
        assertEquals(94f, VuMeterGeometry.ARC_R, 0f)
    }

    @Test
    fun `the arc's endpoints are the reference's own 46,104 and 234,104`() {
        assertEquals(46f, VuMeterGeometry.arcX(0f, VuMeterGeometry.ARC_R), 0.01f)
        assertEquals(104f, VuMeterGeometry.arcY(0f, VuMeterGeometry.ARC_R), 0.01f)
        assertEquals(234f, VuMeterGeometry.arcX(180f, VuMeterGeometry.ARC_R), 0.01f)
        assertEquals(104f, VuMeterGeometry.arcY(180f, VuMeterGeometry.ARC_R), 0.01f)
    }

    @Test
    fun `tick frame 90 is straight up -- the reference's 140,10`() {
        assertEquals(140f, VuMeterGeometry.arcX(90f, VuMeterGeometry.ARC_R), 0.01f)
        assertEquals(10f, VuMeterGeometry.arcY(90f, VuMeterGeometry.ARC_R), 0.01f)
    }

    @Test
    fun `the needle sweeps CSS minus45 to plus45, expressed in the tick frame`() {
        // `rotate(-45deg + level * 90deg)` about a bottom-centre origin, and tick = 90 + css.
        assertEquals(45f, VuMeterGeometry.needleAngleDeg(0f), 0.001f)
        assertEquals(90f, VuMeterGeometry.needleAngleDeg(0.5f), 0.001f)
        assertEquals(135f, VuMeterGeometry.needleAngleDeg(1f), 0.001f)
    }

    @Test
    fun `the needle stops at its end stops rather than wrapping past them`() {
        assertEquals(45f, VuMeterGeometry.needleAngleDeg(-3f), 0.001f)
        assertEquals(135f, VuMeterGeometry.needleAngleDeg(9f), 0.001f)
    }

    @Test
    fun `the nine ticks keep the reference's 11 point 25 degree ladder`() {
        assertEquals(9, VuMeterGeometry.TICK_COUNT)
        assertEquals(11.25f, VuMeterGeometry.TICK_STEP_DEG, 0.001f)
        for (i in 1 until VuMeterGeometry.TICK_COUNT) {
            assertEquals(
                11.25f,
                VuMeterGeometry.tickAngleDeg(i) - VuMeterGeometry.tickAngleDeg(i - 1),
                0.001f,
            )
        }
    }

    @Test
    fun `every tick lies on the needle's sweep -- the correction to the reference's own dial`() {
        for (i in 0 until VuMeterGeometry.TICK_COUNT) {
            val t = VuMeterGeometry.tickAngleDeg(i)
            assertTrue("tick $i at $t", t >= VuMeterGeometry.needleAngleDeg(0f) - 0.001f)
            assertTrue("tick $i at $t", t <= VuMeterGeometry.needleAngleDeg(1f) + 0.001f)
        }
        assertEquals(VuMeterGeometry.needleAngleDeg(0f), VuMeterGeometry.tickAngleDeg(0), 0.001f)
        assertEquals(
            VuMeterGeometry.needleAngleDeg(1f),
            VuMeterGeometry.tickAngleDeg(VuMeterGeometry.TICK_COUNT - 1),
            0.001f,
        )
    }

    @Test
    fun `the ticks alternate major and minor, starting major, as the reference draws them`() {
        assertTrue(VuMeterGeometry.isMajorTick(0))
        assertTrue(!VuMeterGeometry.isMajorTick(1))
        assertTrue(VuMeterGeometry.isMajorTick(8))
    }

    @Test
    fun `the red zone is reachable -- the needle can enter it at a real level`() {
        // In the shipped reference it cannot: the red zone runs tick 140..180 and the needle
        // stops at 135. A red zone no input can reach is decoration pretending to be a warning.
        val redStart = VuMeterGeometry.redZoneStartDeg()
        assertTrue(redStart < VuMeterGeometry.needleAngleDeg(1f))
        assertTrue(redStart > VuMeterGeometry.needleAngleDeg(0f))
        assertTrue(VuMeterGeometry.needleAngleDeg(1f) >= redStart)
    }

    @Test
    fun `the red zone keeps the reference's share of the scale`() {
        // 40 of the reference's 180 printed degrees; the same 22.2% of a 90 degree sweep is 20.
        val redStart = VuMeterGeometry.redZoneStartDeg()
        val span = VuMeterGeometry.needleAngleDeg(1f) - redStart
        assertEquals(20.0, span.toDouble(), 0.001)
    }

    @Test
    fun `the three printed labels anchor at the sweep's start, middle and end`() {
        assertEquals(3, VuMeterGeometry.LABELS.size)
        assertEquals(45f, VuMeterGeometry.labelAngleDeg(0), 0.001f)
        assertEquals(90f, VuMeterGeometry.labelAngleDeg(1), 0.001f)
        assertEquals(135f, VuMeterGeometry.labelAngleDeg(2), 0.001f)
    }

    @Test
    fun `the needle stays inside the rim it reads against`() {
        // The reference's own needle is 112 units long against a 94 unit arc, which puts its tip
        // outside the dial and clips it against the face's top edge at mid-scale.
        assertTrue(VuMeterGeometry.NEEDLE_LEN < VuMeterGeometry.ARC_R)
        assertTrue(VuMeterGeometry.NEEDLE_LEN > VuMeterGeometry.ARC_R * 0.9f)
    }
}
