package app.inferscreen.ui.arbiter

/** Pure cadence check for MainActivity's art-cache rescan (idea 22): true once every [everyN]
 *  ticks, including tick 0 -- so a cache already populated at cold start is picked up on the
 *  very first tick rather than waiting a full cycle. Pulled out of MainActivity (which has no
 *  JVM test path, see the class doc's device-verification note) purely so this one piece of
 *  arithmetic is unit-testable; it carries no other arbiter meaning. */
fun shouldRescanArtCache(tickCount: Int, everyN: Int): Boolean = tickCount % everyN == 0

/** Pure bound-check for [ArtFrameView]'s corrupt-cache skip loop: once [consecutiveFailures]
 *  decode failures in a row reach [cacheSize], every file in the cache has failed at least once
 *  without a single success in between -- true means stop advancing rather than spin forever
 *  bouncing between the main thread and the decode executor. [cacheSize] of 0 never stops (there
 *  is nothing to advance through -- [ArtFrameView]'s own empty-cache check already short-circuits
 *  before this is ever reached; this is just defensive against a 0 denominator). Pulled out for
 *  the same reason as [shouldRescanArtCache]: [ArtFrameView] has no JVM test path. */
fun shouldStopArtRotation(consecutiveFailures: Int, cacheSize: Int): Boolean =
    cacheSize > 0 && consecutiveFailures >= cacheSize

/** What the panel is currently showing. [ART], [ASK], [COCKPIT] and [DECK] are the modes shipped
 *  so far; every other mode 19-26 in the backlog's attention hierarchy will need its own case
 *  here, never its own parallel takeover mechanism (owner ruling, tablet-half backlog: "the
 *  first slice of this family is the surface arbiter").
 *
 *  [DECK] is the one model page for both machines (owner ruling 2026-12-18); it replaced the
 *  separate MB (seats) and CONTROL (router) stops. A manual-swipe surface with no auto half.
 *
 *  [VOICE] is the Patchbay voice instrument (owner ruling 2026-08-30, voice port: "voice replaces
 *  it all"). Since 2026-12-18 it is NOT a swipe stop: it is entered by holding the bottom-right
 *  corner of HOME ([SurfaceArbiter.onOpenSurface]) and left by a swipe in either direction, which
 *  lands on HOME. Same manual-only behaviour as [DECK]. */
enum class Surface { OVERVIEW, ART, ASK, COCKPIT, DECK, VOICE }

