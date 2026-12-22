package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitSessionSummary

/** Idea 27 slice G3: `claude.permission.request` carries `sessionId` only (no name field --
 *  protocol-honest, noted in the idea-27 backlog record as "cosmetic upgrade possible later via
 *  the sessions snapshot join"). The panel already holds the sessions snapshot
 *  ([app.inferscreen.ui.cockpit.CockpitSurfaceView.showSessions]'s own list) --
 *  joining them here is that upgrade. Pure, so the join is testable without a live ask or a
 *  socket. Falls back to the bare id when the snapshot has no match at all -- an ask can arrive
 *  before the first `claude.sessions.update` push (a real ordering, not a bug: the daemon does
 *  not guarantee sessions-before-asks), so "no name yet" must render something, never crash or
 *  blank. */
fun resolveAskSessionLabel(sessionId: String?, sessions: List<CockpitSessionSummary>): String {
    if (sessionId == null) return ""
    val name = sessions.firstOrNull { it.id == sessionId }?.name
    return if (!name.isNullOrBlank()) name else sessionId
}
