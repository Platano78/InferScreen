package app.inferscreen.voice

/** Turning the mic's own frames into the number the VU meter's needle reads.
 *
 *  🔴 The meter is driven from THIS and nothing else. There is no timer, no idle animation and
 *  no synthetic floor anywhere in the voice surface: a needle that moves without input is a
 *  fabricated reading, and this project's honesty rules forbid one as firmly as they forbid a
 *  fabricated number in a log line. The consequence is deliberate and visible: when the mic is
 *  closed the needle rests hard at the left end stop, which is the truth (the reference client
 *  animates a sub-degree "drift" on its needle at idle, and that one primitive is NOT ported --
 *  see [app.inferscreen.ui.voice.VuMeterView]).
 *
 *  This file also owns the mic preamp ([MIC_MAKEUP_GAIN_DB]), because the gain and the reading
 *  of the gained signal are one calibration and splitting them is how they drift apart -- which
 *  is exactly what happened once already; see [MIC_MAKEUP_GAIN_DB].
 *
 *  Everything here is pure or in-place, because the alternative is a meter whose calibration can
 *  only be checked by standing at the wall and shouting at it. */
object AudioLevel {

    /** Full scale for signed 16-bit PCM. */
    private const val FULL_SCALE = 32768.0

    /** 0 VU is aligned to -18 dBFS. That is the EBU R68 alignment level, adopted here rather
     *  than invented: the reference's printed dial reads in VU (`-20`, `0`, `+3`) and a VU
     *  scale is meaningless without stating what 0 VU is worth in digital full scale.
     *
     *  This line once claimed speech on this panel lands "around -25 dBFS". It was never
     *  measured and it is wrong: the real figure is a -31.9 dBFS peak (see
     *  [MIC_MAKEUP_GAIN_DB]). The alignment below did not change -- the printed face still
     *  means exactly what it prints. What was missing was the preamp in front of it. */
    const val ZERO_VU_DBFS = -18.0

    /** The dial's printed ends: `-20` and `+3` VU (`VuMeterGeometry.LABELS`). */
    const val SCALE_MIN_VU = -20.0

    /** See [SCALE_MIN_VU]. */
    const val SCALE_MAX_VU = 3.0

