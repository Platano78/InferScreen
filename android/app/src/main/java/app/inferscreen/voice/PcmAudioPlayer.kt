package app.inferscreen.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log

/** R3: streaming 16 kHz mono PCM16 playback. Downlink binary frames are written to the track
 *  as they arrive -- no buffering of a whole reply before playback starts. [stop] flushes and
 *  halts immediately; R6's supersede depends on that for barge-free turn cancellation. */
class PcmAudioPlayer : PttPlayback {

    @Volatile private var track: AudioTrack? = null

    /** Total frames handed to the track since it was built. Paired with
     *  `getPlaybackHeadPosition()` (frames actually rendered) this gives the queue depth. */
    @Volatile private var framesWritten: Long = 0L

    override fun play(bytes: ByteArray) {
        val t = track ?: buildTrack().also { track = it; it.play() }
        try {
            val written = t.write(bytes, 0, bytes.size)
            if (written > 0) framesWritten += written / BYTES_PER_FRAME
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack.write failed: ${e.message}")
        }
    }

    /** Written minus rendered. `getPlaybackHeadPosition()` returns frames the hardware has
     *  actually played, so this stays honest through an underrun (the head stalls, the queue
     *  reads long) instead of assuming every written byte was heard on schedule. */
    override fun queuedMs(): Long {
        val t = track ?: return 0L
        return try {
            val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            ((framesWritten - head).coerceAtLeast(0L) * 1000L) / SAMPLE_RATE_HZ
        } catch (e: Exception) {
            0L
        }
    }

    override fun stop() {
        val t = track ?: return
        track = null
        framesWritten = 0L
        try {
            t.pause()
            t.flush()
            t.stop()
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack.stop failed: ${e.message}")
        }
        try {
            t.release()
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack.release failed: ${e.message}")
        }
    }

    private fun buildTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE_HZ, CHANNEL_CONFIG, ENCODING)
            .coerceAtLeast(MIN_BUFFER_FLOOR)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE_HZ)
                    .setEncoding(ENCODING)
                    .setChannelMask(CHANNEL_CONFIG)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    companion object {
        private const val TAG = "PcmAudioPlayer"
        const val SAMPLE_RATE_HZ = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val BYTES_PER_FRAME = 2 // mono PCM16

        /** 🔴 One second of audio, not the old 4096 bytes. MEASURED at the wall 2026-08-31: the
         *  gap between a reply's frames sits at ~270ms and spikes past 1s, while 4096 bytes is
         *  **128ms** of buffer -- so the track starved on nearly every gap. Logcat was full of
         *  `AudioTrack: disabled due to previous underrun, restarting` and AudioFlinger dropping
         *  the track from its active list, which is what "there's no audio coming out" sounded
         *  like at the wall. MODE_STREAM starts playing as soon as the first write lands, so a
         *  bigger ceiling costs no extra startup latency, it only buys headroom to ride a gap. */
        private const val MIN_BUFFER_FLOOR = 32000
    }
}
