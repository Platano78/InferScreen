package app.inferscreen.ui.cockpit

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.model.RealElapsedClock
import app.inferscreen.net.cockpit.CockpitPermissionAsk
import java.util.Locale

/** Idea 27, slice C: [app.inferscreen.ui.arbiter.SurfaceArbiter]'s ASK surface --
 *  the top of the attention hierarchy. Fixed high-contrast styling (`layout_ask_card.xml`), same
 *  rule as identityBadge: overlays every presenter, no theme tokens.
 *
 *  DENY is a single tap. ALLOW is a two-tap confirm ([TwoTapGate], ported from car-thing's
 *  `useConfirmArm`/MbSlot) -- the fail-safe asymmetry is deliberate (idea 27 owner ruling):
 *  denying by accident costs a re-ask, allowing by accident executes a tool call. Idea 27 slice F
 *  (ruling 5): the armed (first-tap) state restyles ALLOW to the same amber confirm tone used
 *  everywhere else in this app (`TONE_STYLE.confirm` -- `ControlSlot.tsx`), not just a text
 *  change -- restyling only, the two-tap arm/fire logic itself is unchanged.
 *
 *  Sending an answer does NOT hide this card -- the daemon's `claude.permission.resolved` event
 *  is the source of truth (an optimistic dismiss could hide an ask the send actually lost), so
 *  [markSent] only disables the buttons and shows a "sent…" line; [MainActivity] hides the card
 *  once its own AskQueue drops the id.
 *
 *  [tick] drives the countdown and the two-tap window's visual expiry from the app's existing
 *  1s loop -- this view owns no timer of its own.
 *
 *  Idea 27 slice G4: also instantiated a second time, EMBEDDED inside
 *  [CockpitSessionDetailView] (`SessionDetail.tsx`'s own reuse of `AskCard` for both its
 *  `liveAsk` and `cachedAsk` branches, `SessionDetail.tsx:34-37`) -- [readOnly] is that second
 *  branch: `AskCard.tsx`'s own `readOnly` prop, hiding DENY/ALLOW behind the reference's fixed
 *  message ("This request expired — answer in the terminal", `AskCard.tsx:90-92`) rather than
 *  wiring buttons that provably cannot resolve an ask no longer in anyone's queue. */
class AskCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val sessionNameView: TextView
    private val toolView: TextView
    private val summaryView: TextView
    private val cwdView: TextView
    private val countdownView: TextView
    private val statusView: TextView
    private val denyButton: Button
    private val allowButton: Button

    private var currentAsk: CockpitPermissionAsk? = null
    private var twoTapGate = TwoTapGate()
    private var deadlineElapsedMs: Long? = null
    private var sent = false
    private var readOnly = false

    /** (requestId, decision) -- "allow"/"deny", the exact strings forwarded verbatim to
     *  [app.inferscreen.net.cockpit.CockpitLink.answerPermission]. */
    var onDecision: (String, String) -> Unit = { _, _ -> }

    init {
        LayoutInflater.from(context).inflate(R.layout.layout_ask_card, this, true)
        sessionNameView = findViewById(R.id.askSessionName)
        toolView = findViewById(R.id.askTool)
        summaryView = findViewById(R.id.askSummary)
        cwdView = findViewById(R.id.askCwd)
        countdownView = findViewById(R.id.askCountdown)
        statusView = findViewById(R.id.askStatus)
        denyButton = findViewById(R.id.askDeny)
        allowButton = findViewById(R.id.askAllow)
        denyButton.setOnClickListener { onDenyTapped() }
        allowButton.setOnClickListener { onAllowTapped() }
    }

    /** Populates and shows the card for a fresh ask -- MainActivity calls this once per distinct
     *  head-of-queue id, never on every tick. [nowElapsedMs] anchors the countdown: the deadline
     *  is computed once here from [ask]'s own createdTs/timeoutMs plus one wall-clock read, then
     *  tracked purely via elapsedMs deltas afterward (so [tick] never re-reads the wall clock). */
    fun show(ask: CockpitPermissionAsk, nowElapsedMs: Long, sessionName: String, readOnly: Boolean = false) {
        currentAsk = ask
        twoTapGate = TwoTapGate()
        sent = false
        this.readOnly = readOnly
        // Idea 27 slice G3: `claude.permission.request` carries sessionId only -- [sessionName]
        // is MainActivity's join against the sessions snapshot (resolveAskSessionLabel), already
        // falling back to the bare id when no snapshot match exists yet.
        sessionNameView.text = sessionName
        // Reference's own fallback (AskCard.tsx: `ask.tool ?? 'Permission'`) -- the daemon
        // shouldn't omit `tool` on a permission ask, but the field is nullable on the wire.
        toolView.text = ask.tool ?: "Permission"
        if (!ask.summary.isNullOrEmpty()) {
            summaryView.text = ask.summary
            summaryView.visibility = VISIBLE
        } else {
            summaryView.visibility = GONE
        }
        // Where the command would run; GONE (card unchanged) when an older daemon sends none.
        val cwd = ask.cwd
        if (!cwd.isNullOrBlank()) {
            cwdView.text = "in " + AskCwdFormat.shorten(cwd)
            cwdView.visibility = VISIBLE
        } else {
            cwdView.visibility = GONE
        }
        if (readOnly) {
            // AskCard.tsx:89-92's readOnly branch -- buttons that provably cannot work are worse
            // than no buttons.
            denyButton.visibility = GONE
            allowButton.visibility = GONE
            statusView.text = resources.getString(R.string.ask_expired)
            statusView.visibility = VISIBLE
        } else {
            denyButton.visibility = VISIBLE
            allowButton.visibility = VISIBLE
            statusView.visibility = GONE
            setAllowArmed(false)
            denyButton.isEnabled = true
            allowButton.isEnabled = true
        }
        deadlineElapsedMs = ask.timeoutMs?.let { timeoutMs ->
            val alreadyElapsedMs = ask.createdTs?.let { created ->
                (System.currentTimeMillis() - created).coerceAtLeast(0)
            } ?: 0L
            nowElapsedMs + (timeoutMs - alreadyElapsedMs).coerceAtLeast(0)
        }
        updateCountdown(nowElapsedMs)
        visibility = VISIBLE
    }

    fun hide() {
        visibility = GONE
        currentAsk = null
        readOnly = false
    }

    /** Disables both buttons and shows the "sent…" line -- called once an answer has actually
     *  been sent (deny, or allow's committing second tap). Does NOT hide the card; see the class
     *  doc for why the daemon's resolved event is what actually clears it. */
    private fun markSent() {
        sent = true
        denyButton.isEnabled = false
        allowButton.isEnabled = false
        statusView.text = resources.getString(R.string.ask_sent)
        statusView.visibility = VISIBLE
    }

    /** MainActivity's existing 1s tick, forwarded here whenever this card is showing -- the only
     *  clock this view ever reads once [show] has taken its one wall-clock sample. */
    fun tick(nowElapsedMs: Long) {
        if (currentAsk == null) return
        val wasArmed = twoTapGate.isArmed
        twoTapGate.tick(nowElapsedMs)
        if (wasArmed && !twoTapGate.isArmed && !sent) setAllowArmed(false)
        updateCountdown(nowElapsedMs)
    }

    private fun updateCountdown(nowElapsedMs: Long) {
        val deadline = deadlineElapsedMs
        if (deadline == null) {
            countdownView.visibility = GONE
            return
        }
        val remainingS = ((deadline - nowElapsedMs) / 1000).coerceAtLeast(0)
        countdownView.text = String.format(Locale.US, "%d:%02d", remainingS / 60, remainingS % 60)
        countdownView.visibility = VISIBLE
    }

    private fun onDenyTapped() {
        val ask = currentAsk ?: return
        if (sent || readOnly) return
        markSent()
        onDecision(ask.requestId, "deny")
    }

    private fun onAllowTapped() {
        val ask = currentAsk ?: return
        if (sent || readOnly) return
        if (twoTapGate.onTap(RealElapsedClock.elapsedRealtimeMs())) {
            markSent()
            onDecision(ask.requestId, "allow")
        } else {
            setAllowArmed(true)
        }
    }

    /** Idea 27 slice F, ruling 5: the amber confirm tone (`TONE_STYLE.confirm`,
     *  `ControlSlot.tsx:254`) restyled onto ALLOW while it's armed -- text + backgroundTint both
     *  switch, not just the label, so armed reads as a distinct state at a glance. */
    private fun setAllowArmed(armed: Boolean) {
        if (armed) {
            allowButton.text = resources.getString(R.string.ask_allow_armed)
            allowButton.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FBBF24"))
            allowButton.setTextColor(Color.parseColor("#FF1C1917"))
        } else {
            allowButton.text = resources.getString(R.string.ask_allow)
            allowButton.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FF059669"))
            allowButton.setTextColor(Color.parseColor("#FFFFFFFF"))
        }
    }
}
