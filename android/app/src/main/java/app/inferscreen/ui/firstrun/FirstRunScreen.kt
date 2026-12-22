package app.inferscreen.ui.firstrun

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.net.llamacpp.DirectHttp
import app.inferscreen.net.llamacpp.LlamaEndpoints
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** The public build's front door, built in code: welcome, then (on request) a scan of this network and a list of what
 *  it found. [onDemo] and [onContinue] hand the choice back to the activity, which stores it. The scan starts only
 *  from a button press and is cancelled when the results are left or the screen is disposed. */
class FirstRunScreen(
    private val context: Context,
    private val host: FrameLayout,
    private val onDemo: () -> Unit,
    /** Raw endpoints text for ConfigStore.setLlamaEndpoints. */
    private val onContinue: (String) -> Unit,
    /** True while the results screen is up (the activity enables system back only then). */
    private val onResultsShown: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val root = FrameLayout(context)
    private var generation = 0
    private var cancelFlag: java.util.concurrent.atomic.AtomicBoolean? = null
    private var worker: Thread? = null
    private var pool: java.util.concurrent.ExecutorService? = null

    private val found = ArrayList<FoundServer>()
    private val selected = LinkedHashSet<String>()

    init {
        root.setBackgroundColor(BG)
        root.isClickable = true // swallow touches so nothing underneath (gear, swipes) sees them
        host.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        showWelcome()
    }

    fun dispose() {
        cancelScan()
        host.removeView(root)
    }

    /** System back: from results to welcome. Returns false when there is nothing to go back from. */
    fun onBack(): Boolean {
        if (!onResults) return false
        showWelcome()
        return true
    }

    private var onResults = false

    // ---------------------------------------------------------------- welcome

    private fun showWelcome() {
        cancelScan()
        onResults = false
        onResultsShown(false)
        val col = column()
        col.addView(text(R.string.firstrun_title, 34f, WHITE, bold = true))
        col.addView(text(R.string.firstrun_body, 18f, WHITE).also { it.setPadding(0, dp(16), 0, 0) })
        col.addView(text(R.string.firstrun_note, 14f, GREY).also { it.setPadding(0, dp(12), 0, dp(24)) })
        col.addView(button(R.string.firstrun_demo, primary = false) { onDemo() })
        // FIND MY SERVERS and ADD BY ADDRESS share one row (equal weights, no device-specific sizes) so the three
        // actions need two button rows of height; the whole screen also scrolls (setContent) for small or large-font screens.
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(12) }
        }
        fun half(b: Button, first: Boolean) = b.also {
            it.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { lp -> if (!first) lp.marginStart = dp(12) }
            it.minimumHeight = dp(56)
        }
        row.addView(half(button(R.string.firstrun_find, primary = true) { startFind(ResultsEntry.SCAN_NOW) }, true))
        row.addView(half(button(R.string.firstrun_add_by_address, primary = false) { startFind(ResultsEntry.ADDRESS_ONLY) }, false))
        col.addView(row)
        setContent(col)
    }

    // ---------------------------------------------------------------- results

    private lateinit var progressView: TextView
    private lateinit var rowsBox: LinearLayout
    private lateinit var emptyView: TextView
    private lateinit var errorView: TextView
    private lateinit var stoppedView: TextView
    private lateinit var addBox: EditText
    private lateinit var continueBtn: Button
    private var scanning = false
    private var noNetwork = false

    private var session = ResultsSession { beginScan() }
    private lateinit var scanBtn: Button

    private fun startFind(entry: ResultsEntry) {
        session = ResultsSession { beginScan() }
        onResults = true
        onResultsShown(true)
        val col = column()
        progressView = text(R.string.firstrun_scanning, 18f, WHITE, bold = true)
        col.addView(progressView)
        emptyView = text(R.string.firstrun_none_found, 16f, GREY).also { it.visibility = View.GONE; it.setPadding(0, dp(12), 0, 0) }
        col.addView(emptyView)
        stoppedView = text(R.string.firstrun_stopped, 14f, GREY).also { it.visibility = View.GONE; it.setPadding(0, dp(8), 0, 0) }
        col.addView(stoppedView)
        rowsBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(rowsBox)
        col.addView(text(R.string.firstrun_add_label, 16f, WHITE, bold = true).also { it.setPadding(0, dp(20), 0, dp(4)) })
        addBox = EditText(context).apply {
            setHint(R.string.firstrun_add_hint)
            setTextColor(WHITE); setHintTextColor(GREY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minHeight = dp(56)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { refreshContinue() }
            })
        }
        col.addView(addBox)
        errorView = text("", 14f, Color.parseColor("#FF8A80")).also { it.visibility = View.GONE }
        col.addView(errorView)
        scanBtn = button(R.string.firstrun_scan_first, primary = false) { if (scanning) stopScan(timedOut = false) else session.pressScan() }
        col.addView(scanBtn.also { gap(it) })
        continueBtn = button(R.string.firstrun_continue, primary = true) { finishWithSelection() }
        col.addView(continueBtn.also { gap(it) })
        setContent(col)
        if (entry == ResultsEntry.ADDRESS_ONLY) progressView.visibility = View.GONE
        session.open(entry)
    }

    private fun beginScan() {
        cancelScan()
        found.clear(); selected.clear(); rowsBox.removeAllViews()
        emptyView.visibility = View.GONE
        progressView.visibility = View.VISIBLE
        val hosts = AddressPlan.hosts(AddressPlan.deviceIpv4())
        noNetwork = hosts.isEmpty()
        if (noNetwork) {
            scanning = false
            progressView.setText(R.string.firstrun_no_network)
            refreshContinue()
            return
        }
        scanning = true
        scanBtn.setText(R.string.firstrun_stop_scan)
        stoppedView.visibility = View.GONE
        progressView.setText(R.string.firstrun_scanning)
        refreshContinue()
        val gen = ++generation
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        cancelFlag = cancel
        val scan = FirstRunScan(
            connect = { h, p -> try { Socket().use { it.connect(InetSocketAddress(h, p), CONNECT_MS); true } } catch (e: Exception) { false } },
            get = DirectHttp::get,
        )
        val p = Executors.newFixedThreadPool(PARALLEL)
        pool = p // assigned here, before the worker starts, so a cancel can never miss it
        main.postDelayed(deadline, FirstRunScan.DEADLINE_MS)
        worker = Thread({
            try {
                scan.scan(
                    hosts, { cancel.get() },
                    { done, total -> main.post { if (gen == generation) onProgress(done, total) } },
                    { f -> main.post { if (gen == generation) onFound(f) } },
                    { tasks -> try { p.invokeAll(tasks.map { t -> Callable { t() } }) } catch (e: InterruptedException) { /* cancelled */ } },
                )
            } finally { p.shutdownNow() }
        }, "firstrun-scan").also { it.isDaemon = true; it.start() }
    }

    /** Fires 30 s after the press: the scan logic has already stopped itself by its clock; this ends the wait on screen. */
    private val deadline = Runnable { if (scanning) stopScan(timedOut = true) }

    /** Cancels like back does, then leaves what was found so far on screen under the normal heading. */
    private fun stopScan(timedOut: Boolean) {
        cancelScan()
        progressView.text = if (found.isNotEmpty()) context.getString(R.string.firstrun_found_title) else ""
        progressView.visibility = if (found.isNotEmpty()) View.VISIBLE else View.GONE
        stoppedView.visibility = if (timedOut) View.VISIBLE else View.GONE
        refreshContinue()
    }

    /** The activity left the foreground: a running scan stops; the results stay and SCAN AGAIN is there. */
    fun onLeaveForeground() { if (onResults && scanning) stopScan(timedOut = false) }

    private fun cancelScan() {
        main.removeCallbacks(deadline)
        generation++
        cancelFlag?.set(true); cancelFlag = null
        pool?.shutdownNow(); pool = null
        worker?.interrupt(); worker = null
        scanning = false
    }

    private fun onProgress(done: Int, total: Int) {
        if (done < total) {
            progressView.text = context.getString(R.string.firstrun_scanning) + "  " + context.getString(R.string.firstrun_progress, done, total)
            return
        }
        main.removeCallbacks(deadline)
        scanning = false
        progressView.text = if (found.isNotEmpty()) context.getString(R.string.firstrun_found_title) else ""
        progressView.visibility = if (found.isNotEmpty()) View.VISIBLE else View.GONE
        refreshContinue()
    }

    private fun onFound(f: FoundServer) {
        found += f
        selected += f.baseUrl
        rowsBox.addView(row(f))
        refreshContinue()
    }

    private fun row(f: FoundServer): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(8), 0, dp(8))
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val check = CheckBox(context).apply {
            text = "${f.host}:${f.port}"
            setTextColor(WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            isChecked = true
            minHeight = dp(48)
            setOnCheckedChangeListener { _, on -> if (on) selected += f.baseUrl else selected -= f.baseUrl; refreshContinue() }
        }
        top.addView(check, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(context).apply {
            text = FirstRunText.chip(f.kind)
            setTextColor(WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(CHIP) }
        })
        box.addView(top)
        box.addView(text(f.capability, 14f, GREY).also { it.setPadding(dp(8), 0, 0, 0) })
        return box
    }

    private fun refreshContinue() {
        if (!::continueBtn.isInitialized) return
        val r = FirstRunContinue.resolve(selected.toList(), addBox.text.toString())
        continueBtn.isEnabled = ScanControls.continueEnabled(scanning, r)
        scanBtn.setText(when (ScanControls.scanButton(scanning, session.scanPressed)) {
            ScanControls.ScanButton.SCAN_FIRST -> R.string.firstrun_scan_first
            ScanControls.ScanButton.STOP -> R.string.firstrun_stop_scan
            ScanControls.ScanButton.RESCAN -> R.string.firstrun_rescan
        })
        continueBtn.alpha = if (continueBtn.isEnabled) 1f else 0.4f
        val err = when (r) {
            is FirstRunContinue.Result.Rejected -> r.message
            FirstRunContinue.Result.TooMany -> context.getString(R.string.firstrun_too_many, LlamaEndpoints.MAX)
            else -> null
        }
        errorView.text = err ?: ""
        errorView.visibility = if (err != null) View.VISIBLE else View.GONE
        if (session.scanPressed && !scanning && !noNetwork && found.isEmpty()) emptyView.visibility = View.VISIBLE
    }

    private fun finishWithSelection() {
        val r = FirstRunContinue.resolve(selected.toList(), addBox.text.toString())
        if (ScanControls.continueEnabled(scanning, r)) { cancelScan(); onContinue((r as FirstRunContinue.Result.Ready).raw) }
    }

    // ---------------------------------------------------------------- building blocks

    private fun setContent(col: View) {
        root.removeAllViews()
        val wrap = LinearLayout(context).apply { gravity = Gravity.CENTER_HORIZONTAL; addView(col) }
        val scroll = ScrollView(context).apply { isFillViewport = true; addView(wrap, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        root.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun column(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(24))
        layoutParams = LinearLayout.LayoutParams(minOf(dp(560), context.resources.displayMetrics.widthPixels), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun text(res: Int, sp: Float, color: Int, bold: Boolean = false) = text(context.getString(res), sp, color, bold)

    private fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(res: Int, primary: Boolean, click: () -> Unit) = Button(context).apply {
        setText(res)
        isAllCaps = false
        setTextColor(WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        minHeight = dp(56); minimumHeight = dp(56)
        background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(if (primary) ACCENT else CHIP) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener { click() }
    }

    private fun gap(v: View) { (v.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12) }

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val CONNECT_MS = 400
        const val PARALLEL = 32
        val BG = Color.parseColor("#0B0F14")
        val WHITE = Color.parseColor("#F2F5F8")
        val GREY = Color.parseColor("#A7B0BA")
        val CHIP = Color.parseColor("#26303B")
        val ACCENT = Color.parseColor("#1F6FEB")
    }
}