/** The ONE explicit "who has the screen" decision, promoted out of MainActivity per the owner's
 *  tablet-half ruling. Pure Kotlin, zero Android imports, every clock reading passed in as
 *  elapsedMs (house style -- mirrors [app.inferscreen.ui.identity.IdentityTrigger]) so
 *  this is fully JVM-testable with no fakes beyond a Long.
 *
 *  Scope: the SETUP screen is OUTSIDE this arbiter -- setup is a config precondition (no base
 *  URL yet), never a state this hierarchy competes over. MainActivity consults [evaluate] only
 *  while the dashboard is already showing.
 *
 *  The hierarchy (owner ruling, tablet-half backlog): alarm > walk-up detail > identity view >
 *  ... > fleet overview > art frame (idle). This class owns only the OVERVIEW/ART boundary at
 *  the bottom of that list -- walk-up detail and identity view are presenter-internal today
 *  (Presenter.showDetail / IdentityController) and are out of this slice's scope. Idea 27 adds
 *  [Surface.ASK] ABOVE this entire hierarchy -- see [onPendingAsk]: a pending Claude permission
 *  is the generalized alarm, so it is checked first in [evaluate], before even the poke this
 *  method would otherwise consume.
 *
 *  Caller contract: feed every input as it changes via the `on*` setters, then call [evaluate]
 *  once per tick (MainActivity's existing 1s tickRunnable -- no new timer). [evaluate] is a pure
 *  function of the accumulated inputs plus the elapsedMs passed to it; calling it repeatedly with
 *  the same inputs and a growing elapsedMs is how the idle dwell and luma hysteresis progress.
 *
 *  Rule ordering (first match wins): [Surface.ASK] first (see [onPendingAsk]), then whichever of
 *  [Surface.COCKPIT]/[Surface.DECK]/[Surface.VOICE] the panel was manually put on
 *  ([manualSurface], set by [onSwipe] or [onOpenSurface]) -- UNLESS [manualSwipeSuppressesAttention] says that swipe
 *  is stale, in which case the AUTO half of [Surface.COCKPIT] ([onSessionsAttention]) claims the
 *  screen instead (see that method's doc) -- then a host alarm, then the AUTO half of
 *  [Surface.COCKPIT] again for the case no swipe is active at all -- THEN the rest of the
 *  original hierarchy exactly as it was: a poke, presence PRESENT (or no presence reading yet --
 *  absence of data is not permission), anything short of a proven-good fetch (honesty law: art
 *  must never sit over a broken poll, so "never fetched" is treated the same as "fetch failed" --
 *  note this means a fetch failure does NOT preempt a manual COCKPIT/DECK/VOICE, which sits
 *  above it), PTT active, an empty art cache. Only once all of those clear does the idle dwell
 *  ([IDLE_MS] of continuous absence) and the dark-room luma gate decide.
 *
 *  ⚠ **A manual swipe outranks the host alarm; a STALE manual swipe no longer outranks
 *  attention, but a host alarm still does** (device-verified 2026-08-29: with a standing alarm
 *  live on the real fleet, the original ask>alarm>COCKPIT order silently swallowed every swipe --
 *  the flag toggled, [evaluate] kept returning OVERVIEW/alarm, and the owner had no way to reach
 *  the grid while any host was down, which on this fleet is often). A deliberate human swipe
 *  means "I know the wall is red, show me the grid anyway" -- the same bounded-pin philosophy
 *  idea 17's tap-survives-ABSENT grace already uses -- and it stays safe because [manualSurface]
 *  is itself bounded (a swipe back to overview, or continuous ABSENT for [IDLE_MS], see
 *  [onSwipe]/[expireManualSurfaceIfAbsent]), so an alarm can never be masked indefinitely, only
 *  for as long as someone is actually there and chose to look away from it. Owner ruling
 *  2026-08-31: attention gets the SAME bounded override OVER A MANUAL SWIPE SPECIFICALLY
 *  ([manualSwipeSuppressesAttention]'s doc has the precedent and the bound) -- a long-parked
 *  swipe must not mask a session needing a human forever, any more than it should mask an alarm.
 *  This is deliberately narrower than the alarm reorder, though: it changes attention's standing
 *  relative to [manualSurface] only, never relative to [hostAlarm] -- "a broken host beats a
 *  bored session" (see [onSessionsAttention]'s own doc) is a separate ratified rule and stays
 *  exactly as it was, alarm still outranking attention whenever nobody has swiped anywhere.
 *
 *  Idea 27, slice E: swipe is a directional cycle -- [manualSurface] generalizes what was a plain
 *  boolean (`manualCockpit`) in slice D to a nullable [Surface] (null = overview, the cycle's
 *  resting position). [onSwipe]'s `forward` parameter walks that fixed list one step in either
 *  direction; nothing about ASK/alarm/attention/the ambient rungs below changed rank.
 *
 *  Three pages (owner ruling 2026-12-18): the cycle is OVERVIEW (HOME) ⇄ DECK ⇄ COCKPIT (AGENTS)
 *  ⇄ (wrapping) OVERVIEW. [Surface.DECK] behaves as every manual-swipe surface does in
 *  [evaluate]: no auto half, same rank position (a swipe to it outranks the host alarm, per the
 *  device-verified 2026-08-29 reorder noted above). [Surface.VOICE] left the cycle: [onOpenSurface]
 *  puts the panel on it, and a swipe off it lands on OVERVIEW in either direction (see [onSwipe]).
 *  Note [onPtt]'s own KDoc: the `ptt` rung is shadowed by that change.
 *
 *  ⚠ **An ARMED voice latch outranks everything, ASK included** (owner ruling 2026-08-30: "if you
 *  can make it work with Arm better"). See [onVoiceArmed]. Same shape as the swipe/tap precedent
 *  above -- a deliberate human action outranks automatic ranking -- taken one rung further,
 *  because ARM is a live open mic and any surface change away from [Surface.VOICE] kills it
 *  mid-sentence (MainActivity disarms on every departure, by design). The latch is bounded by the
 *  switch, by a fault, by a swipe and by onStop, so nothing can be masked indefinitely.
 *
 *  Dark-room gate: measured on this device, the panel's own glow in a dark room feeds the
 *  presence detector's self-trigger loop -- a wall that glows art at 3am is a design problem, so
 *  ART requires the room to already be lit ([ART_LUMA_ENTER]) and drops back out on a lower
 *  threshold ([ART_LUMA_EXIT]) once shown. The gap between the two is hysteresis, not slop: a
 *  luma value oscillating right at one fixed threshold (a light flicker, a passing cloud) must
 *  not flap the surface back and forth every tick. */
