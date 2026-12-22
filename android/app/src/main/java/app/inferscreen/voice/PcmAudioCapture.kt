package app.inferscreen.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import java.util.concurrent.Executors

/** R3: 16 kHz mono PCM16 capture that STREAMS -- each block is handed to the sink immediately
 *  as a little-endian `ByteArray`, never accumulated into a growing buffer (unlike phonelinux's
 *  `AudioCapture`, which exists for on-device STT this app structurally cannot have). No
 *  coroutines dependency: a plain background thread, matching [app.inferscreen.net.
 *  FleetClient]'s `Executors.newSingleThreadExecutor()` pattern. */
class PcmAudioCapture(private val audioSource: Int = DEFAULT_AUDIO_SOURCE) : PttCapture {

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var recording = false
    @Volatile private var recorder: AudioRecord? = null

    /** Returns false (without starting) if [AudioRecord] failed to initialise -- callers must
     *  surface this visibly (R3: "fail visibly", never a silently dead mic). */
    override fun start(onFrame: (ByteArray) -> Unit): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE_HZ, CHANNEL_CONFIG, ENCODING)
            .coerceAtLeast(MIN_BUFFER_FLOOR)
        val rec = try {
            AudioRecord(audioSource, SAMPLE_RATE_HZ, CHANNEL_CONFIG, ENCODING, minBuf * 4)
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord construction failed: ${e.message}")
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(TAG, "AudioRecord.state != STATE_INITIALIZED")
            rec.release()
            return false
        }
        recorder = rec
        recording = true
        rec.startRecording()
        io.execute { readLoop(rec, onFrame) }
        return true
    }

    private fun readLoop(rec: AudioRecord, onFrame: (ByteArray) -> Unit) {
        val shorts = ShortArray(READ_BLOCK_SAMPLES)
        while (recording) {
            val n = rec.read(shorts, 0, shorts.size)
            if (n <= 0) continue
            onFrame(shortsToLittleEndianBytes(shorts, n))
        }
    }

    override fun stop() {
        if (!recording) return
        recording = false
        val rec = recorder
        recorder = null
        try {
            rec?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord.stop failed: ${e.message}")
        }
        try {
            rec?.release()
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord.release failed: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "PcmAudioCapture"
        const val SAMPLE_RATE_HZ = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val MIN_BUFFER_FLOOR = 2048
        private const val READ_BLOCK_SAMPLES = 1024

        /** R3: the approved default. A debug intent extra can override this to `MIC` for the
         *  room-scale comparison gate (slice 8) -- see `MainActivity.EXTRA_AUDIO_SOURCE`. */
        const val DEFAULT_AUDIO_SOURCE = MediaRecorder.AudioSource.VOICE_RECOGNITION

        fun shortsToLittleEndianBytes(shorts: ShortArray, count: Int): ByteArray {
            val bytes = ByteArray(count * 2)
            for (i in 0 until count) {
                val v = shorts[i].toInt()
                bytes[i * 2] = (v and 0xFF).toByte()
                bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            return bytes
        }
    }
}
