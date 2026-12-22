package app.inferscreen.ui.cockpit

/** Two-tap confirm-arm, ported from car-thing's `useConfirmArm` (the shipped MbSlot tile
 *  pattern, 4000ms window): tap 1 arms, tap 2 within [ARM_WINDOW_MS] commits, and the window
 *  elapsing disarms. Pure Kotlin, elapsedMs always passed in by the caller (mirrors
 *  [app.inferscreen.ui.identity.IdentityTrigger]'s style) -- no timer of its own;
 *  [AskCardView] drives it from the app's existing 1s tick. One instance per ask -- a fresh
 *  gate per card, no armed state carried between asks. */
class TwoTapGate {
    private var armedAtMs: Long? = null

    val isArmed: Boolean get() = armedAtMs != null

    /** True means commit (this was the confirming second tap); false means armed (the button
     *  should now read "tap again"). A tap arriving after the window has silently elapsed --
     *  even if [tick] never ran to notice -- is always treated as a fresh arm, never a stale
     *  commit: the elapsed check lives here too, not only in [tick]. */
    fun onTap(elapsedMs: Long): Boolean {
        val armed = armedAtMs
        return if (armed != null && elapsedMs - armed < ARM_WINDOW_MS) {
            armedAtMs = null
            true
        } else {
            armedAtMs = elapsedMs
            false
        }
    }

    /** Disarms once the window has elapsed without a second tap -- call once per tick while
     *  possibly armed; a no-op when not armed or still within the window. This only affects
     *  what the caller should now render ("tap again" reverting to normal); [onTap]'s own
     *  elapsed check already makes the commit/re-arm decision correct even if this was never
     *  called. */
    fun tick(elapsedMs: Long) {
        val armed = armedAtMs ?: return
        if (elapsedMs - armed >= ARM_WINDOW_MS) armedAtMs = null
    }

    companion object {
        const val ARM_WINDOW_MS = 4000L
    }
}
