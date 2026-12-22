package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetMemoryPool
import app.inferscreen.owner.DetailLevel
import java.util.Locale

/** A pool's state against the PRODUCER's thresholds. UNKNOWN = no usable thresholds: drawn uncoloured, never an alarm. */
enum class PoolState(val logName: String) {
    UNKNOWN("unknown"), NORMAL("normal"), WARN("warn"), CRIT("crit"),
}

/** One pool as the overlay draws it: a fill bar and, at warn or crit, a tag. Pure data. */
data class PoolPip(
    val poolId: String,
    /** 0..1, clamped: the bar's fill. */
    val fill: Float,
    val state: PoolState,
    /** `RAM 91%`: what the tag says (only drawn at warn or crit, see [MemoryPressure.tagShown]). */
    val tag: String,
)

/** Memory pressure per pool. Pure (no Android types). The thresholds come from the producer (the exporter knows
 *  what a pool means: ~95% resident GTT is normal, 95% RAM is not); the panel never supplies one. */
object MemoryPressure {
    const val MAX_LABEL = 8

    fun pct(p: FleetMemoryPool): Double =
        if (p.totalBytes <= 0L) Double.NaN else p.usedBytes.toDouble() * 100.0 / p.totalBytes.toDouble()

    /** UNKNOWN unless both thresholds are present, finite, positive and ordered (warn <= crit). */
    fun state(p: FleetMemoryPool): PoolState {
        val pct = pct(p)
        val w = p.warnPct
        val c = p.critPct
        if (pct.isNaN() || w == null || c == null) return PoolState.UNKNOWN
        if (!w.isFinite() || !c.isFinite() || w <= 0.0 || w > c) return PoolState.UNKNOWN
        return when {
            pct >= c -> PoolState.CRIT
            pct >= w -> PoolState.WARN
            else -> PoolState.NORMAL
        }
    }

    /** Whole percent, rounded DOWN: a pool below its threshold never reads as having reached it. */
    fun pctText(pct: Double): String = String.format(Locale.US, "%d%%", Math.floor(pct).toLong())

    fun pip(p: FleetMemoryPool): PoolPip {
        val pct = pct(p)
        val label = p.label.uppercase().take(MAX_LABEL)
        return PoolPip(
            poolId = p.id,
            fill = if (pct.isNaN()) 0f else (pct / 100.0).coerceIn(0.0, 1.0).toFloat(),
            state = state(p),
            tag = if (pct.isNaN()) label else "$label ${pctText(pct)}",
        )
    }

    /** A warn tag shows at FULL only; a crit tag always (an alarm is never hidden at AMBIENT). */
    fun tagShown(state: PoolState, level: DetailLevel): Boolean = when (state) {
        PoolState.CRIT -> true
        PoolState.WARN -> level == DetailLevel.FULL
        PoolState.NORMAL, PoolState.UNKNOWN -> false
    }
}

/** Tracks every pool's state across documents. Reports state changes (for the log) and one STRAIN request when a
 *  pool ENTERS crit (an edge, not a level), at most once per pool per [gateMs]. The gate is stamped when the request
 *  is made, whether or not the pack can play it: the rate limit is about the alarm, not the clip. */
class MemoryStrainTracker(private val gateMs: Long = GATE_MS) {
    data class Change(val hostId: String, val poolId: String, val pct: Double, val state: PoolState)
    class Result(val changes: List<Change>, val strain: Boolean, val strainHosts: Set<String> = emptySet())

    private val states = HashMap<String, PoolState>()
    private val lastStrainMs = HashMap<String, Long>()

    /** [nowMs] is a monotonic clock. A host that is unreachable or reports no memory forgets its pools, so a pool
     *  coming back already in crit is an edge again (the gate still limits how often that plays). */
    fun onDoc(doc: FleetDoc, nowMs: Long): Result {
        val changes = ArrayList<Change>()
        var strain = false
        val strainHosts = LinkedHashSet<String>()
        val seen = HashSet<String>()
        for (h in doc.hosts.orEmpty()) {
            val pools = if (h.reachable) h.memory.orEmpty() else emptyList()
            for (p in pools) {
                val key = h.id + "/" + p.id
                if (!seen.add(key)) continue
                val st = MemoryPressure.state(p)
                val prev = states.put(key, st)
                if (prev == st) continue
                changes.add(Change(h.id, p.id, MemoryPressure.pct(p), st))
                if (st == PoolState.CRIT) {
                    val last = lastStrainMs[key]
                    if (last == null || nowMs - last >= gateMs) {
                        lastStrainMs[key] = nowMs
                        strain = true
                        strainHosts.add(h.id)
                    }
                }
            }
        }
        states.keys.retainAll(seen)
        return Result(changes, strain, strainHosts)
    }

    companion object {
        const val GATE_MS = 10 * 60_000L

        fun logLine(c: Change): String =
            "pool=${c.hostId}/${c.poolId} ${if (c.pct.isNaN()) "?" else MemoryPressure.pctText(c.pct)} state=${c.state.logName}"
    }
}