class SurfaceArbiter {
    private var present: Boolean? = null
    private var absentSinceMs: Long? = null
    private var meanLuma: Double? = null
    private var fetchSuccess: Boolean? = null
    private var hostAlarm: Boolean = false
    private var pttActive: Boolean = false
    private var cacheAvailable: Boolean = false
    private var pendingPoke = false
    private var artShowing = false
    private var pendingAsk = false
    private var sessionsAttention = false
    private var voiceArmed = false

    /** Idea 27, slice E: null = overview (the cycle's resting position), else the surface a
     *  swipe last landed the panel on. Generalizes slice D's `manualCockpit: Boolean`. */
    private var manualSurface: Surface? = null

    /** elapsedMs of the swipe that last set [manualSurface], or null if it is still the resting
     *  null/overview stop. Feeds [manualSwipeSuppressesAttention]'s bounded window -- see that
     *  method's doc. */
    private var manualSurfaceSetAtMs: Long? = null

    /** Debug hold (adb-only, see MainActivity's DEBUG receiver): the surface a verifier asked to keep
     *  on screen and the elapsedMs at which that request lapses. Null whenever no hold is active.
     *  A pure input like every other one here; it outranks EVERY automatic rung in [evaluate]
     *  (attention, alarm, ask, idle, ART) because its whole purpose is to keep an otherwise
     *  unreachable surface watchable. Bounded by [onDebugHold]'s expiry, by [onSwipe] and by
     *  [onDebugRelease], so it can never mask anything for good. */
    private var debugHoldSurface: Surface? = null
    private var debugHoldUntilMs: Long = 0L

    /** DECK and COCKPIT both need the cockpit URL, so they are swipe stops only while one is configured
     *  (default true: the full cycle, as before). With none the cycle is HOME alone: a swipe stays on HOME,
     *  [onOpenSurface] refuses both pages, and a manual or held DECK/COCKPIT falls back to HOME at once.
     *  Pure input; the caller reads the setting. See [swipeOrder] for the order the wayfinding label numbers. */
    private var cockpitConfigured = true

    fun setCockpitConfigured(configured: Boolean) {
        cockpitConfigured = configured
        if (configured) return
        if (manualSurface == Surface.DECK || manualSurface == Surface.COCKPIT) manualSurface = null
        if (debugHoldSurface == Surface.DECK || debugHoldSurface == Surface.COCKPIT) debugHoldSurface = null
    }

    /** Start (or replace) a debug hold on [surface] for [holdMs] from [elapsedMs]. */
    fun onDebugHold(surface: Surface, holdMs: Long, elapsedMs: Long) {
        debugHoldSurface = surface
        debugHoldUntilMs = elapsedMs + holdMs
    }

    /** End any debug hold now. */
    fun onDebugRelease() {
        debugHoldSurface = null
    }

