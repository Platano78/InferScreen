package app.inferscreen.net.cockpit

/** Decides whether a repeated log line is worth writing: yes when its text differs from the last
 *  line LOGGED, or when [heartbeatMs] has passed since that line was last logged (so a quiet log
 *  still proves the link is alive). Pure; the caller supplies the clock. */
class ChangeOnlyLog(private val heartbeatMs: Long = 60_000L) {
    private var lastLine: String? = null
    private var lastLoggedMs = 0L

    fun shouldLog(line: String, nowMs: Long): Boolean {
        val due = line != lastLine || nowMs - lastLoggedMs >= heartbeatMs
        if (due) {
            lastLine = line
            lastLoggedMs = nowMs
        }
        return due
    }

    /** Forget the last line so the next one always logs (call on every (re)connect). */
    fun reset() {
        lastLine = null
    }
}
