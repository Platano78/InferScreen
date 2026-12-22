package app.inferscreen.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The meter's calibration. Every number the needle shows comes through here, so this is where
 *  "the needle is driven by real mic RMS" is either true or not. */
class AudioLevelTest {

    /** One PCM16 little-endian frame at a constant amplitude -- a square wave, whose RMS is
     *  exactly its amplitude, which is what makes the expected values below exact rather than
     *  approximate. */
    private fun frameAt(amplitude: Int, samples: Int = 256): ByteArray {
        val bytes = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = if (i % 2 == 0) amplitude else -amplitude
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    /** The RMS a frame at [dbfs] would have -- the inverse of the meter's own dB conversion, so
     *  a test can be written in the units the panel was actually MEASURED in. */
    private fun rmsAt(dbfs: Double): Double = Math.pow(10.0, dbfs / 20.0)

    @Test
    fun `silence is exactly zero, not a floor`() {
        assertEquals(0.0, AudioLevel.rmsOfPcm16Le(ByteArray(512)), 0.0)
        assertEquals(0f, AudioLevel.levelFromRms(0.0), 0f)
    }

    @Test
    fun `RMS of a constant-amplitude frame is that amplitude`() {
        assertEquals(0.5, AudioLevel.rmsOfPcm16Le(frameAt(16384)), 0.0001)
        assertEquals(0.25, AudioLevel.rmsOfPcm16Le(frameAt(8192)), 0.0001)
    }

    @Test
    fun `negative samples are read back as signed, not as a huge positive`() {
        // The high byte must stay signed when it is recombined; reading it unsigned turns every
        // negative sample into a near-full-scale positive one and the meter pins on silence.
        val negativeOnly = ByteArray(4)
        val v = -16384
        for (i in 0 until 2) {
            negativeOnly[i * 2] = (v and 0xFF).toByte()
            negativeOnly[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        assertEquals(0.5, AudioLevel.rmsOfPcm16Le(negativeOnly), 0.0001)
    }

    @Test
    fun `byteCount bounds the read and an odd count drops the half sample`() {
        val frame = frameAt(16384, samples = 8)
        assertEquals(0.5, AudioLevel.rmsOfPcm16Le(frame, byteCount = 8), 0.0001)
        assertEquals(0.5, AudioLevel.rmsOfPcm16Le(frame, byteCount = 9), 0.0001)
        assertEquals(0.0, AudioLevel.rmsOfPcm16Le(frame, byteCount = 1), 0.0)
        assertEquals(0.0, AudioLevel.rmsOfPcm16Le(frame, byteCount = 0), 0.0)
    }

    @Test
    fun `the dial's printed ends map to 0 and 1`() {
        // No preamp term: the rms handed in is already gained, so the dial's ends are exactly
        // the dBFS they print -- -20 VU is -38 dBFS, +3 VU is -15 dBFS.
        val minRms = rmsAt(AudioLevel.SCALE_MIN_VU + AudioLevel.ZERO_VU_DBFS)
        val maxRms = rmsAt(AudioLevel.SCALE_MAX_VU + AudioLevel.ZERO_VU_DBFS)
        assertEquals(0f, AudioLevel.levelFromRms(minRms), 0.001f)
        assertEquals(1f, AudioLevel.levelFromRms(maxRms), 0.001f)
    }

    @Test
    fun `0 VU lands where the dial prints it`() {
        // The printed scale runs -20..+3 VU, so 0 VU is 20/23 of the way up.
        assertEquals(20f / 23f, AudioLevel.levelFromRms(rmsAt(AudioLevel.ZERO_VU_DBFS)), 0.001f)
    }

    @Test
    fun `levelFromRms applies no makeup -- a gained dBFS maps to the pure VU value`() {
        // 🔴 The regression gate on the double-application. The preamp lives in applyMicGain and
        // NOWHERE else; if a makeup term is ever reintroduced here the app runs at +28 dB and
        // clips the owner's voice into noise. A fixed dBFS must map to (dbfs + 38) / 23 with no
        // offset of any kind: -18 dBFS IS 0 VU, not 0 VU plus a preamp.
        for (dbfs in doubleArrayOf(-38.0, -30.0, -18.0, -15.0)) {
            val expected = ((dbfs - AudioLevel.ZERO_VU_DBFS - AudioLevel.SCALE_MIN_VU) /
                (AudioLevel.SCALE_MAX_VU - AudioLevel.SCALE_MIN_VU)).toFloat()
            assertEquals("$dbfs dBFS", expected, AudioLevel.levelFromRms(rmsAt(dbfs)), 0.001f)
        }
    }

    @Test
    fun `levels clamp at both end stops rather than running off the dial`() {
        assertEquals(1f, AudioLevel.levelFromRms(1.0), 0f)
        assertEquals(0f, AudioLevel.levelFromRms(1e-9), 0f)
    }

    @Test
    fun `the level is monotonic in the signal`() {
        var previous = -1f
        for (amp in intArrayOf(200, 500, 1200, 3000, 8000, 20000, 32000)) {
            val level = AudioLevel.levelFromRms(AudioLevel.rmsOfPcm16Le(frameAt(amp)))
            assertTrue("amp $amp went backwards", level >= previous)
            previous = level
        }
    }

    // ---- the calibration, against numbers measured on the real panel on 2026-08-30 -----------
    // Every constant below is an OBSERVATION off the hardware (the table on
    // AudioLevel.MIC_MAKEUP_GAIN_DB), not a value chosen to make an assertion pass. If the
    // preamp is removed these four tests fail, which is the point of them.

    /** The owner speaking at a normal distance, peak over the press. */
    private val speechPeakDbfs = -31.9

    /** The loudest of the measured room/ambient bursts. */
    private val ambientDbfs = -45.0

    /** The quiet room's floor, identical across all five AudioSources. */
    private val roomFloorDbfs = -68.0

    /** The owner speaking hands-free (armed), rather than leaning over the panel to press. */
    private val handsFreeDbfs = -48.3

    /** Decodes a little-endian PCM16 frame back to signed samples for the clamp assertions --
     *  the same recombination [AudioLevel.rmsOfPcm16Le] does, so a test cannot pass by reading
     *  the bytes differently than production writes them. */
    private fun forEachSample(frame: ByteArray, assertion: (Int, Int) -> Unit) {
        for (i in 0 until frame.size / 2) {
            val lo = frame[i * 2].toInt() and 0xFF
            val hi = frame[i * 2 + 1].toInt()
            assertion(i, (hi shl 8) or lo)
        }
    }

    @Test
    fun `the owner's measured speech peak lands near 0 VU, where the preamp is aimed`() {
        // The whole derivation in one assertion: makeup = ZERO_VU_DBFS - speechPeak, so the
        // owner's normal speaking level IS 0 VU, which on a -20..+3 face is 20/23 = 0.870 up.
        // Ungained this read 0.265 -- a needle that barely left its end stop.
        val level = capturedLevelAt(speechPeakDbfs)
        assertTrue("speech level $level below the band", level > 0.84f)
        assertTrue("speech level $level above the band", level < 0.91f)
    }

    @Test
    fun `the measured room floor rests the needle on its end stop`() {
        // -68 dBFS is 16 dB below the bottom of the gained dial, so it clamps -- and clamping to
        // exactly 0 is the honest answer, not a synthetic idle floor.
        assertEquals(0f, capturedLevelAt(roomFloorDbfs), 0f)
    }

    @Test
    fun `measured ambient sits between the room floor and speech on the dial`() {
        val ambient = capturedLevelAt(ambientDbfs)
        val speech = capturedLevelAt(speechPeakDbfs)
        val floor = capturedLevelAt(roomFloorDbfs)
        assertTrue("ambient $ambient did not clear the floor", ambient > floor)
        assertTrue("ambient $ambient reached speech", ambient < speech)
        assertEquals(0.30f, ambient, 0.02f)
    }

    @Test
    fun `the preamp is the documented derivation, not a tuned number`() {
        // makeup = ZERO_VU_DBFS - measuredSpeechPeak = -18 - (-31.9) = +13.9, rounded to +14.
        assertEquals(AudioLevel.ZERO_VU_DBFS - speechPeakDbfs, AudioLevel.MIC_MAKEUP_GAIN_DB, 0.2)
    }

    // ---- the gain on the SAMPLES: what the server actually receives ---------------------------
    // Slice: the +14 dB used to exist only inside levelFromRms, so the meter read healthy while
    // the PCM on the wire stayed at the raw quiet capture and Parakeet returned chars=0. These
    // assert the gain is in the bytes.

    @Test
    fun `a frame at the measured speech level is scaled to the expected post-gain dBFS`() {
        // -31.9 measured at the mic + 14 dB of preamp = -17.9 dBFS on the wire, which is the
        // level a real spoken turn was device-proven to transcribe at.
        val frame = frameAtDbfs(speechPeakDbfs)
        assertEquals("frame did not start at the measured level", speechPeakDbfs, dbfsOf(frame), 0.05)
        AudioLevel.applyMicGain(frame)
        assertEquals(speechPeakDbfs + AudioLevel.MIC_MAKEUP_GAIN_DB, dbfsOf(frame), 0.05)
    }

    @Test
    fun `the measured hands-free level is gained too, and is honestly still marginal`() {
        // -48.3 + 14 = -34.3 dBFS. Recorded as a gate so the marginality is a measured fact in
        // the suite rather than a sentence in a comment: this lands 2.4 dB BELOW the -31.9 that
        // was device-proven to transcribe, so hands-free may still need more gain. That is a
        // measurement to take, not a constant to nudge.
        val frame = frameAtDbfs(handsFreeDbfs)
        AudioLevel.applyMicGain(frame)
        assertEquals(-34.3, dbfsOf(frame), 0.1)
        assertTrue("hands-free is no longer below the proven level -- re-read the KDoc",
            dbfsOf(frame) < speechPeakDbfs)
    }

    @Test
    fun `a full-scale frame CLAMPS and does not wrap -- no sign flip`() {
        // 🔴 The dangerous one. 32767 * 5.0119 = 164225, which does not fit in 16 bits; letting
        // it truncate gives -32383, i.e. the loudest syllable of a turn arrives at the server as
        // full-scale noise of the OPPOSITE sign. Worse than the quiet this gain exists to fix,
        // and invisible on the meter, which would read the wrapped frame as loud.
        val frame = frameAt(32767)
        AudioLevel.applyMicGain(frame)
        forEachSample(frame) { i, sample ->
            val expected = if (i % 2 == 0) 32767 else -32768
            assertEquals("sample $i wrapped", expected, sample)
            assertTrue("sample $i flipped sign", (i % 2 == 0) == (sample > 0))
        }
    }

    @Test
    fun `the most negative sample clamps at the bottom rather than overflowing`() {
        // -32768 is not symmetric with +32767 and is the sample most likely to be got wrong.
        val frame = ByteArray(8)
        for (i in 0 until 4) {
            frame[i * 2] = 0x00
            frame[i * 2 + 1] = 0x80.toByte()
        }
        AudioLevel.applyMicGain(frame)
        forEachSample(frame) { i, sample -> assertEquals("sample $i", -32768, sample) }
    }

    @Test
    fun `a loud but unclipped frame is scaled exactly, not clamped`() {
        // The band between speech and the end stop must be linear, or the clamp is really a
        // limiter nobody asked for. 4000 * 5.0119 = 20047, comfortably inside range.
        val frame = frameAt(4000)
        AudioLevel.applyMicGain(frame)
        forEachSample(frame) { i, sample ->
            val expected = if (i % 2 == 0) 20047 else -20047
            assertEquals("sample $i", expected.toDouble(), sample.toDouble(), 1.0)
        }
    }

    @Test
    fun `gaining silence leaves silence -- no floor is manufactured`() {
        val frame = ByteArray(512)
        AudioLevel.applyMicGain(frame)
        assertTrue("silence acquired a signal", frame.all { it.toInt() == 0 })
        assertEquals(0.0, AudioLevel.rmsOfPcm16Le(frame), 0.0)
        assertEquals(0f, AudioLevel.levelFromRms(AudioLevel.rmsOfPcm16Le(frame)), 0f)
    }

    @Test
    fun `the gain is applied in place, allocating nothing per frame`() {
        // Per-frame allocation on the capture thread, 16 times a second for as long as the mic
        // is open, is what the in-place contract exists to avoid -- and the in-place contract is
        // also what makes the meter and the uplink the same array. Asserted as identity.
        val frame = frameAt(1000)
        val same = frame
        AudioLevel.applyMicGain(frame)
        assertTrue("applyMicGain did not mutate the caller's array", same === frame)
        assertTrue("the caller's array was not gained", AudioLevel.rmsOfPcm16Le(same) > 0.1)
    }

    @Test
    fun `byteCount bounds the gain to the same region rmsOfPcm16Le would measure`() {
        val frame = frameAt(1000, samples = 4)
        AudioLevel.applyMicGain(frame, byteCount = 4)
        forEachSample(frame) { i, sample ->
            val expected = when {
                i >= 2 -> if (i % 2 == 0) 1000 else -1000  // untouched tail
                i % 2 == 0 -> 5012
                else -> -5012
            }
            assertEquals("sample $i", expected.toDouble(), sample.toDouble(), 1.0)
        }
    }

    // ---- the meter and the uplink cannot disagree ---------------------------------------------

    @Test
    fun `LevelTapCapture reports the level of the frame it actually forwards`() {
        // 🔴 THE REGRESSION GATE for the reported defect: the meter read the gained signal while
        // the wire carried the raw one, so the needle moved and the server transcribed nothing.
        // The reported level must be the level OF THE FORWARDED BYTES, at any signal level.
        for (dbfs in doubleArrayOf(-68.0, -48.3, -45.0, -31.9, -12.0, -1.0)) {
            val inner = FakeCapture()
            var reported: Float? = null
            var forwarded: ByteArray? = null
            LevelTapCapture(inner) { reported = it }.start { forwarded = it }
            inner.emit(frameAtDbfs(dbfs))

            val sent = requireNotNull(forwarded) { "$dbfs dBFS: nothing was forwarded" }
            val levelOfWhatWasSent = AudioLevel.levelFromRms(AudioLevel.rmsOfPcm16Le(sent))
            assertEquals(
                "$dbfs dBFS: the meter read $reported but the wire carried $levelOfWhatWasSent",
                levelOfWhatWasSent, requireNotNull(reported), 0f,
            )
        }
    }

    @Test
    fun `the frame LevelTapCapture forwards carries the gain, not the raw capture`() {
        // The agreement test above is satisfied by applying NO gain at all, so this pins the
        // other half: what reaches the wire is +14 dB up on what the mic heard.
        val inner = FakeCapture()
        var forwarded: ByteArray? = null
        LevelTapCapture(inner) {}.start { forwarded = it }
        inner.emit(frameAtDbfs(speechPeakDbfs))
        assertEquals(
            speechPeakDbfs + AudioLevel.MIC_MAKEUP_GAIN_DB,
            dbfsOf(requireNotNull(forwarded)), 0.05,
        )
    }

    @Test
    fun `closing the mic reports a zero level rather than freezing the needle`() {
        var reported: Float? = null
        val tap = LevelTapCapture(FakeCapture()) { reported = it }
        tap.start {}
        tap.stop()
        assertEquals(0f, requireNotNull(reported), 0f)
    }

    @Test
    fun `smoothing rises faster than it falls, like a real movement`() {
        val up = AudioLevel.smooth(0f, 1f)
        val down = AudioLevel.smooth(1f, 0f)
        assertTrue(up > 0f && up < 1f)
        assertTrue(down > 0f && down < 1f)
        assertTrue("rise $up should outpace fall ${1f - down}", up > 1f - down)
    }

    @Test
    fun `smoothing converges on the target and never overshoots`() {
        var v = 0f
        repeat(30) { v = AudioLevel.smooth(v, 0.7f) }
        assertEquals(0.7f, v, 0.01f)
        assertTrue(v <= 0.7f)
    }

    @Test
    fun `a still signal is not smoothed away -- the needle holds where the level holds`() {
        assertEquals(0.4f, AudioLevel.smooth(0.4f, 0.4f), 0.0001f)
    }

    @Test
    fun `the peak holds above the signal and bleeds down, never snapping back`() {
        val held = AudioLevel.decayPeak(0.9f, 0.1f)
        assertTrue("peak $held snapped back", held > 0.8f)
        var v = 0.9f
        repeat(100) { v = AudioLevel.decayPeak(v, 0f) }
        assertEquals(0f, v, 0.0001f)
    }

    @Test
    fun `the peak takes a new maximum immediately`() {
        assertEquals(0.95f, AudioLevel.decayPeak(0.2f, 0.95f), 0.0001f)
    }
}
