package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.ThermalStatus
import app.inferscreen.net.cockpit.CockpitUsage
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt

/** Steam off a tower's waterline: the producer's per-host [ThermalStatus], never a client threshold. */
enum class SteamLevel { NONE, LIGHT, HEAVY, CRITICAL }

/** The weekly "all models" usage as the moon shows it. [Unknown] is a haze and a `?`, never 0. */
sealed class Eclipse {
    object Unknown : Eclipse()
    /** [fraction] 0..1 of the moon's disc covered; [full] at used >= 1.0 (red rim). */
    data class Known(val fraction: Double, val full: Boolean) : Eclipse()
}

/** Requests in flight as birds. [Unknown] (every seat null) draws no birds and a caption. */
sealed class Birds {
    object Unknown : Birds()
    data class Count(val n: Int) : Birds()
}

/** One host standing on one tower. [towerIndex] indexes the left-to-right sorted placement towers.
 *  [lit] is null when unknown (plate shows `?`) or the host is down; never 0 for unknown. */
data class TowerOverlay(
    val towerIndex: Int,
    val hostId: String,
    val plateText: String,
    val down: Boolean,
    val stale: Boolean,
    val lit: Int?,
    val steam: SteamLevel,
    /** The uppercased, 12-char-capped name alone (no status suffix): what the rooftop sign spells. */
    val name: String,
    /** One pip per memory pool, in the producer's order. Empty = nothing reported or the host is down. */
    val memory: List<PoolPip> = emptyList(),
    /** Live thermals say hot or critical ([Heat.isHot]): the sign gets the heat glow. False for anything unknown. */
    val hot: Boolean = false,
)

/** Everything the overlay draws, derived from live facts. Pure: no Android types. */
data class SceneOverlay(
    /** Null = the pack does not say where things are: nothing but [note] is drawn. */
    val placement: Placement?,
    val note: String?,
    val towers: List<TowerOverlay>,
    /** Hosts beyond the pack's tower count. */
    val overflow: Int,
    val eclipse: Eclipse,
    val birds: Birds,
    /** host id -> tower index; feed it back as `prior` on the next build so hosts keep their towers. */
    val assignment: Map<String, Int>,
) {
    /** Something on screen moves: steam, ripples (down host) or birds. */
    val moves: Boolean
        get() = placement != null && (
            towers.any { it.down || it.steam != SteamLevel.NONE } ||
                (birds as? Birds.Count)?.n?.let { it > 0 } == true ||
                towers.any { t -> t.memory.any { it.state == PoolState.CRIT } } || // the crit pip and tag pulse
                towers.any { it.hot } // the heat glow pulses (steady, and not ticking, in away mode)
            )

    /** Something ALARMING moves (a DOWN host's ripples, a crit pool's pulse): kept animating in low motion. */
    val alarmMoves: Boolean
        get() = placement != null && (
            towers.any { it.down } || towers.any { t -> t.memory.any { it.state == PoolState.CRIT } }
            )

    companion object {
        val EMPTY = SceneOverlay(null, null, emptyList(), 0, Eclipse.Unknown, Birds.Unknown, emptyMap())
    }
}

object SceneOverlayModel {
    const val MAX_LIGHTS = 12
    const val MAX_BIRDS = 12
    const val MAX_NAME = 12
    const val NOTE_NO_PLACEMENT = "NO PLACEMENT"

    /** [staleHostIds]: hosts whose age is Known and beyond the stale threshold (derived by the
     *  caller from AgeAnchor + staleThresholdS; unknown age is never "stale"). [prior]: the
     *  previous build's [SceneOverlay.assignment]. */
    fun build(
        doc: FleetDoc?,
        usage: CockpitUsage?,
        placement: Placement?,
        staleHostIds: Set<String>,
        prior: Map<String, Int>,
    ): SceneOverlay {
        if (placement == null) return SceneOverlay.EMPTY.copy(note = NOTE_NO_PLACEMENT, assignment = prior)
        val towers = placement.towers.sortedBy { it.box[0] }
        val hosts = doc?.hosts.orEmpty()
        val assignment = assignSlots(hosts.map { it.id }, towers.size, prior)
        val byId = hosts.associateBy { it.id }
        val overlays = assignment.entries
            .sortedBy { it.value }
            .map { (id, idx) -> towerOverlay(byId.getValue(id), idx, id in staleHostIds) }
        return SceneOverlay(
            placement = placement.copy(towers = towers), // sorted: towerIndex indexes this list
            note = null,
            towers = overlays,
            overflow = hosts.size - assignment.size,
            eclipse = eclipse(weeklyAllModels(usage), usage),
            birds = birds(doc),
            assignment = assignment,
        )
    }

