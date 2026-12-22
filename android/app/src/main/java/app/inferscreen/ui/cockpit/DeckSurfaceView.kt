package app.inferscreen.ui.cockpit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.FleetAux
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.RealElapsedClock
import app.inferscreen.model.SeatState
import app.inferscreen.net.cockpit.DeviceInfoProtocol
import app.inferscreen.ui.SeatPresenter
import app.inferscreen.ui.STALE_FALLBACK_S
import app.inferscreen.ui.board.BoardModel
import app.inferscreen.ui.board.RateScale
import app.inferscreen.ui.cockpit.DeckLogic.CellTone
import app.inferscreen.ui.cockpit.DeckLogic.DeckTab
import app.inferscreen.ui.staleThresholdS
import org.json.JSONObject
import java.util.Locale

/** The single armed `mb.*` action: the server's single-use confirm token and when it lapses. One
 *  per deck, so only one action is ever armed (the reference's single `pending` id). */
internal data class ArmedMb(val id: String, val confirmToken: String, val deadlineElapsedMs: Long)

/**
 * Slice 4 (owner ruling 2026-12-18): [app.inferscreen.ui.arbiter.SurfaceArbiter]'s DECK
 * surface, the one model page for both machines. It replaced the separate MB page (seats, leaves,
 * aux) and CONTROL page (router tiles, compose) and is fed by the SAME single `DeviceInfoClient`
 * poll they shared.
 *
 * Top to bottom: the ON AIR band (one cell per seat, the rig, and other hosts' seats, from
 * [DeckLogic.bandCells]), a tab row (GPU-HOST, RIG, COMPOSE, with the herald and P-CREATE
 * controls on the right), then the scrolling body.
 *
 *  - GPU-HOST: the old LEAVES grid with its behaviour unchanged (dailies first, inert on the
 *    active leaf and while any seat loads, FLIPPING banner, SENT latch, [MbFlipGuard] refusal),
 *    plus the aux dots row that lived on the old AUX page.
 *  - RIG: the old router status row and server-defined buttons, unchanged ([TwoTapGate] 4 s arm,
 *    toggles with start/stop/swap, NO PRESET, optimistic loading, 5 s error flash).
 *  - COMPOSE: the old compose roster and its three verbs, unchanged.
 *
 * Two confirm mechanisms still sit underneath (the server token for `mb.*`, the local two-tap for
 * router tiles) but every armed control reads [DeckLogic.TAP_AGAIN].
 *
 * Honest data: a cell the app cannot read is "?" on a hatched cell, never EMPTY or zero (see
 * [DeckLogic]). Nothing here draws a percent, a fit bar or a time estimate.
 *
 * Icon discipline (1 GB device): one [IconCache] for the whole view, decoded with `inSampleSize`,
 * recycled the moment the view stops being shown; art-bearing renders return early while hidden,
 * state keeps updating. The tile lists are rebuilt per poll, as the two old pages did.
 */
class DeckSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val band: LinearLayout
    private val scroll: ScrollView
    private val tabViews: Map<DeckTab, TextView>
    private val bodyViews: Map<DeckTab, View>
    private val ctlSummon: View
    private val ctlSummonTop: TextView
    private val ctlSummonVerb: TextView
    private val ctlPcreate: View
    private val ctlPcreateTop: TextView
    private val ctlPcreateVerb: TextView

    private val leafHeader: TextView
    private val leavesFlippingView: TextView
    private val leavesEmptyGroup: View
    private val leavesEmptyTitle: TextView
    private val leavesEmptyDetail: TextView
    private val leafGrid: LinearLayout
    private val auxDots: LinearLayout

    private val routerStatusIcon: ImageView
    private val routerStatusView: TextView
    private val routerStatusDetail: TextView
    private val routerTiles: LinearLayout

    private val composeNoticeView: TextView
    private val composeRoster: LinearLayout
    private val composeLastResultView: TextView
    private val composeLastResultRule: View
    private val composeVerbsRule: View
    private val composeVerbDryrun: TextView
    private val composeVerbLaunch: TextView
    private val composeVerbStop: TextView

    private val icons = IconCache(context)
    private val rateScale = RateScale()

    /** Survives every poll: the selected tab is the operator's. Reset to GPU-HOST when hidden. */
    private var tab: DeckTab = DeckTab.GPU_HOST

    // ---- the `mb.*` server round-trip two-step (leaves, herald, pcreate, compose verbs) -------
    private var armedMb: ArmedMb? = null

    /** `useFireLatch.ts:19`'s `firedId` -- see [MbPageLogic.isLatched]. */
    private var firedId: String? = null

    // ---- the router local two-tap ----------------------------------------------------------
    private var armedRouterId: String? = null
    private var routerTwoTapGate = TwoTapGate()
    private var lastButtons: List<DeviceInfoProtocol.ButtonConfig>? = null
    private val errorUntilMs = HashMap<String, Long>()
    private var optimisticModelId: String? = null
    private var optimisticExpectedModel: String? = null
    private var optimisticDeadlineElapsedMs: Long = 0L

    // ---- last poll ---------------------------------------------------------------------------
    private var lastFleet: FleetDoc? = null
    private var lastRouter: DeviceInfoProtocol.RouterState? = null
    private var lastCompose: DeviceInfoProtocol.ComposeState? = null
    private var everPolled = false
    private var lastPollFailed = false
    private var lastPcreateUp = false
    private var lastSwitching: DeviceInfoProtocol.MbSwitching? = null
    private var lastSwitchingAtMs = 0L
    private var lastResultId: String? = null
    private var lastNowMs: Long = RealElapsedClock.elapsedRealtimeMs()
    private var ageAnchor: AgeAnchor = AgeAnchor(RealElapsedClock, lastNowMs)
    private var staleThreshold: Double = STALE_FALLBACK_S
    private val composeSelection = mutableListOf<String>()

    /** Whether voice is live on this panel (owner ruling 2026-08-30, [MbFlipGuard]). Every `mb.*`
     *  action is refused while it holds; router actions stay open. */
    private var voiceLive: Boolean = false

    fun setVoiceLive(live: Boolean) {
        if (voiceLive == live) return
        voiceLive = live
        renderAll()
    }

    /** [extra] is non-null only for compose verbs (the `{selection}` payload). */
    var onFireAction: (id: String, confirmToken: String?, extra: JSONObject?) -> Unit = { _, _, _ -> }

    init {
        LayoutInflater.from(context).inflate(R.layout.layout_deck, this, true)
        band = findViewById(R.id.deckBand)
        scroll = findViewById(R.id.deckScroll)
        tabViews = mapOf(
            DeckTab.GPU_HOST to findViewById(R.id.deckTabGpuHost),
            DeckTab.RIG to findViewById(R.id.deckTabRig),
            DeckTab.COMPOSE to findViewById(R.id.deckTabCompose),
        )
        bodyViews = mapOf(
            DeckTab.GPU_HOST to findViewById<View>(R.id.deckBodyMb),
            DeckTab.RIG to findViewById<View>(R.id.deckBodyRig),
            DeckTab.COMPOSE to findViewById<View>(R.id.deckBodyCompose),
        )
        ctlSummon = findViewById(R.id.deckCtlSummon)
        ctlSummonTop = findViewById(R.id.deckCtlSummonTop)
        ctlSummonVerb = findViewById(R.id.deckCtlSummonVerb)
        ctlPcreate = findViewById(R.id.deckCtlPcreate)
        ctlPcreateTop = findViewById(R.id.deckCtlPcreateTop)
        ctlPcreateVerb = findViewById(R.id.deckCtlPcreateVerb)
        leafHeader = findViewById(R.id.deckLeafHeader)
        leavesFlippingView = findViewById(R.id.deckLeavesFlipping)
        leavesEmptyGroup = findViewById(R.id.deckLeavesEmptyGroup)
        leavesEmptyTitle = findViewById(R.id.deckLeavesEmptyTitle)
        leavesEmptyDetail = findViewById(R.id.deckLeavesEmptyDetail)
        leafGrid = findViewById(R.id.deckLeafGrid)
        auxDots = findViewById(R.id.deckAuxDots)
        routerStatusIcon = findViewById(R.id.controlRouterStatusIcon)
        routerStatusView = findViewById(R.id.controlRouterStatus)
        routerStatusDetail = findViewById(R.id.controlRouterStatusDetail)
        routerTiles = findViewById(R.id.controlRouterTiles)
        composeNoticeView = findViewById(R.id.composeNotice)
        composeRoster = findViewById(R.id.composeRoster)
        composeLastResultView = findViewById(R.id.composeLastResult)
        composeLastResultRule = findViewById(R.id.composeLastResultRule)
        composeVerbsRule = findViewById(R.id.composeVerbsRule)
        composeVerbDryrun = findViewById(R.id.composeVerbDryrun)
        composeVerbLaunch = findViewById(R.id.composeVerbLaunch)
        composeVerbStop = findViewById(R.id.composeVerbStop)
        for ((target, view) in tabViews) view.setOnClickListener { onTabTap(target) }
        isClickable = true
        setOnClickListener { /* swallow -- see CockpitSurfaceView's identical note */ }
    }

    // =========================================================================================
    // Inputs from MainActivity
    // =========================================================================================

    /** Called on every `/deviceinfo/state` poll tick. [nowMs] is elapsedRealtime, matching [tick];
     *  it is also what the [AgeAnchor] anchors to, so every age rendered here is monotonic elapsed
     *  time since THIS document arrived, never a wall-clock delta (rule 6). */
    fun showState(state: DeviceInfoProtocol.DeviceInfoState?, nowMs: Long) {
        lastNowMs = nowMs
        everPolled = true
        lastPollFailed = state == null
        lastFleet = state?.fleet
        lastRouter = state?.router
        lastCompose = state?.compose
        lastPcreateUp = state?.mb?.pcreateUp == true
        lastSwitching = state?.mb?.switching
        lastSwitchingAtMs = nowMs
        lastResultId = state?.mb?.lastResult?.id
        ageAnchor = AgeAnchor(RealElapsedClock, nowMs)
        staleThreshold = staleThresholdS(state?.fleet?.pollIntervalS ?: 0.0)
        // `useOptimisticLoad`'s cleanup: disarm the giveup the instant real state agrees.
        val expected = optimisticExpectedModel
        if (expected != null && (lastRouter?.loading == expected || lastRouter?.loaded == expected)) {
            optimisticModelId = null
            optimisticExpectedModel = null
        }
        renderAll()
    }

    /** The server's `confirm_token` handed back by POST #1, latched so the NEXT tap on the same id
     *  can carry it (POST #2, the one that runs). Anything else for an armed id disarms it. */
    fun onMbActionResult(id: String, result: DeviceInfoProtocol.ActionResult, nowMs: Long) {
        lastNowMs = nowMs
        if (result is DeviceInfoProtocol.ActionResult.ConfirmRequired && result.id == id) {
            val ttlMs = result.expiresInS?.let { it.toLong() * 1000 } ?: MB_ARM_TTL_FALLBACK_MS
            armedMb = ArmedMb(id, result.confirmToken, nowMs + ttlMs)
        } else if (armedMb?.id == id) {
            armedMb = null
        }
        renderAll()
    }

    /** The rig's button config (one-shot GET `/deviceinfo/config`). */
    fun showButtons(buttons: List<DeviceInfoProtocol.ButtonConfig>?) {
        lastButtons = buttons
        renderRigTilesIfShown()
    }

    /** A rejected or failed router POST flashes that tile red for [ERROR_FLASH_MS]. Also the
     *  [OPTIMISTIC_GIVEUP_MS] giveup path in [tick]. */
    fun onRouterActionFailed(id: String, nowMs: Long) {
        errorUntilMs[id] = nowMs + ERROR_FLASH_MS
        renderRigTilesIfShown()
    }

    /** Expires the confirm windows and keeps the flipping clock running between polls. */
    fun tick(nowMs: Long) {
        lastNowMs = nowMs
        if (visibility != VISIBLE) return
        val armed = armedMb
        if (armed != null && nowMs >= armed.deadlineElapsedMs) {
            armedMb = null
            renderAll()
        }
        if (optimisticModelId != null && nowMs >= optimisticDeadlineElapsedMs) {
            val giveUpId = optimisticModelId!!
            optimisticModelId = null
            optimisticExpectedModel = null
            onRouterActionFailed(giveUpId, nowMs)
        }
        if (errorUntilMs.values.any { it <= nowMs }) {
            errorUntilMs.entries.removeAll { it.value <= nowMs }
            renderRigTilesIfShown()
        }
        if (armedRouterId != null) {
            val wasArmed = routerTwoTapGate.isArmed
            routerTwoTapGate.tick(nowMs)
            if (wasArmed && !routerTwoTapGate.isArmed) {
                armedRouterId = null
                renderRigTilesIfShown()
            }
        }
        // The elapsed time of a running flip advances every second, not only every poll.
        if (lastSwitching != null) renderBand()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) {
            renderAll()
        } else {
            icons.clear()
            tab = DeckTab.GPU_HOST
        }
    }

    // =========================================================================================
    // Rendering
    // =========================================================================================

    private fun renderAll() {
        if (visibility != VISIBLE) return // no decode or rebuild work while hidden
        renderBand()
        renderTabs()
        renderControls()
        renderBody()
    }

    /** Router tiles decode art, so they rebuild only while the deck is on screen and the RIG tab is up. */
    private fun renderRigTilesIfShown() {
        if (visibility == VISIBLE && tab == DeckTab.RIG) renderRouterTiles()
    }

    private fun onTabTap(target: DeckTab) {
        if (tab == target) return
        tab = target
        scroll.scrollTo(0, 0)
        renderTabs()
        renderBody()
    }

    private fun renderTabs() {
        for ((target, view) in tabViews) {
            val selected = target == tab
            view.setTextColor(Color.parseColor(if (selected) TAB_SELECTED_TEXT else TAB_IDLE_TEXT))
            view.setBackgroundColor(Color.parseColor(if (selected) TAB_SELECTED_BG else TAB_IDLE_BG))
        }
    }

    private fun renderBody() {
        for ((target, view) in bodyViews) view.visibility = if (target == tab) VISIBLE else GONE
        when (tab) {
            DeckTab.GPU_HOST -> {
                renderLeaves()
                renderAuxDots()
            }
            DeckTab.RIG -> {
                renderRouterStatus()
                renderRouterTiles()
            }
            DeckTab.COMPOSE -> renderCompose()
        }
    }

    // ---- ON AIR band ---------------------------------------------------------------------------

    private fun renderBand() {
        band.removeAllViews()
        val feed = when {
            !everPolled -> DeckLogic.Feed.NEVER
            lastPollFailed -> DeckLogic.Feed.FAILED
            else -> DeckLogic.Feed.OK
        }
        // The flipping clock advances locally between polls: poll elapsed + time since that poll.
        val switching = lastSwitching?.let { sw ->
            sw.elapsedMs?.let { sw.copy(elapsedMs = it + (lastNowMs - lastSwitchingAtMs).coerceAtLeast(0L)) } ?: sw
        }
        val cells = DeckLogic.bandCells(lastFleet, lastRouter, switching, feed, ageAnchor, staleThreshold, rateScale)
        for ((i, cell) in cells.withIndex()) {
            val view = LayoutInflater.from(context).inflate(R.layout.layout_deck_cell, band, false)
            bindCell(view, cell)
            if (i == cells.lastIndex) (view.layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dp(4)
            band.addView(view)
        }
    }

    private fun bindCell(view: View, cell: DeckLogic.BandCell) {
        val (borderHex, wordHex, titleHex) = when (cell.tone) {
            CellTone.ON_AIR -> Triple(GREEN, GREEN, "#FFFAFAF9")
            CellTone.LOADING -> Triple(CYAN, CYAN, "#FFFAFAF9")
            CellTone.EMPTY -> Triple("#FF292524", "#FF78716C", "#FF8A837E")
            // The 5080 is a gaming rig that is often off (owner ruling 2026-08-30): quiet, not red.
            CellTone.DOWN -> Triple("#FF292524", "#FF78716C", "#FFA8A29E")
            CellTone.UNKNOWN -> Triple("#FF44403C", "#FFA8A29E", "#FFA8A29E")
        }
        view.background = if (cell.hatched) {
            HatchDrawable(Color.parseColor(UNKNOWN_BG), Color.parseColor("#FF2A2623"), dp(1).coerceAtLeast(1).toFloat(), dp(6).toFloat(), Color.parseColor(borderHex), dp(1))
        } else {
            GradientDrawable().apply {
                setColor(Color.parseColor(CELL_BG))
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor(borderHex))
                cornerRadius = dp(2).toFloat()
            }
        }
        view.findViewById<TextView>(R.id.deckCellLabel).text = cell.label
        val title = view.findViewById<TextView>(R.id.deckCellTitle)
        title.text = cell.title
        title.setTextColor(Color.parseColor(titleHex))
        val state = view.findViewById<TextView>(R.id.deckCellState)
        state.text = cell.stateWord
        state.setTextColor(Color.parseColor(wordHex))
        if (cell.tone == CellTone.LOADING) state.startAnimation(BREATHE_ANIMATION) else state.clearAnimation()

        val rate = view.findViewById<TextView>(R.id.deckCellRate)
        val busy = view.findViewById<TextView>(R.id.deckCellBusy)
        val track = view.findViewById<View>(R.id.deckCellBarTrack)
        val fill = view.findViewById<View>(R.id.deckCellBarFill)
        if (cell.flipText != null) {
            // Elapsed time of a running flip takes the lower lines; it is a clock, not a percent.
            rate.visibility = GONE
            busy.visibility = VISIBLE
            busy.text = cell.flipText
            busy.setTextColor(Color.parseColor(CYAN))
            busy.paint.isFakeBoldText = true
            track.visibility = INVISIBLE
            return
        }
        busy.paint.isFakeBoldText = false
        busy.setTextColor(Color.parseColor("#FF8A837E"))
        rate.visibility = if (cell.rateText != null) VISIBLE else GONE
        rate.text = cell.rateText ?: ""
        busy.visibility = if (cell.busyText != null) VISIBLE else GONE
        busy.text = cell.busyText ?: ""
        val segments = cell.rateSegments
        if (segments == null) {
            track.visibility = INVISIBLE
        } else {
            track.visibility = VISIBLE
            (track as LinearLayout).weightSum = BoardModel.RATE_SEGMENTS.toFloat()
            fill.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, segments.toFloat())
        }
    }

    // ---- tab-row controls (herald SUMMON/DISMISS, P-CREATE) --------------------------------

    private fun renderControls() {
        val host = MbPageLogic.primaryHost(lastFleet)
        val canSummon = MbPageLogic.heraldCapable(host)
        ctlSummon.visibility = if (canSummon) VISIBLE else GONE
        if (canSummon) {
            val heraldActive = MbPageLogic.heraldActive(host)
            val actionId = MbPageLogic.heraldActionId(heraldActive)
            val base = if (heraldActive) "DISMISS" else "SUMMON"
            bindControl(ctlSummon, ctlSummonTop, ctlSummonVerb, MbPageLogic.HERALD_IDENTITY, base, actionId, heraldActive)
        }
        // pcreate is controller-owned and NOT part of fleet-state/1 (no seat, not a leaf), which is
        // why its state comes off `state.mb` while everything else comes off the fleet document.
        val pcreateId = MbPageLogic.pcreateActionId(lastPcreateUp)
        bindControl(ctlPcreate, ctlPcreateTop, ctlPcreateVerb, MbPageLogic.leafDisplayName("pcreate"), MbPageLogic.pcreateVerb(lastPcreateUp), pcreateId, lastPcreateUp)
    }

    private fun bindControl(box: View, top: TextView, verb: TextView, topText: String, base: String, actionId: String, on: Boolean) {
        val pending = isPending(actionId)
        val latched = isLatched(actionId)
        val blocked = MbFlipGuard.blocks(actionId, voiceLive)
        top.text = topText
        verb.text = DeckLogic.compactLabel(base, pending, latched, blocked)
        val verbColor = when {
            blocked -> BLOCKED_COLOR
            pending -> AMBER
            latched -> SKY
            else -> "#FFE7E5E4"
        }
        verb.setTextColor(Color.parseColor(verbColor))
        val border = when {
            blocked -> "#FF292524"
            pending -> AMBER
            latched -> SKY
            on -> GREEN
            else -> "#FF44403C"
        }
        box.background = GradientDrawable().apply {
            setColor(Color.parseColor(CELL_BG))
            setStroke(dp(1).coerceAtLeast(1), Color.parseColor(border))
            cornerRadius = dp(2).toFloat()
        }
        box.isClickable = !blocked
        box.setOnClickListener(if (blocked) null else OnClickListener { onTileTap(actionId) })
    }

    // ---- GPU-HOST: leaves ----------------------------------------------------------------

    /** The roster is `commands.flip`, dailies first, never a hardcoded list, so a host that offers
     *  none renders monitoring-only rather than a guess. Rows are chunked to [LEAF_COLUMNS] and
     *  short-filled with spacers so every tile keeps its column width. */
    private fun renderLeaves() {
        leafGrid.removeAllViews()
        val host = MbPageLogic.primaryHost(lastFleet)
        val leaves = MbPageLogic.orderedFlipTargets(host)
        val loading = MbPageLogic.hostLoading(host)
        if (host == null) {
            leafHeader.visibility = GONE
        } else {
            leafHeader.visibility = VISIBLE
            leafHeader.text = "LEAF ${MbPageLogic.leafDisplayName(host.leaf?.name ?: "unknown")}" +
                (host.leaf?.inferredFrom?.let { "  ·  ${it.uppercase(Locale.US)}" } ?: "")
        }
        // voice-live wins the banner text when both hold: it is the reason a tap would be refused
        // right now, not merely delayed.
        leavesFlippingView.visibility = if (voiceLive || loading) VISIBLE else GONE
        leavesFlippingView.text = if (voiceLive) "${MbFlipGuard.REFUSAL_REASON} - MB ACTIONS BLOCKED" else FLIPPING_BANNER_TEXT
        if (leaves.isEmpty()) {
            leavesEmptyGroup.visibility = VISIBLE
            leafGrid.visibility = GONE
            if (host == null) {
                // No host document at all: say why, as the old SEATS page did (LOADING before the
                // first answer, CHECK THE HUB after a failed one), not "this host offers nothing".
                leavesEmptyTitle.text = MbPageLogic.emptyStateText(everPolled, lastPollFailed)
                leavesEmptyDetail.visibility = GONE
            } else {
                leavesEmptyTitle.text = "MONITORING ONLY"
                leavesEmptyDetail.visibility = VISIBLE
            }
            return
        }
        leavesEmptyGroup.visibility = GONE
        leafGrid.visibility = VISIBLE
        for (row in leaves.chunked(LEAF_COLUMNS)) {
            val rowLayout = newGridRow()
            for (id in row) {
                val tile = LayoutInflater.from(context).inflate(R.layout.layout_mb_art_tile, rowLayout, false)
                bindLeafTile(tile, id, host, loading)
                rowLayout.addView(tile)
            }
            repeat(LEAF_COLUMNS - row.size) { rowLayout.addView(spacer()) }
            leafGrid.addView(rowLayout)
        }
    }

    /** Active is `id == leaf.name`, not the worker occupant. A tap is inert on the already-active
     *  leaf and inert for EVERY tile while any seat on the host is loading: a flip into a loading
     *  seat is how you get a half-up leaf. */
    private fun bindLeafTile(tile: View, id: String, host: FleetHost?, loading: Boolean) {
        (tile as AspectTileFrame).aspect = LEAF_TILE_ASPECT
        val active = MbPageLogic.isActiveLeaf(id, host)
        val uncensored = MbPageLogic.isUncensoredLeaf(id)
        val actionId = MbPageLogic.leafActionId(id)
        val pending = isPending(actionId)
        val latched = isLatched(actionId)
        val blocked = MbFlipGuard.blocks(actionId, voiceLive)
        bindArtTile(
            tile = tile,
            iconFile = MbPageLogic.leafIconFile(id, active),
            style = MbPageLogic.artTileStyle(pending, latched, active, uncensored, loading),
            name = MbPageLogic.leafDisplayName(id),
            subText = if (uncensored) "UNCENSORED" else null,
            state = if (blocked) MbPageLogic.ArtTileState(MbFlipGuard.REFUSAL_REASON, BLOCKED_COLOR) else MbPageLogic.artTileStateText(pending, latched),
            showBadge = MbPageLogic.isReadyForDuty(id),
            showActive = MbPageLogic.showActiveTag(active, leafTile = true),
        )
        val inert = MbPageLogic.leafTapInert(active, loading) || blocked
        tile.isClickable = !inert
        tile.setOnClickListener(if (inert) null else OnClickListener { onTileTap(actionId) })
    }

    private fun bindArtTile(
        tile: View,
        iconFile: String,
        style: MbPageLogic.ArtTileStyle,
        name: String,
        subText: String?,
        state: MbPageLogic.ArtTileState?,
        showBadge: Boolean,
        showActive: Boolean,
    ) {
        tile.findViewById<ImageView>(R.id.mbArtTileArt).setImageBitmap(icons.get(iconFile, tileTargetPx(LEAF_COLUMNS)))
        tile.findViewById<View>(R.id.mbArtTileScrim).setBackgroundColor(Color.argb(style.scrimAlpha, 0x0C, 0x0A, 0x09))
        tile.findViewById<View>(R.id.mbArtTileBorder).background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(TILE_BORDER_PX, Color.parseColor(style.borderColor))
            cornerRadius = TILE_CORNER_PX
        }
        tile.findViewById<TextView>(R.id.mbArtTileTop).visibility = GONE
        val nameView = tile.findViewById<TextView>(R.id.mbArtTileName)
        nameView.text = name
        nameView.textSize = LEAF_NAME_SP
        val sub = tile.findViewById<TextView>(R.id.mbArtTileSub)
        sub.text = subText ?: ""
        sub.visibility = if (subText != null) VISIBLE else GONE
        val stateView = tile.findViewById<TextView>(R.id.mbArtTileState)
        if (state == null) {
            stateView.visibility = GONE
        } else {
            stateView.visibility = VISIBLE
            stateView.text = state.text
            stateView.setTextColor(Color.parseColor(state.color))
        }
        tile.findViewById<TextView>(R.id.mbArtTileBadge).visibility = if (showBadge) VISIBLE else GONE
        val activeTag = tile.findViewById<TextView>(R.id.mbArtTileActive)
        activeTag.text = DeckLogic.ON_AIR_TAG
        activeTag.visibility = if (showActive) VISIBLE else GONE
    }

    // ---- GPU-HOST: aux dots --------------------------------------------------------------

    /** Read-only liveness for `host.aux[]`, rendered by `state` exactly as a seat is, never a
     *  hardcoded `up` dot. */
    private fun renderAuxDots() {
        auxDots.removeAllViews()
        val host = MbPageLogic.primaryHost(lastFleet)
        for (aux in host?.aux.orEmpty()) {
            val dot = buildAuxDot(aux)
            dot.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            auxDots.addView(dot)
        }
    }

    private fun buildAuxDot(aux: FleetAux): View {
        val view = LayoutInflater.from(context).inflate(R.layout.layout_mb_aux_dot, auxDots, false)
        val tone = SeatPresenter.auxTone(aux, ageAnchor, staleThreshold)
        view.findViewById<View>(R.id.mbAuxDot).background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(MbPageLogic.auxDotColor(tone)))
        }
        view.findViewById<TextView>(R.id.mbAuxDotLabel).text =
            String.format(Locale.US, "%s:%s", aux.label, aux.port?.toString() ?: "?")
        return view
    }

    // ---- the `mb.*` two-step ----------------------------------------------------------------

    /** First tap POSTs with no token (the server executes nothing and hands one back), second tap
     *  carries the token and is what runs. A tap on a DIFFERENT id always disarms first. */
    private fun onTileTap(id: String) {
        val armed = armedMb
        if (armed != null && armed.id == id) {
            armedMb = null
            firedId = id
            onFireAction(id, armed.confirmToken, null)
        } else {
            armedMb = null
            onFireAction(id, null, null)
        }
        renderAll()
    }

    private fun isPending(actionId: String): Boolean = armedMb?.id == actionId

    private fun isLatched(actionId: String): Boolean =
        MbPageLogic.isLatched(actionId, firedId, lastSwitching != null, lastResultId)

    // ---- RIG: status row --------------------------------------------------------------------

    private fun SpannableStringBuilder.appendColored(text: String, color: String) {
        val start = length
        append(text)
        setSpan(ForegroundColorSpan(Color.parseColor(color)), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** The router status line, as the old CONTROL page drew it. The unreachable status reads
     *  stone-300, not red: the router IS the 5080 bench, "my gaming setup, and I always won't be
     *  using it", so its absence is the expected condition (owner ruling 2026-08-30). The word is
     *  UNREACHABLE and never "off by design": no field tells those two apart. */
    private fun renderRouterStatus() {
        val router = lastRouter
        val left = SpannableStringBuilder()
        val detail: String
        val iconFile: String
        if (router == null || !router.available) {
            left.appendColored("ROUTER UNREACHABLE", "#D6D3D1")
            detail = if (router == null) "router state unavailable" else router.error?.takeIf { it.isNotBlank() } ?: "unknown error"
            iconFile = "icon_router_off.png"
        } else {
            left.appendColored("ROUTER: ", "#D6D3D1")
            val loaded = router.loaded
            left.appendColored(loaded?.uppercase(Locale.US) ?: "IDLE", if (loaded != null) "#6EE7B7" else "#78716C")
            detail = String.format(Locale.US, "%d models", router.count ?: 0)
            iconFile = if (loaded != null) "icon_router_active.png" else "icon_router_off.png"
        }
        routerStatusView.text = left
        routerStatusDetail.text = detail
        routerStatusIcon.setImageBitmap(icons.get(iconFile, dp(14)))
    }

    // ---- RIG: server-defined tiles ----------------------------------------------------------

    private fun renderRouterTiles() {
        routerTiles.removeAllViews()
        val buttons = lastButtons
        if (buttons == null) {
            val row = newRouterTile(routerTiles)
            // This one tile goes straight into the vertical column, not a horizontal row, so its
            // own 0dp + weight would resolve to zero width: give the full-width notice explicit width.
            row.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            showFallback(row, name = "button config unavailable", stateText = "", style = ControlTileLogic.styleFor(TileTone.IDLE))
            routerTiles.addView(row)
            return
        }
        val router = lastRouter
        for (row in buttons.chunked(TILES_PER_ROW)) {
            val rowLayout = newGridRow()
            // A short last row keeps quarter-width cells, so every tile stays the same size.
            rowLayout.weightSum = TILES_PER_ROW.toFloat()
            for (button in row) {
                val tile = newRouterTile(rowLayout)
                bindRouterTile(tile, button, router)
                rowLayout.addView(tile)
            }
            routerTiles.addView(rowLayout)
        }
    }

    private data class TileLabels(
        val stateText: String,
        val statePill: ControlTileLogic.PillTone?,
        val secondaryText: String?,
        val secondaryPill: ControlTileLogic.PillTone?,
    )

    /** CONFIRM and ERROR render as plain text on the model and action kinds; a toggle keeps both
     *  its lines in every state. See the ControlTileLogic docs for each rule. */
    private fun labelsFor(
        button: DeviceInfoProtocol.ButtonConfig,
        tone: ControlTileLogic.ToneResult,
        available: Boolean,
        missing: Boolean,
        swap: Boolean,
    ): TileLabels {
        if (button.kind == "toggle") {
            val sub = ControlTileLogic.toggleSubLabel(isPending = tone.tone == TileTone.CONFIRM, available = available, swap = swap)
            val state = when {
                tone.tone == TileTone.ERROR -> "FAILED"
                available -> "RUNNING"
                else -> "STOPPED"
            }
            return TileLabels(state, null, sub.text, sub.pill)
        }
        if (missing) return TileLabels(ControlTileLogic.NO_PRESET, ControlTileLogic.PillTone.DIM, null, null)
        if (tone.tone == TileTone.CONFIRM) return TileLabels("CONFIRM?", null, null, null)
        if (tone.tone == TileTone.ERROR) return TileLabels("FAILED", null, null, null)
        return when (button.kind) {
            "action" -> {
                val sub = ControlTileLogic.actionSubLabel(tone.tone, tone.tappable, button.subLabel)
                TileLabels(sub.text, sub.pill, null, null)
            }
            else -> {
                val text = when (tone.tone) {
                    TileTone.LOADING -> "LOADING"
                    TileTone.LOADED -> "LOADED"
                    else -> button.subLabel ?: ""
                }
                TileLabels(text, null, null, null)
            }
        }
    }

    private fun auxServing(host: String, aux: String): Boolean =
        lastFleet?.hosts?.firstOrNull { it.id == host }?.aux?.firstOrNull { it.id == aux }?.state == SeatState.SERVING

    private fun sourceOn(spec: String?): Boolean =
        ControlTileLogic.isSourceOn(spec, lastRouter?.available == true, ::auxServing)

    private fun bindRouterTile(row: View, button: DeviceInfoProtocol.ButtonConfig, router: DeviceInfoProtocol.RouterState?) {
        // A toggle may read its on/off from somewhere other than the router (the forge lane).
        val available = if (button.kind == "toggle") sourceOn(button.stateFrom) else router?.available == true
        val blockedWhenOn = sourceOn(button.blockedWhen).takeIf { button.blockedWhen != null } ?: false
        val blocked = ControlTileLogic.isBlocked(button.kind, blockedWhenOn, available, button.canSwap)
        // The handover state, not a dead tile: the rival lane is on and this one can take it.
        val swap = ControlTileLogic.isSwap(button.kind, blockedWhenOn, available, button.canSwap)
        val realLoaded = button.expectedModel != null && router?.loaded == button.expectedModel
        val realLoading = button.expectedModel != null && router?.loading == button.expectedModel
        // Optimism only fills the gap BEFORE real state has an opinion.
        val isOptimistic = ControlTileLogic.isOptimisticallyLoading(button.id, optimisticModelId, realLoading, realLoaded)
        val loading = realLoading || isOptimistic
        // A tile naming a preset this router does not have is inert: it can never load.
        val missing = ControlTileLogic.isMissingPreset(button.expectedModel, router?.ids ?: emptyList())
        val inert = (button.requiresRouter && !available) || (button.requiresLoadedModel && router?.loaded == null) || missing || blocked
        val armed = armedRouterId == button.id
        val error = (errorUntilMs[button.id] ?: 0L) > lastNowMs

        // A toggle needs `available` standing in for "loaded" or its border never leaves idle-grey
        // while running (loaded/loading are model-tile-only, both false for a toggle).
        val loadedForTone = if (button.kind == "toggle") available else realLoaded
        val tone = ControlTileLogic.resolveTone(pending = armed, error = error, loading = loading, loaded = loadedForTone, disabled = inert && !armed)
        val style = ControlTileLogic.styleFor(tone.tone)
        val labels = labelsFor(button, tone, available, missing, swap)
        val iconFile = ControlTileLogic.iconFileFor(tone.tone, button.icons?.active, button.icons?.inactive)
        bindArtOrFallback(
            tile = row,
            name = button.displayName ?: button.id,
            stateText = DeckLogic.armWording(labels.stateText),
            statePill = labels.statePill,
            secondaryText = labels.secondaryText?.let(DeckLogic::armWording),
            secondaryPill = labels.secondaryPill,
            style = style,
            surface = ControlTileLogic.surfaceFor(button.kind, tone.tone, tone.tappable),
            typeScale = ControlTileLogic.typeScaleFor(button.kind, tone.tone, available),
            stripDp = ControlTileLogic.toneStripDp(tone.tone),
            iconFile = iconFile,
            loading = loading,
            showLoadedBar = realLoaded,
        )
        row.setOnClickListener { if (!blocked && (!inert || button.kind == "toggle")) onRouterTileTap(button) }
    }

    private fun bindArtOrFallback(
        tile: View,
        name: String,
        stateText: String,
        statePill: ControlTileLogic.PillTone?,
        secondaryText: String?,
        secondaryPill: ControlTileLogic.PillTone?,
        style: ControlTileLogic.ToneStyle,
        surface: ControlTileLogic.TileSurface,
        typeScale: ControlTileLogic.TypeScale,
        stripDp: Int,
        iconFile: String?,
        loading: Boolean,
        showLoadedBar: Boolean,
    ) {
        val artGroup = tile.findViewById<View>(R.id.controlTileArtGroup)
        val fallbackGroup = tile.findViewById<View>(R.id.controlTileFallbackGroup)
        val border = tile.findViewById<View>(R.id.controlTileBorder)
        border.setBackgroundColor(Color.parseColor(style.borderColor))
        // The tone strip is the full-bleed border View showing through the content groups' start
        // and top margins, so its WIDTH is those margins: 1dp on IDLE, 2dp otherwise. Safe to set
        // here because every tile is rebuilt from scratch on each render.
        val strip = dp(stripDp)
        for (group in listOf(artGroup, fallbackGroup)) {
            val lp = group.layoutParams as? FrameLayout.LayoutParams ?: continue
            lp.marginStart = strip
            lp.topMargin = strip
            group.layoutParams = lp
        }

        val bitmap = icons.get(iconFile, tileTargetPx(TILES_PER_ROW))
        if (bitmap == null) {
            artGroup.visibility = GONE
            fallbackGroup.visibility = VISIBLE
            showFallback(tile, name, stateText, style)
            return
        }
        fallbackGroup.visibility = GONE
        artGroup.visibility = VISIBLE

        tile.findViewById<ImageView>(R.id.controlTileArt).setImageBitmap(bitmap)
        tile.findViewById<View>(R.id.controlTileScrim).setBackgroundColor(Color.argb(surface.scrimAlpha, 0x0C, 0x0A, 0x09))
        val nameView = tile.findViewById<TextView>(R.id.controlTileArtName)
        nameView.text = name
        nameView.textSize = typeScale.name.sizeSp
        nameView.setTextColor(Color.parseColor(typeScale.name.color ?: surface.labelColor))
        val stateView = tile.findViewById<TextView>(R.id.controlTileArtState)
        stateView.textSize = typeScale.state.sizeSp
        applyPill(stateView, stateText, statePill, typeScale.state.color ?: surface.labelColor)
        if (loading) stateView.startAnimation(BREATHE_ANIMATION) else stateView.clearAnimation()
        val pillView = tile.findViewById<TextView>(R.id.controlTileArtPill)
        if (secondaryText == null) {
            pillView.visibility = GONE
        } else {
            pillView.visibility = VISIBLE
            applyPill(pillView, secondaryText, secondaryPill, surface.labelColor)
        }
        tile.findViewById<View>(R.id.controlTileArtBar).visibility = if (showLoadedBar) VISIBLE else GONE
    }

    /** A rounded `bg_action_pill` tinted per [pill], or plain tone-coloured text when [pill] is null. */
    private fun applyPill(view: TextView, text: String, pill: ControlTileLogic.PillTone?, plainColor: String) {
        view.text = ControlTileLogic.pillLabel(text, pill)
        if (pill == null) {
            view.background = null
            view.setPadding(0, 0, 0, 0)
            view.setTextColor(Color.parseColor(plainColor))
        } else {
            view.setBackgroundResource(R.drawable.bg_action_pill)
            view.background.mutate().setTint(Color.parseColor(pill.backgroundColor))
            val h = dp(4)
            val v = dp(1)
            view.setPadding(h, v, h, v)
            view.setTextColor(Color.parseColor(pill.textColor))
        }
    }

    private fun showFallback(tile: View, name: String, stateText: String, style: ControlTileLogic.ToneStyle) {
        tile.findViewById<View>(R.id.controlTileArtGroup)?.visibility = GONE
        val fallbackGroup = tile.findViewById<View>(R.id.controlTileFallbackGroup)
        fallbackGroup?.visibility = VISIBLE
        tile.findViewById<TextView>(R.id.controlTileName).text = name
        val stateView = tile.findViewById<TextView>(R.id.controlTileState)
        stateView.text = stateText
        stateView.setTextColor(Color.parseColor(style.labelColor))
    }

    private fun onRouterTileTap(button: DeviceInfoProtocol.ButtonConfig) {
        val nowMs = RealElapsedClock.elapsedRealtimeMs()
        if (!button.confirm) {
            fireRouterAction(button, nowMs)
            renderRouterTiles()
            return
        }
        if (armedRouterId == button.id) {
            if (routerTwoTapGate.onTap(nowMs)) {
                armedRouterId = null
                fireRouterAction(button, nowMs)
            }
        } else {
            armedRouterId = button.id
            routerTwoTapGate = TwoTapGate()
            routerTwoTapGate.onTap(nowMs)
        }
        renderRouterTiles()
    }

    /** Fires the instant a router tile's confirming tap lands: local and immediate, no round trip.
     *  Only a `model` tile with an `expectedModel` starts the optimistic load. */
    private fun fireRouterAction(button: DeviceInfoProtocol.ButtonConfig, nowMs: Long) {
        if (button.kind == "model" && button.expectedModel != null) {
            optimisticModelId = button.id
            optimisticExpectedModel = button.expectedModel
            optimisticDeadlineElapsedMs = nowMs + OPTIMISTIC_GIVEUP_MS
        }
        onFireAction(button.id, null, null)
    }

    /** Stamps a router tile with the ROUTER ratio: [AspectTileFrame] defaults to the old leaf
     *  ratio, and a tile that silently kept it would be the letterbox defect again. */
    private fun newRouterTile(parent: ViewGroup): View =
        LayoutInflater.from(context).inflate(R.layout.layout_control_tile, parent, false).also {
            (it as? AspectTileFrame)?.aspect = ControlTileLogic.ROUTER_TILE_ASPECT
        }

    // ---- COMPOSE ----------------------------------------------------------------------------

    /** `notice` (NOT CONFIGURED or NO ROSTER) replaces the WHOLE section (no roster, no verbs),
     *  otherwise the roster, the lastResult line and the verb row all render. */
    private fun renderCompose() {
        val compose = lastCompose
        val notice = ComposeLogic.noticeFor(compose)
        composeRoster.removeAllViews()
        if (notice != null) {
            composeNoticeView.visibility = VISIBLE
            composeNoticeView.text = "${notice.title} - ${notice.detail}"
            composeNoticeView.setTextColor(Color.parseColor("#FF8A837E"))
            composeLastResultView.visibility = GONE
            composeLastResultRule.visibility = GONE
            composeVerbsRule.visibility = GONE
            for (verb in listOf(composeVerbDryrun, composeVerbLaunch, composeVerbStop)) verb.visibility = GONE
            return
        }
        composeNoticeView.visibility = GONE
        composeVerbsRule.visibility = VISIBLE
        for (verb in listOf(composeVerbDryrun, composeVerbLaunch, composeVerbStop)) verb.visibility = VISIBLE
        val roster = compose!!.roster!!
        for (m in roster) bindComposeRow(m)
        renderComposeLastResult(compose.lastResult)
        val hasSelection = composeSelection.isNotEmpty()
        bindComposeVerb(composeVerbDryrun, if (hasSelection) "DRYRUN (${composeSelection.size})" else "DRYRUN", hasSelection, "mb.compose.dryrun", "#FFD6D3D1")
        bindComposeVerb(composeVerbLaunch, "LAUNCH", hasSelection, "mb.compose.launch", "#FFFCA5A5")
        bindComposeVerb(composeVerbStop, "STOP", true, "mb.compose.stop", "#FFD6D3D1")
    }

    private fun bindComposeRow(m: DeviceInfoProtocol.ComposeModel) {
        val idx = composeSelection.indexOf(m.key).takeIf { it >= 0 }
        val row = LayoutInflater.from(context).inflate(R.layout.layout_compose_row, composeRoster, false)
        row.findViewById<TextView>(R.id.composeRowPort).apply {
            text = ComposeLogic.portLabel(idx, m.present)
            setTextColor(Color.parseColor(if (idx != null) "#FF34D399" else "#FF57534E"))
        }
        row.findViewById<TextView>(R.id.composeRowKey).apply {
            text = m.key
            setTextColor(Color.parseColor(if (idx != null) "#FFE7E5E4" else "#FFA8A29E"))
        }
        row.findViewById<TextView>(R.id.composeRowClass).text = m.klass ?: ""
        row.findViewById<TextView>(R.id.composeRowCtx).text = m.defaultCtx?.let { "${it / 1024}K" } ?: ""
        row.alpha = if (m.present) 1f else 0.35f
        row.setBackgroundColor(Color.parseColor(if (idx != null) "#FF0C2A22" else "#00000000"))
        row.setOnClickListener { if (m.present) onComposeRowTap(m.key) }
        composeRoster.addView(row)
        composeRoster.addView(
            View(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                setBackgroundColor(Color.parseColor("#FF1C1917"))
            },
        )
    }

    private fun renderComposeLastResult(last: DeviceInfoProtocol.ComposeResult?) {
        if (last == null) {
            composeLastResultView.visibility = GONE
            composeLastResultRule.visibility = GONE
            return
        }
        composeLastResultView.visibility = VISIBLE
        composeLastResultRule.visibility = VISIBLE
        val recovery = last.recovery?.let { " · recover: $it" } ?: ""
        composeLastResultView.text = "${last.verb?.uppercase(Locale.US) ?: "?"} ${last.kind?.uppercase(Locale.US) ?: "?"} - ${last.detail ?: ""}$recovery"
        composeLastResultView.setTextColor(
            Color.parseColor(
                when (ComposeLogic.resultTone(last.kind)) {
                    ComposeLogic.ResultTone.OK -> "#FF34D399"
                    ComposeLogic.ResultTone.REFUSED -> "#FFFBBF24"
                    ComposeLogic.ResultTone.OTHER -> "#FFF87171"
                },
            ),
        )
    }

    /** An armed verb (this view's own server two-step) shows TAP AGAIN over the base label; blocked
     *  wins over armed and enabled, so a voice-live verb reads as refused. */
    private fun bindComposeVerb(view: TextView, label: String, enabled: Boolean, id: String, onColor: String) {
        val armed = armedMb?.id == id
        val blocked = MbFlipGuard.blocks(id, voiceLive)
        view.setBackgroundColor(Color.parseColor(if ((enabled || armed) && !blocked) "#FF1C1917" else "#FF0C0A09"))
        when {
            blocked -> {
                view.text = MbFlipGuard.REFUSAL_REASON
                view.setTextColor(Color.parseColor("#FFF87171"))
            }
            armed -> {
                view.text = DeckLogic.TAP_AGAIN
                view.setTextColor(Color.parseColor("#FFFBBF24"))
            }
            enabled -> {
                view.text = label
                view.setTextColor(Color.parseColor(onColor))
            }
            else -> {
                view.text = label
                view.setTextColor(Color.parseColor("#FF44403C"))
            }
        }
        view.setOnClickListener { if ((enabled || armed) && !blocked) onComposeVerbTap(id) }
    }

    private fun onComposeRowTap(key: String) {
        val next = ComposeLogic.toggleSelection(composeSelection, key)
        composeSelection.clear()
        composeSelection.addAll(next)
        renderCompose()
    }

    /** `mb.compose.*` rides the SAME `mb.*` two-step as every other action. The selection payload
     *  rides BOTH the request and the confirm POST. */
    private fun onComposeVerbTap(id: String) {
        val roster = lastCompose?.roster ?: emptyList()
        val selectionJson = if (composeSelection.isEmpty()) {
            null
        } else {
            val array = org.json.JSONArray()
            for (entry in ComposeLogic.buildSelection(composeSelection, roster)) {
                array.put(JSONObject().put("port", entry.port).put("key", entry.key).put("ctx", entry.ctx))
            }
            JSONObject().put("selection", array)
        }
        val armed = armedMb
        if (armed != null && armed.id == id) {
            onFireAction(id, armed.confirmToken, selectionJson)
            armedMb = null
        } else {
            armedMb = null
            onFireAction(id, null, selectionJson)
        }
        renderCompose()
        renderControls()
    }

    // ---- plumbing ---------------------------------------------------------------------------

    private fun newGridRow(): LinearLayout = LinearLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        orientation = LinearLayout.HORIZONTAL
    }

    /** Keeps a short final row's tiles at their column width instead of stretching them. */
    private fun spacer(): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** The width a tile in a [columns]-wide grid will have on this screen, for the icon decode. */
    private fun tileTargetPx(columns: Int): Int = resources.displayMetrics.widthPixels / columns

    /** Diagonal hatch for an UNKNOWN cell: the reading cannot be made, so the cell says "?" and
     *  looks unfilled instead of showing a plausible-looking value. Allocation-free in [draw]. */
    private class HatchDrawable(
        private val bgColor: Int,
        lineColor: Int,
        strokePx: Float,
        private val gapPx: Float,
        borderColor: Int,
        private val borderPx: Int,
    ) : Drawable() {
        private val bg = Paint().apply { color = bgColor }
        private val line = Paint().apply {
            color = lineColor
            strokeWidth = strokePx
            isAntiAlias = false
        }
        private val border = Paint().apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = borderPx.toFloat()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            canvas.drawRect(b, bg)
            canvas.save()
            canvas.clipRect(b)
            var x = b.left.toFloat() - b.height()
            while (x < b.right) {
                canvas.drawLine(x, b.bottom.toFloat(), x + b.height(), b.top.toFloat(), line)
                x += gapPx
            }
            canvas.restore()
            val half = borderPx / 2f
            canvas.drawRect(b.left + half, b.top + half, b.right - half, b.bottom - half, border)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    // The breathe idiom is this codebase's one sanctioned motion: CockpitSurfaceView and
    // PatchbayPresenter reuse BREATHE_ANIMATION below rather than defining a second one.
    companion object {
        /** Used only when a `ConfirmRequired` carries no `expires_in_s`. */
        const val MB_ARM_TTL_FALLBACK_MS = 30_000L

        /** Four leaf columns: at 960 px each tile is about 230 px wide, which the leaf names and
         *  state lines still read on (the old page was 3 by owner ruling 2026-12-13, the
         *  reference's own grid is 4). The body scrolls for a ninth leaf and beyond. */
        const val LEAF_COLUMNS = 4

        /** Router buttons per row, as the old CONTROL page. */
        const val TILES_PER_ROW = 4

        /** Wider than the old 3-column leaf tile (1.112) so two rows fit under the band and tabs;
         *  the art is centre-cropped. */
        const val LEAF_TILE_ASPECT = 1.5f

        /** The leaf name was 11sp on a 309 px tile; on a 230 px tile 15sp still fits one line. */
        const val LEAF_NAME_SP = 15f

        const val TILE_BORDER_PX = 2
        const val TILE_CORNER_PX = 4f

        /** `ControlSlot.tsx:32`. */
        const val ERROR_FLASH_MS = 5_000L

        /** `ControlSlot.tsx:39`. */
        const val OPTIMISTIC_GIVEUP_MS = 45_000L

        const val FLIPPING_BANNER_TEXT = "FLIPPING - CONTROLS SUPPRESSED"

        // The lanes' semantic colours (CockpitLanes): amber needs-you and armed, cyan working,
        // green done and on air, red down, grey unknown.
        const val AMBER = "#FFFFB020"
        const val CYAN = "#FF22D3EE"
        const val GREEN = "#FF34D399"
        const val SKY = "#FF38BDF8"
        const val BLOCKED_COLOR = "#FFF87171"
        const val CELL_BG = "#FF141211"
        const val UNKNOWN_BG = "#FF1A1816"

        const val TAB_SELECTED_BG = "#FFE7E5E4"
        const val TAB_SELECTED_TEXT = "#FF0C0A09"
        const val TAB_IDLE_BG = "#FF1C1917"
        const val TAB_IDLE_TEXT = "#FF8A837E"

        /** `animate-breathe`: `breathe 2.4s ease-in-out infinite` (opacity 1 <-> 0.45), a 1200 ms
         *  REVERSE-repeating alpha on the default accelerate-decelerate interpolator. One shared
         *  instance: a rebuild always calls either `startAnimation` (idempotent) or `clearAnimation`. */
        val BREATHE_ANIMATION: Animation = AlphaAnimation(1f, 0.45f).apply {
            duration = 1200
            repeatMode = Animation.REVERSE
            repeatCount = Animation.INFINITE
        }
    }
}
