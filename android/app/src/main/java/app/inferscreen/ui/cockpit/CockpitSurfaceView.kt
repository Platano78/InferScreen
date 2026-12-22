package app.inferscreen.ui.cockpit

import android.content.Context
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.net.cockpit.CockpitPermissionAsk
import app.inferscreen.net.cockpit.CockpitSessionSummary
import app.inferscreen.net.cockpit.CockpitUsage
import app.inferscreen.net.cockpit.CockpitUsageLimit
import java.util.Locale

/** Idea 27, slice D: [app.inferscreen.ui.arbiter.SurfaceArbiter]'s COCKPIT surface --
 *  the session lanes + usage rail. Three lanes side by side (NEEDS YOU, WORKING, DONE + IDLE, split
 *  by [splitIntoLanes]), each with its own vertical ScrollView, so a session that needs the owner
 *  sits in its own column and cannot be scrolled away by scrolling another lane. Fixed styling
 *  (`layout_cockpit*.xml`), same rule as [AskCardView]/identityBadge: this overlays every
 *  presenter and never reads a theme token.
 *
 *  Zero-alloc discipline is scoped to [tick]: a lane's rows are inflated (allocating) only when
 *  its pushed items or their order actually change -- a push with the same keys in the same order
 *  restamps the rows already on screen -- and [tick] only writes an age TextView whose string
 *  changed. Visibility-keyed: [tick] is a no-op the instant this view isn't [VISIBLE], so nothing
 *  keeps recomputing ages once MainActivity hides the surface -- there is no self-scheduling timer
 *  here to leak, [tick] is always externally driven off the app's existing 1s loop.
 *
 *  Swallows every touch (`isClickable = true`, no-op listener) so a tap here never falls through
 *  to the presenter mounted underneath -- a plain tap on the header/rail/empty space does
 *  nothing; a tap ON a session row opens [CockpitSessionDetailView] instead (idea 27 slice G4).
 *
 *  Paging: [CockpitSwipeRoot] only intercepts a drag that is past the slop and horizontal-dominant
 *  (`SwipePagerLogic.startsDrag`), so a vertical drag reaches the lane's ScrollView untouched. And
 *  once a ScrollView starts scrolling it asks its parents not to intercept for the rest of that
 *  gesture.
 *
 *  Slice G4: [detail] is a second full-size child added AFTER the inflate above, so it draws on
 *  top by construction (plain `FrameLayout` z-order, no elevation trick needed) -- cockpit-
 *  surface-internal per the team-lead ruling, never its own arbiter rung. [onVisibilityAggregated]
 *  drops it, and the expanded dormant list, the instant this whole surface stops being shown
 *  (leaving COCKPIT via swipe or an ambient transition), same "nothing survives a hide" law
 *  [DeckSurfaceView] already documents for its icon cache. */
class CockpitSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val sessionCountView: TextView
    private val emptyView: TextView
    private val lanesContainer: LinearLayout
    private val usageRail: LinearLayout
    private val detail: CockpitSessionDetailView
    private val density = resources.displayMetrics.density

    /** Everything one row needs to be restamped in place: its views plus the summary it was last
     *  bound to, so a push can diff against it and skip every write whose value has not moved.
     *  [tick] restamps the age from here too, without re-walking the lane's children. */
    private class BoundRow(
        val id: String,
        val row: View,
        val accent: View,
        val name: TextView,
        val agent: TextView,
        val state: TextView,
        val model: TextView,
        val tokens: TextView,
        val context: TextView,
        val ctxFill: View,
        val age: TextView,
        var ageText: String,
        var summary: CockpitSessionSummary,
    )

    /** One of the three lanes: its views, plus what it currently shows (the keys of its items, and
     *  the bound row for each, null for the dormant toggle) so a push can tell a shape change from
     *  a plain restamp. */
    private class Lane(
        val count: TextView,
        val sub: TextView,
        val empty: TextView,
        val rows: LinearLayout,
        val emptyText: String,
    ) {
        var keys: Array<String> = emptyArray()
        var bound: Array<BoundRow?> = emptyArray()
        var toggle: TextView? = null
    }

    private val needsLane: Lane
    private val workingLane: Lane
    private val restLane: Lane
    private val lanes: List<Lane>

    /** The last push, kept so a toggle tap can re-render without waiting for a snapshot. */
    private var lastSessions: List<CockpitSessionSummary> = emptyList()
    private var lastNowMs: Long = 0L

    /** The dormant list's expansion. Survives snapshot pushes; resets when the view is hidden. */
    private var dormantExpanded = false

    private var lastHeader: String? = null

    /** The usage rail's equivalent of [BoundRow]: the views of one tape plus the `key` it was
     *  built for, so [showUsage] can tell a shape change (which needs LayoutInflater) from a
     *  plain restamp of the same tapes in place. */
    private class UsageTile(
        val key: String?,
        val view: View,
        val label: TextView,
        val pct: TextView,
        val fill: View,
        val pace: View,
        val detail: TextView,
        var limit: CockpitUsageLimit,
        var pacePct: Int?,
    )

    private var usageTiles: List<UsageTile> = emptyList()

    /** The last `limits` list and stale flag [showUsage] rendered, so an identical push is a no-op. */
    private var lastLimits: List<CockpitUsageLimit>? = null
    private var lastStale: Boolean = false

    /** Idea 27 slice G4: MainActivity wires this to resolve liveAsk/cachedAsk and call
     *  [showSessionDetail] -- this view holds neither the AskQueue nor the ask cache itself. */
    var onSessionTapped: (CockpitSessionSummary) -> Unit = {}

    /** (requestId, decision) -- forwarded straight through from the embedded detail's own
     *  embedded [AskCardView], same shape as MainActivity's top-level `askCard.onDecision`. */
    var onSessionDecision: (String, String) -> Unit = { _, _ -> }

    init {
        LayoutInflater.from(context).inflate(R.layout.layout_cockpit, this, true)
        sessionCountView = findViewById(R.id.cockpitSessionCount)
        emptyView = findViewById(R.id.cockpitEmpty)
        lanesContainer = findViewById(R.id.cockpitLanes)
        needsLane = buildLane("NEEDS YOU", "approvals and questions", LANE_NEEDS, "nothing needs you")
        workingLane = buildLane("WORKING", "in progress", LANE_WORKING, "nothing running")
        restLane = buildLane("DONE + IDLE", "", LANE_REST, "nothing idle")
        lanes = listOf(needsLane, workingLane, restLane)
        usageRail = findViewById(R.id.cockpitUsageRail)
        isClickable = true
        setOnClickListener { /* swallow -- see the class doc */ }
        detail = CockpitSessionDetailView(context)
        detail.visibility = GONE
        detail.onClose = { detail.hide() }
        detail.onDecision = { requestId, decision -> onSessionDecision(requestId, decision) }
        addView(detail, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun buildLane(title: String, sub: String, color: Int, emptyText: String): Lane {
        val v = LayoutInflater.from(context).inflate(R.layout.layout_cockpit_lane, lanesContainer, false)
        val count = v.findViewById<TextView>(R.id.laneCount)
        val titleView = v.findViewById<TextView>(R.id.laneTitle)
        val subView = v.findViewById<TextView>(R.id.laneSub)
        v.findViewById<View>(R.id.laneRule).setBackgroundColor(color)
        count.setTextColor(color)
        titleView.setTextColor(color)
        titleView.text = title
        subView.text = sub
        val empty = v.findViewById<TextView>(R.id.laneEmpty)
        empty.text = emptyText
        lanesContainer.addView(v)
        return Lane(count, subView, empty, v.findViewById(R.id.laneRows), emptyText)
    }

    /** MainActivity calls this on [onSessionTapped]'s callback, having resolved [liveAsk]
     *  (AskQueue) and [cachedAsk] (`lastAskBySession`) itself. */
    fun showSessionDetail(session: CockpitSessionSummary, liveAsk: CockpitPermissionAsk?, cachedAsk: CockpitPermissionAsk?, sessionName: String, nowMs: Long) {
        detail.show(session, liveAsk, cachedAsk, sessionName, nowMs)
    }

    /** Idea 27 slice G4/D: [onVisibilityAggregated] below is what actually enforces "leaving
     *  COCKPIT drops the detail" -- this is the same effect reachable directly (the detail's own
     *  back button). */
    fun hideSessionDetail() {
        detail.hide()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            detail.hide()
            if (dormantExpanded) {
                dormantExpanded = false
                if (lastSessions.isNotEmpty()) render()
            }
        }
    }

    /** MainActivity calls this once per snapshot push (the full list; this view splits it into
     *  lanes itself), never on every tick -- inflating rows is the allocating half of this view's
     *  work, deliberately kept off the 1s loop, and skipped per lane when its items keep the same
     *  keys in the same order. */
    fun showSessions(sessions: List<CockpitSessionSummary>, nowMs: Long) {
        lastSessions = sessions
        lastNowMs = nowMs
        render()
    }

    private fun render() {
        val sessions = lastSessions
        val nowMs = lastNowMs
        emptyView.visibility = if (sessions.isEmpty()) VISIBLE else GONE
        lanesContainer.visibility = if (sessions.isEmpty()) GONE else VISIBLE
        if (sessions.isEmpty()) {
            setHeader(sessionCountText(0), null)
            for (lane in lanes) clearLane(lane)
            return
        }
        val split = splitIntoLanes(sessions, nowMs)
        setHeader(sessionCountText(sessions.size), needYouText(split.needs.size))

        applyLane(needsLane, split.needs.map { RestItem(it, 0, false) }, nowMs)
        applyLane(workingLane, split.working.map { RestItem(it, 0, false) }, nowMs)
        applyLane(restLane, restItems(split, dormantExpanded), nowMs)

        setIfChanged(needsLane.count, split.needs.size.toString())
        setIfChanged(workingLane.count, split.working.size.toString())
        setIfChanged(restLane.count, split.restCount.toString())
        setIfChanged(restLane.sub, restSubLine(split))
    }

    /** "22 sessions · 3 need you", the second part amber and absent at zero. Rebuilt only when the
     *  text changes. */
    private fun setHeader(total: String, needs: String?) {
        val text = if (needs == null) total else "$total · $needs"
        if (text == lastHeader) return
        lastHeader = text
        if (needs == null) {
            sessionCountView.text = text
        } else {
            val sb = SpannableStringBuilder(text)
            sb.setSpan(
                ForegroundColorSpan(LANE_NEEDS), text.length - needs.length, text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            sessionCountView.text = sb
        }
    }

    private fun clearLane(lane: Lane) {
        if (lane.keys.isNotEmpty()) {
            lane.rows.removeAllViews()
            lane.keys = emptyArray()
            lane.bound = emptyArray()
            lane.toggle = null
        }
    }

    /** The hot path: a push whose items are the same keys in the same order restamps the rows
     *  already on screen. Only a real shape change (a session joining, leaving or reordering, the
     *  dormant toggle appearing) pays for LayoutInflater again. */
    private fun applyLane(lane: Lane, items: List<RestItem>, nowMs: Long) {
        val v = if (items.isEmpty()) VISIBLE else GONE
        if (lane.empty.visibility != v) lane.empty.visibility = v
        val sameShape = items.isNotEmpty() && items.size == lane.keys.size &&
            items.indices.all { items[it].key == lane.keys[it] }
        if (sameShape) {
            for (i in items.indices) {
                val item = items[i]
                val s = item.session
                if (s != null) lane.bound[i]?.let { applySummary(it, s, nowMs, force = false) }
                else lane.toggle?.let { setIfChanged(it, dormantToggleText(item.dormantCount, item.expanded)) }
            }
            return
        }
        lane.rows.removeAllViews()
        lane.toggle = null
        lane.keys = Array(items.size) { items[it].key }
        lane.bound = arrayOfNulls(items.size)
        for (i in items.indices) {
            val item = items[i]
            val s = item.session
            if (s != null) {
                val b = inflateRow(lane, s, nowMs)
                lane.bound[i] = b
            } else {
                lane.toggle = inflateToggle(lane, item)
            }
        }
    }

    private fun inflateToggle(lane: Lane, item: RestItem): TextView {
        val tv = TextView(context).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FF8A837E"))
            minHeight = (40 * density).toInt()
            text = dormantToggleText(item.dormantCount, item.expanded)
            setOnClickListener {
                dormantExpanded = !dormantExpanded
                render()
            }
        }
        lane.rows.addView(tv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return tv
    }

    private fun inflateRow(lane: Lane, s: CockpitSessionSummary, nowMs: Long): BoundRow {
        val row = LayoutInflater.from(context).inflate(R.layout.layout_cockpit_row, lane.rows, false)
        val age: TextView = row.findViewById(R.id.cockpitRowAge)
        val bound = BoundRow(
            id = s.id,
            row = row,
            accent = row.findViewById(R.id.cockpitRowAccent),
            name = row.findViewById(R.id.cockpitRowName),
            agent = row.findViewById(R.id.cockpitRowAgent),
            state = row.findViewById(R.id.cockpitRowState),
            model = row.findViewById(R.id.cockpitRowModel),
            tokens = row.findViewById(R.id.cockpitRowTokens),
            context = row.findViewById(R.id.cockpitRowContext),
            ctxFill = row.findViewById(R.id.cockpitRowCtxFill),
            age = age,
            ageText = "",
            summary = s,
        )
        // Idea 27 slice G4: "Opened by tapping a session tile" (SessionDetail.tsx:23) --
        // unconditional, every row. The listener reads [bound.summary] rather than a captured
        // snapshot, so a row that survives a push (the in-place path) still opens the latest.
        row.setOnClickListener { onSessionTapped(bound.summary) }
        applySummary(bound, s, nowMs, force = true)
        lane.rows.addView(row)
        return bound
    }

    /** Writes one session onto an already-inflated row. `force` is true on the fresh-inflate
     *  path (every field written, since the views just came from the layout default) and false
     *  on the in-place path, where each write is skipped unless its value actually moved. */
    private fun applySummary(b: BoundRow, s: CockpitSessionSummary, nowMs: Long, force: Boolean) {
        // Every row carries an agent chip, PI or CLAUDE. A pi row also loses the redundant "pi "
        // name prefix and gets a faint teal wash behind the whole row. The chip and wash are
        // written on inflate and afterwards only when the row's kind flips, so a steady list
        // never re-lays out on a snapshot.
        val pi = SessionRowStyle.isPi(s)
        val kindChanged = force || SessionRowStyle.isPi(b.summary) != pi
        setIfChanged(b.name, SessionRowStyle.displayName(s))
        if (kindChanged) {
            b.agent.visibility = View.VISIBLE
            b.agent.text = SessionRowStyle.agentLabel(s)
            b.agent.setBackgroundResource(if (pi) R.drawable.agent_chip_pi else R.drawable.agent_chip_claude)
            b.agent.setTextColor(if (pi) AGENT_TEXT_PI else AGENT_TEXT_CLAUDE)
            b.row.setBackgroundColor(if (pi) SessionRowStyle.PI_TINT else CARD_BG)
        }
        // SessionGrid.tsx:109's `animate-breathe` on the attention label -- reuses this codebase's
        // one sanctioned motion idiom (DeckSurfaceView.BREATHE_ANIMATION, the LOADING-tile breathe)
        // rather than a second animation. startAnimation on an already-animating view would
        // reset the cycle, so the null check is what keeps a steady state steady.
        if (s.state == "attention") {
            if (b.state.animation == null) b.state.startAnimation(DeckSurfaceView.BREATHE_ANIMATION)
        } else b.state.clearAnimation()
        // A busy row is in the WORKING lane, whose header already says it: hide the word so the
        // name gets the width. Other lanes keep theirs (APPROVE / AT TERMINAL / WAITING carry news).
        val stateVis = if (s.state == "busy") View.GONE else View.VISIBLE
        if (b.state.visibility != stateVis) b.state.visibility = stateVis
        setIfChanged(b.state, rowStateWord(s))
        if (force || b.summary.state != s.state) {
            b.state.setTextColor(stateWordColor(s.state))
            b.accent.setBackgroundColor(stateAccent(s.state))
        }
        val mw = modelLine(s.model, s.via, pi)
        if (mw == null) {
            if (b.model.visibility != View.GONE) b.model.visibility = View.GONE
        } else {
            setIfChanged(b.model, mw)
            if (b.model.visibility != View.VISIBLE) b.model.visibility = View.VISIBLE
        }
        setIfChanged(b.tokens, tokensText(s.tokensIn, s.tokensOut))
        val pct = s.context?.let { Math.round(it * 100) }
        setIfChanged(b.context, pct?.let { "$it%" } ?: "--")
        if (force || b.summary.context != s.context) applyContextBar(b, s.context)
        val age = cockpitAgeShort(s.lastActivityTs, nowMs)
        if (b.ageText != age) {
            b.ageText = age
            b.age.text = age
        }
        val alpha = if (isDormant(s, nowMs)) DORMANT_ALPHA else 1f
        if (b.row.alpha != alpha) b.row.alpha = alpha
        b.summary = s
    }

    /** The slim context bar: fixed-width track, the fill's width and tone from the reading. An
     *  unknown reading draws an empty bar (the text beside it says "--"). */
    private fun applyContextBar(b: BoundRow, ctx: Double?) {
        val frac = ctx?.coerceIn(0.0, 1.0) ?: 0.0
        val w = (CTX_TRACK_DP * density * frac).toInt()
        val lp = b.ctxFill.layoutParams
        if (lp.width != w) {
            lp.width = w
            b.ctxFill.layoutParams = lp
        }
        b.ctxFill.setBackgroundColor(
            when (gaugeToneFor(ctx)) {
                GaugeArcView.Tone.RED -> Color.parseColor("#EF4444")
                GaugeArcView.Tone.AMBER -> Color.parseColor("#FBBF24")
                GaugeArcView.Tone.NEUTRAL -> Color.parseColor("#D6D3D1")
            },
        )
    }

    /** TextView.setText with an equal string still walks the layout path, and on a token push
     *  most rows have not moved -- so compare first and write only on a real change. */
    private fun setIfChanged(tv: TextView, text: String) {
        if (tv.text.toString() != text) tv.text = text
    }

    /** Restamps every visible row's age -- MainActivity's 1s tick, forwarded unconditionally
     *  (same discipline as [AskCardView.tick]); the [VISIBLE] guard is this view's whole
     *  "nothing ticking after hide" story, see the class doc. A string that did not change is not
     *  written, and a usage pace mark is only redone when its rounded percent moved. */
    fun tick(nowMs: Long) {
        lastNowMs = nowMs
        if (visibility != VISIBLE) return
        for (lane in lanes) {
            for (row in lane.bound) {
                if (row == null) continue
                val age = cockpitAgeShort(row.summary.lastActivityTs, nowMs)
                if (row.ageText != age) {
                    row.ageText = age
                    row.age.text = age
                }
            }
        }
        for (t in usageTiles) {
            if (pacePctOf(t.limit, nowMs) != t.pacePct) applyUsage(t, t.limit, lastStale, nowMs)
        }
        detail.tick(nowMs)
    }

    private fun pacePctOf(limit: CockpitUsageLimit, nowMs: Long): Int? =
        paceFraction(limit.resetsAtMs, limit.windowMs, nowMs)?.let { Math.round(it * 100).toInt() }

    /** Idea 27, slice D: the usage rail -- ported from `UsageRail.tsx`. An empty/absent
     *  `limits` list hides the whole rail rather than showing a broken one (the reference's own
     *  rule: "Hide rather than show a broken rail"). A stale reading dims the rail and prefixes
     *  each detail line with "STALE · ". */
    fun showUsage(usage: CockpitUsage) {
        // This runs on every usage push AND on every entry into COCKPIT, so it lands mid swipe:
        // inflating three tapes is ~30ms of main thread for a screen that did not change. An
        // identical limits list AND stale flag is a pure no-op, and the same keys in the same
        // order are restamped in place; only a real shape change pays for LayoutInflater again
        // (same discipline as the lanes).
        if (usage.limits == lastLimits && usage.stale == lastStale &&
            (usageRail.childCount > 0 || (usage.limits.isEmpty() && usageRail.visibility == GONE))
        ) return
        lastStale = usage.stale
        val railAlpha = if (usage.stale) 0.5f else 1f
        if (usageRail.alpha != railAlpha) usageRail.alpha = railAlpha
        if (usage.limits.isEmpty()) {
            usageRail.removeAllViews()
            usageTiles = emptyList()
            usageRail.visibility = GONE
            lastLimits = usage.limits
            return
        }
        val nowMs = if (lastNowMs != 0L) lastNowMs else System.currentTimeMillis()
        val sameShape = usageTiles.size == usage.limits.size &&
            usage.limits.indices.all { usageTiles[it].key == usage.limits[it].key }
        if (sameShape) {
            for (i in usage.limits.indices) applyUsage(usageTiles[i], usage.limits[i], usage.stale, nowMs)
            usageRail.visibility = VISIBLE
        } else {
            usageRail.removeAllViews()
            usageTiles = usage.limits.map { inflateUsageTile(it, usage.stale, nowMs) }
            usageRail.visibility = VISIBLE
        }
        lastLimits = usage.limits
    }

    private fun inflateUsageTile(limit: CockpitUsageLimit, stale: Boolean, nowMs: Long): UsageTile {
        val tile = LayoutInflater.from(context).inflate(R.layout.layout_cockpit_usage_tile, usageRail, false)
        val bound = UsageTile(
            key = limit.key,
            view = tile,
            label = tile.findViewById(R.id.usageTileLabel),
            pct = tile.findViewById(R.id.usageTilePct),
            fill = tile.findViewById(R.id.usageTileFill),
            pace = tile.findViewById(R.id.usageTilePace),
            detail = tile.findViewById(R.id.usageTileDetail),
            limit = limit,
            pacePct = null,
        )
        (bound.fill.parent as? View)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyFillWidth(bound) }
        applyUsage(bound, limit, stale, nowMs)
        usageRail.addView(tile)
        return bound
    }

    /** Sizes a usage bar's fill to its remembered percentage of the track, and puts the pace tick
     *  at its remembered percentage. Does nothing until the track has a width, and only touches
     *  the layout params when a value actually changes. */
    private fun applyFillWidth(t: UsageTile) {
        val track = t.fill.parent as? View ?: return
        if (track.width <= 0) return
        val pct = t.fill.tag as? Int ?: return
        val w = track.width * pct / 100
        if (t.fill.layoutParams.width != w) t.fill.layoutParams = t.fill.layoutParams.apply { width = w }
        val pace = t.pacePct
        if (pace != null) {
            val lp = t.pace.layoutParams as FrameLayout.LayoutParams
            val left = (track.width * pace / 100 - lp.width / 2).coerceIn(0, track.width - lp.width)
            if (lp.leftMargin != left) {
                lp.leftMargin = left
                t.pace.layoutParams = lp
            }
        }
    }

    /** Writes one limit onto an already-inflated tape. The fill width is re-posted every time
     *  (it is derived from `pct`, so it can move on every apply), while the text writes go
     *  through [setIfChanged] so an unchanged string never walks the layout path again. */
    private fun applyUsage(t: UsageTile, limit: CockpitUsageLimit, stale: Boolean, nowMs: Long) {
        t.limit = limit
        val used = limit.used ?: 0.0
        val pct = Math.round(used * 100).coerceAtLeast(0)
        val tone = usageTone(used)
        setIfChanged(t.label, limit.label ?: limit.key ?: "")
        setIfChanged(t.pct, "$pct%")
        t.pct.setTextColor(usageTextTone(used))
        t.fill.setBackgroundColor(tone)
        // The width is a fraction of the track, and the track may not have been laid out yet (the
        // tiles are built in the background while COCKPIT is hidden): remember the fraction on
        // the fill and apply it now if the track has a width, and again whenever the track is
        // laid out (see inflateUsageTile).
        t.fill.tag = pct.coerceAtMost(100).toInt()
        val pace = pacePctOf(limit, nowMs)
        t.pacePct = pace
        val paceVis = if (pace == null) GONE else VISIBLE
        if (t.pace.visibility != paceVis) t.pace.visibility = paceVis
        applyFillWidth(t)
        setIfChanged(t.detail, usageDetailLine(limit.detail, pace, stale))
    }

    private fun stateAccent(state: String?): Int = when (state) {
        "attention" -> LANE_NEEDS
        "busy" -> LANE_WORKING
        "celebrate" -> LANE_REST
        else -> Color.parseColor("#44403C")
    }

    private fun stateWordColor(state: String?): Int = when (state) {
        "attention", "busy", "celebrate" -> stateAccent(state)
        else -> Color.parseColor("#78716C")
    }

    /** `UsageRail.tsx:9-13`'s `bar` colour -- `bg-red-500`/`bg-amber-400`/`bg-emerald-500`. */
    private fun usageTone(used: Double): Int = when {
        used >= 0.9 -> Color.parseColor("#EF4444")
        used >= 0.75 -> Color.parseColor("#FBBF24")
        else -> Color.parseColor("#10B981")
    }

    /** Idea 27 slice F fidelity fix: `UsageRail.tsx:9-13`'s `text` colour is its OWN, lighter
     *  tone -- `text-red-300`/`text-amber-300`/`text-stone-300` -- not the bar's `bg-*-500/400`
     *  shade. [applyUsage] was reusing [usageTone] for both, which is a literal-colour miss
     *  on the percentage number specifically (the bar itself was already correct). */
    private fun usageTextTone(used: Double): Int = when {
        used >= 0.9 -> Color.parseColor("#FCA5A5")
        used >= 0.75 -> Color.parseColor("#FCD34D")
        else -> Color.parseColor("#D6D3D1")
    }

    companion object {
        /** SessionGrid.tsx's `border-amber-400`/`bg-amber-400` attention accent -- kept so
         *  [ui.PatchbayPresenter]'s attention chip can reuse the exact literal. */
        const val ATTENTION_COLOR = "#FBBF24"

        /** Lane colours: NEEDS YOU amber, WORKING cyan, DONE + IDLE green. */
        private val LANE_NEEDS = Color.parseColor("#FFB020")
        private val LANE_WORKING = Color.parseColor("#22D3EE")
        private val LANE_REST = Color.parseColor("#34D399")

        /** Row card colour (matches layout_cockpit_row.xml); a pi row washes it teal. */
        private val CARD_BG = Color.parseColor("#14110F")

        /** Width of the context bar's track in dp (layout_cockpit_row.xml). */
        private const val CTX_TRACK_DP = 36

        /** Agent chip text colours, matching the chip drawables' edges. */
        private val AGENT_TEXT_PI = 0xFF5EEAD4.toInt()
        private val AGENT_TEXT_CLAUDE = 0xFFF0A285.toInt()
    }
}

/** The row's state word. A timed-out hold leaves attention with no pending ask; the daemon's
 *  `permissionElsewhere` says the real dialog is at the terminal. */
internal fun cockpitStateLabel(s: CockpitSessionSummary): String = when {
    s.state == "attention" && s.pendingPermission -> "APPROVE"
    s.state == "attention" && s.permissionElsewhere != null -> "AT TERMINAL"
    s.state == "attention" -> "WAITING"
    else -> (s.state ?: "idle").uppercase(Locale.US)
}
