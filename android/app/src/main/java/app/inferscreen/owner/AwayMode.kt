package app.inferscreen.owner

/** Away mode (slice A2): after the owner has been away this long the panel dims and holds ambient motion still.
 *  PROPOSED: both numbers are the night-shift build's guess; the owner tunes them by eye. */
const val AWAY_MODE_AFTER_MS = 300_000L // PROPOSED: 5 min of continuous AWAY
const val AWAY_BRIGHTNESS = 0.12f // PROPOSED: fraction of full window brightness while away and calm

enum class AwayReason(val logName: String) {
    AWAY("away"), NEAR("near"), UNKNOWN("unknown"), ALARM("alarm"), FORCED("forced"), STOP("stop"),
}

/** Whether away mode is on. Pure. [trackerState] null = no tracker. [awaySinceMs] is when the TRACKER entered AWAY
 *  (null when it is not AWAY). Only AWAY held for [AWAY_MODE_AFTER_MS] turns it on: unknown never dims. A [forced]
 *  value (debug) wins. The reason on an OFF-while-AWAY answer is `away` (waiting for the delay). */
fun awayModeFor(
    trackerState: OwnerPresenceTracker.State?,
    awaySinceMs: Long?,
    nowMs: Long,
    forced: Boolean?,
): Pair<Boolean, AwayReason> {
    if (forced != null) return forced to AwayReason.FORCED
    return when (trackerState) {
        OwnerPresenceTracker.State.AWAY ->
            (awaySinceMs != null && nowMs - awaySinceMs >= AWAY_MODE_AFTER_MS) to AwayReason.AWAY
        OwnerPresenceTracker.State.NEAR -> false to AwayReason.NEAR
        OwnerPresenceTracker.State.UNKNOWN, null -> false to AwayReason.UNKNOWN
    }
}

/** Window brightness override: null = BRIGHTNESS_OVERRIDE_NONE (the system's own). An alarm in away mode restores it. */
fun brightnessFor(awayMode: Boolean, alarm: Boolean): Float? = if (awayMode && !alarm) AWAY_BRIGHTNESS else null

/** The reason the log line carries: an alarm wake shows as `alarm` (forced keeps its own). */
fun awayLogReason(on: Boolean, alarm: Boolean, reason: AwayReason): AwayReason =
    if (on && alarm && reason != AwayReason.FORCED) AwayReason.ALARM else reason

fun awayLogLine(on: Boolean, reason: AwayReason): String = "away_mode=${if (on) "ON" else "OFF"} reason=${reason.logName}"
