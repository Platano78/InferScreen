package app.inferscreen.voice

/** Test signals in the units the panel was actually MEASURED in -- dBFS at the mic, before the
 *  preamp -- pushed through the REAL capture-path functions rather than an arithmetic model of
 *  them.
 *
 *  🔴 That is the point of this file existing instead of a one-line `Math.pow` in each test. The
 *  defect these gates were written for was the gain being applied to the reading but not to the
 *  samples; a helper that models the gain with its own `+ 14.0` would keep passing through
 *  exactly that defect. Everything here goes through [AudioLevel.applyMicGain] and
 *  [AudioLevel.rmsOfPcm16Le], so removing the gain from the sample path fails the callers. */

/** One little-endian PCM16 frame at [dbfs] measured AT THE MIC (i.e. ungained, the way the panel
 *  measurements were recorded). A square wave, whose RMS is exactly its amplitude, so the frame's
 *  level is the requested one to within a single quantisation step. */
fun frameAtDbfs(dbfs: Double, samples: Int = 256): ByteArray {
    val amplitude = Math.round(Math.pow(10.0, dbfs / 20.0) * 32768.0).toInt()
        .coerceIn(0, 32767)
    val bytes = ByteArray(samples * 2)
    for (i in 0 until samples) {
        val v = if (i % 2 == 0) amplitude else -amplitude
        bytes[i * 2] = (v and 0xFF).toByte()
        bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
    }
    return bytes
}

/** A frame's own level in dBFS -- what the server receives, read back off the bytes. */
fun dbfsOf(frame: ByteArray): Double {
    val rms = AudioLevel.rmsOfPcm16Le(frame)
    return if (rms <= 0.0) Double.NEGATIVE_INFINITY else 20.0 * Math.log10(rms)
}

/** The 0..1 needle level the meter reads for a room at [dbfs], through the whole real path:
 *  frame -> [AudioLevel.applyMicGain] -> [AudioLevel.rmsOfPcm16Le] -> [AudioLevel.levelFromRms].
 *  The same number the ARM latch is fed, because the latch is fed off that same tap. */
fun capturedLevelAt(dbfs: Double): Float {
    val frame = frameAtDbfs(dbfs)
    AudioLevel.applyMicGain(frame)
    return AudioLevel.levelFromRms(AudioLevel.rmsOfPcm16Le(frame))
}