    /** Milliseconds left on the debug hold, or null when none is active at [elapsedMs]. */
    fun debugHoldRemainingMs(elapsedMs: Long): Long? {
        if (debugHoldSurface == null) return null
        val left = debugHoldUntilMs - elapsedMs
        return if (left > 0) left else null
    }

    /** The stop a swipe starts from: the held surface while a hold is active (so a swipe off a
     *  held surface moves one step from WHAT IS ON SCREEN), else VOICE while the ARM latch pins
     *  it, else [manualSurface]. OVERVIEW is spelled null in the cycle. */
    private fun swipeBase(elapsedMs: Long?): Surface? {
        val held = debugHoldSurface
        val active = held != null && (elapsedMs == null || debugHoldUntilMs > elapsedMs)
        if (active) return held.takeIf { it != Surface.OVERVIEW }
        return if (voiceArmed) Surface.VOICE else manualSurface
    }

    /** One swipe step from [base]. A base that is not a stop of the cycle (VOICE, or a held ART /
     *  ASK) has no neighbours: `indexOf` would be -1 and walk to a wrong stop, so a swipe off it
     *  in either direction lands on OVERVIEW (null). */
    private fun stepFrom(base: Surface?, forward: Boolean): Surface? {
        val cycle = if (cockpitConfigured) MANUAL_SURFACE_CYCLE else HOME_ONLY_CYCLE
        val index = cycle.indexOf(base)
        if (index < 0) return null
        val delta = if (forward) 1 else -1
        return cycle[(index + delta + cycle.size) % cycle.size]
    }

    /** [isPresent] == false starts (or continues) the idle dwell clock at the moment it FIRST
     *  turns false -- a repeated ABSENT reading (this adapter emits one per accepted camera
     *  frame, not just on transitions) must never restart the clock, or continuous absence could
     *  never accumulate past a few hundred ms. */
    fun onPresence(isPresent: Boolean, elapsedMs: Long) {
        val wasAbsent = present == false
        present = isPresent
        absentSinceMs = when {
            isPresent -> null
            wasAbsent -> absentSinceMs // already counting -- leave the start time alone
            else -> elapsedMs // first ABSENT reading (or the very first reading of any kind)
        }
    }

    fun onLuma(value: Double) {
        meanLuma = value
    }

    /** [success] == false covers an explicit [app.inferscreen.net.FetchResult.Failure];
     *  "never fetched yet" is represented by simply never calling this, which [evaluate] already
     *  treats as equivalent to failure (see the class doc's honesty-law note). */
    fun onFetchResult(success: Boolean) {
        fetchSuccess = success
    }

    fun onHostAlarm(alarm: Boolean) {
        hostAlarm = alarm
    }

    /** Voice activity. Since the voice port this is SHADOWED in practice: talking requires the
     *  [Surface.VOICE] surface to be showing, and a manual stop outranks every rung below it
     *  including this one, so [evaluate] settles on "swipe" before it ever reaches "ptt". Kept
     *  rather than deleted because it states a rule that is still true (a live turn is not an
     *  idle panel) and would have to be re-derived the moment voice is reachable from anywhere
     *  else; it is not reached today, and that is a property of the surfaces, not of this input. */
    fun onPtt(active: Boolean) {
        pttActive = active
    }

    /** Voice port (owner ruling 2026-08-30): true while the ARM throw switch is latched, i.e. the
     *  mic is open and a hands-free turn can start at any moment. While this is true [evaluate]
     *  returns [Surface.VOICE] unconditionally -- the arbiter may not move the surface for the
     *  owner, because every departure from VOICE disarms (MainActivity's own rule, and the honest
     *  one: there is no service to hand a mic to), so an automatic surface change is an armed
     *  session dying silently mid-sentence. That was the defect: arm, walk up, and something the
     *  panel decided on its own takes the screen.
     *
     *  This is not a mute button for the hierarchy. It sits ABOVE [onPendingAsk] on purpose --
     *  an ask is sticky (it clears only when actually answered or expired, see that method), so a
     *  permission arriving mid-turn is DEFERRED, not lost: it takes the screen the instant the
     *  latch drops. Deferring it costs at most the length of one voice session, which is the
     *  owner's own attention on the panel; stealing it costs the session.
     *
     *  A MANUAL swipe still leaves, and still disarms -- see [onSwipe], which releases this pin
     *  itself so the swipe can land. Losing the mic because you chose to walk away from it is the
     *  switch being honest; losing it because the panel decided to is the bug. */
    fun onVoiceArmed(armed: Boolean) {
        voiceArmed = armed
    }

