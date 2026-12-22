package app.inferscreen.owner

/** When to bounce the Bluetooth adapter to clear a wedged stack. The Echo's stack leaks GATT clients across app
 *  restarts until "MAX client reached: 32", after which every scan fails with code 2
 *  (SCAN_FAILED_APPLICATION_REGISTRATION_FAILED) forever; only an adapter off/on clears it. Pure: the scanner
 *  owns the clock and the adapter. [shouldRecover] is true on the [FAILURES_NEEDED]th consecutive code-2 failure
 *  when no recovery started within [WINDOW_MS]; another failure code breaks the streak (it is a different fault),
 *  a successful scan result resets it. Starting a recovery also resets the streak, so the next one needs fresh failures. */
class BtRecoveryPolicy {
    private var consecutive = 0
    private var lastStartMs: Long? = null

    /** The streak length that triggered the last recovery (for the log line). */
    var triggeredAt = 0
        private set

    fun onScanFailed(code: Int, nowMs: Long): Boolean {
        if (code != SCAN_FAILED_REGISTRATION) { consecutive = 0; return false }
        consecutive++
        val last = lastStartMs
        if (consecutive < FAILURES_NEEDED || (last != null && nowMs - last < WINDOW_MS)) return false
        lastStartMs = nowMs
        triggeredAt = consecutive
        consecutive = 0
        return true
    }

    fun onScanResult() { consecutive = 0 }

    /** Failures counted toward the next recovery. */
    val failures: Int get() = consecutive

    companion object {
        const val SCAN_FAILED_REGISTRATION = 2
        const val FAILURES_NEEDED = 3
        const val WINDOW_MS = 30 * 60_000L
    }
}
