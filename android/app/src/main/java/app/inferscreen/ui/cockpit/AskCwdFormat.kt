package app.inferscreen.ui.cockpit

/** Display-only shortening of an ask's working folder for the approval card. The data is never
 *  altered; only the line shown. a path under a user's home directory reads `~/x`, and anything over [MAX] characters
 *  is cut in the middle, because the END of a path is what tells folders apart. */
object AskCwdFormat {
    const val MAX = 44
    private const val ELLIPSIS = "\u2026"
    private val HOME = Regex("^/home\u002F[^/]+(?=/|$)")

    fun shorten(path: String): String {
        val p = HOME.replace(path, "~")
        if (p.length <= MAX) return p
        val segments = p.split('/')
        val last = segments.last()
        val lastTwo = if (segments.size >= 2) "/" + segments[segments.size - 2] + "/" + last else "/$last"
        // Keep two whole segments if at least a few characters of head still fit beside them.
        val tail = when {
            segments.size >= 3 && lastTwo.length + 1 + MIN_HEAD <= MAX -> lastTwo
            "/$last".length + 1 + MIN_HEAD <= MAX -> "/$last"
            else -> return ELLIPSIS + dropLeadingLow(p.takeLast(MAX - 1))
        }
        return dropTrailingHigh(p.take(MAX - 1 - tail.length)) + ELLIPSIS + tail
    }

    private const val MIN_HEAD = 3

    // The cut counts UTF-16 units; never leave half of a surrogate pair next to the ellipsis.
    private fun dropTrailingHigh(s: String) =
        if (s.isNotEmpty() && Character.isHighSurrogate(s.last())) s.dropLast(1) else s

    private fun dropLeadingLow(s: String) =
        if (s.isNotEmpty() && Character.isLowSurrogate(s.first())) s.drop(1) else s
}
