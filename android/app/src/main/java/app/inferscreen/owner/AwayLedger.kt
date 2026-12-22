package app.inferscreen.owner

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.ThermalStatus
import app.inferscreen.ui.HostNameTone
import app.inferscreen.ui.hostNameTone
import app.inferscreen.ui.SceneRules
import app.inferscreen.ui.Weather

/** One seat whose occupant changed while away: the first and last occupant short names seen. */
data class SeatSwap(val seatId: String, val from: String, val to: String)

/** What happened to one host while the owner was away. Only hosts with something to say are listed. */
data class HostDigest(
    val id: String,
    val label: String,
    /** Whole minutes down (>= 1 when any down time was seen): the latest episode while [downNow], else the
     *  total since the baseline. */
    val minutesDown: Int,
    /** The newest document, still fresh at close, says the host is down (the signs' rule) and it was not
     *  already down at the baseline. */
    val downNow: Boolean,
    val swaps: List<SeatSwap>,
    /** HOT or CRITICAL only; null = the host never got that hot (or it was not observed). */
    val thermalPeak: ThermalStatus?,
    /** Down at the baseline document, up at close, never down again: news only as `BACK UP`. */
    val backUp: Boolean = false,
)

/** The closed ledger. [known] false = no ledger was open (the debug arrival with no departure):
 *  nothing is claimed. [sim] true = canned debug data, always labelled on screen. */
data class AwayDigest(
    val awayMs: Long,
    val stormMs: Long,
    val noDataMs: Long,
    /** Documents that were usable (fresh, with hosts). Zero = no data at all while away. */
    val usableDocs: Int,
    val hosts: List<HostDigest>,
    val known: Boolean = true,
    val sim: Boolean = false,
    /** Sessions that finished a turn while the ledger was open (`job_done`). */
    val jobsDone: Int = 0,
) {
    companion object {
        val UNKNOWN = AwayDigest(0L, 0L, 0L, 0, emptyList(), known = false)
    }
}

/** A ledger kept while the owner is away, fed each new fleet document. Pure: no Android types, the caller
 *  supplies a monotonic millisecond clock. Bounded: per-host aggregates, never a document history.
 *
 *  Time between two documents is attributed to the OLDER one's state, but only when the gap is at most
 *  [GAP_FACTOR] x the poll interval; a longer gap (and any time covered only by a stale or unusable
 *  document) is counted as no data, never as a calm or an up host. */
class AwayLedger {
    private class SeatAgg(var first: String, var last: String)
    private class HostAgg(var label: String) {
        var downMs = 0L       // total counted down time since the baseline
        var curMs = 0L        // the latest down episode
        var down = false     // state in the newest document that carried this host
        var inBaseline = false // down at baseline and never up since: the sign already says so
        var backUp = false
        var peak: ThermalStatus? = null
        val seats = LinkedHashMap<String, SeatAgg>()
    }

    private var open = false
    private var openMs = 0L
    private val hosts = LinkedHashMap<String, HostAgg>()
    private var lastEpoch: Long? = null
    private var lastDocMs: Long? = null
    private var lastPollMs = DEFAULT_POLL_MS
    private var lastUsable = false
    private var lastStorm = false
    private var lastDown: Set<String> = emptySet()
    private var weather: Weather? = null
    private var stormMs = 0L
    private var noDataMs = 0L
    private var usableDocs = 0
    private var jobsDone = 0

    val isOpen: Boolean get() = open

    /** Opens the ledger at [tMs]. False (and nothing changes) when one is already open. */
    fun start(tMs: Long): Boolean {
        if (open) return false
        reset()
        open = true
        openMs = tMs
        return true
    }

    enum class Outcome { NONE, OPENED, DIGEST, DISCARDED }

    /** Applies a tracker change: entering AWAY opens the ledger; a qualifying arrival closes it into [digest];
     *  a NEAR that is not an arrival discards it. UNKNOWN never opens one. */
    fun onOwnerChange(c: OwnerPresenceTracker.Change, tMs: Long): Pair<Outcome, AwayDigest?> = when {
        c.state == OwnerPresenceTracker.State.AWAY -> (if (start(tMs)) Outcome.OPENED else Outcome.NONE) to null
        c.arrival -> close(tMs).let { (if (it != null) Outcome.DIGEST else Outcome.NONE) to it }
        c.state == OwnerPresenceTracker.State.NEAR -> (if (discard()) Outcome.DISCARDED else Outcome.NONE) to null
        else -> Outcome.NONE to null
    }

    /** Throws the ledger away. True when one was open. */
    fun discard(): Boolean {
        val was = open
        reset()
        return was
    }

