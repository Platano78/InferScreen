package app.inferscreen.ui.board

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.net.llamacpp.ActionResult
import app.inferscreen.net.llamacpp.BlockReason
import app.inferscreen.net.llamacpp.ControlAction
import app.inferscreen.net.llamacpp.ControlOutcome
import app.inferscreen.net.llamacpp.Inspection
import app.inferscreen.net.llamacpp.LlamaEndpoint
import app.inferscreen.net.llamacpp.ModelEntry
import app.inferscreen.net.llamacpp.ModelState
import app.inferscreen.net.llamacpp.modelShortName

/** What a sheet row offers, as text and one action. Pure, so a test can prove an uncontrollable server offers nothing. */
object ModelSheetRows {
    const val MAX = 40

    /** Entries shown for [i], at most [MAX]; empty for a blocked server. */
    fun shown(i: Inspection): List<ModelEntry> = (i as? Inspection.Ready)?.models?.take(MAX).orEmpty()
    fun hidden(i: Inspection): Int = ((i as? Inspection.Ready)?.models?.size ?: 0).let { if (it > MAX) it - MAX else 0 }
}

/** The model sheet: a plain View overlay built in code, like the first-run screen. It shows what a server lists, and a
 *  press opens a confirm that names the model and the server; only the confirm sends a load or unload request (through
 *  [ModelControlRunner]). Main thread only. After [dispose] no callback touches it. */
