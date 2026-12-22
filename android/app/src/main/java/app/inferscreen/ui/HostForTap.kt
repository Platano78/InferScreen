package app.inferscreen.ui

import app.inferscreen.model.FleetHost

/** Backlog idea 17 ("glance at 2 m, drill in at arm's length"): a tap on a strip must resolve
 *  against the CURRENT document, never a captured [FleetHost] -- [PatchbayPresenter.buildStrips]
 *  rebuilds every row on each render, so a tap listener that closed over a `FleetHost` instead of
 *  its id would still fire with data from a document the panel has already replaced (a real race
 *  on a panel that polls). The listener carries only [tappedId]; this function re-resolves it
 *  against whatever the presenter last rendered, at the moment the tap actually lands.
 *
 *  Returns `null`, never throws, if the id is no longer present -- the document refreshed between
 *  render and tap and that host dropped out (or never existed). The caller's job, not this
 *  function's: on `null`, show nothing rather than falling back to some other host, because a
 *  person tapped a *specific* thing and silently substituting a different one would be a lie. */
fun hostForTap(hosts: List<FleetHost>, tappedId: String): FleetHost? =
    hosts.firstOrNull { it.id == tappedId }

/** Presence-vs-touch arbitration (idea 17 amendment, device finding 2026-08-29):
 *  `MainActivity.onPresenceState` calls [PatchbayPresenter.showDetail] on every accepted camera
 *  frame while a person is present -- device-verified ~3x per 2 s probe, not once per state
 *  transition -- so without a gate a tapped host or an explicit dismissal would be stomped by
 *  the ranked host again within ~2 s. This is pure arbitration only: true means "let the
 *  incoming host render", never a rendering decision itself, and it lives alongside
 *  [hostForTap] because both are tap-time lookups feeding the same [PatchbayPresenter] flow.
 *
 *  - [userDismissed]: the user closed the overlay -- ignore EVERY incoming host (regardless of
 *    which one) until presence resets the flag on ABSENT via the public `hideDetail()`.
 *  - [pinnedHostId]: the user tapped a specific host -- ignore only a call for a DIFFERENT host;
 *    a presence call that happens to agree with the pinned host is allowed through (a harmless
 *    re-render, and it is how an unpinned tap-outside-a-row fallback keeps working unchanged). */
fun shouldShowDetail(incomingHostId: String, pinnedHostId: String?, userDismissed: Boolean): Boolean {
    if (userDismissed) return false
    if (pinnedHostId != null && pinnedHostId != incomingHostId) return false
    return true
}

/** Presence-ABSENT grace (device finding 2026-08-29): `MainActivity.onPresenceState` calls
 *  [PatchbayPresenter.hideDetail] on every accepted frame while ABSENT (~3x per 2 s probe), which
 *  was tearing a tap-opened detail down within ~1 s -- exactly the "camera can't see the person"
 *  case the design doc's tap fallback exists for (a dark room, someone standing still). A tap
 *  must survive ABSENT for [graceMs] before presence is allowed to reclaim the panel.
 *
 *  [pinnedAtMs] and [nowMs] are both caller-supplied monotonic elapsed-time readings (never
 *  wall-clock -- standing rule in this app, see `model.ElapsedClock`'s doc), which is what keeps
 *  this function pure and testable with plain [Long]s rather than needing a clock seam of its
 *  own. `null` means "no pin" -- there is nothing to protect, so ABSENT always wins. A negative
 *  delta (only possible from a caller passing `nowMs` before `pinnedAtMs`, never from a real
 *  monotonic clock) is coerced to zero rather than producing a negative-elapsed nonsense result
 *  -- still within grace, not a reason to hide. The boundary is EXCLUSIVE of the hide: exactly
 *  [graceMs] elapsed still counts as "within grace", one tick past it is "grace over" -- matching
 *  every other staleness-threshold comparison already in this package (`it > staleThresholdS` in
 *  [SeatPresenter]/[HostColumnBinder]/this file's own `thermalReading`), not a new convention. */
fun shouldHideOnAbsent(pinnedAtMs: Long?, nowMs: Long, graceMs: Long): Boolean {
    if (pinnedAtMs == null) return true
    val elapsedMs = (nowMs - pinnedAtMs).coerceAtLeast(0L)
    return elapsedMs > graceMs
}
