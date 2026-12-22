package app.inferscreen.owner

/** Owner presence from how regularly the owner's phone is heard, pure (no Android types).
 *
 *  Heard regularly = near, silence = away; signal strength only decides whether a report counts
 *  at all (reports below [floorDbm] are ignored, i.e. they are silence). An idle phone reads ~17 dB
 *  weaker than an awake one but is still heard every second or so, so strength cannot tell
 *  "idle beside me" from "gone"; the absence of reports can.
 *
 *  Fed [onReport] for every matching BLE report and [tick] at least every 5 s (the silence rule
 *  needs a clock even when no reports arrive). Both return a [Change] when the state flipped,
 *  else null. NEAR: at least [NEAR_MIN_REPORTS] accepted reports in the last [NEAR_WINDOW_MS].
 *  AWAY: [SILENCE_AWAY_MS] with no accepted report. Otherwise the state is kept (hysteresis).
 *  ARRIVAL means: moved to NEAR after this tracker observed AWAY continuously for at least
 *  [MIN_AWAY_FOR_ARRIVAL_MS]. UNKNOWN (start) never counts, so starting the app with the owner
 *  already sitting there is silent. AWAY time counts from the moment AWAY was entered (after the
 *  silence rule fired), which is conservative. */
class OwnerPresenceTracker(
    private val floorDbm: Int = FLOOR_DBM,
) {
    enum class State { UNKNOWN, NEAR, AWAY }

    data class Change(
        val state: State,
        /** Median of the accepted reports in the NEAR window, or null when decided by silence. */
        val medianDbm: Int?,
        /** Accepted reports in the NEAR window (0 for silence). */
        val reports: Int,
        val arrival: Boolean,
        /** How long AWAY had lasted when NEAR arrived, else 0. */
        val awayMs: Long,
    )

    companion object {
        const val FLOOR_DBM = -95 // Sony walking out read -91..-96; out of the room is silence
        const val NEAR_WINDOW_MS = 10_000L
        const val NEAR_MIN_REPORTS = 3
        const val SILENCE_AWAY_MS = 60_000L
        const val MIN_AWAY_FOR_ARRIVAL_MS = 600_000L
    }

    var state: State = State.UNKNOWN
        private set

    private val times = ArrayDeque<Long>()
    private val rssis = ArrayDeque<Int>()
    private var startMs: Long? = null
    private var lastReportMs: Long? = null
    private var awaySinceMs: Long? = null

    /** Reports currently retained (bounded: nothing older than [NEAR_WINDOW_MS]). */
    val retained: Int get() = times.size

    fun onReport(tMs: Long, rssi: Int): Change? {
        if (startMs == null) startMs = tMs
        if (rssi >= floorDbm) {
            lastReportMs = tMs
            times.addLast(tMs)
            rssis.addLast(rssi)
        }
        return evaluate(tMs)
    }

    fun tick(tMs: Long): Change? {
        if (startMs == null) startMs = tMs
        return evaluate(tMs)
    }

    private fun prune(tMs: Long) {
        while (times.isNotEmpty() && tMs - times.first() > NEAR_WINDOW_MS) {
            times.removeFirst(); rssis.removeFirst()
        }
    }

    private fun median(): Int {
        val vals = rssis.sorted()
        val n = vals.size
        val med = if (n % 2 == 1) vals[n / 2].toDouble() else (vals[n / 2 - 1] + vals[n / 2]) / 2.0
        return Math.round(med).toInt()
    }

    private fun evaluate(tMs: Long): Change? {
        prune(tMs)
        if (times.size >= NEAR_MIN_REPORTS) {
            if (state == State.NEAR) return null
            val awayMs = awaySinceMs?.let { tMs - it } ?: 0L
            val arrival = state == State.AWAY && awayMs >= MIN_AWAY_FOR_ARRIVAL_MS
            state = State.NEAR
            awaySinceMs = null
            return Change(State.NEAR, median(), times.size, arrival, if (arrival) awayMs else 0L)
        }
        val ref = lastReportMs ?: startMs ?: tMs
        if (tMs - ref >= SILENCE_AWAY_MS) {
            if (state == State.AWAY) return null
            state = State.AWAY
            awaySinceMs = tMs
            return Change(State.AWAY, null, 0, false, 0L)
        }
        return null
    }
}