    fun onCacheAvailable(available: Boolean) {
        cacheAvailable = available
    }

    /** Idea 27 (cockpit): true whenever the panel's [app.inferscreen.ui.cockpit.AskQueue]
     *  is non-empty -- a pending permission is the generalized alarm, and outranks every other
     *  rung in [evaluate], poke included. The ONLY way ASK clears is this being called with
     *  false once the pending set actually empties (resolved, answered, or timed out) -- a poke
     *  or any other input must never dismiss it: hiding a live permission prompt is not
     *  answering it, and an invisible one is how it times out unseen.
     *
     *  Ruling (adversarial pass): an ask MASKS an in-progress art session rather than ending it
     *  -- [artShowing] is left untouched while ASK is returned, so once [onPendingAsk] goes false
     *  again a session that was already showing resumes under [ART_LUMA_EXIT], not a fresh
     *  [ART_LUMA_ENTER] re-check, even if luma drifted into the hysteresis band during the
     *  interlude. Deliberate, not a gap: it's the same continuity the hysteresis gate already
     *  gives a luma dip mid-session with no ask involved at all -- ASK isn't a special case of
     *  that rule, it's just another thing happening while it applies. */
    fun onPendingAsk(pending: Boolean) {
        pendingAsk = pending
    }

    /** Idea 27, slice D: true whenever the cockpit snapshot's own attention semantics
     *  ([app.inferscreen.ui.cockpit.sessionsNeedAttention]) say at least one session
     *  needs a human -- outranks everything below the host alarm, including presence and
     *  [manualSurface]. Entering or leaving this state never touches [manualSurface]: the two
     *  are independent inputs, per the owner ruling ("attention/manual independence"). */
    fun onSessionsAttention(needsHuman: Boolean) {
        sessionsAttention = needsHuman
    }

    /** Idea 27, slice E: a horizontal fling walks the fixed 3-stop cycle
     *  `null(overview) -> DECK -> COCKPIT -> null(overview) -> ...` one step -- [forward] true
     *  walks it in that listed order, false the reverse. A swipe back to the null/overview stop
     *  is how a person explicitly leaves the manual surfaces (the other way being the absence
     *  expiry below). From [Surface.VOICE], which is not a stop, either direction lands on
     *  overview. Restarts the absence clock when currently absent, exactly like [onPoke] --
     *  a swipe is a physical touch, so treating the room as freshly occupied at this instant is
     *  the same reasoning [onPoke]'s own KDoc gives; without it, a swipe arriving after the idle
     *  dwell had already elapsed (e.g. ART is already showing) would expire on its very first
     *  [evaluate] instead of holding for a full [IDLE_MS] window. */
    fun onSwipe(forward: Boolean, elapsedMs: Long) {
        land(stepFrom(swipeBase(elapsedMs), forward), elapsedMs)
    }

    /** Puts the panel on [surface] the way a swipe does (same debug-hold end, same absence clock,
     *  same ARM-pin release), without walking the cycle. This is how VOICE is entered now that it
     *  is not a stop: the HOME corner hold calls it. Only the manual surfaces are accepted
     *  (OVERVIEW, COCKPIT, DECK, VOICE); [Surface.ART] and [Surface.ASK] are the arbiter's own
     *  decisions and are ignored here. */
    fun onOpenSurface(surface: Surface, elapsedMs: Long) {
        if (surface == Surface.ART || surface == Surface.ASK) return
        if (!cockpitConfigured && (surface == Surface.DECK || surface == Surface.COCKPIT)) return
        land(surface.takeIf { it != Surface.OVERVIEW }, elapsedMs)
    }

