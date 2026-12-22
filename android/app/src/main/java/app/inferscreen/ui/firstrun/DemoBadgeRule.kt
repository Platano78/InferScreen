package app.inferscreen.ui.firstrun

import app.inferscreen.config.SourceKind

/** Simulated data always wears a badge: shown whenever the effective source is the demo, or the demo flag/intent forces it. */
object DemoBadgeRule {
    fun visible(effective: SourceKind, demoMode: Boolean): Boolean = demoMode || effective == SourceKind.DEMO
}