class ModelSheet(
    private val context: Context,
    private val host: FrameLayout,
    private val runner: ModelControlRunner,
    private val targets: List<LlamaEndpoint>,
    private val hideBars: () -> Unit,
    private val onClosed: () -> Unit,
) {
    private val root = FrameLayout(context)
    private var disposed = false
    private val alive = { !disposed }

    private var ep: LlamaEndpoint? = null
    private var inspection: Inspection? = null
    private var pending: Pair<ModelEntry, ControlAction>? = null
    private var status: String = ""
    private var working = false
    private var chooserList: List<Pair<LlamaEndpoint, Inspection.Ready>>? = null

    init {
        root.setBackgroundColor(BG)
        root.isClickable = true // swallow touches so nothing underneath sees them
        host.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        hideBars()
        if (targets.size == 1) openServer(targets[0]) else openChooser()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        host.removeView(root)
    }

    /** System back: from the confirm to the list, otherwise close. Always handled while the sheet is up. */
    fun onBack() {
        if (pending != null && !working) { pending = null; render() } else close()
    }

    private fun close() { dispose(); onClosed() }

    // ---------------------------------------------------------------- flows

    private fun openChooser() {
        ep = null; inspection = null
        status = context.getString(R.string.mc_checking)
        render()
        runner.inspect(targets, alive) { results ->
            val ready = targets.filter { results[it] is Inspection.Ready }
            when {
                ready.isEmpty() -> { status = context.getString(R.string.mc_none_can_load); chooserList = emptyList(); render() }
                ready.size == 1 -> { ep = ready[0]; inspection = results[ready[0]]; status = ""; render() }
                else -> { chooserList = ready.map { it to (results.getValue(it) as Inspection.Ready) }; status = ""; render() }
            }
        }
    }

    private fun openServer(e: LlamaEndpoint) {
        ep = e; inspection = null; pending = null; chooserList = null
        status = context.getString(R.string.mc_checking)
        render()
        refresh(keepStatus = false)
    }

    private fun refresh(keepStatus: Boolean) {
        val e = ep ?: return
        runner.inspect(listOf(e), alive) { r ->
            inspection = r[e]
            if (!keepStatus) status = ""
            render()
        }
    }

    private fun confirm() {
        val e = ep ?: return
        val i = inspection as? Inspection.Ready ?: return
        val (entry, action) = pending ?: return
        if (working) return
        val started = runner.act(e, i.kind, action, entry.id, alive) { r ->
            working = false
            pending = null
            status = describe(r)
            render()
            if (r is ActionResult.Sent) refresh(keepStatus = true)
        }
        if (!started) { status = context.getString(R.string.mc_busy); pending = null; render(); return }
        working = true
        pending = null
        status = context.getString(R.string.mc_working)
        render()
    }

    private fun describe(r: ActionResult): String = when (r) {
        ActionResult.ServerChanged -> context.getString(R.string.mc_out_changed)
        ActionResult.NotListed -> context.getString(R.string.mc_out_notlisted)
        is ActionResult.Sent -> when (val o = r.outcome) {
            ControlOutcome.Asked -> context.getString(R.string.mc_out_asked)
            ControlOutcome.Done -> context.getString(R.string.mc_out_done)
            ControlOutcome.NotFound -> context.getString(R.string.mc_out_notfound)
            ControlOutcome.NotRunning -> context.getString(R.string.mc_out_notrunning)
            ControlOutcome.NeedsKey -> context.getString(R.string.mc_out_needskey)
            is ControlOutcome.Refused -> context.getString(R.string.mc_out_refused, o.code)
            ControlOutcome.NoAnswer -> context.getString(R.string.mc_out_noanswer)
            ControlOutcome.StillWorking -> context.getString(R.string.mc_out_still)
        }
    }

    // ---------------------------------------------------------------- drawing

    private fun address(e: LlamaEndpoint) = "${e.host}:${e.port}"

    /** The address, with the server kind in brackets once it is known (a server that cannot load has none). */
    private fun title(e: LlamaEndpoint, ins: Inspection?): String {
        val word = (ins as? Inspection.Ready)?.kind?.word
        return if (word.isNullOrEmpty()) address(e) else context.getString(R.string.mc_title, address(e), word)
    }

    private fun render() {
        if (disposed) return
        root.removeAllViews()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        val e = ep
        val ins = inspection
        val chooser = chooserList
        val pend = pending
        when {
            e == null && chooser != null -> {
                col.addView(text(context.getString(R.string.mc_chooser_title), 20f, WHITE, bold = true))
                if (status.isNotEmpty()) col.addView(text(status, 14f, ACCENT_TEXT).also { lp(it, 4) })
                col.addView(scrolling(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    for ((cand, r) in chooser) addView(button(address(cand) + "  " + r.kind.word, true) { openServer(cand) }.also { lp(it, 8) })
                }), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
            e == null -> {
                col.addView(text(context.getString(R.string.mc_chooser_title), 20f, WHITE, bold = true))
                if (status.isNotEmpty()) col.addView(text(status, 14f, ACCENT_TEXT).also { lp(it, 4) })
                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
            }
            pend != null -> {
                val (entry, action) = pend
                col.addView(text(title(e, ins), 14f, GREY))
                val name = modelShortName(entry.id)
                col.addView(text(context.getString(if (action == ControlAction.LOAD) R.string.mc_confirm_load else R.string.mc_confirm_unload, name, address(e)), 22f, WHITE, bold = true).also { lp(it, 16) })
                col.addView(text(entry.id, 12f, GREY).also { lp(it, 4) })
                if (action == ControlAction.LOAD) col.addView(text(context.getString(R.string.mc_confirm_may_unload), 14f, WHITE).also { lp(it, 12) })
                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                col.addView(buttonRow(
                    button(context.getString(if (action == ControlAction.LOAD) R.string.mc_load else R.string.mc_unload), true) { confirm() },
                    button(context.getString(R.string.mc_cancel), false) { pending = null; render() },
                ))
            }
            else -> {
                col.addView(text(title(e, ins), 18f, WHITE, bold = true))
                if (status.isNotEmpty()) col.addView(text(status, 14f, ACCENT_TEXT).also { lp(it, 4) })
                val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                if (ins is Inspection.Blocked) list.addView(text(context.getString(blockedText(ins.reason)), 16f, WHITE).also { lp(it, 12) })
                if (ins != null) {
                    for (m in ModelSheetRows.shown(ins)) list.addView(entryRow(m))
                    val more = ModelSheetRows.hidden(ins)
                    if (more > 0) list.addView(text(context.getString(R.string.mc_more, more), 14f, GREY).also { lp(it, 8) })
                }
                col.addView(scrolling(list), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        }
        if (pend == null) {
            val buttons = ArrayList<Button>()
            if (e != null) buttons += button(context.getString(R.string.mc_refresh), false) { if (!working) { status = context.getString(R.string.mc_checking); render(); refresh(keepStatus = false) } }
            buttons += button(context.getString(R.string.mc_close), false) { close() }
            col.addView(buttonRow(*buttons.toTypedArray()))
        }
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun entryRow(m: ModelEntry): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        left.addView(text(modelShortName(m.id), 16f, WHITE, bold = true))
        left.addView(text(m.id, 11f, GREY))
        left.addView(text(context.getString(when (m.state) {
            ModelState.LOADED -> R.string.mc_state_loaded
            ModelState.LOADING -> R.string.mc_state_loading
            ModelState.NOT_LOADED -> R.string.mc_state_not_loaded
        }), 12f, if (m.state == ModelState.NOT_LOADED) GREY else ACCENT_TEXT))
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val action = m.action
        val b = button(context.getString(if (action == ControlAction.LOAD) R.string.mc_load else R.string.mc_unload), true) {
            if (!working) { pending = m to action; render() }
        }
        val busy = working || ep?.let { runner.isBusy(it) } == true
        b.isEnabled = !busy
        b.alpha = if (busy) 0.4f else 1f
        row.addView(b, LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun blockedText(r: BlockReason) = when (r) {
        BlockReason.LM_STUDIO -> R.string.mc_blocked_lmstudio
        BlockReason.SINGLE_MODEL -> R.string.mc_blocked_single
        BlockReason.NEEDS_KEY -> R.string.mc_blocked_key
        BlockReason.UNRECOGNISED -> R.string.mc_blocked_unknown
        BlockReason.NO_ANSWER -> R.string.mc_blocked_noanswer
        BlockReason.NO_LIST -> R.string.mc_blocked_nolist
    }

    private fun scrolling(inner: View): ScrollView = ScrollView(context).apply {
        addView(inner, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun scrolling(inner: View, lp: LinearLayout.LayoutParams): View = scrolling(inner).also { it.layoutParams = lp }

    private fun buttonRow(vararg bs: Button) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((i, b) in bs.withIndex()) addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { if (i > 0) it.marginStart = dp(12) })
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(8) }
    }

    private fun lp(v: View, topDp: Int) {
        val p = v.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.topMargin = dp(topDp)
        v.layoutParams = p
    }

    private fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, primary: Boolean, click: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        minHeight = dp(48); minimumHeight = dp(48)
        background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(if (primary) ACCENT else CHIP) }
        setOnClickListener { click() }
    }

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private companion object {
        val BG = Color.parseColor("#0B0F14")
        val WHITE = Color.parseColor("#F2F5F8")
        val GREY = Color.parseColor("#A7B0BA")
        val CHIP = Color.parseColor("#26303B")
        val ACCENT = Color.parseColor("#1F6FEB")
        val ACCENT_TEXT = Color.parseColor("#7FB0FF")
    }
}
