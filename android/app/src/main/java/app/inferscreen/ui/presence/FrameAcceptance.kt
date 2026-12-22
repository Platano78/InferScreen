package app.inferscreen.ui.presence

/** Pure decision for whether a frame delivered right now should reach [PresenceDetector], now
 *  that [CameraPresenceAdapter] drives the camera with a repeating request (frames arrive at
 *  sensor rate) instead of one-shot captures spaced [PresenceTuning.probeIntervalMs] apart by a
 *  postDelayed loop. [PresenceDetector] measures motion between consecutive SUBMITTED frames, so
 *  its sensitivity is a function of the interval between them -- this keeps that interval at the
 *  configured [spacingMs] regardless of how fast the sensor actually delivers, by dropping every
 *  frame that arrives too soon after the last accepted one. Zero Android imports -- JVM-testable
 *  like everything else pure in this package.
 *
 *  [lastAcceptedMs] is null before the first frame of a probe is accepted, which this always
 *  accepts. A non-positive [spacingMs] (misconfiguration) accepts every frame rather than
 *  dividing by zero or rejecting forever. */
fun shouldAcceptFrame(nowMs: Long, lastAcceptedMs: Long?, spacingMs: Long): Boolean {
    if (lastAcceptedMs == null) return true
    if (spacingMs <= 0) return true
    return nowMs - lastAcceptedMs >= spacingMs
}

/** True while still inside the auto-exposure warm-up window at the start of a probe (R3): the
 *  camera is opened fresh each probe and AE re-converges each time, so the earliest frames of a
 *  burst are mid-convergence and must never reach [PresenceDetector]. [frameIndexThisProbe] is
 *  the 0-based count of raw listener invocations so far this probe, before this frame. */
fun isWarmupFrame(frameIndexThisProbe: Int, warmupFrames: Int): Boolean =
    frameIndexThisProbe < warmupFrames
