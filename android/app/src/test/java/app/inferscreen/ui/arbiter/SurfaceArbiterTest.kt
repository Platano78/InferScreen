package app.inferscreen.ui.arbiter

import org.junit.Assert.assertEquals
import org.junit.Test

private const val IDLE_MS = SurfaceArbiter.IDLE_MS
private const val ENTER = SurfaceArbiter.ART_LUMA_ENTER
private const val EXIT = SurfaceArbiter.ART_LUMA_EXIT

/** Builds an arbiter with every non-presence gate already satisfied (a proven-good fetch, no
 *  alarm, PTT inactive, a non-empty cache) so each test only has to vary the ONE input under
 *  test -- mirrors HostAttentionRankingTest's fixture-builder style. */
private fun eligibleArbiter(): SurfaceArbiter {
    val a = SurfaceArbiter()
    a.onFetchResult(true)
    a.onHostAlarm(false)
    a.onPtt(false)
    a.onCacheAvailable(true)
    return a
}

class SurfaceArbiterTest {

    @Test
    fun `no data at all -- OVERVIEW`() {
        val a = SurfaceArbiter()
        assertEquals(Surface.OVERVIEW, a.evaluate(0).surface)
    }

    @Test
    fun `presence PRESENT -- OVERVIEW regardless of every other input`() {
        val a = eligibleArbiter()
        a.onPresence(true, 0)
        a.onLuma(50.0)
        assertEquals(Surface.OVERVIEW, a.evaluate(IDLE_MS * 10).surface)
    }

