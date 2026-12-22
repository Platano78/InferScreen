package app.inferscreen.ui

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetWarning

/** One warning as it will actually be printed, plus the only decision a presenter has to make
 *  about it. [text] is the SERVER's own words, assembled but never reworded -- an expected-absent
 *  host's warning is still true and still printed; only its urgency changes. */
data class WarningSegment(val text: String, val expectedAbsent: Boolean)

/** The footer warnings line, factored out of the presenters that each had their own
 *  byte-identical copy of it (Patchbay and Classic's DashboardRenderer).
 *
 *  That duplication is why this site survived two passes of the 2026-08-30 expected-absent
 *  ruling: the line is keyed off neither `host.reachable` nor a [SemanticClass] -- it renders
 *  `doc.warnings` straight from the document -- so neither a `reachable` grep nor a sweep of
 *  derived-state colour could see it, in any of the four places it lived. Fixing it in one place
 *  is what stops the fifth presenter inheriting the same defect.
 *
 *  Framework-free on purpose, same discipline as [StripWeights]/[ringFormFor]:
 *  the DECISION is unit tested, and only the thin [setWarningText] below it (which needs
 *  SpannableStringBuilder, and cannot run in this module -- no Robolectric) is not. */
object FooterWarnings {

    /** The separator the four presenters already shared, kept byte-identical. */
    const val SEPARATOR = "  |  "

    /** Resolves each warning's [FleetWarning.host] id against the document's own hosts to find
     *  its `role`, then defers to [SeatSemantics.isExpectedAbsentRole] -- the bench rule is
     *  never re-derived here.
     *
     *  A host id that resolves to nothing fails SAFE (stays an alarm), the same direction as an
     *  unknown role: a warning we cannot attribute is a warning we must not quieten. [hosts] is
     *  nullable because `FleetDoc.hosts` is -- a document carrying warnings but no host list
     *  resolves nothing and therefore quietens nothing, which is the same safe direction. */
    fun segments(warnings: List<FleetWarning>, hosts: List<FleetHost>?): List<WarningSegment> =
        warnings.map { w ->
            val role = hosts?.firstOrNull { it.id == w.host }?.role
            WarningSegment(
                text = "${w.host ?: "?"}: ${w.text ?: w.code ?: "?"}",
                expectedAbsent = SeatSemantics.isExpectedAbsentRole(role),
            )
        }
}

/** Paints each warning by ITS OWN host, not the line as a whole -- a single flat colour cannot
 *  tell the truth about a mixed line, where a bench warning and a real one are both present and
 *  only the real one is a fault. Spans, for the same reason and in the same shape as
 *  DeckSurfaceView.appendColored.
 *
 *  Called from BOTH the render path and applyTheme: a theme switch has to rebuild the spans, not
 *  blanket-repaint the line, or switching theme would silently re-redden every quiet warning. */
fun TextView.setWarningText(segments: List<WarningSegment>, quietColor: Int, alarmColor: Int) {
    val sb = SpannableStringBuilder()
    for ((i, seg) in segments.withIndex()) {
        if (i > 0) sb.append(FooterWarnings.SEPARATOR)
        val start = sb.length
        sb.append(seg.text)
        sb.setSpan(
            ForegroundColorSpan(if (seg.expectedAbsent) quietColor else alarmColor),
            start,
            sb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    text = sb
}
