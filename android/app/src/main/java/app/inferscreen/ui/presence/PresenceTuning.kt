package app.inferscreen.ui.presence

/** Every walk-up-presence number in one place, on purpose (R7): these can only be calibrated by
 *  a person standing in the room in front of the actual camera, so the deliverable is a build
 *  whose thresholds are correctable from adb via Intent extras (see MainActivity), not a rebuild.
 *  The defaults below are starting points, not tuned claims. Zero Android imports -- passed
 *  straight into [PresenceDetector], which must stay JVM-testable. */
data class PresenceTuning(
    val probeIntervalMs: Long = 2000,
    val framesPerProbe: Int = 3,
    val cellThreshold: Int = 12,
    val enterFraction: Double = 0.06,
    val enterConsecutive: Int = 2,
    val holdMs: Long = 45000,
    val gridW: Int = 32,
    val gridH: Int = 24,
    val maxConsecutiveFailures: Int = 5,
    /** Frames dropped at the start of every probe, before auto-exposure has settled -- see
     *  [CameraPresenceAdapter]'s R3 warm-up handling. */
    val warmupFrames: Int = 2,
    /** Watchdog ceiling for one probe (open through finish). If the camera never delivers enough
     *  frames to finish, this closes it and counts the probe as failed instead of holding it open
     *  forever -- see [CameraPresenceAdapter]'s R4. */
    val probeTimeoutMs: Long = 4000,
)
