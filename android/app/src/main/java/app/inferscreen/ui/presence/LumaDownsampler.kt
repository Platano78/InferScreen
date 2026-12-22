package app.inferscreen.ui.presence

/** Averages a camera Y-plane (raw bytes, row-major with stride) down into a [LumaFrame] grid.
 *  Pure Kotlin -- takes a ByteArray already copied out of the camera's ByteBuffer, not an
 *  android.media.Image, so it stays JVM-testable alongside [PresenceDetector] even though the
 *  adapter that calls it (CameraPresenceAdapter) is Android-only. */
fun downsampleLuma(
    yPlane: ByteArray,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    gridW: Int,
    gridH: Int,
): LumaFrame {
    if (width <= 0 || height <= 0 || gridW <= 0 || gridH <= 0) {
        // A negative grid dimension makes gridW*gridH itself negative -- allocate the ZERO-sized
        // array in that case rather than letting IntArray(...) throw on a negative size. The
        // returned LumaFrame is still "correctly sized" in the only sense that's meaningful for
        // a negative request: never crashing, and never claiming a valid, sample-bearing frame
        // ([LumaFrame.isValid] is false whenever w/h aren't both positive anyway).
        return LumaFrame(gridW, gridH, IntArray((gridW * gridH).coerceAtLeast(0)))
    }
    val luma = IntArray(gridW * gridH)
    val cellW = width.toDouble() / gridW
    val cellH = height.toDouble() / gridH
    for (gy in 0 until gridH) {
        val y0 = (gy * cellH).toInt().coerceIn(0, height - 1)
        val y1 = ((gy + 1) * cellH).toInt().coerceIn(y0 + 1, height)
        for (gx in 0 until gridW) {
            val x0 = (gx * cellW).toInt().coerceIn(0, width - 1)
            val x1 = ((gx + 1) * cellW).toInt().coerceIn(x0 + 1, width)
            var sum = 0L
            var count = 0
            for (yy in y0 until y1) {
                val rowBase = yy * rowStride
                for (xx in x0 until x1) {
                    val idx = rowBase + xx * pixelStride
                    if (idx in yPlane.indices) {
                        sum += (yPlane[idx].toInt() and 0xFF)
                        count++
                    }
                }
            }
            luma[gy * gridW + gx] = if (count > 0) (sum / count).toInt() else 0
        }
    }
    return LumaFrame(gridW, gridH, luma)
}