    /** The mic preamp: dB of makeup gain applied to the CAPTURED SAMPLES THEMSELVES, once, in
     *  [applyMicGain], before the frame reaches either the meter or the wire.
     *
     *  🔴 MEASURED ON THE REAL PANEL, 2026-08-30, through this exact capture path. These are
     *  observations, not estimates, and a future session must not re-derive them by reasoning:
     *
     *  | condition                                           | dBFS                   |
     *  |-----------------------------------------------------|------------------------|
     *  | quiet room floor                                    | -68                    |
     *  | room / ambient bursts                               | -45 to -59             |
     *  | owner speaking, over the panel, push-to-talk        | peak -31.9, mean -45.0 |
     *  | owner speaking, hands-free / armed                  | -48.3                  |
     *
     *  The floor read -68 on all five `AudioSource`s (A/B'd on the device), so the panel's mic
     *  is simply quiet -- it is not a misconfigured source, and no source change can fix it.
     *  Ungained, the owner's speech peak reads level 0.265: a needle that barely leaves its end
     *  stop, and -- far worse -- an ARM onset at a fixed 0.42 that could never be crossed, so no
     *  turn was ever closed and hands-free sent nothing at all. One root cause, both defects.
     *
     *  The fix is the one a real console uses: gain in FRONT of the meter, never a redrawn face.
     *  A VU face legitimately reads -20..+3, the reference prints it that way and
     *  [app.inferscreen.ui.voice.VuMeterGeometry] draws those ticks; stretching
     *  [SCALE_MIN_VU]/[SCALE_MAX_VU] to make the needle move would leave the dial printing
     *  numbers it no longer means, which is the same class of lie as a fabricated reading.
     *
     *  ## 🔴 Where this is applied, and why it moved (2026-08-30)
     *
     *  It was first added (0d14f98) as a term INSIDE [levelFromRms] -- that is, to the READING
     *  only. The needle, the PEAK readout and the ARM threshold all saw +14 dB while the PCM
     *  actually transmitted stayed at the raw quiet capture. The server log settled what that
     *  cost: during a real armed turn the VAD fired, Parakeet ran, and returned `chars=0` --
     *  audio too faint to transcribe, underneath a meter reading healthy. No transcript, no LLM
     *  call, no reply, and an instrument reporting a signal that was not the one leaving the
     *  device. This file forbids that as firmly as it forbids an idle animation.
     *
     *  So the gain moved into the sample path. [applyMicGain] scales the frame; [levelFromRms]
     *  went back to a pure VU mapping with NO makeup term, because the samples it is handed are
     *  already scaled. ⚠ The application is in EXACTLY ONE place. A second term anywhere -- back
     *  in [levelFromRms], in a consumer, in [PcmAudioCapture] -- silently doubles it to +28 dB,
     *  which clips the owner's voice into noise. Before adding gain anywhere, read this line.
     *
     *  ## Derivation and the levels it produces
     *
     *  `makeup = ZERO_VU_DBFS - measuredSpeechPeak = -18 - (-31.9) = +13.9`, i.e. the owner's
     *  push-to-talk speaking level becomes what 0 VU is worth. Rounded to +14 dB.
     *
     *  - **push-to-talk**: -31.9 + 14 = **-17.9 dBFS**. Healthy for STT, with 17.9 dB of
     *    headroom before full scale. ⚠ That figure is FRAME-RMS headroom, because -31.9 was
     *    measured as the peak of the per-frame RMS the meter reads, not as a sample value.
     *    Speech runs roughly 10-14 dB of crest factor inside a 64ms frame, so individual
     *    samples land nearer -6 dBFS and the true per-sample margin is a few dB, not 18. Still
     *    under full scale, so [applyMicGain]'s clamp should be rare on speech rather than
     *    unreachable -- which is exactly why it is not optional.
     *  - **hands-free**: -48.3 + 14 = **-34.3 dBFS**. ⚠ Read this before trusting hands-free:
     *    -31.9 dBFS is the only level DEVICE-PROVEN to transcribe, and -34.3 lands 2.4 dB BELOW
     *    it. Hands-free is therefore expected to be MARGINAL, and this fix is not known to have
     *    fixed it. Do NOT raise this constant to cover that from the armchair -- it needs a
     *    fresh measurement of hands-free speech through the gained path, and raising it also
     *    spends push-to-talk's headroom.
     *
     *  Expected behaviour, asserted in `AudioLevelTest` against the measured numbers above:
     *  speech -31.9 -> about 0 VU -> level ~0.87; ambient -45 -> ~0.30; floor -68 -> clamps to
     *  0, so a quiet room still rests the needle on its end stop, which is still the truth. */
    const val MIC_MAKEUP_GAIN_DB = 14.0

    /** [MIC_MAKEUP_GAIN_DB] as the linear multiplier the samples are actually scaled by:
     *  `10^(14/20)` = 5.0119. Derived from the dB figure rather than written out, so the two
     *  cannot fall out of step when the dB figure is revisited against fresh measurements. */
    private val MIC_MAKEUP_GAIN = Math.pow(10.0, MIC_MAKEUP_GAIN_DB / 20.0)

    /** Signed 16-bit PCM's end stops. 🔴 Scaling past these must CLAMP. Letting it wrap turns
     *  the loudest syllable of a turn into full-scale noise of the opposite sign, which is far
     *  worse for STT than the quiet this gain exists to fix, and it fails silently: the meter
     *  would read the wrapped frame as LOUD. */
    private const val SAMPLE_MIN = -32768
    private const val SAMPLE_MAX = 32767

