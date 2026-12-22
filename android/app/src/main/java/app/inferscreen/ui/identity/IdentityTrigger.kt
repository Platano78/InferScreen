package app.inferscreen.ui.identity

/** Outcome of one capture attempt, as far as [IdentityTrigger] needs to know to decide on a
 *  retry -- NOT the full recognition result (see IdentityClient's sealed result for that). Only
 *  NO_FACE is retryable within an episode; a low-similarity match, a recognized-but-unmapped
 *  subject, and a network failure are all OTHER (owner ruling: those are informative answers,
 *  not "try again"). */
enum class IdentityAttemptOutcome { NO_FACE, OTHER }

/** Decides WHEN to fire an identity capture from presence state, zero Android imports and zero
 *  clock reads -- elapsedMs is always passed in by the caller (mirrors PresenceDetector.submit),
 *  so this is fully JVM-testable and carries no camera/network logic of its own.
 *
 *  Rules (owner ruling, idea 01):
 *   - A capture fires on ABSENT->PRESENT (a walk-up), never on a repeated PRESENT tick by
 *     itself.
 *   - At most 2 attempts per PRESENT episode. The 2nd fires only if the 1st's outcome was
 *     NO_FACE (never on a low-similarity match or a network failure), and only once
 *     [RETRY_DELAY_MS] has elapsed since the 1st -- this in-episode retry is deliberately EXEMPT
 *     from the global cooldown below (5s < 60s; the two rules would otherwise be unsatisfiable
 *     together), since it's answering "did the first frame just miss the face", not re-firing a
 *     whole new episode.
 *   - A global [GLOBAL_COOLDOWN_MS] cooldown between two attempts that each start their OWN
 *     episode -- guards against presence flapping in the dark (a measured real phenomenon on
 *     this device: the panel's own screen light reads as motion) hammering the server all
 *     night. Does not gate the in-episode NO_FACE retry above. A cooldown-blocked new episode
 *     isn't lost: it gets its first attempt automatically once the cooldown clears, as long as
 *     the person is still PRESENT (no second walk-up required).
 *   - At most one capture in flight: [evaluate] returns false whenever a prior attempt is still
 *     outstanding, and the caller MUST report completion via [onAttemptFinished] before another
 *     call can fire.
 *
 *  Usage: the caller (IdentityController) calls [evaluate] on every presence transition AND on
 *  a periodic tick while PRESENT (so a pending NO_FACE retry can fire once its delay elapses
 *  without needing another real walk-up). A true result means "start a capture now" -- the
 *  caller must then call [onAttemptStarted] immediately, and [onAttemptFinished] once the
 *  capture+recognition round trip completes. */
class IdentityTrigger {
    private var wasPresent = false
    private var episodeAttempts = 0
    private var lastAttemptMs: Long? = null
    private var pendingRetryAfterMs: Long? = null
    private var inFlight = false

    fun evaluate(present: Boolean, elapsedMs: Long): Boolean {
        if (!present) {
            wasPresent = false
            episodeAttempts = 0
            pendingRetryAfterMs = null
            return false
        }
        val enteredPresent = !wasPresent
        wasPresent = true
        if (inFlight) return false

        if (enteredPresent) {
            episodeAttempts = 0
            val last = lastAttemptMs
            if (last != null && elapsedMs - last < GLOBAL_COOLDOWN_MS) {
                // Cooldown blocks THIS episode's first attempt -- arm a check for exactly when
                // it clears (reusing the same pending-check machinery as the NO_FACE retry
                // below) so this episode still gets its first attempt once the cooldown allows,
                // without requiring the person to leave and walk up again.
                pendingRetryAfterMs = last + GLOBAL_COOLDOWN_MS
                return false
            }
            pendingRetryAfterMs = null
            return true
        }

        val retryAt = pendingRetryAfterMs ?: return false
        if (elapsedMs < retryAt) return false
        if (episodeAttempts >= MAX_ATTEMPTS_PER_EPISODE) return false
        return true // in-episode retry (NO_FACE or cooldown-delayed 1st attempt) -- see the class doc
    }

    /** Caller MUST call this immediately after [evaluate] returns true, before starting the
     *  actual capture -- this is what makes [inFlight] and [lastAttemptMs] (the cooldown clock)
     *  correct even if the capture itself takes a while to finish. */
    fun onAttemptStarted(elapsedMs: Long) {
        inFlight = true
        lastAttemptMs = elapsedMs
        episodeAttempts++
        pendingRetryAfterMs = null
    }

    /** Caller MUST call this exactly once per [onAttemptStarted], however the attempt ended. A
     *  NO_FACE outcome within the episode's attempt budget arms a retry [RETRY_DELAY_MS] later;
     *  any other outcome (including a NO_FACE that already used the episode's last attempt)
     *  closes this episode's retry window for good. */
    fun onAttemptFinished(outcome: IdentityAttemptOutcome, elapsedMs: Long) {
        inFlight = false
        pendingRetryAfterMs = if (outcome == IdentityAttemptOutcome.NO_FACE && episodeAttempts < MAX_ATTEMPTS_PER_EPISODE) {
            elapsedMs + RETRY_DELAY_MS
        } else {
            null
        }
    }

    companion object {
        const val MAX_ATTEMPTS_PER_EPISODE = 2
        const val RETRY_DELAY_MS = 5000L
        const val GLOBAL_COOLDOWN_MS = 60000L
    }
}
