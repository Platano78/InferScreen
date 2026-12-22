package app.inferscreen.ui.voice

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** The backlit LCD window (`.lcd-window`): the exchange, printed on a powered dark surface
 *  rather than engraved into metal.
 *
 *  The design language draws that distinction explicitly and it is the reason this view uses the
 *  `.lcd-label` treatment (same mono/uppercase/tracking, dim cream on black) with NO engraved
 *  groove: "no text-shadow groove, because it's lit from behind, not carved". Body copy uses
 *  `--grotesk` (the platform sans), which is the reference's own rule for prose as opposed to
 *  nomenclature.
 *
 *  A plain [LinearLayout] of [TextView]s over a [RecessDrawable], not a custom-drawn view: this
 *  is wrapping, ellipsising, variable-length prose, and hand-rolling a text layout to draw it
 *  would be a worse version of what TextView already does. Nothing here redraws per frame.
 *
 *  "Show the last exchange, then forget it" (D-d6b85d19) is unchanged from the strip this
 *  surface replaces -- [clear] is called on every fresh press, there is no scrollback. */
class LcdWindowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val density = resources.displayMetrics.density

    private val heardLabel = lcdLabel("HEARD")
    private val heardText = lcdBody(maxLines = 3)
    private val replyLabel = lcdLabel("REPLY")
    private val replyText = lcdBody(maxLines = 7)

    init {
        orientation = VERTICAL
        background = RecessDrawable(density)
        val pad = (PADDING_DP * density).toInt()
        setPadding(pad, pad, pad, pad)
        addView(heardLabel)
        addView(heardText)
        addView(replyLabel)
        addView(replyText)
        clear()
    }

    fun showTranscript(text: String) {
        heardLabel.visibility = View.VISIBLE
        heardText.visibility = View.VISIBLE
        heardText.text = text
    }

    fun showReply(text: String) {
        replyLabel.visibility = View.VISIBLE
        replyText.visibility = View.VISIBLE
        replyText.text = text
    }

    /** True once either half of the exchange is showing. The `history_replay` catch-up snapshot
     *  reads this before applying itself -- a WS reconnect that already has live state on screen
     *  must not be clobbered by a stale snapshot. */
    fun hasContent(): Boolean =
        heardText.visibility == View.VISIBLE || replyText.visibility == View.VISIBLE

    /** An empty window is the resting state of an LCD, not a missing one -- so the labels go
     *  with the text rather than sitting over nothing. */
    fun clear() {
        heardLabel.visibility = View.GONE
        heardText.visibility = View.GONE
        heardText.text = ""
        replyLabel.visibility = View.GONE
        replyText.visibility = View.GONE
        replyText.text = ""
    }

    private fun lcdLabel(text: String): TextView = TextView(context).apply {
        this.text = text
        typeface = Typeface.MONOSPACE
        textSize = LABEL_SIZE_SP
        letterSpacing = InstrumentTokens.NOM_TRACKING_EM
        setTextColor(LABEL_INK)
        gravity = Gravity.START
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).also {
            it.topMargin = (LABEL_TOP_MARGIN_DP * density).toInt()
        }
    }

    private fun lcdBody(maxLines: Int): TextView = TextView(context).apply {
        textSize = BODY_SIZE_SP
        setTextColor(InstrumentTokens.CREAM)
        setLineSpacing(0f, LINE_SPACING)
        this.maxLines = maxLines
        ellipsize = TextUtils.TruncateAt.END
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).also {
            it.topMargin = (BODY_TOP_MARGIN_DP * density).toInt()
        }
    }

    private companion object {
        const val PADDING_DP = 12f
        const val LABEL_TOP_MARGIN_DP = 6f
        const val BODY_TOP_MARGIN_DP = 3f

        /** `.lcd-label` is 8px mono; sp rather than dp on the two TEXT elements only, so the
         *  panel still answers a system font-scale change on the one thing it should. */
        const val LABEL_SIZE_SP = 8f
        const val BODY_SIZE_SP = 13f
        const val LINE_SPACING = 1.15f

        /** `.lcd-label` is dim cream on the powered surface: `--cream` at 52%, the same
         *  `--text-muted` ratio the reference's own token layer uses. */
        const val LABEL_INK = 0x85ECE4D2.toInt()
    }
}
