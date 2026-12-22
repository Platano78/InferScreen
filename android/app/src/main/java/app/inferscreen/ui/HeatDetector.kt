package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetThermals
import app.inferscreen.model.ThermalStatus
import app.inferscreen.model.parseThermalStatus
import kotlin.math.PI
import kotlin.math.cos

/** A host is hot when the producer says so and the reading is live: reachable, thermals available, status hot or
 *  critical. Missing thermals, unavailable thermals, unknown/ok/warm and a down host are never hot. */
object Heat {
    fun isHot(h: FleetHost): Boolean {
        val t = h.thermals ?: return false
        return h.reachable && t.available && (t.status == ThermalStatus.HOT || t.status == ThermalStatus.CRITICAL)
    }
}

/** Tracks which hosts are hot across documents. The first document is a baseline (a host already hot then is logged,
 *  never an entry), and so is a host first seen later. An entry is the edge not-hot -> hot; staying hot does not
 *  refire, leaving and re-entering does. A document with no host list (no data) changes nothing. */
class HeatDetector {
    data class Change(val hostId: String, val status: ThermalStatus?, val hot: Boolean, val entered: Boolean)
    class Result(val changes: List<Change>, val entered: List<String>)

    private var hot: Map<String, Boolean>? = null

    fun onDoc(doc: FleetDoc): Result {
        val hosts = doc.hosts ?: return Result(emptyList(), emptyList())
        val prev = hot
        val now = LinkedHashMap<String, Boolean>()
        val changes = ArrayList<Change>()
        val entered = ArrayList<String>()
        for (h in hosts) {
            if (h.id in now) continue
            val isHot = Heat.isHot(h)
            now[h.id] = isHot
            val before = prev?.get(h.id)
            val enters = before == false && isHot
            if (before == null && isHot || before != null && before != isHot) {
                changes.add(Change(h.id, h.thermals?.status, isHot, enters))
            }
            if (enters) entered.add(h.id)
        }
        hot = now
        return Result(changes, entered)
    }

    companion object {
        fun logLine(c: Change): String =
            "heat host=${c.hostId} status=${c.status?.name?.lowercase() ?: "none"} entered=${c.entered}"
    }
}

/** One strain request per host per [gateMs], shared by every strain source (heat, memory) so a host in trouble for two
 *  reasons plays one clip. The gate is stamped when the request is made, whether or not the pack can play it. */
class StrainGate(private val gateMs: Long = 10 * 60_000L) {
    private val last = HashMap<String, Long>()

    /** True when at least one of [hostIds] was outside its gate; every such host is stamped. */
    fun admit(hostIds: Collection<String>, nowMs: Long): Boolean {
        var any = false
        for (id in hostIds) {
            val t = last[id]
            if (t == null || nowMs - t >= gateMs) {
                last[id] = nowMs
                any = true
            }
        }
        return any
    }
}

/** The glow's brightness: a slow raised-cosine pulse, [PERIOD_MS] long, from [MIN] (at t = 0) to [MAX]. */
object HeatGlow {
    const val PERIOD_MS = 1500L
    const val MIN = 0.35f
    const val MAX = 1.0f
    /** Reduce motion and away mode: no pulse, a glow held at one level. */
    const val STEADY = 0.8f

    fun alpha(timeMs: Long): Float {
        val phase = Math.floorMod(timeMs, PERIOD_MS).toFloat() / PERIOD_MS
        return MIN + (MAX - MIN) * (0.5f - 0.5f * cos(2f * PI.toFloat() * phase))
    }
}

/** adb DEBUG `heat` extra: `<host>:<status>` overrides that host's thermals status until `<host>:clear`. */
object HeatDebug {
    data class Spec(val hostId: String, val status: ThermalStatus?) // null status = clear

    private val NAMES = setOf("ok", "warm", "hot", "critical", "unknown")

    fun parse(raw: String): Spec? {
        val i = raw.lastIndexOf(':')
        if (i <= 0) return null
        val host = raw.substring(0, i)
        val word = raw.substring(i + 1).lowercase()
        if (word == "clear") return Spec(host, null)
        return if (word in NAMES) Spec(host, parseThermalStatus(word)) else null
    }

    /** [doc] with each overridden host's thermals replaced by a live reading of that status. */
    fun apply(doc: FleetDoc, overrides: Map<String, ThermalStatus>): FleetDoc {
        if (overrides.isEmpty()) return doc
        val hosts = doc.hosts ?: return doc
        return doc.copy(hosts = hosts.map { h ->
            val s = overrides[h.id] ?: return@map h
            h.copy(thermals = (h.thermals ?: FleetThermals(true, s, null, null, null, null, null, null, null)).copy(available = true, status = s))
        })
    }
}