    private fun land(target: Surface?, elapsedMs: Long) {
        debugHoldSurface = null // a user swipe ends a debug hold
        manualSurface = target
        manualSurfaceSetAtMs = elapsedMs
        if (present == false) absentSinceMs = elapsedMs
        // Owner ruling 2026-08-30: a deliberate swipe outranks the ARM pin ([onVoiceArmed]), or
        // there would be no way off the voice surface while latched. Releasing the pin HERE is
        // what lets the swipe land; the actual kill stays the caller's (MainActivity disarms on
        // every surface change away from VOICE, and calls back in with false, which this has
        // already anticipated). The arbiter never disarms anything -- it only stops claiming the
        // screen on the latch's behalf.
        voiceArmed = false
    }

    /** Where a swipe in this direction WOULD land, without changing any state. Same rule as [onSwipe]. */
    fun swipeTarget(forward: Boolean): Surface = stepFrom(swipeBase(null), forward) ?: Surface.OVERVIEW

    /** A poke forces OVERVIEW on the very next [evaluate] call AND restarts the idle dwell (if
     *  currently absent) so art doesn't bounce right back on the following tick just because
     *  [IDLE_MS] had already elapsed once before the poke. */
    fun onPoke(elapsedMs: Long) {
        pendingPoke = true
        if (present == false) absentSinceMs = elapsedMs
    }

    /** [reason] is always one of: armed, ask, alarm, attention, swipe, poke, presence, fetch_failure,
     *  ptt, cache_empty, idle, dark -- the exact vocabulary MainActivity's
     *  `surface from=X to=Y reason=<...>` log line uses. A caller only needs to log when
     *  [surface] actually differs from what was previously shown; [reason] on an unchanged
     *  decision is still valid but not itself log-worthy. */
    data class Decision(val surface: Surface, val reason: String)

    /** Idea 27, slice D/E: [manualSurface] self-clears (back to null/overview) once the room has
     *  been continuously ABSENT for [IDLE_MS], reusing [absentSinceMs] -- the same clock the
     *  idle-art dwell already tracks, never a second one. A flag that outlived an empty room
     *  would leave the panel permanently pinned to a mode nobody is there to look at. */
    private fun expireManualSurfaceIfAbsent(elapsedMs: Long) {
        if (manualSurface == null) return
        // Owner ruling 2026-08-30: a latched ARM is proof somebody is there -- they are talking to
        // the panel -- which is exactly the premise this expiry denies. It matters because arming
        // SUSPENDS the presence probe (MainActivity, for memory on a 1 GB device), so `present`
        // freezes at whatever it last read and the absence clock keeps running underneath a live
        // conversation; without this, VOICE expired out from under an armed session at IDLE_MS.
        if (voiceArmed) return
        val since = absentSinceMs ?: return
        if (elapsedMs - since >= IDLE_MS) {
            manualSurface = null
            manualSurfaceSetAtMs = null
        }
    }

    /** Bounded override for [Surface.COCKPIT]'s auto rung above [manualSurface] in [evaluate]:
     *  a manual swipe wins the FIRST look after it lands -- the owner's finger just moved the
     *  screen, and attention yanking it away instantly would make swiping feel broken -- but only
     *  for [MANUAL_SWIPE_ATTENTION_SUPPRESS_MS]. Same shape as the precedent this borrows,
     *  inverted: [app.inferscreen.ui.PatchbayPresenter.PIN_GRACE_MS] bounds a walk-up
     *  tap-pin at 60s "so one person's pin cannot mask an alarm indefinitely" -- here a session
     *  needing a human is the thing that must not stay masked, so the same 60s window bounds how
     *  long a manual surface can suppress it. Past the window, attention takes the screen even
     *  though [manualSurface] is still set (that flag is untouched here, per
     *  [onSessionsAttention]'s "independent inputs" rule -- only [evaluate]'s ranking changes). */
    private fun manualSwipeSuppressesAttention(elapsedMs: Long): Boolean {
        val since = manualSurfaceSetAtMs ?: return false
        return manualSurface != null && elapsedMs - since < MANUAL_SWIPE_ATTENTION_SUPPRESS_MS
    }