    /** Applies [MIC_MAKEUP_GAIN_DB] to one little-endian PCM16 mono frame, IN PLACE, clamping
     *  each sample to [SAMPLE_MIN]..[SAMPLE_MAX]. This is the single application of the preamp
     *  in the whole app (see [MIC_MAKEUP_GAIN_DB]).
     *
     *  In place, and reusing no buffer of its own, because this runs on every 1024-sample block
     *  -- one per 64ms for as long as the mic is open -- and a fresh ByteArray per frame is a
     *  per-frame allocation on the capture thread for no gain. ⚠ Safe because the frame is
     *  freshly allocated per read by [PcmAudioCapture.shortsToLittleEndianBytes] and the
     *  producer drops its reference the moment the sink returns: nothing upstream reads the
     *  array again, and no consumer downstream of [LevelTapCapture] wants the ungained original
     *  -- the meter must read the gained signal (that is the whole point) and the wire must
     *  carry it (that is the defect this fixed).
     *
     *  Arithmetic is done in Double and clamped back into 16 bits: `32767 * 5.0119` is 164225,
     *  which overflows a Short, so the widening is not optional. Byte order and the high byte's
     *  signedness match [rmsOfPcm16Le] exactly -- the frame is read back the way it was written.
     *  [byteCount] bounds the write for a partially filled buffer, the same way, so the region
     *  scaled is exactly the region measured. */
    fun applyMicGain(frame: ByteArray, byteCount: Int = frame.size) {
        val n = minOf(byteCount, frame.size) / 2
        for (i in 0 until n) {
            val lo = frame[i * 2].toInt() and 0xFF
            val hi = frame[i * 2 + 1].toInt() // signed on purpose -- this is the high byte
            val sample = (hi shl 8) or lo
            val scaled = Math.round(sample * MIC_MAKEUP_GAIN).toInt().coerceIn(SAMPLE_MIN, SAMPLE_MAX)
            frame[i * 2] = (scaled and 0xFF).toByte()
            frame[i * 2 + 1] = ((scaled shr 8) and 0xFF).toByte()
        }
    }

    /** Root-mean-square of one little-endian PCM16 mono frame -- exactly the bytes
     *  [PcmAudioCapture] already hands to its sink, read back the way it wrote them, so the
     *  meter measures the SAME samples that go on the wire rather than a second capture of its
     *  own. Returns 0..1 (fraction of full scale). [byteCount] bounds the read for a partially
     *  filled buffer; an odd count ignores the trailing half sample rather than reading past it. */
    fun rmsOfPcm16Le(frame: ByteArray, byteCount: Int = frame.size): Double {
        val n = minOf(byteCount, frame.size) / 2
        if (n <= 0) return 0.0
        var sumSquares = 0.0
        for (i in 0 until n) {
            val lo = frame[i * 2].toInt() and 0xFF
            val hi = frame[i * 2 + 1].toInt() // signed on purpose -- this is the high byte
            val sample = (hi shl 8) or lo
            val v = sample / FULL_SCALE
            sumSquares += v * v
        }
        return Math.sqrt(sumSquares / n)
    }

    /** RMS (0..1 of full scale) to the dial's 0..1 needle level, via the VU scale the dial is
     *  actually printed with. PURE mapping: 🔴 no makeup term, deliberately. The rms handed to
     *  this function comes from a frame [applyMicGain] has already scaled, so adding
     *  [MIC_MAKEUP_GAIN_DB] here as well would apply the preamp twice, at +28 dB. The gain used
     *  to live here and that was the defect -- see [MIC_MAKEUP_GAIN_DB].
     *
     *  The numbers this returns are UNCHANGED by that move: gain on the samples multiplies the
     *  rms by the same factor its dB figure used to add, so the needle and the PEAK readout read
     *  exactly what they read before. What changed is that the signal being read is now also the
     *  signal on the wire. (This used to name [ArmLatch]'s thresholds too; nothing reads a level
     *  to make a decision any more -- the server segments.)
     *
     *  Digital silence is exactly 0 -- `log10(0)` is negative infinity, which would otherwise
     *  propagate into the needle angle as NaN. */
    fun levelFromRms(rms: Double): Float {
        if (rms <= 0.0) return 0f
        val dbfs = 20.0 * Math.log10(rms)
        val vu = dbfs - ZERO_VU_DBFS
        val level = (vu - SCALE_MIN_VU) / (SCALE_MAX_VU - SCALE_MIN_VU)
        return level.coerceIn(0.0, 1.0).toFloat()
    }