    /** Hosts keep the tower they hold while present; hosts without one (new, or first build) take
     *  the lowest free towers in id order. First build with no prior = ids sorted, left to right. */
    fun assignSlots(ids: List<String>, towerCount: Int, prior: Map<String, Int>): Map<String, Int> {
        val present = ids.toSet()
        val out = LinkedHashMap<String, Int>()
        val used = HashSet<Int>()
        for (id in present) {
            val s = prior[id] ?: continue
            if (s in 0 until towerCount && used.add(s)) out[id] = s
        }
        val free = (0 until towerCount).filter { it !in used }.iterator()
        for (id in present.sorted()) {
            if (id in out) continue
            if (!free.hasNext()) break
            out[id] = free.next()
        }
        return out
    }

    private fun towerOverlay(h: FleetHost, idx: Int, stale: Boolean): TowerOverlay {
        val down = hostNameTone(h) == HostNameTone.ALARM
        val name = (h.id.ifBlank { h.label }).uppercase().take(MAX_NAME) // ids are short and stable; labels are long
        val lit = if (down) null else litCount(h.activity?.busySlots, h.activity?.slots)
        val suffix = when {
            down -> " DOWN"
            stale -> " STALE"
            lit == null -> " ?"
            else -> ""
        }
        // A down host's thermals are not live: no steam claim.
        val steam = if (down) SteamLevel.NONE else steamFor(h.thermals?.status)
        // A down host's memory is not live either: no pips (the producer sends null for it anyway).
        val memory = if (down) emptyList() else h.memory.orEmpty().map(MemoryPressure::pip)
        return TowerOverlay(idx, h.id, name + suffix, down, stale && !down, lit, steam, name, memory, hot = !down && Heat.isHot(h))
    }

    /** Null = unknown. Scaled down (never to 0 while busy) when the host has more than 12 slots. */
    fun litCount(busy: Int?, slots: Int?): Int? {
        if (busy == null || busy < 0) return null
        if (busy == 0) return 0
        if (slots != null && slots > MAX_LIGHTS) {
            return Math.round(busy.coerceAtMost(slots) * MAX_LIGHTS / slots.toFloat()).coerceIn(1, MAX_LIGHTS)
        }
        return busy.coerceAtMost(MAX_LIGHTS)
    }

    fun steamFor(s: ThermalStatus?): SteamLevel = when (s) {
        ThermalStatus.WARM -> SteamLevel.LIGHT
        ThermalStatus.HOT -> SteamLevel.HEAVY
        ThermalStatus.CRITICAL -> SteamLevel.CRITICAL
        ThermalStatus.OK, ThermalStatus.UNKNOWN, null -> SteamLevel.NONE
    }

    /** Label (uppercased) with the word WEEK and the word ALL; else the first with WEEK; else null. */
    fun weeklyAllModels(usage: CockpitUsage?): Double? {
        val limits = usage?.limits ?: return null
        fun words(l: String) = l.uppercase().split(Regex("[^A-Z0-9]+")).toSet()
        val pick = limits.firstOrNull { l -> l.label?.let { "WEEK" in words(it) && "ALL" in words(it) } == true }
            ?: limits.firstOrNull { l -> l.label?.let { "WEEK" in words(it) } == true }
        return pick?.used
    }

    private fun eclipse(used: Double?, usage: CockpitUsage?): Eclipse {
        if (usage == null || usage.stale || usage.error != null) return Eclipse.Unknown
        if (used == null || used.isNaN() || used < 0.0) return Eclipse.Unknown
        return Eclipse.Known(used.coerceAtMost(1.0), used >= 1.0)
    }

    private fun birds(doc: FleetDoc?): Birds {
        val seats = doc?.hosts.orEmpty().flatMap { it.seats }
        val reported = seats.mapNotNull { it.requestsProcessing }
        if (reported.isEmpty()) return Birds.Unknown
        return Birds.Count(reported.sumOf { it.coerceAtLeast(0) }.coerceAtMost(MAX_BIRDS))
    }

    /** Distance between the shadow disc's centre and the moon's centre, in moon radii, so the
     *  shadow covers [fraction] of the moon's AREA (lens area of two equal circles, inverted by
     *  bisection). 0 = fully covered, 2 = clear. */
    fun shadowOffsetInRadii(fraction: Double): Double {
        val f = fraction.coerceIn(0.0, 1.0)
        if (f >= 1.0) return 0.0
        if (f <= 0.0) return 2.0
        var lo = 0.0
        var hi = 2.0
        repeat(30) {
            val d = (lo + hi) / 2
            val covered = (2 * acos(d / 2) - d / 2 * sqrt(4 - d * d)) / PI
            if (covered > f) lo = d else hi = d
        }
        return (lo + hi) / 2
    }
}