    @Test
    fun `host alarm -- OVERVIEW even while otherwise fully eligible`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onHostAlarm(true)
        val decision = a.evaluate(IDLE_MS + 1000)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("alarm", decision.reason)
    }

    @Test
    fun `never fetched -- honesty law treats it the same as a fetch failure`() {
        val a = SurfaceArbiter()
        a.onHostAlarm(false)
        a.onPtt(false)
        a.onCacheAvailable(true)
        a.onPresence(false, 0)
        a.onLuma(50.0)
        val decision = a.evaluate(IDLE_MS + 1000)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("fetch_failure", decision.reason)
    }

    @Test
    fun `an explicit fetch failure -- OVERVIEW, honesty law`() {
        val a = eligibleArbiter()
        a.onFetchResult(false)
        a.onPresence(false, 0)
        a.onLuma(50.0)
        val decision = a.evaluate(IDLE_MS + 1000)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("fetch_failure", decision.reason)
    }

    @Test
    fun `PTT active -- OVERVIEW`() {
        val a = eligibleArbiter()
        a.onPtt(true)
        a.onPresence(false, 0)
        a.onLuma(50.0)
        val decision = a.evaluate(IDLE_MS + 1000)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("ptt", decision.reason)
    }

    @Test
    fun `empty cache -- ART never eligible`() {
        val a = eligibleArbiter()
        a.onCacheAvailable(false)
        a.onPresence(false, 0)
        a.onLuma(50.0)
        val decision = a.evaluate(IDLE_MS + 1000)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("cache_empty", decision.reason)
    }

    @Test
    fun `absence under IDLE_MS -- still OVERVIEW`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        val decision = a.evaluate(IDLE_MS - 1)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("idle", decision.reason)
    }

    @Test
    fun `absence at exactly IDLE_MS, room lit -- ART`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        val decision = a.evaluate(IDLE_MS)
        assertEquals(Surface.ART, decision.surface)
        assertEquals("idle", decision.reason)
    }

    @Test
    fun `repeated ABSENT readings do not restart the idle clock`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onPresence(false, IDLE_MS / 2)
        a.onPresence(false, IDLE_MS - 1)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
    }

    @Test
    fun `dark room below ART_LUMA_ENTER -- stays OVERVIEW even after the idle threshold`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(ENTER - 0.01)
        val decision = a.evaluate(IDLE_MS)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("dark", decision.reason)
    }

    @Test
    fun `luma exactly at ART_LUMA_ENTER -- ART (enter is inclusive)`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(ENTER)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
    }

    @Test
    fun `hysteresis -- once shown, ART survives a luma dip between EXIT and ENTER`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        // Dips below ENTER but stays above EXIT -- a fresh entry would be rejected at this luma,
        // but hysteresis means an ALREADY-shown frame does not drop out here.
        a.onLuma((ENTER + EXIT) / 2)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `hysteresis -- ART drops out once luma falls below ART_LUMA_EXIT`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onLuma(EXIT - 0.01)
        val decision = a.evaluate(IDLE_MS + 1000)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("dark", decision.reason)
    }

    @Test
    fun `luma exactly at ART_LUMA_EXIT -- still counts as lit, ART holds`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onLuma(EXIT)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `no luma reading ever -- OVERVIEW, absence of data is not permission`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        val decision = a.evaluate(IDLE_MS)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("dark", decision.reason)
    }

    @Test
    fun `a poke forces OVERVIEW immediately, even while ART-eligible`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPoke(IDLE_MS + 500)
        val decision = a.evaluate(IDLE_MS + 500)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("poke", decision.reason)
    }

    @Test
    fun `a poke restarts the idle window -- art does not bounce back on the very next tick`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPoke(IDLE_MS + 500)
        assertEquals(Surface.OVERVIEW, a.evaluate(IDLE_MS + 500).surface)
        // Presence is still absent and luma is still lit -- without the idle-window restart this
        // would immediately re-qualify for ART on the very next tick.
        assertEquals(Surface.OVERVIEW, a.evaluate(IDLE_MS + 1500).surface)
        // Only once a FULL new idle window has elapsed since the poke does ART return.
        assertEquals(Surface.ART, a.evaluate(IDLE_MS + 500 + IDLE_MS).surface)
    }

    @Test
    fun `presence returning after ART also resets the idle window on the next absence`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPresence(true, IDLE_MS + 1000)
        assertEquals(Surface.OVERVIEW, a.evaluate(IDLE_MS + 1000).surface)
        a.onPresence(false, IDLE_MS + 2000)
        assertEquals(Surface.OVERVIEW, a.evaluate(IDLE_MS + 2000 + IDLE_MS - 1).surface)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS + 2000 + IDLE_MS).surface)
    }

    @Test
    fun `shouldRescanArtCache -- true on tick 0, so a cold-start cache is not missed for a full cycle`() {
        assertEquals(true, shouldRescanArtCache(tickCount = 0, everyN = 60))
    }

    @Test
    fun `shouldRescanArtCache -- false on every tick in between`() {
        assertEquals(false, shouldRescanArtCache(tickCount = 1, everyN = 60))
        assertEquals(false, shouldRescanArtCache(tickCount = 59, everyN = 60))
    }

    @Test
    fun `shouldRescanArtCache -- true again exactly on the Nth tick`() {
        assertEquals(true, shouldRescanArtCache(tickCount = 60, everyN = 60))
    }

    @Test
    fun `shouldStopArtRotation -- false while failures remain below the cache size`() {
        assertEquals(false, shouldStopArtRotation(consecutiveFailures = 2, cacheSize = 3))
    }

    @Test
    fun `shouldStopArtRotation -- true once failures reach the cache size -- every file has failed once`() {
        assertEquals(true, shouldStopArtRotation(consecutiveFailures = 3, cacheSize = 3))
    }

    @Test
    fun `shouldStopArtRotation -- a single-file cache stops after its one failure`() {
        assertEquals(true, shouldStopArtRotation(consecutiveFailures = 1, cacheSize = 1))
    }

    @Test
    fun `shouldStopArtRotation -- a cache size of 0 never stops -- nothing to advance through`() {
        assertEquals(false, shouldStopArtRotation(consecutiveFailures = 0, cacheSize = 0))
        assertEquals(false, shouldStopArtRotation(consecutiveFailures = 5, cacheSize = 0))
    }

    // Idea 27, slice C: a pending ask outranks every rung above -- one test per existing rule,
    // each built to otherwise land squarely on that rule's OVERVIEW/ART outcome.

    @Test
    fun `pending ask -- ASK on a totally blank arbiter, outranking even no-data OVERVIEW`() {
        val a = SurfaceArbiter()
        a.onPendingAsk(true)
        val decision = a.evaluate(0)
        assertEquals(Surface.ASK, decision.surface)
        assertEquals("ask", decision.reason)
    }

    @Test
    fun `pending ask outranks presence PRESENT`() {
        val a = eligibleArbiter()
        a.onPresence(true, 0)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
    }

    @Test
    fun `pending ask outranks a host alarm`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onHostAlarm(true)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `pending ask outranks a fetch failure`() {
        val a = eligibleArbiter()
        a.onFetchResult(false)
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `pending ask outranks PTT`() {
        val a = eligibleArbiter()
        a.onPtt(true)
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `pending ask outranks an already-showing ART frame`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `pending ask outranks a poke -- a sleeve tap must never dismiss a live prompt`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPendingAsk(true)
        a.onPoke(IDLE_MS + 500)
        val decision = a.evaluate(IDLE_MS + 500)
        assertEquals(Surface.ASK, decision.surface)
        assertEquals("ask", decision.reason)
    }

    @Test
    fun `ASK clears only when the pending set empties, not on any other input change`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
        // Every other input churns underneath it -- none of this clears ASK.
        a.onPresence(true, 100)
        a.onHostAlarm(true)
        a.onPtt(true)
        a.onPoke(100)
        assertEquals(Surface.ASK, a.evaluate(200).surface)
        // Only onPendingAsk(false) clears it -- and normal rule evaluation resumes underneath
        // (presence PRESENT is still true here, so OVERVIEW, not a resumed ART).
        a.onPendingAsk(false)
        assertEquals(Surface.OVERVIEW, a.evaluate(300).surface)
    }

    @Test
    fun `ASK masks an in-progress art session -- resumes under EXIT, not a fresh ENTER check`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        // Reach ART legitimately.
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(IDLE_MS + 100).surface)
        // Luma drifts into the hysteresis band during the interlude -- below ENTER (15), still
        // above EXIT (8).
        a.onLuma(9.0)
        a.onPendingAsk(false)
        // A fresh entry would be rejected at luma 9 (below ENTER), but this is a resume of an
        // already-showing session, so EXIT is the gate that applies, not ENTER.
        assertEquals(Surface.ART, a.evaluate(IDLE_MS + 200).surface)
    }

    @Test
    fun `ASK masks an art session, but the EXIT threshold still bites during the interlude`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(IDLE_MS + 100).surface)
        // Below EXIT (8) this time -- the room genuinely went dark during the interlude.
        a.onLuma(7.0)
        a.onPendingAsk(false)
        val decision = a.evaluate(IDLE_MS + 200)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("dark", decision.reason)
    }

    @Test
    fun `an unconsumed poke during ASK still forces OVERVIEW once ASK clears`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onPendingAsk(true)
        a.onPoke(IDLE_MS + 500)
        assertEquals(Surface.ASK, a.evaluate(IDLE_MS + 500).surface)
        a.onPendingAsk(false)
        val decision = a.evaluate(IDLE_MS + 600)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("poke", decision.reason)
    }

    // Idea 27, slice D: COCKPIT (attention + manual swipe). Rule order (device-verified reorder,
    // 2026-08-29): ask > swipe > alarm > attention > poke > presence > fetch_failure > ptt >
    // cache > idle > dark. One test per rank relationship, plus toggle/expiry/independence.

    @Test
    fun `sessions attention -- COCKPIT on a totally blank arbiter`() {
        val a = SurfaceArbiter()
        a.onSessionsAttention(true)
        val decision = a.evaluate(0)
        assertEquals(Surface.COCKPIT, decision.surface)
        assertEquals("attention", decision.reason)
    }

    @Test
    fun `ask outranks sessions attention`() {
        val a = SurfaceArbiter()
        a.onSessionsAttention(true)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
    }

    @Test
    fun `a host alarm outranks sessions attention -- a broken host beats a bored session`() {
        val a = eligibleArbiter()
        a.onHostAlarm(true)
        a.onSessionsAttention(true)
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("alarm", decision.reason)
    }

    @Test
    fun `sessions attention outranks presence PRESENT`() {
        val a = eligibleArbiter()
        a.onPresence(true, 0)
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `sessions attention outranks a poke`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onSessionsAttention(true)
        a.onPoke(0)
        val decision = a.evaluate(0)
        assertEquals(Surface.COCKPIT, decision.surface)
        assertEquals("attention", decision.reason)
    }

    @Test
    fun `sessions attention outranks a fetch failure -- COCKPIT is not preempted by fetch_failure`() {
        val a = eligibleArbiter()
        a.onFetchResult(false)
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `sessions attention outranks PTT`() {
        val a = eligibleArbiter()
        a.onPtt(true)
        a.onPresence(false, 0)
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `sessions attention outranks an empty art cache`() {
        val a = eligibleArbiter()
        a.onCacheAvailable(false)
        a.onPresence(false, 0)
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `sessions attention outranks an already-showing ART frame`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `sessions attention leaving resumes normal rules -- no manual-flag disturbance`() {
        val a = eligibleArbiter()
        a.onPresence(true, 0)
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        a.onSessionsAttention(false)
        // Presence is PRESENT, manualCockpit was never touched by attention entering/leaving.
        assertEquals(Surface.OVERVIEW, a.evaluate(100).surface)
    }

    @Test
    fun `a backward swipe from HOME lands on COCKPIT (AGENTS) -- reason swipe`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.COCKPIT, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `a forward swipe from COCKPIT (the last stop) wraps back to overview`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        a.onSwipe(true, 0)
        // Manual flag off, normal rules resume: still well under IDLE_MS, so OVERVIEW/idle
        // rather than a resumed ART.
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("idle", decision.reason)
    }

    @Test
    fun `three forward swipes cycle OVERVIEW to DECK to COCKPIT and wrap back`() {
        // HOME / DECK / AGENTS (owner ruling 2026-12-18). VOICE is not a stop; see onOpenSurface.
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0)
        assertEquals(Surface.DECK, a.evaluate(0).surface)
        a.onSwipe(true, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        a.onSwipe(true, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("idle", decision.reason)
    }

    @Test
    fun `three backward swipes cycle OVERVIEW to COCKPIT to DECK and wrap back`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        a.onSwipe(false, 0)
        assertEquals(Surface.DECK, a.evaluate(0).surface)
        a.onSwipe(false, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("idle", decision.reason)
    }

    @Test
    fun `a backward swipe from overview wraps to COCKPIT directly -- right = previous`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.COCKPIT, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `forward then backward returns to the same stop -- swipes are not one-way`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0)
        assertEquals(Surface.DECK, a.evaluate(0).surface)
        a.onSwipe(true, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        a.onSwipe(false, 0)
        assertEquals(Surface.DECK, a.evaluate(0).surface)
    }

    @Test
    fun `manual swipe outranks presence PRESENT`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        a.onPresence(true, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `manual swipe outranks a poke`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        a.onPoke(0)
        val decision = a.evaluate(0)
        assertEquals(Surface.COCKPIT, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `manual swipe outranks a fetch failure`() {
        val a = eligibleArbiter()
        a.onFetchResult(false)
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `manual swipe outranks PTT`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onPtt(true)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `manual swipe outranks an empty art cache`() {
        val a = eligibleArbiter()
        a.onCacheAvailable(false)
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `manual swipe outranks an already-showing ART frame`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        assertEquals(Surface.ART, a.evaluate(IDLE_MS).surface)
        a.onSwipe(false, IDLE_MS + 1000)
        assertEquals(Surface.COCKPIT, a.evaluate(IDLE_MS + 1000).surface)
    }

    @Test
    fun `a manual swipe outranks a host alarm -- device-verified reorder 2026-08-29`() {
        // The original ask-alarm-COCKPIT order silently swallowed every swipe while a host was
        // down: the flag toggled but evaluate() kept returning OVERVIEW-alarm. A deliberate human
        // swipe now wins -- "I know the wall is red, show me the grid anyway".
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onHostAlarm(true)
        a.onSwipe(false, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.COCKPIT, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `swiping back off during a live alarm returns OVERVIEW-alarm, not idle`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onHostAlarm(true)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        // A reverse swipe back to overview -- the alarm underneath is still live, so normal
        // rules resume at the alarm rung, not a masked/forgotten one.
        a.onSwipe(true, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("alarm", decision.reason)
    }

    @Test
    fun `manual flag expiring by absence during a live alarm lands on OVERVIEW-alarm, not COCKPIT-attention`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onHostAlarm(true)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(IDLE_MS - 1).surface)
        // Continuous absence reaches IDLE_MS -- the manual flag clears, the alarm (still above
        // the AUTO half of COCKPIT) is what the ambient hierarchy resumes at underneath it.
        val decision = a.evaluate(IDLE_MS)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("alarm", decision.reason)
    }

    @Test
    fun `sessions attention still loses to a host alarm -- only the MANUAL half was reordered`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onHostAlarm(true)
        a.onSessionsAttention(true)
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("alarm", decision.reason)
    }

    @Test
    fun `ask outranks a manual swipe too`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
    }

    @Test
    fun `manual flag expires after continuous ABSENT for IDLE_MS -- drops back to the ambient hierarchy`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(IDLE_MS - 1).surface)
        // Continuous absence reaches IDLE_MS -- the manual flag itself clears, and normal rules
        // resume underneath: absence + lit room -> ART (idle dwell has also elapsed).
        val decision = a.evaluate(IDLE_MS)
        assertEquals(Surface.ART, decision.surface)
        assertEquals("idle", decision.reason)
    }

    @Test
    fun `manual flag does not expire while presence keeps interrupting the absence clock`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        a.onPresence(true, IDLE_MS / 2)
        a.onPresence(false, IDLE_MS)
        // Absence restarted at IDLE_MS -- only IDLE_MS/2 has elapsed since, well under the
        // expiry threshold, so the manual flag survives.
        assertEquals(Surface.COCKPIT, a.evaluate(IDLE_MS + IDLE_MS / 2).surface)
    }

    @Test
    fun `attention and manual flags are independent -- toggling one leaves the other alone`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(false, 0)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
        a.onSessionsAttention(false)
        // Manual flag alone still holds COCKPIT -- attention churning underneath never cleared it.
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    // Idea 27, slice I (owner ruling 2026-08-31): sessions-attention overrides a STALE manual
    // swipe, bounded by MANUAL_SWIPE_ATTENTION_SUPPRESS_MS -- see manualSwipeSuppressesAttention's
    // doc. Deliberately narrower than the 2026-08-29 alarm reorder above: attention's standing
    // moves relative to manualSurface only, never relative to hostAlarm (covered by the existing
    // "a host alarm outranks sessions attention" / "only the MANUAL half was reordered" tests).

    @Test
    fun `attention with no manual swipe -- COCKPIT`() {
        val a = eligibleArbiter()
        a.onSessionsAttention(true)
        assertEquals(Surface.COCKPIT, a.evaluate(0).surface)
    }

    @Test
    fun `attention immediately after a manual swipe -- the swiped surface wins first`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0) // -> DECK
        a.onSessionsAttention(true)
        // The owner's finger just landed on DECK -- attention must not yank it away instantly.
        val decision = a.evaluate(0)
        assertEquals(Surface.DECK, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `attention after the suppression window lapses -- COCKPIT reclaims the screen`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0) // -> DECK
        a.onSessionsAttention(true)
        assertEquals(Surface.DECK, a.evaluate(SurfaceArbiter.MANUAL_SWIPE_ATTENTION_SUPPRESS_MS - 1).surface)
        val decision = a.evaluate(SurfaceArbiter.MANUAL_SWIPE_ATTENTION_SUPPRESS_MS)
        assertEquals(Surface.COCKPIT, decision.surface)
        assertEquals("attention", decision.reason)
    }

    @Test
    fun `attention never outranks an armed voice latch, even past the suppression window`() {
        val a = armedArbiter()
        a.onSessionsAttention(true)
        assertEquals(Surface.VOICE, a.evaluate(SurfaceArbiter.MANUAL_SWIPE_ATTENTION_SUPPRESS_MS * 10).surface)
    }

    @Test
    fun `attention never outranks a pending ask, even past the suppression window`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0)
        a.onSessionsAttention(true)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(SurfaceArbiter.MANUAL_SWIPE_ATTENTION_SUPPRESS_MS * 10).surface)
    }

    // Slice 4: DECK is the one model page (it replaced MB and CONTROL). It has no AUTO half
    // (only sessionsAttention forces an auto COCKPIT), so these pin it through the manual/swipe
    // path only, the same cases the two old stops carried.

    @Test
    fun `swiping to DECK -- reason swipe`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.DECK, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `DECK outranks a host alarm too -- same manual-beats-alarm reasoning as COCKPIT`() {
        // The ask-alarm-manual order was found wrong by swiping the real wall with a standing
        // alarm live (device-verified 2026-08-29); DECK sits in the same rank position, so it
        // must not regress back underneath the alarm.
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onHostAlarm(true)
        a.onSwipe(true, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.DECK, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `ask outranks a swiped DECK surface`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
    }

    @Test
    fun `sessions attention never forces DECK -- attention has no manual-surface opinion`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onSwipe(true, 0)
        assertEquals(Surface.DECK, a.evaluate(0).surface)
        a.onSessionsAttention(true)
        // Still DECK -- sessionsAttention only ever resolves to Surface.COCKPIT, and it sits
        // below the still-active manual flag anyway.
        assertEquals(Surface.DECK, a.evaluate(0).surface)
    }

    @Test
    fun `DECK's manual flag expires after continuous ABSENT for IDLE_MS, same as COCKPIT's`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onSwipe(true, 0)
        assertEquals(Surface.DECK, a.evaluate(IDLE_MS - 1).surface)
        val decision = a.evaluate(IDLE_MS)
        assertEquals(Surface.ART, decision.surface)
        assertEquals("idle", decision.reason)
    }

    // VOICE left the swipe cycle (owner ruling 2026-12-18) and is entered with onOpenSurface, the
    // corner-hold's input. Everything else about it is unchanged, so these are the old swipe-to-
    // VOICE cases with the entry swapped.

    @Test
    fun `opening VOICE -- reason swipe, the manual-surface rung`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onOpenSurface(Surface.VOICE, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.VOICE, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `VOICE outranks a host alarm too -- reaching voice must not need a quiet fleet`() {
        // With voice no longer a footer band riding under every presenter, an alarm that
        // swallowed the entry would mean a red wall could not be TALKED to.
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onHostAlarm(true)
        a.onOpenSurface(Surface.VOICE, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.VOICE, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `ask outranks an opened VOICE surface`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onOpenSurface(Surface.VOICE, 0)
        a.onPendingAsk(true)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
    }

    @Test
    fun `sessions attention never forces VOICE -- attention has no manual-surface opinion`() {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onOpenSurface(Surface.VOICE, 0)
        assertEquals(Surface.VOICE, a.evaluate(0).surface)
        a.onSessionsAttention(true)
        assertEquals(Surface.VOICE, a.evaluate(0).surface)
    }

    @Test
    fun `VOICE's manual flag expires after continuous ABSENT for IDLE_MS, same as the others`() {
        // The expiry is what makes MainActivity's disarm-on-leaving-VOICE reachable without a
        // human: an empty room eventually drops the panel off the instrument, which kills ARM.
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onLuma(50.0)
        a.onOpenSurface(Surface.VOICE, 0)
        assertEquals(Surface.VOICE, a.evaluate(IDLE_MS - 1).surface)
        val decision = a.evaluate(IDLE_MS)
        assertEquals(Surface.ART, decision.surface)
        assertEquals("idle", decision.reason)
    }

    // ---- owner ruling 2026-08-30: an ARMED voice session outranks the arbiter ----------------
    // "if you can make it work with Arm better." The defect: any surface change away from VOICE
    // disarms (MainActivity, deliberately -- ARM is foreground-only), so anything the arbiter
    // decided on its own killed a live turn mid-sentence. Everything below fixes WHO may move the
    // surface, never whether leaving disarms.

    /** Armed on the voice surface, exactly as the real app reaches it: the only way to touch the
     *  ARM switch is to have opened VOICE first (the corner hold, [SurfaceArbiter.onOpenSurface]). */
    private fun armedArbiter(): SurfaceArbiter {
        val a = eligibleArbiter()
        a.onPresence(false, 0)
        a.onOpenSurface(Surface.VOICE, 0)
        check(a.evaluate(0).surface == Surface.VOICE)
        a.onVoiceArmed(true)
        return a
    }

    @Test
    fun `armed -- an ask no longer takes the screen mid-turn, it waits`() {
        // The substantive rung change: ASK was checked before EVERYTHING, so a permission arriving
        // during a hands-free turn killed the mic. It is deferred, not lost -- pendingAsk is
        // sticky, so it lands the instant the latch drops (asserted below).
        val a = armedArbiter()
        a.onPendingAsk(true)
        val decision = a.evaluate(0)
        assertEquals(Surface.VOICE, decision.surface)
        assertEquals("armed", decision.reason)
        a.onVoiceArmed(false)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
    }

    @Test
    fun `armed -- presence, alarm and attention cannot move the surface`() {
        val a = armedArbiter()
        a.onPresence(true, 0)
        a.onHostAlarm(true)
        a.onSessionsAttention(true)
        a.onPoke(0)
        assertEquals(Surface.VOICE, a.evaluate(0).surface)
        assertEquals("armed", a.evaluate(0).reason)
    }

    @Test
    fun `armed -- the manual flag does not expire out from under a live latch`() {
        // Arming SUSPENDS the presence probe, so `present` freezes at its last reading and the
        // absence clock keeps running under a conversation. Without the armed guard this expired
        // to ART at IDLE_MS -- the session dying silently, ten minutes in, for no reason at all.
        val a = armedArbiter()
        a.onLuma(50.0)
        assertEquals(Surface.VOICE, a.evaluate(IDLE_MS * 3).surface)
        // The guard DEFERS that expiry, it does not cancel it: the moment the latch drops, the
        // ordinary absence rule applies to the very same clock and an empty room reclaims the
        // panel. An armed latch buys the session, not an indefinite pin.
        a.onVoiceArmed(false)
        val decision = a.evaluate(IDLE_MS * 3)
        assertEquals(Surface.ART, decision.surface)
        assertEquals("idle", decision.reason)
    }

    @Test
    fun `disarming inside the absence window leaves the panel on the instrument`() {
        // Throwing the switch OFF is not walking away: what you were looking at is still what you
        // are looking at, held now by the ordinary manual flag rather than the pin.
        val a = armedArbiter()
        a.onLuma(50.0)
        assertEquals(Surface.VOICE, a.evaluate(IDLE_MS / 2).surface)
        a.onVoiceArmed(false)
        val decision = a.evaluate(IDLE_MS / 2)
        assertEquals(Surface.VOICE, decision.surface)
        assertEquals("swipe", decision.reason)
    }

    @Test
    fun `armed -- a MANUAL swipe away still leaves, which is what disarms`() {
        // MainActivity disarms on exactly this condition (`decision.surface != Surface.VOICE`), so
        // asserting the surface moved IS asserting the mic gets killed. The owner has to be able
        // to walk away from an open mic; what must not happen is the panel deciding to. VOICE is
        // off the cycle now, so a swipe in EITHER direction lands on OVERVIEW (HOME).
        val a = armedArbiter()
        a.onSwipe(false, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("idle", decision.reason)
        // Still gone on the next tick -- the pin released with the swipe, it did not just yield
        // for one evaluate.
        assertEquals(Surface.OVERVIEW, a.evaluate(1000).surface)
    }

    @Test
    fun `armed -- a forward swipe leaves too, and lands on OVERVIEW`() {
        val a = armedArbiter()
        a.onSwipe(true, 0)
        assertEquals(Surface.OVERVIEW, a.evaluate(0).surface)
    }

    @Test
    fun `armed -- swipeTarget reads OVERVIEW in both directions, from what is on screen`() {
        val a = armedArbiter()
        assertEquals(Surface.OVERVIEW, a.swipeTarget(true))
        assertEquals(Surface.OVERVIEW, a.swipeTarget(false))
    }

    @Test
    fun `armed -- a swipe that lands back on OVERVIEW leaves too`() {
        val a = armedArbiter()
        a.onSwipe(true, 0) // VOICE wraps to the cycle's resting position
        assertEquals(Surface.OVERVIEW, a.evaluate(0).surface)
    }

    @Test
    fun `not armed -- every rung behaves exactly as before`() {
        // The pin defaults off and stays off: an arbiter that was never told about ARM must be
        // indistinguishable from the one that shipped before this ruling.
        val a = eligibleArbiter()
        a.onPresence(true, 0)
        assertEquals("presence", a.evaluate(0).reason)
        a.onHostAlarm(true)
        assertEquals("alarm", a.evaluate(0).reason)
        a.onPendingAsk(true)
        assertEquals("ask", a.evaluate(0).reason)
        // And an explicit false is the same as never having been armed.
        a.onVoiceArmed(false)
        assertEquals(Surface.ASK, a.evaluate(0).surface)
    }

    @Test
    fun `a fault dropping the latch releases the pin -- a dead channel does not hold the screen`() {
        val a = armedArbiter()
        a.onHostAlarm(true)
        assertEquals(Surface.VOICE, a.evaluate(0).surface)
        a.onVoiceArmed(false) // ArmLatch disarms itself on PttState.ERROR
        // Still on the instrument -- the SWIPE put it there and the fault did not undo that -- but
        // held by the ordinary manual flag now, so the standing alarm reclaims the screen the
        // moment anyone swipes off, instead of being outranked forever by a dead latch.
        val afterFault = a.evaluate(0)
        assertEquals(Surface.VOICE, afterFault.surface)
        assertEquals("swipe", afterFault.reason)
        a.onSwipe(true, 0)
        val decision = a.evaluate(0)
        assertEquals(Surface.OVERVIEW, decision.surface)
        assertEquals("alarm", decision.reason)
    }
}
