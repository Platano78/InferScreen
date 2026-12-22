package app.inferscreen.ui.presence

/** A downsampled grid of luma (brightness, 0..255) values for one probe frame. Deliberately not
 *  an android.media.Image -- the adapter that talks to the camera converts to this shape so
 *  [PresenceDetector] stays pure Kotlin and tests on the JVM like everything else in this app. */
class LumaFrame(val w: Int, val h: Int, val luma: IntArray) {
    fun isValid(): Boolean = w > 0 && h > 0 && luma.size == w * h

    /** Mean of every cell in [luma] -- a direct, continuous, fine-grained scene-brightness
     *  reading for the idea-12 "screen is the flash" experiment. This exists because the first
     *  attempt at that experiment used `avgISO` scraped from HAL log lines, which only ever took
     *  four distinct values across 14 samples and was flat under both a dark and a bright screen
     *  -- a metric never shown to be able to move is not evidence of no effect.
     *
     *  Honest caveat: this is a reading of the AE-COMPENSATED SENSOR OUTPUT, not of scene
     *  illuminance. Auto-exposure drives this mean toward a constant regardless of scene
     *  brightness -- the exact feedback loop that flattened avgISO. [CameraPresenceAdapter] logs
     *  this alongside AE state so that pairing is visible where it exists, but device-verified
     *  2026-08-28 on this LEGACY-HAL target: SENSOR_SENSITIVITY / SENSOR_EXPOSURE_TIME /
     *  CONTROL_AE_STATE are all null on EVERY frame, so the AE state carries no signal here at
     *  all. [stdDevLuma], [minLuma] and [maxLuma] are what carry the signal when AE flattens the
     *  mean: AE preserves the frame's mean, not its spatial spread, so a light genuinely
     *  illuminating nearby surfaces more than distant ones (inverse-square) widens that spread
     *  even while the mean holds flat.
     *
     *  Degenerate input: never throws, never guesses -- same discipline as [PresenceDetector.submit]. */
    fun meanLuma(): Double {
        if (!isValid() || luma.isEmpty()) return 0.0
        var sum = 0L // Long, not Int: cheap insurance if gridW/gridH (PresenceTuning) grow at runtime.
        for (v in luma) sum += v
        return sum.toDouble() / luma.size
    }

    /** Population standard deviation (divide by N, not N-1 -- [luma] is the entire frame, not a
     *  sample of some larger population) of the cell values in [luma]. See [meanLuma]'s doc for
     *  why this exists: AE holds the mean roughly constant, but does not compensate for a
     *  brightness gradient across the frame, so this is what widens when the panel's own screen
     *  genuinely illuminates nearby surfaces more than distant background.
     *
     *  Degenerate input: never throws, never guesses -- `0.0` on an invalid or empty frame. */
    fun stdDevLuma(): Double {
        if (!isValid() || luma.isEmpty()) return 0.0
        val mean = meanLuma()
        var sumSq = 0.0
        for (v in luma) {
            val d = v - mean
            sumSq += d * d
        }
        return kotlin.math.sqrt(sumSq / luma.size)
    }

    /** Darkest cell in [luma] -- part of the AE-robust spread reading alongside [stdDevLuma] and
     *  [maxLuma]. `0` on an invalid or empty frame; never throws. */
    fun minLuma(): Int {
        if (!isValid() || luma.isEmpty()) return 0
        return luma.min()
    }

    /** Brightest cell in [luma] -- part of the AE-robust spread reading alongside [stdDevLuma] and
     *  [minLuma]. `0` on an invalid or empty frame; never throws. */
    fun maxLuma(): Int {
        if (!isValid() || luma.isEmpty()) return 0
        return luma.max()
    }
}

enum class PresenceState { ABSENT, PRESENT }

/** Frame-to-frame motion detector for the walk-up-presence probe. ZERO Android imports (R2) --
 *  it is fed already-downsampled [LumaFrame]s and knows nothing about a camera.
 *
 *  The algorithm measures CHANGE, never absolute brightness (standing project rule: a light
 *  switching on must never read as a person). Per cell it takes the absolute delta against the
 *  previous frame, then subtracts the MEDIAN of all cell deltas before thresholding -- a light
 *  switching on shifts every cell by roughly the same amount, and the median absorbs exactly
 *  that global shift, while a person (who occupies a subset of cells) survives it. A mean would
 *  be dragged upward by the very outliers this exists to keep; do not swap it in.
 *
 *  Known boundary, inherent to median rejection, not a bug to "fix" here: if the moving subject
 *  covers more than roughly half the cells, the median itself becomes the subject's own delta,
 *  so residuals collapse toward zero and a very close/large subject filling most of the frame is
 *  under-detected. This is the correct trade against the alternative (a mean), which fails the
 *  light-switch case outright -- do not change the algorithm over this. */
class PresenceDetector(private val tuning: PresenceTuning) {

    private var previous: LumaFrame? = null
    private var state: PresenceState = PresenceState.ABSENT
    private var aboveConsecutive = 0
    private var belowSinceMs: Long? = null

    /** The last computed fraction of cells whose residual exceeded [PresenceTuning.cellThreshold]
     *  -- exposed for calibration/logging, not part of the state machine's own decision surface
     *  beyond what already fed it. */
    var motionScore: Double = 0.0
        private set

    fun submit(frame: LumaFrame, elapsedMs: Long): PresenceState {
        if (!frame.isValid()) return state // degenerate input: ignore, never throw, never guess

        val prev = previous
        if (prev == null || prev.w != frame.w || prev.h != frame.h) {
            // No usable predecessor (first frame, or the grid shape changed) -- zero motion by
            // definition, never treated as evidence of presence.
            motionScore = 0.0
            previous = frame
            aboveConsecutive = 0
            belowSinceMs = null
            state = PresenceState.ABSENT
            return state
        }

        val total = frame.luma.size
        val deltas = IntArray(total) { i -> kotlin.math.abs(frame.luma[i] - prev.luma[i]) }
        val median = medianOf(deltas)
        var above = 0
        for (d in deltas) if (d - median > tuning.cellThreshold) above++
        motionScore = above.toDouble() / total
        previous = frame

        if (motionScore >= tuning.enterFraction) {
            aboveConsecutive++
            belowSinceMs = null
            if (state == PresenceState.ABSENT && aboveConsecutive >= tuning.enterConsecutive) {
                state = PresenceState.PRESENT
            }
        } else {
            aboveConsecutive = 0
            if (state == PresenceState.PRESENT) {
                val since = belowSinceMs ?: elapsedMs.also { belowSinceMs = it }
                if (elapsedMs - since >= tuning.holdMs) {
                    state = PresenceState.ABSENT
                    belowSinceMs = null
                }
            }
        }
        return state
    }

    private fun medianOf(values: IntArray): Int {
        if (values.isEmpty()) return 0
        val sorted = values.copyOf().also { it.sort() }
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2 else sorted[mid]
    }
}
