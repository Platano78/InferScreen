package app.inferscreen.ui.identity

/** Packs a camera2 YUV_420_888 image's three planes into NV21 (the Y plane followed by
 *  interleaved VU bytes at half resolution) -- the format `android.graphics.YuvImage` expects
 *  for `compressToJpeg`. Pure, JVM-testable: takes raw plane byte arrays plus per-plane
 *  row/pixel strides rather than an `android.media.Image`, the same shape discipline as
 *  [app.inferscreen.ui.presence.downsampleLuma] -- and for the same reason: many
 *  camera2 implementations pad rows to an alignment boundary and interleave U/V samples with a
 *  pixelStride of 2, and reading past those without honoring stride corrupts every pixel, not
 *  just the edges (that classic stride bug is the thing this exists to get right).
 *
 *  Degenerate input (non-positive width/height): never throws, returns an empty array. An
 *  out-of-range plane index (a truncated/short plane) reads as 0 for that sample rather than
 *  throwing -- same "never throw, never guess further than the data supports" rule as
 *  downsampleLuma's own truncated-plane handling. */
fun packNv21(
    yPlane: ByteArray, yRowStride: Int, yPixelStride: Int,
    uPlane: ByteArray, uRowStride: Int, uPixelStride: Int,
    vPlane: ByteArray, vRowStride: Int, vPixelStride: Int,
    width: Int, height: Int,
): ByteArray {
    if (width <= 0 || height <= 0) return ByteArray(0)
    val chromaW = (width + 1) / 2
    val chromaH = (height + 1) / 2
    val out = ByteArray(width * height + 2 * chromaW * chromaH)
    var pos = 0
    for (y in 0 until height) {
        val rowBase = y * yRowStride
        for (x in 0 until width) {
            val idx = rowBase + x * yPixelStride
            out[pos++] = if (idx in yPlane.indices) yPlane[idx] else 0
        }
    }
    for (cy in 0 until chromaH) {
        val uRowBase = cy * uRowStride
        val vRowBase = cy * vRowStride
        for (cx in 0 until chromaW) {
            val uIdx = uRowBase + cx * uPixelStride
            val vIdx = vRowBase + cx * vPixelStride
            // NV21 order is V then U.
            out[pos++] = if (vIdx in vPlane.indices) vPlane[vIdx] else 0
            out[pos++] = if (uIdx in uPlane.indices) uPlane[uIdx] else 0
        }
    }
    return out
}
