package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitPermissionAsk

/** FIFO queue of pending permission asks -- one card shown at a time, oldest first (idea 27,
 *  slice C's queue discipline). Pure Kotlin, no Android imports. [add] is idempotent per
 *  `requestId`: the daemon isn't expected to repeat a live ask, but a duplicate frame must never
 *  double-count [size] or requeue behind itself. [remove] takes an id from anywhere in the
 *  queue, not just the head -- MainActivity calls it from `onPermissionResolved`, and a resolved
 *  ask may not be the one currently shown (someone answered it elsewhere: another client, or the
 *  terminal directly). */
class AskQueue {
    private val asks = mutableListOf<CockpitPermissionAsk>()

    val current: CockpitPermissionAsk? get() = asks.firstOrNull()
    val size: Int get() = asks.size

    /** Idea 27 slice G4: `SessionDetail.tsx`'s `liveAsk` prop -- the ask currently in the queue
     *  for [sessionId], if any (not necessarily the head/currently-shown one). */
    fun forSession(sessionId: String): CockpitPermissionAsk? = asks.firstOrNull { it.sessionId == sessionId }

    fun add(ask: CockpitPermissionAsk) {
        if (asks.any { it.requestId == ask.requestId }) return
        asks.add(ask)
    }

    /** Null (no removal) if [requestId] isn't in the queue at all -- e.g. a resolved event for
     *  an ask this panel never saw. Otherwise true if it was the head (the card actually on
     *  screen) and false if it was queued-but-not-shown ("someone answered it elsewhere" -- the
     *  distinction callers use for `reason=resolved` vs `reason=answered_elsewhere` logging). */
    fun remove(requestId: String): Boolean? {
        if (asks.none { it.requestId == requestId }) return null
        val wasHead = current?.requestId == requestId
        asks.removeAll { it.requestId == requestId }
        return wasHead
    }
}
