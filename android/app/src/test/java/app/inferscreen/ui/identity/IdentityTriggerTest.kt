package app.inferscreen.ui.identity

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityTriggerTest {

    @Test
    fun `fires on ABSENT to PRESENT`() {
        val trigger = IdentityTrigger()
        assertFalse("absent never fires", trigger.evaluate(present = false, elapsedMs = 0))
        assertTrue("walk-up fires", trigger.evaluate(present = true, elapsedMs = 1000))
    }

    @Test
    fun `does not re-fire on a repeated PRESENT tick with no pending retry`() {
        val trigger = IdentityTrigger()
        assertTrue(trigger.evaluate(present = true, elapsedMs = 0))
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.OTHER, elapsedMs = 100)
        assertFalse("no pending retry, no new walk-up -- must not fire again", trigger.evaluate(present = true, elapsedMs = 200))
    }

    @Test
    fun `no retry after a non-NO_FACE outcome even well past the retry delay`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0)
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.OTHER, elapsedMs = 100)
        assertFalse(trigger.evaluate(present = true, elapsedMs = 100_000))
    }

    @Test
    fun `NO_FACE arms a retry that does not fire before the 5s delay`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0)
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.NO_FACE, elapsedMs = 0)
        assertFalse("too early", trigger.evaluate(present = true, elapsedMs = 4999))
    }

    @Test
    fun `NO_FACE retry fires once 5s have elapsed since the 1st attempt`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0)
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.NO_FACE, elapsedMs = 0)
        assertTrue(trigger.evaluate(present = true, elapsedMs = 5000))
    }

    @Test
    fun `at most 2 attempts per episode -- a 2nd NO_FACE does not arm a 3rd attempt`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0) // attempt 1
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.NO_FACE, elapsedMs = 0)

        assertTrue(trigger.evaluate(present = true, elapsedMs = 5000)) // attempt 2
        trigger.onAttemptStarted(elapsedMs = 5000)
        trigger.onAttemptFinished(IdentityAttemptOutcome.NO_FACE, elapsedMs = 5000)

        assertFalse("episode budget is 2 -- a 3rd must never fire", trigger.evaluate(present = true, elapsedMs = 20_000))
    }

    @Test
    fun `a fresh walk-up in a NEW episode resets the attempt budget`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0)
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.NO_FACE, elapsedMs = 0)
        trigger.evaluate(present = true, elapsedMs = 5000)
        trigger.onAttemptStarted(elapsedMs = 5000)
        trigger.onAttemptFinished(IdentityAttemptOutcome.NO_FACE, elapsedMs = 5000)
        // Episode ends (walked away), long enough later that the global cooldown has cleared.
        trigger.evaluate(present = false, elapsedMs = 10_000)

        assertTrue(
            "a brand-new walk-up episode gets its own attempt 1, independent of the prior episode's budget",
            trigger.evaluate(present = true, elapsedMs = 70_000),
        )
    }

    @Test
    fun `global 60s cooldown blocks a new episode's first attempt too`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0)
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.OTHER, elapsedMs = 0)
        trigger.evaluate(present = false, elapsedMs = 1000)

        assertFalse("within 60s of the last attempt", trigger.evaluate(present = true, elapsedMs = 30_000))
        assertTrue("60s have now elapsed", trigger.evaluate(present = true, elapsedMs = 60_001))
    }

    @Test
    fun `at most one capture in flight -- evaluate returns false while a prior attempt is outstanding`() {
        val trigger = IdentityTrigger()
        assertTrue(trigger.evaluate(present = true, elapsedMs = 0))
        trigger.onAttemptStarted(elapsedMs = 0)
        // Still in flight -- even a fresh walk-up (present flapping false then true) must not
        // start a second capture concurrently.
        trigger.evaluate(present = false, elapsedMs = 100)
        assertFalse(trigger.evaluate(present = true, elapsedMs = 200))
    }

    @Test
    fun `an in-flight attempt survives presence going false (activity stop) -- its late onAttemptFinished is still handled safely`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0)
        trigger.onAttemptStarted(elapsedMs = 0) // capture starts, in flight

        // The person leaves (or the activity stops) while the capture is still outstanding --
        // IdentityController.stop() resets its own lastPresent but never cancels the in-flight
        // IdentityCapture (see its KDoc); this evaluate(false, ...) is what that reset looks
        // like from the trigger's side.
        trigger.evaluate(present = false, elapsedMs = 100)

        // The capture's late result still arrives (bounded by IdentityCapture's 4s watchdog) and
        // must be reported without throwing or corrupting state.
        trigger.onAttemptFinished(IdentityAttemptOutcome.OTHER, elapsedMs = 4000)

        // A later walk-up still works normally -- the trigger recovered cleanly.
        assertTrue(trigger.evaluate(present = true, elapsedMs = 70_000))
    }

    @Test
    fun `a NO_FACE armed while PRESENT does not leak into a later episode once the person leaves and returns`() {
        val trigger = IdentityTrigger()
        trigger.evaluate(present = true, elapsedMs = 0)
        trigger.onAttemptStarted(elapsedMs = 0)
        trigger.onAttemptFinished(IdentityAttemptOutcome.NO_FACE, elapsedMs = 0) // arms a retry at 5000
        trigger.evaluate(present = false, elapsedMs = 100) // walks away before the retry could fire

        // Long past both the retry delay and the global cooldown -- a fresh walk-up must get its
        // own full attempt budget, not be silently absorbed by the stale retry from the
        // abandoned episode.
        assertTrue(trigger.evaluate(present = true, elapsedMs = 70_000))
    }
}
