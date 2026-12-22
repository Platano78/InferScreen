package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitSessionSummary
import app.inferscreen.net.cockpit.CockpitSnapshot

/** Idea 27, slice D: pure helpers for [CockpitSurfaceView] and [SurfaceArbiter]'s COCKPIT rung
 *  (app.inferscreen.ui.arbiter). Pure Kotlin, no Android imports -- house style, same
 *  as [TwoTapGate]/[AskQueue].
 *
 *  ⚠ DEVIATION, cited in the slice report: the reference (`App.tsx`, `SessionGrid.tsx`) does NOT
 *  reorder `sessions` itself -- `App.tsx:75` passes `view.snapshot?.sessions ?? []` straight
 *  through, and `SessionGrid.tsx:47` maps over that array in place, with no `.sort` call
 *  anywhere in either file. Whatever order the reference shows is therefore whatever order the
 *  daemon's own snapshot delivers, which this repo cannot see (the daemon lives in
 *  `../car-thing/`, not vendored here). [orderSessionsForCockpit] is this slice's own ordering,
 *  built to the ruling's stated rule (attention first, then most-recent activity) since the
 *  reference has no ordering to literally copy. */

/** [CockpitSnapshot.attentionCount] IS `Snapshot.stats.attention` (protocol.ts:25, doc's Shapes
 *  section "Stats -- `{active, attention}`") -- the reference's own definition of "needs a
 *  human", a count rather than a richer blob per the doc's own warning. Falls back to counting
 *  `state == "attention"` sessions (`SessionSummary.state`, protocol.ts:8/14) when `stats` is
 *  absent from a malformed/partial snapshot, rather than reporting false for missing data. */
fun sessionsNeedAttention(snapshot: CockpitSnapshot): Boolean =
    snapshot.attentionCount?.let { it > 0 } ?: snapshot.sessions.any { it.state == "attention" }

/** Same rule as [sessionsNeedAttention], as a count rather than a boolean -- for the OVERVIEW
 *  surface's attention chip (PatchbayPresenter), which needs "how many" not just "any". Reads
 *  [CockpitSnapshot.attentionCount] first and falls back to counting `state == "attention"`
 *  sessions on exactly the same terms [sessionsNeedAttention] does; the two must never diverge on
 *  what "needs attention" means, only on boolean vs. count. */
fun sessionsAttentionCount(snapshot: CockpitSnapshot): Int =
    snapshot.attentionCount ?: snapshot.sessions.count { it.state == "attention" }

/** A row idle (not attention, busy or celebrate) for longer than this is clutter, not news. */
const val DORMANT_AFTER_MS = 2 * 60 * 60 * 1000L

/** Alpha of a dormant row. */
const val DORMANT_ALPHA = 0.45f

/** Idle and untouched for more than [DORMANT_AFTER_MS]. A null `lastActivityTs` is unknown, not
 *  old, so it is never dormant. */
fun isDormant(s: CockpitSessionSummary, nowMs: Long): Boolean {
    if (s.state == "attention" || s.state == "busy" || s.state == "celebrate") return false
    val ts = s.lastActivityTs ?: return false
    return nowMs - ts > DORMANT_AFTER_MS
}

/** Order of the cockpit list: attention rows first (most recent change first), then busy rows by
 *  `startedTs` ascending (a null falls back to `lastActivityTs`) so a working session keeps its
 *  place while its activity ticks, then everything else by `lastActivityTs` descending, and
 *  dormant rows ([isDormant]) last. A null timestamp sorts last in its group. The sort is stable,
 *  so ties keep the daemon's order. */
fun orderSessionsForCockpit(sessions: List<CockpitSessionSummary>, nowMs: Long): List<CockpitSessionSummary> {
    fun group(s: CockpitSessionSummary) = when {
        s.state == "attention" -> 0
        s.state == "busy" -> 1
        isDormant(s, nowMs) -> 3
        else -> 2
    }
    val byActivityDesc = compareByDescending<CockpitSessionSummary> { it.lastActivityTs ?: Long.MIN_VALUE }
    val busyByStart = compareBy<CockpitSessionSummary> { it.startedTs ?: it.lastActivityTs ?: Long.MAX_VALUE }
    return sessions.sortedWith { a, b ->
        val ga = group(a)
        val gb = group(b)
        when {
            ga != gb -> ga.compareTo(gb)
            ga == 1 -> busyByStart.compare(a, b)
            else -> byActivityDesc.compare(a, b)
        }
    }
}

/** Ported from `SessionGrid.tsx`'s exported `ago(ts, nowMs)`: `<60s -> "Ns ago"`,
 *  `<60m -> "Nm ago"`, else `"Nh ago"`. A null [tsMs] renders `"--"` -- the reference has no such
 *  case (its `ts` is a required number), but this parser's [CockpitSessionSummary.lastActivityTs]
 *  is nullable on the wire, so the view needs a degrade path the reference never had to define. */
fun cockpitAgeLabel(tsMs: Long?, nowMs: Long): String {
    if (tsMs == null) return "--"
    val s = ((nowMs - tsMs) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "${s}s ago"
        s < 3600 -> "${Math.round(s / 60.0)}m ago"
        else -> "${Math.round(s / 3600.0)}h ago"
    }
}
