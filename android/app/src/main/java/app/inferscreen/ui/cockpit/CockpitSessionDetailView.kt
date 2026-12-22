package app.inferscreen.ui.cockpit

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.net.cockpit.CockpitPermissionAsk
import app.inferscreen.net.cockpit.CockpitPermissionElsewhere
import app.inferscreen.net.cockpit.CockpitSessionSummary
import java.util.Locale

/** Idea 27 slice G4: `SessionDetail.tsx` ported -- opened by tapping a [CockpitSurfaceView]
 *  session row, routed to the most useful thing that session can show, same priority order as
 *  the reference (`SessionDetail.tsx:32-63`): a live ask (fully answerable) beats a cached one
 *  (read-only, already left the queue) beats "waiting for your prompt" beats a plain summary.
 *
 *  Cockpit-surface-internal by design (team-lead ruling): the arbiter does NOT grow a rung for
 *  this -- [CockpitSurfaceView] owns showing/hiding it, and leaving Surface.COCKPIT (swipe or an
 *  ambient transition) drops it via [CockpitSurfaceView]'s own `onVisibilityAggregated`, same
 *  pattern [DeckSurfaceView] already uses for its icon cache. */
class CockpitSessionDetailView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    private val askCard: AskCardView
    private val waitingGroup: View
    private val waitingName: TextView
    private val waitingElsewhere: TextView
    private val summaryGroup: View
    private val summaryName: TextView
    private val summaryState: TextView
    private val summaryAge: TextView
    private val summaryContext: TextView
    private val summaryTokens: TextView

    /** For [tick]'s live-restamped age -- only meaningful while [summaryGroup] is showing. */
    private var summaryLastActivityTs: Long? = null

    /** (requestId, decision) -- forwarded straight through from the embedded [askCard]. */
    var onDecision: (String, String) -> Unit = { _, _ -> }
    var onClose: () -> Unit = {}

    init {
        LayoutInflater.from(context).inflate(R.layout.layout_cockpit_detail, this, true)
        askCard = findViewById(R.id.detailAskCard)
        askCard.onDecision = { requestId, decision -> onDecision(requestId, decision) }
        waitingGroup = findViewById(R.id.detailWaitingGroup)
        waitingName = findViewById(R.id.detailWaitingName)
        waitingElsewhere = findViewById(R.id.detailWaitingElsewhere)
        summaryGroup = findViewById(R.id.detailSummaryGroup)
        summaryName = findViewById(R.id.detailSummaryName)
        summaryState = findViewById(R.id.detailSummaryState)
        summaryAge = findViewById(R.id.detailSummaryAge)
        summaryContext = findViewById(R.id.detailSummaryContext)
        summaryTokens = findViewById(R.id.detailSummaryTokens)
        findViewById<View>(R.id.detailBackRow).setOnClickListener { onClose() }
        // Swallows every touch that isn't the back row or a child control, same rule as
        // CockpitSurfaceView/AskCardView -- a tap here never falls through to whatever is
        // mounted underneath.
        isClickable = true
        setOnClickListener { /* swallow */ }
    }
    /** MainActivity calls this on a session-row tap. [liveAsk]/[cachedAsk] come from
     *  MainActivity's own AskQueue/`lastAskBySession` -- this view holds neither (SessionDetail.tsx
     *  itself is a pure prop-router, not a data owner). Priority order ported verbatim from
     *  `SessionDetail.tsx:33-38`. */
    fun show(session: CockpitSessionSummary, liveAsk: CockpitPermissionAsk?, cachedAsk: CockpitPermissionAsk?, sessionName: String, nowMs: Long) {
        when {
            liveAsk != null -> showAsk(liveAsk, sessionName, nowMs, readOnly = false)
            session.pendingPermission && cachedAsk != null -> showAsk(cachedAsk, sessionName, nowMs, readOnly = true)
            session.state == "attention" && !session.pendingPermission -> showWaiting(sessionName, session.permissionElsewhere)
            else -> showSummary(session, sessionName, nowMs)
        }
        visibility = VISIBLE
    }

    private fun showAsk(ask: CockpitPermissionAsk, sessionName: String, nowMs: Long, readOnly: Boolean) {
        summaryLastActivityTs = null
        waitingGroup.visibility = GONE
        summaryGroup.visibility = GONE
        askCard.show(ask, nowMs, sessionName, readOnly)
    }

    private fun showWaiting(sessionName: String, elsewhere: CockpitPermissionElsewhere?) {
        summaryLastActivityTs = null
        askCard.hide()
        summaryGroup.visibility = GONE
        waitingName.text = sessionName
        if (elsewhere != null) {
            // Hint line, then "tool summary" flattened to one run that ellipsizes at maxLines=2.
            val what = listOfNotNull(elsewhere.tool, elsewhere.summary?.replace(Regex("\\s+"), " "))
            waitingElsewhere.text = (listOf("Approve at the terminal") + listOf(what.joinToString("  ")).filter { it.isNotBlank() })
                .joinToString("\n")
            waitingElsewhere.visibility = VISIBLE
        } else {
            waitingElsewhere.visibility = GONE
        }
        waitingGroup.visibility = VISIBLE
    }

    private fun showSummary(session: CockpitSessionSummary, sessionName: String, nowMs: Long) {
        askCard.hide()
        waitingGroup.visibility = GONE
        summaryName.text = sessionName
        summaryState.text = (session.state ?: "idle").uppercase(Locale.US)
        summaryLastActivityTs = session.lastActivityTs
        summaryAge.text = cockpitAgeLabel(session.lastActivityTs, nowMs)
        val pct = session.context?.let { Math.round(it * 100) }
        summaryContext.text = pct?.let { String.format(Locale.US, "%d%% ctx", it) } ?: ""
        summaryContext.visibility = if (pct != null) VISIBLE else GONE
        summaryTokens.text = String.format(
            Locale.US, "%.1fk in · %.1fk out", (session.tokensIn ?: 0L) / 1000.0, (session.tokensOut ?: 0L) / 1000.0,
        )
        summaryGroup.visibility = VISIBLE
    }

    fun hide() {
        visibility = GONE
        summaryLastActivityTs = null
        askCard.hide()
    }

    /** MainActivity's existing 1s tick, forwarded whenever this view is showing -- restamps the
     *  embedded [askCard]'s countdown/two-tap window, or the summary branch's own live age. The
     *  [VISIBLE] guard is this view's whole "nothing ticking after hide" story, same discipline
     *  as every other cockpit surface's [tick]. */
    fun tick(nowMs: Long) {
        if (visibility != VISIBLE) return
        askCard.tick(nowMs)
        if (summaryGroup.visibility == VISIBLE) summaryAge.text = cockpitAgeLabel(summaryLastActivityTs, nowMs)
    }
}
