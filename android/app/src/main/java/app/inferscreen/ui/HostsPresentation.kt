package app.inferscreen.ui

import app.inferscreen.model.FleetHost
import app.inferscreen.model.SeatState

/** `hosts == null` ("no data yet") and `hosts == emptyList()` ("the fleet reports zero hosts")
 *  are different facts and must never collapse into the same render -- same doctrine as rule 4's
 *  relay-vs-producer split. Framework-free so it's unit testable independent of the View it
 *  eventually drives. */
sealed class HostsView {
    object NoDataYet : HostsView()
    object FleetEmpty : HostsView()
    data class Hosts(val hosts: List<FleetHost>) : HostsView()
}

object HostsPresenter {
    fun of(hosts: List<FleetHost>?): HostsView = when {
        hosts == null -> HostsView.NoDataYet
        hosts.isEmpty() -> HostsView.FleetEmpty
        else -> HostsView.Hosts(hosts)
    }
}

/** On a transport failure, whether the renderer should fall back to "NO DATA YET" or leave
 *  whatever real thing is already on screen. Framework-free so the decision itself -- not a
 *  copy of it -- is unit tested; `DashboardRenderer` wires straight through this. */
object FailurePresenter {
    fun shouldShowNoDataYet(hasRenderedDocument: Boolean): Boolean = !hasRenderedDocument
}

/** How much of a host is actually answering -- three registers, not two.
 *
 *  B5a: a host that still has ONE live lane is DEGRADED, not dead. Rendering it in the dead
 *  register (grey name plus the document's own "no seat answered") was actively misleading on
 *  the bench host, whose forge lane was serving and lit the whole time. Reachability alone is
 *  the document's opinion about the HOST; liveness is about its LANES. */
enum class HostLiveness { ALIVE, PARTIAL, DEAD }

/** The presenter's name colour register, one step wider than
 *  [SeatSemantics.HostNameClass] because PARTIAL (something serving, something not) has to be
 *  expressible at all -- that gap is exactly what this file closes. Colour still lives in
 *  [app.inferscreen.ui.PanelTheme]; this is classification only. */
enum class HostNameTone { ALIVE, WARN, ABSENT, ALARM }

/** One lane (seat or aux) as the status line needs it: the producer's own label and whether it
 *  is SERVING right now. Seats first, then aux, in document order. */
data class LaneReading(val label: String, val serving: Boolean)

fun laneReadings(host: FleetHost): List<LaneReading> =
    host.seats.map { LaneReading(it.label, it.state == SeatState.SERVING) } +
        host.aux.map { LaneReading(it.label, it.state == SeatState.SERVING) }

/** Pure: does a host still have anything alive on it?
 *
 *  - ALIVE   reachable. A reachable host with at least one lane SERVING is plainly ALIVE, and
 *            a reachable host with NO lanes at all (a lifeline/bench host that carries only a
 *            monitor feed) stays ALIVE too. So does a reachable host whose lanes all exist but
 *            none is serving: an idle but answering host is not degraded, and it must not turn
 *            amber or print a lane-down status line.
 *  - PARTIAL the host is NOT reachable yet at least one lane is still SERVING: something on it
 *            is serving but not everything. This is the only case that reaches PARTIAL.
 *  - DEAD    nothing SERVING and the host is not reachable. This is the only register that may
 *            carry the document's own error text. */
fun hostLiveness(host: FleetHost): HostLiveness {
    // Reachability decides ALIVE on its own: a reachable host is ALIVE whether it has a
    // serving lane, no lanes at all, or lanes that all happen to be empty, because an idle
    // but answering host is not degraded. PARTIAL therefore means "the host does not answer
    // yet something on it still serves", and DEAD is the only remaining case. The "up" half
    // of the status line is built from these same lanes, so a DEAD host can never claim a
    // live lane.
    val serving = laneReadings(host).count { it.serving }
    return when {
        host.reachable -> HostLiveness.ALIVE
        serving > 0 -> HostLiveness.PARTIAL
        else -> HostLiveness.DEAD
    }
}

/** Which name register a host's headline reads in.
 *
 *  The "expected to be off" rule quiets a host only when it really IS off: an expected-absent
 *  role (the bench host) that is genuinely DEAD keeps the quiet ABSENT register, so a lane that
 *  is simply not running is never the loud one. But the rule must not swallow a host that has
 *  come back: the 5080 host name stayed dim grey while its forge lane was serving, which is the
 *  exact lie this function exists to prevent. So an expected-absent host that is PARTIAL (some
 *  lane still serving) reads WARN, and one that is reachable reads ALIVE, exactly like any
 *  other host. Everything else is decided by [hostLiveness]. */
fun hostNameTone(host: FleetHost): HostNameTone {
    val liveness = hostLiveness(host)
    if (liveness == HostLiveness.DEAD && SeatSemantics.isExpectedAbsentRole(host.role)) {
        return HostNameTone.ABSENT
    }
    return when (liveness) {
        HostLiveness.ALIVE -> HostNameTone.ALIVE
        HostLiveness.PARTIAL -> HostNameTone.WARN
        HostLiveness.DEAD -> HostNameTone.ALARM
    }
}

/** The status line under a PARTIAL host: which lanes are down, which are up.
 *
 *  `router down - forge-comfy up` -- lowercase producer labels, plain ASCII hyphen (the panel's
 *  copy rule), seats before aux. The "up" half is omitted when nothing is serving, so the line
 *  can never claim a live lane that does not exist. ALIVE and DEAD hosts never come here: they
 *  keep their existing text. */
fun partialStatusText(host: FleetHost): String {
    val lanes = laneReadings(host)
    val down = lanes.filterNot { it.serving }.map { it.label.lowercase() }
    val up = lanes.filter { it.serving }.map { it.label.lowercase() }
    val parts = ArrayList<String>(2)
    if (down.isNotEmpty()) parts.add(down.joinToString(", ") + " down")
    if (up.isNotEmpty()) parts.add(up.joinToString(", ") + " up")
    return parts.joinToString(" - ")
}
