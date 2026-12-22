package app.inferscreen.ui

/** Ported from the mockup's `drawCables()` (the unpublished panel mockup) -- a pure
 *  function of two points and a sag, so it's tested directly instead of asserting on pixels.
 *  Two forms of the SAME math on purpose: [plugCord]/[severedStub] return a [Bezier] value for
 *  tests to assert on; [plugCordInto]/[severedStubInto] write the identical eight floats into a
 *  caller-owned buffer so [PatchbayCableView]'s onDraw -- called every animation tick -- never
 *  allocates a [Bezier] object per cord per frame. */
object CableGeometry {
    data class Bezier(
        val x0: Float, val y0: Float,
        val c1x: Float, val c1y: Float,
        val c2x: Float, val c2y: Float,
        val x1: Float, val y1: Float,
    )

    /** A plugged jack's cord, converging on the OUT jack at (outX, outY). Mirrors the mockup
     *  exactly: `drop = max(14, (by-y)*0.55)`, first control point straight down from the jack,
     *  second control point straight up from the OUT jack -- `Bezier.c1x/c1y` and `c2x/c2y` map
     *  directly onto `Path.cubicTo`'s two control points. */
    fun plugCord(jackX: Float, jackY: Float, outX: Float, outY: Float): Bezier {
        val drop = maxOf(14f, (outY - jackY) * 0.55f)
        return Bezier(jackX, jackY, jackX, jackY + drop, outX, outY - drop * 0.75f, outX, outY)
    }

    /** out[0..7] = x0,y0,c1x,c1y,c2x,c2y,x1,y1 -- see class doc. */
    fun plugCordInto(out: FloatArray, jackX: Float, jackY: Float, outX: Float, outY: Float) {
        val drop = maxOf(14f, (outY - jackY) * 0.55f)
        out[0] = jackX; out[1] = jackY
        out[2] = jackX; out[3] = jackY + drop
        out[4] = outX; out[5] = outY - drop * 0.75f
        out[6] = outX; out[7] = outY
    }

    /** A dead jack's severed stub -- mirrors the mockup's fixed-offset cut cord exactly
     *  (`M x,y C x+7,y+14 x+13,y+21 x+17,y+31`), independent of the OUT jack's position. */
    fun severedStub(jackX: Float, jackY: Float): Bezier =
        Bezier(jackX, jackY, jackX + 7f, jackY + 14f, jackX + 13f, jackY + 21f, jackX + 17f, jackY + 31f)

    fun severedStubInto(out: FloatArray, jackX: Float, jackY: Float) {
        out[0] = jackX; out[1] = jackY
        out[2] = jackX + 7f; out[3] = jackY + 14f
        out[4] = jackX + 13f; out[5] = jackY + 21f
        out[6] = jackX + 17f; out[7] = jackY + 31f
    }
}
