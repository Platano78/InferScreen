package app.inferscreen.owner

/** What the panel knows about the lens cover, process-wide (the trampoline activity writes it, MainActivity and the voice
 *  gate read it). The newest fact wins; an older fact never overrides a newer one. A probe is stamped with the time it
 *  STARTED, so a shutter opened while a probe was in flight (the probe frame saw it closed) still wins. */
object ShutterState {
    private enum class Fact { PROBE_CLOSED, PROBE_OPEN, INTENT_OPEN }

    private var newest: Fact? = null
    private var newestMs = Long.MIN_VALUE

    @Synchronized private fun record(f: Fact, tMs: Long) {
        if (tMs < newestMs) return
        newest = f
        newestMs = tMs
    }

    fun recordProbe(closed: Boolean, tMs: Long) = record(if (closed) Fact.PROBE_CLOSED else Fact.PROBE_OPEN, tMs)

    /** The system started the still-image camera intent: the shutter was just opened. */
    fun recordIntentOpen(tMs: Long) = record(Fact.INTENT_OPEN, tMs)

    /** True only when the newest fact is a CLOSED probe. Nothing known counts as not closed (no badge); the voice gate
     *  mutes on unknown by itself. */
    @Synchronized fun knownClosed(): Boolean = newest == Fact.PROBE_CLOSED

    @Synchronized fun reset() { newest = null; newestMs = Long.MIN_VALUE }
}

/** A voice reply's audio is muted when the shutter probe says closed or could not say (null): unknown never makes noise. */
fun replyMuted(probeResult: Double?): Boolean = OwnerArrivalPolicy.shutterClosed(probeResult)

/** Per-reply decision of whether to let audio through. A reply starts at the first chunk after [silenceMs] of quiet; the
 *  gate then holds it muted until the shutter probe answers and opens only when the answer is OPEN (the first second may be
 *  lost, a played-then-cut reply never happens). One probe at a time: a probe still running when a new reply starts decides
 *  that reply too. Thread-safe; the probe itself is the caller's. */
class ReplyGate(private val silenceMs: Long = SILENCE_MS) {
    private enum class Phase { DECIDING, OPEN, MUTED }

    private var phase = Phase.MUTED
    private var lastChunkMs: Long? = null
    private var probing = false

    /** A chunk arrived at [nowMs]. Returns true when the caller must start a probe now. */
    @Synchronized fun onChunk(nowMs: Long): Boolean {
        val last = lastChunkMs
        lastChunkMs = nowMs
        if (last == null || nowMs - last >= silenceMs) phase = Phase.DECIDING
        if (phase == Phase.DECIDING && !probing) { probing = true; return true }
        return false
    }

    /** The probe answered. Returns the resolved muted flag when this answer decided a reply, null when none was waiting. */
    @Synchronized fun onProbe(luma: Double?): Boolean? {
        probing = false
        if (phase != Phase.DECIDING) return null
        val muted = replyMuted(luma)
        phase = if (muted) Phase.MUTED else Phase.OPEN
        return muted
    }

    @Synchronized fun isOpen(): Boolean = phase == Phase.OPEN

    /** Playback stopped or superseded: the next chunk starts a new reply. The caller cancels any running probe. */
    @Synchronized fun reset() { phase = Phase.MUTED; lastChunkMs = null; probing = false }

    companion object { const val SILENCE_MS = 2_000L }
}