    fun evaluate(elapsedMs: Long): Decision {
        // Idea 27, slice D: the manual flag's absence-expiry check runs on every evaluate() call
        // regardless of which surface ends up decided -- it is a property of the FLAG, not of
        // the returned decision, so it must not be skipped just because e.g. ASK or the alarm
        // outrank COCKPIT this tick.
        expireManualSurfaceIfAbsent(elapsedMs)
        // Debug hold: first of all, so no automatic rung can move a surface a verifier is
        // watching. Inactive (null or lapsed) it changes nothing.
        debugHoldSurface?.let { held ->
            if (debugHoldUntilMs > elapsedMs) {
                artShowing = false
                return Decision(held, "debug_hold")
            }
            debugHoldSurface = null
        }
        // Voice port (owner ruling 2026-08-30): the ARM latch outranks every rung, ASK included --
        // see onVoiceArmed for why deferring an ask is cheaper than killing a live turn. Placed
        // AFTER the expiry call above only because that call is a property of the manual flag and
        // must run on every evaluate() regardless of what is decided; it is a no-op while armed.
        if (voiceArmed) {
            artShowing = false
            return Decision(Surface.VOICE, "armed")
        }
        // Idea 27: checked before EVERYTHING else, including the poke this method would
        // otherwise consume first -- an unconsumed poke is simply still pending once ASK
        // clears, so it still forces OVERVIEW on the very next evaluate() rather than being
        // lost. artShowing is deliberately left untouched here: whatever ordinary rule ASK is
        // masking still recomputes it correctly once ASK stops being returned.
        if (pendingAsk) {
            return Decision(Surface.ASK, "ask")
        }
        // Owner ruling 2026-08-31: sessions-attention now sits ABOVE manualSurface -- but ONLY
        // relative to manualSurface. hostAlarm's own rung (just below) is untouched: "a broken
        // host beats a bored session" is a separate, still-ratified rule (see the class doc's
        // note), and nesting the attention check INSIDE the manualSurface branch is what keeps
        // it separate -- this rung is never reached at all while manualSurface is null, so
        // hostAlarm decides exactly as it always did whenever nobody has swiped anywhere.
        // Bounded by [manualSwipeSuppressesAttention] (see its doc) so a swipe still wins the
        // first look -- the fix this reorder targets is a long-parked manual surface masking
        // attention forever, not the ask/alarm/attention relationship.
        manualSurface?.let { surface ->
            if (sessionsAttention && !manualSwipeSuppressesAttention(elapsedMs)) {
                artShowing = false
                return Decision(Surface.COCKPIT, "attention")
            }
            // Idea 27, slice D (device-verified reorder, 2026-08-29): a manual swipe outranks
            // the host alarm -- see the class doc's note for why this is safe (the flag is
            // itself bounded).
            artShowing = false
            return Decision(surface, "swipe")
        }
        if (hostAlarm) {
            artShowing = false
            return Decision(Surface.OVERVIEW, "alarm")
        }
        if (sessionsAttention) {
            artShowing = false
            return Decision(Surface.COCKPIT, "attention")
        }
        if (pendingPoke) {
            pendingPoke = false
            artShowing = false
            return Decision(Surface.OVERVIEW, "poke")
        }
        if (present != false) {
            // true, or null (no presence reading has ever arrived) -- both read as "somebody
            // might be there," per the class doc's "absence of data is not permission" rule.
            artShowing = false
            return Decision(Surface.OVERVIEW, "presence")
        }
        if (fetchSuccess != true) {
            artShowing = false
            return Decision(Surface.OVERVIEW, "fetch_failure")
        }
        if (pttActive) {
            artShowing = false
            return Decision(Surface.OVERVIEW, "ptt")
        }
        if (!cacheAvailable) {
            artShowing = false
            return Decision(Surface.OVERVIEW, "cache_empty")
        }
        val since = absentSinceMs
        if (since == null || elapsedMs - since < IDLE_MS) {
            artShowing = false
            return Decision(Surface.OVERVIEW, "idle")
        }
        val luma = meanLuma
        if (luma == null) {
            // No luma reading has ever arrived -- same "absence of data is not permission" rule
            // as presence above, applied to the dark-room gate: default to the safe (non-art)
            // side rather than assume the room is lit.
            artShowing = false
            return Decision(Surface.OVERVIEW, "dark")
        }
        return if (artShowing) {
            if (luma < ART_LUMA_EXIT) {
                artShowing = false
                Decision(Surface.OVERVIEW, "dark")
            } else {
                Decision(Surface.ART, "idle")
            }
        } else if (luma >= ART_LUMA_ENTER) {
            artShowing = true
            Decision(Surface.ART, "idle")
        } else {
            Decision(Surface.OVERVIEW, "dark")
        }
    }

