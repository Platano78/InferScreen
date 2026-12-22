package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitSessionSummary
import java.util.Locale

/** How one session row names and marks its session. Every row carries an agent
 *  chip: PI on a pi row, CLAUDE on any other. A pi session also gets a faint
 *  tint and a name without the redundant "pi " prefix, because the chip already
 *  says so. A Claude row keeps its name and state line byte-identical to what
 *  they were before these helpers existed.
 *
 *  Pure Kotlin on purpose: no Android imports, so the whole rule is unit
 *  testable on the JVM. The tint itself is a colour int, not a drawable, so
 *  [SessionRowStyle.PI_TINT] can be asserted here too.
 */
object SessionRowStyle {
    /** Faint teal wash behind a pi row. Dark enough to read as a hint rather
     *  than a card, never strong enough to fight the accent bar. */
    const val PI_TINT = 0xFF0B1B1C.toInt()

    /** A row is pi when the daemon says so, or when the id carries the "pi:"
     *  prefix even if an older daemon omitted the field. */
    fun isPi(s: CockpitSessionSummary): Boolean = s.agent == "pi" || s.id.startsWith("pi:")

    /** The agent chip's text: PI for a pi row, CLAUDE for every other. */
    fun agentLabel(s: CockpitSessionSummary): String = if (isPi(s)) "PI" else "CLAUDE"

    /** The row's name: the session name, or the id when it has none. A pi row
     *  drops the leading "pi " the name generator puts there, since the chip
     *  beside it already reads PI. A Claude row is untouched even if its name
     *  happens to start the same way. */
    fun displayName(s: CockpitSessionSummary): String {
        val n = s.name ?: s.id
        return if (isPi(s) && n.startsWith("pi ")) n.substring(3) else n
    }

    /** The state line: the plain label, plus the uppercased provider for a pi
     *  row that has one. A pi row with no provider reads exactly as before. */
    fun stateLine(s: CockpitSessionSummary, base: String): String =
        if (isPi(s) && !s.via.isNullOrBlank()) base + " · " + s.via.uppercase(Locale.US) else base
}