package app.inferscreen.ui.presence

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.FleetHost
import app.inferscreen.ui.SeatPresenter
import app.inferscreen.ui.SeatSemantics

/** R4: which host fills the walk-up detail view -- the one that most needs attention. Routed
 *  entirely through the EXISTING [SeatSemantics] classifier, never a new one (a presenter may
 *  differ in encoding, never in meaning). Ranking, in order:
 *   1. any host with an escalated-ALARM seat or aux comes first;
 *   2. tie-break by seat+aux count descending;
 *   3. then by host label ascending -- not decoration: it makes the pick deterministic so the
 *      panel cannot flicker between two equally-ranked hosts on successive polls.
 *
 *  This is the TOUCH path's picker and it always returns a host: a tap is a person asking to see
 *  something, so it is answered whether or not anything is wrong. Presence asks a different
 *  question and goes through [rankHostForPresenceDetail] instead. */
fun rankHostForDetail(hosts: List<FleetHost>, anchor: AgeAnchor, staleThresholdS: Double): FleetHost? {
    if (hosts.isEmpty()) return null
    return hosts
        .sortedWith(
            compareByDescending<FleetHost> { hasAlarm(it, anchor, staleThresholdS) }
                .thenByDescending { it.seats.size + it.aux.size }
                .thenBy { it.label },
        )
        .first()
}

/** Whole-fleet gate for the surface arbiter (idea 22 / tablet-half backlog): true if ANY host is
 *  in the same escalated-ALARM state [rankHostForDetail] tie-breaks on -- routed through the
 *  exact same [hasAlarm] classifier so the arbiter's "is anyone alarming" question and the
 *  walk-up detail's "which host most needs attention" question can never silently disagree about
 *  what an alarm is. */
fun anyHostAlarm(hosts: List<FleetHost>, anchor: AgeAnchor, staleThresholdS: Double): Boolean =
    hosts.any { hasAlarm(it, anchor, staleThresholdS) }

/** The PRESENCE half of the walk-up detail (owner ruling 2026-08-30, verbatim: "topology unless
 *  something needs attention"): walking up to the panel opens a host's detail ONLY when a host is
 *  actually in the escalated-ALARM state, and otherwise returns null so the panel stays on the
 *  fleet topology it was already showing.
 *
 *  Why this is now a gate rather than always-a-host: [rankHostForDetail]'s tie-breaks (seat+aux
 *  count, then label) only ever meant "and if two hosts are equally in trouble, pick this one".
 *  While the 5080 bench host was permanently ALARM those tie-breaks were never reached in the
 *  normal case, so nobody noticed they were also deciding the QUIET case -- once expected-absent
 *  hosts correctly stopped alarming, the quiet fleet fell straight through to "most seats", which
 *  is the same host every time regardless of whether anything is happening on it. An arbitrary
 *  answer wearing the clothes of a considered one; the fix is to give no answer.
 *
 *  The gate is [anyHostAlarm], not a second classifier: the surface arbiter's "is anyone alarming"
 *  and this "should walking up open anything" must never disagree about what an alarm is.
 *
 *  ⚠ TOUCH does not come through here (owner ruling D-1161c6ac, 2026-08-29: "presence decides
 *  WHETHER the walk-up detail shows; touch decides WHICH host"). A tap still opens a detail on a
 *  perfectly quiet fleet -- it calls [rankHostForDetail] (or [app.inferscreen.ui.hostForTap]
 *  for a specific strip) directly. This function constrains only the automatic, presence-driven
 *  expansion; it can never make the panel unresponsive to a finger. */
fun rankHostForPresenceDetail(hosts: List<FleetHost>, anchor: AgeAnchor, staleThresholdS: Double): FleetHost? =
    if (anyHostAlarm(hosts, anchor, staleThresholdS)) rankHostForDetail(hosts, anchor, staleThresholdS) else null

private fun hasAlarm(host: FleetHost, anchor: AgeAnchor, staleThresholdS: Double): Boolean {
    val seatAlarm = host.seats.any { seat ->
        val cls = SeatSemantics.escalate(SeatSemantics.seatClass(SeatPresenter.tone(seat, anchor, staleThresholdS)), host.reachable, host.role)
        SeatSemantics.isAlarm(cls)
    }
    if (seatAlarm) return true
    return host.aux.any { aux ->
        val cls = SeatSemantics.escalate(SeatSemantics.seatClass(SeatPresenter.auxTone(aux, anchor, staleThresholdS)), host.reachable, host.role)
        SeatSemantics.isAlarm(cls)
    }
}