    /** Feeds a document; ignored when closed, when it has no epoch, or when its epoch was already seen. */
    fun onDoc(doc: FleetDoc, tMs: Long) {
        if (!open) return
        val epoch = doc.generatedAtEpoch ?: return
        if (epoch == lastEpoch) return
        settle(tMs)
        lastEpoch = epoch
        lastDocMs = tMs
        lastPollMs = (doc.pollIntervalS * 1000.0).toLong().coerceAtLeast(1_000L)
        val list = doc.hosts
        lastUsable = list != null && doc.relay?.fetchOk != false && doc.stale == null
        if (!lastUsable || list == null) { lastStorm = false; lastDown = emptySet(); return }
        usableDocs++
        val raw = doc.intensity
        if (raw == null || raw.isNaN()) {
            lastStorm = false
        } else {
            val w = SceneRules.tierFor(raw.coerceIn(0.0, 1.0), weather)
            weather = w
            lastStorm = w == Weather.STORM
        }
        val down = HashSet<String>()
        for (h in list) {
            // One definition of down, the signs': an expected-absent host that is off is not down.
            val isDown = hostNameTone(h) == HostNameTone.ALARM
            val fresh = h.id !in hosts
            val agg = hosts.getOrPut(h.id) { HostAgg(h.label) }
            agg.label = h.label
            if (fresh) {
                // First document of this host while the ledger is open is its baseline.
                agg.inBaseline = isDown
            } else if (isDown && !agg.down) {
                agg.curMs = 0L // a new episode, counted from now
            } else if (!isDown && agg.inBaseline) {
                agg.inBaseline = false
                agg.backUp = true
            }
            agg.down = isDown
            if (isDown) down.add(h.id)
            val t = h.thermals?.status
            if (t == ThermalStatus.HOT && agg.peak != ThermalStatus.CRITICAL) agg.peak = ThermalStatus.HOT
            if (t == ThermalStatus.CRITICAL) agg.peak = ThermalStatus.CRITICAL
            for (s in h.seats) {
                val name = (s.occupant?.short ?: s.occupant?.shortDisplay)?.takeIf { it.isNotBlank() } ?: continue
                val seat = agg.seats[s.id]
                if (seat == null) agg.seats[s.id] = SeatAgg(name, name) else seat.last = name
            }
        }
        lastDown = down
    }

    /** Counts [n] finished sessions; ignored when closed. */
    fun onJobsDone(n: Int) {
        if (open && n > 0) jobsDone += n
    }

    /** Closes the ledger at [tMs] and returns the digest; null when none was open. */
    fun close(tMs: Long): AwayDigest? {
        if (!open) return null
        settle(tMs)
        val fresh = lastUsable && lastDocMs?.let { tMs - it <= GAP_FACTOR * lastPollMs } == true
        val out = ArrayList<HostDigest>()
        for ((id, a) in hosts.entries.sortedBy { it.key }) {
            val downNow = fresh && id in lastDown && !a.inBaseline
            val swaps = a.seats.entries.filter { it.value.first != it.value.last }
                .map { SeatSwap(it.key, it.value.first, it.value.last) }
            val backUp = a.backUp && a.downMs == 0L && !downNow
            if (a.downMs == 0L && !downNow && !backUp && swaps.isEmpty() && a.peak == null) continue
            val ms = if (downNow) a.curMs else a.downMs
            val min = if (ms <= 0L) 0 else minutes(ms).coerceAtLeast(1)
            out.add(HostDigest(id, a.label, min, downNow, swaps, a.peak, backUp))
        }
        val d = AwayDigest(tMs - openMs, stormMs, noDataMs, usableDocs, out, jobsDone = jobsDone)
        reset()
        return d
    }

    /** Attributes [lastDocMs, tMs] (or [openMs, tMs] before any document). */
    private fun settle(tMs: Long) {
        val from = lastDocMs
        if (from == null) {
            val gap = tMs - openMs
            if (gap > GAP_FACTOR * DEFAULT_POLL_MS) noDataMs += gap
            return
        }
        val gap = (tMs - from).coerceAtLeast(0L)
        if (!lastUsable || gap > GAP_FACTOR * lastPollMs) { noDataMs += gap; return }
        if (lastStorm) stormMs += gap
        for (id in lastDown) hosts[id]?.let { if (!it.inBaseline) { it.downMs += gap; it.curMs += gap } }
    }

    private fun reset() {
        open = false
        hosts.clear()
        lastEpoch = null; lastDocMs = null; lastPollMs = DEFAULT_POLL_MS
        lastUsable = false; lastStorm = false; lastDown = emptySet(); weather = null
        stormMs = 0L; noDataMs = 0L; usableDocs = 0; jobsDone = 0
    }

    companion object {
        const val GAP_FACTOR = 3L
        const val DEFAULT_POLL_MS = 8_000L

        fun minutes(ms: Long): Int = ((ms + 30_000L) / 60_000L).toInt()
    }
}
