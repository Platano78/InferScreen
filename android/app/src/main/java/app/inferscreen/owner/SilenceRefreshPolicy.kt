package app.inferscreen.owner

/** When to restart the BLE scan because the owner's phone has gone unheard. Pure: the caller feeds
 *  it a monotonic clock. The threshold starts at [initialMs]; each silence refresh that is not
 *  followed by an owner report doubles it up to [capMs] (bounded scan churn while the owner is
 *  really away); the first owner report resets it. [onReport] at start counts as "heard". */
class SilenceRefreshPolicy(
    private val initialMs: Long = INITIAL_MS,
    private val capMs: Long = CAP_MS,
) {
    private var lastReportMs = 0L
    private var baselineMs = 0L
    private var thresholdMs = initialMs

    fun onReport(nowMs: Long) {
        lastReportMs = nowMs
        baselineMs = nowMs
        thresholdMs = initialMs
    }

    fun shouldRefresh(nowMs: Long): Boolean = nowMs - baselineMs >= thresholdMs

    /** A silence refresh was performed: wait twice as long (capped) before the next one. */
    fun onRefreshed(nowMs: Long) {
        baselineMs = nowMs
        thresholdMs = minOf(thresholdMs * 2, capMs)
    }

    /** Time since the last owner report (or since start). */
    fun unheardMs(nowMs: Long): Long = nowMs - lastReportMs

    companion object {
        const val INITIAL_MS = 30_000L
        const val CAP_MS = 300_000L
    }
}
