package app.inferscreen.ui.board

import android.os.SystemClock
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.RealElapsedClock
import app.inferscreen.net.FetchResult
import app.inferscreen.net.cockpit.CockpitSnapshot
import app.inferscreen.net.cockpit.CockpitUsage
import app.inferscreen.owner.DetailLevel
import app.inferscreen.ui.ModelFlip
import app.inferscreen.ui.PanelTheme
import app.inferscreen.ui.Presenter

/** THE BOARD (PresenterKind BOARD): a split-flap departure board. This class only feeds [BoardModel] (every rule) and
 *  hands the resulting [BoardFrame] to [BoardView] (every pixel). Same expression of the same facts as the other looks:
 *  seat and host meaning comes from SeatSemantics, the NO SIGNAL rule from SceneRules, the lanes from CockpitLanes.
 *
 *  The palette is fixed (near-black, off-white flaps, one amber accent), so [applyTheme] has nothing to do. */
class BoardPresenter : Presenter {
    private var view: BoardView? = null
    private var lastDoc: FleetDoc? = null // the last document: its structure stays on screen when the feed goes unknown
    private var feedOk = false
    private var forced: Double? = null
    private var anchor: AgeAnchor? = null
    private var usage: CockpitUsage? = null
    private var snapshot: CockpitSnapshot? = null
    private var snapshotAtElapsed = 0L
    private var attention = 0
    private var agentsAvailable = true
    private var detail = DetailLevel.FULL
    private var lowMotion = false
    private var visible = false
    private var scale = RateScale()
    private var tapGate: (() -> Boolean)? = null
    private var rowTap: ((String) -> Unit)? = null

    /** What the public build writes on the row for servers with nothing loaded: an invitation when a tap there opens
     *  the load sheet, else the plain fact. Null (the private builds) keeps the counted "EMPTY BAY" wording. */
    var emptyText: (() -> String?)? = null

    /** Row taps (the model sheet). [gate] is asked at every touch DOWN; false leaves the touch to everyone else. */
    fun setRowTap(gate: () -> Boolean, onTap: (String) -> Unit) {
        tapGate = gate; rowTap = onTap
        view?.let { it.tapGate = gate; it.onRowTap = onTap }
    }

    override fun mount(container: ViewGroup, theme: PanelTheme) {
        scale = RateScale()
        val v = BoardView(container.context).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            onFitChanged = { rebuild() }
            onMinute = { rebuild() }
            tapGate = this@BoardPresenter.tapGate
            onRowTap = rowTap
            setDetail(detail)
            setLowMotion(lowMotion)
            setVisibleToUser(visible)
        }
        container.addView(v)
        view = v
        rebuild()
    }

    override fun render(result: FetchResult, anchor: AgeAnchor, forcedIntensity: Double?) {
        val doc = (result as? FetchResult.Success)?.doc
        forced = forcedIntensity
        feedOk = BoardModel.feedKnown(doc, forcedIntensity)
        if (doc != null) lastDoc = doc
        this.anchor = anchor
        rebuild()
    }

    /** Daemon-clock "now": the snapshot's own server time carried forward, else the wall clock. */
    private fun nowMs(): Long {
        val s = snapshot?.serverNowMs ?: return System.currentTimeMillis()
        return s + (SystemClock.elapsedRealtime() - snapshotAtElapsed)
    }

    private fun rebuild() {
        val v = view ?: return
        val now = nowMs()
        val ambient = detail == DetailLevel.AMBIENT
        val doc = lastDoc
        val rows = if (doc == null) emptyList() else BoardModel.buildRows(
            doc, feedOk, anchor ?: AgeAnchor(RealElapsedClock), scale, v.maxRows(), emptyText?.invoke(),
        )
        val agents = BoardModel.agents(agentsAvailable, snapshot, usage, now, ambient)
        val strip = agents.strip
        val status = BoardModel.status(
            feedOk, if (feedOk) doc else null, forced, attention,
            seatBusy = rows.any { it.dot == BoardDot.CYAN }, sessionWorking = (strip?.working ?: 0) > 0,
        )
        val downTag = if (feedOk) BoardModel.downTag(doc) else null
        v.setFrame(
            BoardFrame(
                status = status,
                downTag = downTag,
                loadTag = if (feedOk && downTag == null) BoardModel.loadTag(doc, status) else null,
                sim = forced != null,
                rows = rows,
                strip = strip,
                sessionLines = agents.sessionLines,
                usage = agents.usage,
                agents = agents.shown,
            ),
        )
    }

    override fun setSessionAttention(count: Int) {
        attention = count
        rebuild()
    }

    override fun setAgentsAvailable(available: Boolean) {
        agentsAvailable = available
        rebuild()
    }

    override fun setSessions(snapshot: CockpitSnapshot?) {
        this.snapshot = snapshot
        snapshotAtElapsed = SystemClock.elapsedRealtime()
        rebuild()
    }

    override fun setUsage(usage: CockpitUsage?) {
        this.usage = usage
        rebuild()
    }

    override fun onModelFlips(flips: List<ModelFlip>) {
        val v = view ?: return
        for (f in flips) v.startModelFlip("${f.hostId}/${f.seatId}", f.display)
    }

    override fun setDetailLevel(level: DetailLevel) {
        detail = level
        view?.setDetail(level)
        rebuild()
    }

    override fun setLowMotion(on: Boolean) {
        lowMotion = on
        view?.setLowMotion(on)
    }

    override fun setVisible(visible: Boolean) {
        this.visible = visible
        view?.setVisibleToUser(visible)
    }

    /** NO SIGNAL (no live feed) or a DOWN host: away mode restores full brightness. Same meaning as the scene's. */
    override fun hasAlarm(): Boolean = !feedOk || BoardModel.hostDown(lastDoc)

    override fun applyTheme(theme: PanelTheme) {}

    override fun unmount() {
        val v = view ?: return
        (v.parent as? ViewGroup)?.removeView(v)
        v.onFitChanged = null
        v.onMinute = null
        v.tapGate = null
        v.onRowTap = null
        view = null
    }
}
