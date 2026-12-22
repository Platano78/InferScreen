package app.inferscreen.model

/** Rule 6: age must never depend on wall-clock deltas (System.currentTimeMillis() drifts with
 *  NTP, DST, and a user changing the date -- android.os.SystemClock.elapsedRealtime() does not,
 *  it only ever moves forward, even through sleep). `ElapsedClock` is the seam that lets tests
 *  supply a fake without touching the real device clock. */
fun interface ElapsedClock {
    /** Milliseconds since boot, monotonic. */
    fun elapsedRealtimeMs(): Long
}

/** Anchors a document's per-field `age_s` readings to the moment THIS device received them.
 *  Every subsequent render adds only monotonic elapsed time on top -- the server's wall-clock
 *  epoch is never compared against this device's own wall clock, so an unsynced device clock
 *  cannot corrupt a staleness reading (it can only ever be wrong about it, never lie about it). */
class AgeAnchor(private val clock: ElapsedClock, val receivedAtElapsedMs: Long = clock.elapsedRealtimeMs()) {

    /** `fieldAgeS` is negative only when the PRODUCER's own clock produced a nonsensical
     *  (future) timestamp -- render CLOCK UNSYNCED for that one field rather than a negative
     *  age (rule 6's "timestamp in the future" case, surfaced without this device ever having
     *  to compare wall clocks with the producer's). */
    fun currentAgeS(fieldAgeS: Double?): AgeReading {
        if (fieldAgeS == null) return AgeReading.Unknown
        if (fieldAgeS < 0) return AgeReading.ClockUnsynced
        val elapsedSinceReceiptS = (clock.elapsedRealtimeMs() - receivedAtElapsedMs) / 1000.0
        return AgeReading.Known(fieldAgeS + elapsedSinceReceiptS.coerceAtLeast(0.0))
    }
}

sealed class AgeReading {
    data class Known(val ageS: Double) : AgeReading()
    object Unknown : AgeReading()
    object ClockUnsynced : AgeReading()
}

/** Default real-clock implementation, used everywhere outside tests. */
object RealElapsedClock : ElapsedClock {
    override fun elapsedRealtimeMs(): Long = android.os.SystemClock.elapsedRealtime()
}
