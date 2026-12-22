package app.inferscreen.voice

import android.util.Log
import app.inferscreen.model.RealElapsedClock
import app.inferscreen.owner.ReplyGate

/** Shutter = do not disturb for voice replies. Wraps the real player: chunks are dropped (never written to the track)
 *  until the shutter check says OPEN for this reply. The transcript and text paths never pass through here. [startCheck]
 *  runs one shutter check, reports the luma (null = unknown) to its callback, and returns a canceller. */
class ShutterGatedPlayback(
    private val inner: PttPlayback,
    private val startCheck: (onResult: (Double?) -> Unit) -> (() -> Unit),
) : PttPlayback {
    private val gate = ReplyGate()
    @Volatile private var cancelCheck: (() -> Unit)? = null

    override fun play(bytes: ByteArray) {
        if (gate.onChunk(RealElapsedClock.elapsedRealtimeMs())) {
            cancelCheck = startCheck { luma ->
                gate.onProbe(luma)?.let { Log.i(TAG, "voice reply muted=$it") }
            }
        }
        if (gate.isOpen()) inner.play(bytes)
    }

    override fun queuedMs(): Long = inner.queuedMs()

    override fun stop() {
        cancelCheck?.invoke(); cancelCheck = null
        gate.reset()
        inner.stop()
    }

    private companion object { const val TAG = "Shutter" }
}