    companion object {
        const val IDLE_MS = 600_000L
        const val ART_LUMA_ENTER = 15.0
        const val ART_LUMA_EXIT = 8.0

        /** [manualSwipeSuppressesAttention]'s window -- same 60s value as
         *  [app.inferscreen.ui.PatchbayPresenter.PIN_GRACE_MS], the ratified precedent
         *  for "long enough that a deliberate action is not instantly overridden, short enough
         *  that nothing stays masked". Not derived from either PIN_GRACE_MS or IDLE_MS
         *  numerically -- it is its own bound, restated here as a literal per this file's own
         *  style, same as every other tuning constant in this companion object. */
        const val MANUAL_SWIPE_ATTENTION_SUPPRESS_MS = 60_000L

        /** The swipe cycle's fixed order, as real [Surface]s -- see [onSwipe]. Public because it is
         *  the panel's own answer to "which screen am I on": the transient wayfinding label
         *  ([app.inferscreen.ui.arbiter.surfaceWayfindingText]) numbers the stops off
         *  THIS list rather than a second copy of the order that could drift from the swipe. It
         *  starts at OVERVIEW because overview IS a stop (the resting position, spelled `null` in
         *  [MANUAL_SURFACE_CYCLE] only so "no manual swipe" is distinguishable from "swiped to
         *  overview"). [Surface.ART], [Surface.ASK] and [Surface.VOICE] are deliberately absent:
         *  none is reachable by a swipe, so none gets an indicator. */
        val SWIPE_SURFACE_ORDER: List<Surface> =
            listOf(Surface.OVERVIEW, Surface.DECK, Surface.COCKPIT)

        /** The cycle a device can actually walk: the full [SWIPE_SURFACE_ORDER] while a cockpit URL is
         *  configured, else HOME alone (DECK and COCKPIT could only ever be empty). Pure, so the caller
         *  passes the result to [surfaceWayfindingText] and the label matches the swipe. */
        fun swipeOrder(cockpitConfigured: Boolean): List<Surface> =
            if (cockpitConfigured) SWIPE_SURFACE_ORDER else listOf(Surface.OVERVIEW)

        private val HOME_ONLY_CYCLE: List<Surface?> = listOf(null)

        /** Idea 27, slice E: the swipe cycle's fixed order -- see [onSwipe]. `null` is overview,
         *  the cycle's resting position. Derived from [SWIPE_SURFACE_ORDER] rather than spelled
         *  out again, so the wayfinding label and the swipe can never disagree about what the
         *  cycle is. */
        private val MANUAL_SURFACE_CYCLE: List<Surface?> =
            listOf<Surface?>(null) + SWIPE_SURFACE_ORDER.drop(1)
    }
}