    /** A real VU movement has mass: it does not snap. [PcmAudioCapture] emits a 1024-sample
     *  block every 64ms, so a per-frame one-pole filter at these coefficients settles a rise in
     *  roughly 130ms and a fall in roughly 320ms -- fast enough to read as responsive to a
     *  syllable, slow enough not to flicker, and asymmetric the way a mechanical meter is (it
     *  rises with the signal and falls under its own damping). The reference's own needle
     *  transition is `0.12s`; this replaces it, because a CSS transition smooths the DRAWING
     *  while this smooths the READING, and only the second one survives being asked what the
     *  needle means. */
    fun smooth(previous: Float, target: Float, rising: Boolean): Float {
        val alpha = if (rising) ATTACK_ALPHA else DECAY_ALPHA
        return previous + (target - previous) * alpha
    }

    /** Convenience over [smooth] for the common call, which already knows both values. */
    fun smooth(previous: Float, target: Float): Float = smooth(previous, target, target > previous)

    /** The PEAK readout's hold-and-fall. A peak indicator that snapped back with the signal
     *  would show the same number the RMS one does; holding the maximum and bleeding it down at
     *  a fixed rate per frame is what makes it readable at a glance. At [PEAK_DECAY] per 64ms
     *  frame a peak takes about 1.3s to fall the full scale, which is slow enough to catch and
     *  fast enough not to look stuck. */
    fun decayPeak(previous: Float, level: Float): Float =
        maxOf(level, previous - PEAK_DECAY)

    private const val PEAK_DECAY = 0.05f

    private const val ATTACK_ALPHA = 0.55f
    private const val DECAY_ALPHA = 0.22f
}

/** Wraps a [PttCapture] so the frames on their way to the wire are gained by the mic preamp and
 *  measured, in that order, on their way past. A decorator rather than a second
 *  [PcmAudioCapture]: two AudioRecords on one mic is either a failure or a second,
 *  differently-timed reading of the same room, and neither is what the meter should show.
 *
 *  This is where [AudioLevel.MIC_MAKEUP_GAIN_DB] is applied -- the one place, and deliberately
 *  here rather than inside [PcmAudioCapture], which is the raw device boundary and should stay
 *  the untouched truth of what the mic heard. [onLevel] is invoked on the capture thread -- the
 *  caller marshals. */
class LevelTapCapture(
    private val inner: PttCapture,
    private val onLevel: (Float) -> Unit,
) : PttCapture {

    /** 🔴 Order is the contract, not a detail. The preamp is applied to the frame FIRST, then
     *  the level is computed FROM THAT SAME SCALED ARRAY, then that same array is forwarded. The
     *  meter and the uplink therefore cannot disagree about how loud the room is -- not because
     *  two code paths were kept in step, but because there is one array and one reading of it.
     *  Measuring a copy, or gaining after the tap, restores the exact defect this replaced: a
     *  needle reading healthy over audio the server transcribed as `chars=0`. */
    override fun start(onFrame: (ByteArray) -> Unit): Boolean =
        inner.start { frame ->
            AudioLevel.applyMicGain(frame)
            onLevel(AudioLevel.levelFromRms(AudioLevel.rmsOfPcm16Le(frame)))
            onFrame(frame)
        }

    /** The mic is closed, so the meter's last reading is now stale rather than low. Reporting 0
     *  here is what makes the needle fall to its end stop instead of freezing wherever the final
     *  frame left it -- a needle parked mid-scale over a closed mic is the fabricated reading
     *  this whole file exists to avoid. */
    override fun stop() {
        inner.stop()
        onLevel(0f)
    }
}
