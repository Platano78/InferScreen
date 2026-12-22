package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Test

private const val DELTA = 0.001f

/** Ported straight from the mockup's `drawCables()`: `drop = max(14, (by-y)*0.55)`, and the
 *  fixed-offset severed stub. Asserted on both the [CableGeometry.Bezier] convenience form and
 *  the buffer-writing form the onDraw hot path actually calls, since they must never drift. */
class CableGeometryTest {

    @Test
    fun `plugCord sags proportionally to the vertical distance to the OUT jack`() {
        // jack at (100,100), OUT at (100,300) -- drop = (300-100)*0.55 = 110
        val b = CableGeometry.plugCord(100f, 100f, 100f, 300f)
        assertEquals(100f, b.x0, DELTA); assertEquals(100f, b.y0, DELTA)
        assertEquals(100f, b.c1x, DELTA); assertEquals(210f, b.c1y, DELTA) // y0 + drop
        assertEquals(100f, b.c2x, DELTA); assertEquals(217.5f, b.c2y, DELTA) // by - drop*0.75
        assertEquals(100f, b.x1, DELTA); assertEquals(300f, b.y1, DELTA)
    }

    @Test
    fun `plugCord's drop floors at 14 for a jack level with or below the OUT jack`() {
        // OUT jack ABOVE the source jack -- (by-y)*0.55 goes negative, drop must still floor to 14.
        val b = CableGeometry.plugCord(50f, 300f, 200f, 50f)
        assertEquals(314f, b.c1y, DELTA) // y0 + 14
    }

    @Test
    fun `plugCordInto writes the identical eight floats as plugCord`() {
        val expected = CableGeometry.plugCord(40f, 60f, 400f, 420f)
        val out = FloatArray(8)
        CableGeometry.plugCordInto(out, 40f, 60f, 400f, 420f)
        assertEquals(expected.x0, out[0], DELTA); assertEquals(expected.y0, out[1], DELTA)
        assertEquals(expected.c1x, out[2], DELTA); assertEquals(expected.c1y, out[3], DELTA)
        assertEquals(expected.c2x, out[4], DELTA); assertEquals(expected.c2y, out[5], DELTA)
        assertEquals(expected.x1, out[6], DELTA); assertEquals(expected.y1, out[7], DELTA)
    }

    @Test
    fun `severedStub is a fixed-offset stub independent of any OUT jack position`() {
        val b = CableGeometry.severedStub(10f, 20f)
        assertEquals(10f, b.x0, DELTA); assertEquals(20f, b.y0, DELTA)
        assertEquals(17f, b.c1x, DELTA); assertEquals(34f, b.c1y, DELTA)
        assertEquals(23f, b.c2x, DELTA); assertEquals(41f, b.c2y, DELTA)
        assertEquals(27f, b.x1, DELTA); assertEquals(51f, b.y1, DELTA)
    }

    @Test
    fun `severedStubInto writes the identical eight floats as severedStub`() {
        val expected = CableGeometry.severedStub(5f, 5f)
        val out = FloatArray(8)
        CableGeometry.severedStubInto(out, 5f, 5f)
        assertEquals(expected.x0, out[0], DELTA); assertEquals(expected.y1, out[7], DELTA)
        assertEquals(expected.c1x, out[2], DELTA); assertEquals(expected.c2y, out[5], DELTA)
    }
}
