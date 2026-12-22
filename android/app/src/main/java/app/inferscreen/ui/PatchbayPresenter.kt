package app.inferscreen.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.AgeReading
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.ThermalStatus
import app.inferscreen.net.FetchResult
import app.inferscreen.ui.cockpit.CockpitSurfaceView
import app.inferscreen.ui.cockpit.DeckSurfaceView
import app.inferscreen.ui.presence.rankHostForDetail
import java.util.Locale

private data class ThermTone(val status: ThermalStatus?, val stale: Boolean)

/** The interface the object is: hosts are jack fields, a serving seat is a cable plugged and
 *  carrying signal, cords converge on the panel's own OUT jack. Built FROM
 *  the unpublished panel mockup -- its `.panel` layout proportions (masthead 11.5%,
 *  strips fill the middle, footer 13.5%) and `drawCables()` geometry (ported to
 *  [PatchbayCableView]/[CableGeometry]) are the spec, not a re-derivation from prose.
 *
 *  The whole tree is built programmatically rather than inflated from XML: the strip count and
 *  each strip's jack count are document-driven, so there is no fixed layout to author -- and
 *  building it in code keeps the one custom draw surface ([PatchbayCableView]) directly wired
 *  to the real [JackView] instances it draws cords between, with no id-based lookup in between. */
class PatchbayPresenter : Presenter {
    private lateinit var ctx: Context
    private lateinit var theme: PanelTheme
    private var mountedRoot: View? = null
    private lateinit var stripsContainer: LinearLayout
    private lateinit var messageText: TextView
    private lateinit var cableView: PatchbayCableView
    private lateinit var outJackView: JackView

    private lateinit var brandText: TextView
    private lateinit var pipDrawable: GlowDotDrawable
    private lateinit var liveText: TextView
    private lateinit var pollText: TextView
    private lateinit var attentionChip: TextView
    private lateinit var statusText: TextView
    private lateinit var tierText: TextView
    private lateinit var gauge: IntensityGaugeView

    /** Idea 27, slice I: [Presenter.setOnAttentionChipTapped]'s stash -- MainActivity wires this
     *  once, right after mount, the same way it wires [setCameraIndicator] into
     *  CameraPresenceAdapter. */
    private var onAttentionChipTapped: () -> Unit = {}

    /** The panel's surface and the walk-up overlay's, both the mockup's `.panel` sheen rather
     *  than a flat fill -- held as fields so [applyTheme] can recolour them in place (a theme
     *  switch on a wall panel must not blink). Two instances, not one: they are attached to two
     *  different views, and a Drawable can only carry one set of bounds. */
    private val sheenDrawable = PanelSheenDrawable()
    private val detailSheenDrawable = PanelSheenDrawable()

    private lateinit var footerRoot: LinearLayout
    private lateinit var footerWarn: TextView
    private lateinit var outCap: TextView

    // Slice 4 (walk-up detail + camera presence).
    private lateinit var cameraIndicatorDrawable: GradientDrawable
    private lateinit var cameraIndicatorView: View
    private lateinit var detailRoot: FrameLayout
    private lateinit var detailHostLabel: TextView
    private lateinit var detailMeta: TextView
    private lateinit var detailSeatsContainer: LinearLayout
    private var lastHosts: List<FleetHost> = emptyList()
    private var lastAnchor: AgeAnchor? = null
    private var lastStaleThresholdS: Double = STALE_FALLBACK_S
    private var detailHostId: String? = null
    private var detailShowing = false
    // Presence-vs-touch arbitration state (idea 17 amendment, device finding 2026-08-29) -- see
    // [shouldShowDetail]'s doc for why this exists at all. Both cleared together, only by the
    // public [hideDetail] (MainActivity's ABSENT path): that is "the person left", the one event
    // that means the next walk-up should start fresh with the ranked host again.
    private var pinnedHostId: String? = null
    private var userDismissed = false
    // Monotonic elapsed time only, never wall-clock (standing rule in this app -- see
    // model.ElapsedClock's own doc) -- when the current pin was set, or null with no pin. Feeds
    // [shouldHideOnAbsent]'s grace window (device finding 2026-08-29, PIN_GRACE_MS's doc).
    private var pinnedAtMs: Long? = null

    private var lastWarnings: List<WarningSegment> = emptyList()

    private var hasRenderedDocument = false

    /** What the strips currently DRAW, minus the age text: compared on every 1 Hz tick so an
     *  unchanged panel is not torn down and rebuilt (measured 13 to 25 ms of main thread per
     *  second, landing inside user drags). Null forces the next real document to rebuild. */
    private var lastStripsSig: String? = null

    private fun dp(v: Float): Int = (v * ctx.resources.displayMetrics.density).toInt()

    /** [face] is the design's typeface for this label -- [PanelFonts.display] for host names and
     *  big numbers, [PanelFonts.mono] for the small labels (the mockup's `.mono` rule). Left
     *  null where the design does not name one, so those views keep the platform default rather
     *  than a face the mockup never asked for. Only the typeface is touched here: size and
     *  colour are still decided by the theme, exactly as before. */
    private fun themedText(initial: String, sizeSp: Float, bold: Boolean = false, face: android.graphics.Typeface? = null): TextView = TextView(ctx).apply {
        text = initial
        textSize = sizeSp
        if (face != null) typeface = face else if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    // ---- mount ----------------------------------------------------------------------------

    override fun mount(container: ViewGroup, theme: PanelTheme) {
        ctx = container.context
        this.theme = theme
        // A fresh tree: whatever the previous mount drew is gone, so the next document rebuilds.
        lastStripsSig = null
        val root = FrameLayout(ctx).apply { background = sheenDrawable }
        val chrome = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }

        val masthead = buildMasthead()
        stripsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            // Top of the unclipped chain for a jack halo (cell -> jack field -> strip -> here).
            // It stops HERE deliberately: `stripsWrap` above still clips, so a halo on the first
            // or last strip is bounded by the strips region and cannot bleed into the masthead
            // or the footer, which are separate surfaces in the mockup too.
            clipChildren = false
            clipToPadding = false
            // The strips are static between document updates (the cable glints live in a separate
            // sibling view), so cache them as one texture: the GPU then draws one quad per frame
            // instead of replaying every jack's rings, gradient and glow (measured on the panel).
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        messageText = themedText("", 14f).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }
        val stripsWrap = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, STRIPS_WEIGHT)
            addView(stripsContainer)
            addView(messageText)
        }
        footerRoot = buildFooter()

        chrome.addView(masthead)
        chrome.addView(stripsWrap)
        chrome.addView(footerRoot)

        cableView = PatchbayCableView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }

        root.addView(chrome)
        root.addView(cableView)

        detailRoot = buildDetailOverlay()
        root.addView(detailRoot)

        // Tap-to-show only fires when detailRoot is GONE (it's on top and consumes the touch
        // itself while visible) -- see [onRootTapped] / detailRoot's own listener below.
        root.setOnClickListener { onRootTapped() }

        // LAST child: topmost, above both chrome and detailRoot, and non-clickable so it never
        // steals the tap-to-show/tap-to-dismiss gesture -- see [buildCameraIndicator]'s doc.
        cameraIndicatorView = buildCameraIndicator()
        root.addView(cameraIndicatorView)

        container.addView(root)
        mountedRoot = root
        applyTheme(theme)
    }

    private fun buildDetailOverlay(): FrameLayout {
        val overlay = FrameLayout(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            background = detailSheenDrawable
            visibility = View.GONE
            isClickable = true
            setOnClickListener { onDetailTappedToDismiss() }
        }
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
        }
        detailHostLabel = TextView(ctx).apply {
            typeface = PanelFonts.display(ctx)
            textSize = 24f
        }
        detailMeta = TextView(ctx).apply {
            typeface = PanelFonts.mono(ctx)
            textSize = 12f
        }
        detailSeatsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            // Halo room for the 60dp walk-up jacks. The ScrollView above stays clipped --
            // scrolled content must be, and the halo is capped at 8dp anyway (GLOW_MAX_DP).
            clipChildren = false
            clipToPadding = false
            // Device finding 2026-08-29: a ScrollView consumes touch, so `overlay`'s own dismiss
            // listener above never fires for a tap landing inside the scroll area -- which is
            // most of the panel below the header. Duplicating the listener onto this, the
            // ScrollView's CHILD, fixes that: a ScrollView only claims the gesture once movement
            // passes touch slop, so a stationary tap still reaches this child's click listener
            // while drag-to-scroll is unaffected (no `onInterceptTouchEvent` override, no
            // disabling scroll -- either would trade this defect for a worse one).
            isClickable = true
            setOnClickListener { onDetailTappedToDismiss() }
        }
        // Scrollable: a host with several seats at 86px-tall rows can exceed this panel's 480px
        // height -- scroll rather than clip or overlap, since honesty here means never hiding a
        // reading, only requiring a scroll to reach it.
        val scroll = android.widget.ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            // Device finding 2026-08-29, second pass: putting the dismiss listener on
            // detailSeatsContainer was NOT enough. This ScrollView is weight-1f (it fills the
            // remaining height) while the container is WRAP_CONTENT, so the empty region BELOW
            // the seats was bare ScrollView -- which consumes touch -- and taps there still did
            // nothing. For a host with no seats at all (an unreachable one, e.g. "5080 ROUTER":
            // no seat answered) that dead region is nearly the whole panel, i.e. the fix missed
            // exactly the case a person is most likely to be tapping about.
            // fillViewport stretches the child to the viewport height, so the clickable
            // container actually covers the scroll area. Scrolling is unaffected: when the seat
            // list IS taller than the viewport this is a no-op.
            isFillViewport = true
            addView(detailSeatsContainer)
        }
        column.addView(detailHostLabel)
        column.addView(detailMeta)
        column.addView(scroll)
        overlay.addView(column)
        return overlay
    }

    private fun buildMasthead(): LinearLayout {
        val masthead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, MASTHEAD_WEIGHT)
            setPadding(dp(13f), 0, dp(12f), 0)
            // The pip's halo (mockup `.pip{box-shadow:0 0 7px var(--signal)}`) reaches further
            // than the 6dp dot it surrounds, and a 6dp view has nowhere to put it. Unclipping
            // here rather than growing the pip's box keeps every masthead item where it is.
            clipChildren = false
            clipToPadding = false
        }
        // Owner ruling 2026-08-30: the FLEET view is INFERSCREEN. It inherited "PATCHBAY" from the
        // internally-generated mockup this presenter was ported from; the real Patchbay is the
        // owner's own application, and the voice instrument that ports it keeps that name
        // (VoiceSurfaceView.BRAND). Brand text only -- the PresenterKind.PATCHBAY constant, this
        // class's name and IdentityMap's `PATCHBAY:` config syntax are identifiers and persisted
        // pref values, not copy, so they stay.
        brandText = themedText(ctx.getString(R.string.brand_name), 15f, bold = true)
        pipDrawable = GlowDotDrawable().apply { setGlowExtent(dp(6f).toFloat()) }
        val pip = View(ctx).apply {
            background = pipDrawable
            layoutParams = LinearLayout.LayoutParams(dp(6f), dp(6f)).also { it.marginStart = dp(10f) }
        }
        // Fixed width on purpose: this text changes every second, and a wrap-content TextView that
        // changes text forces a measure+layout pass of the whole window (4 to 10 ms on this panel,
        // visible as a hitch once a second). A fixed box turns that into a plain invalidate.
        liveText = themedText("LIVE --", 11f, face = PanelFonts.mono(ctx)).also {
            (it.layoutParams as LinearLayout.LayoutParams).apply { marginStart = dp(10f); width = dp(54f) }
            it.isSingleLine = true
        }
        pollText = themedText("POLL --", 11f, face = PanelFonts.mono(ctx)).also { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10f) }
        // Idea 27, slice I (owner ruling 2026-08-31): the always-on OVERVIEW surface's own
        // session channel -- present ONLY while a session actually needs a human (this surface's
        // whole discipline is showing what is true, never a greyed zero), amber like
        // superbird's own attention accent (SessionGrid.tsx), breathing like the row it mirrors
        // (CockpitSurfaceView), and tappable straight to COCKPIT.
        attentionChip = themedText("", 11f, bold = true).apply {
            setTextColor(Color.parseColor(CockpitSurfaceView.ATTENTION_COLOR))
            visibility = View.GONE
            isClickable = true
            setOnClickListener { onAttentionChipTapped() }
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(10f)
        }
        statusText = themedText("", 11f, bold = true).apply {
            visibility = View.GONE
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(10f)
        }
        val spacer = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 0, 1f) }
        tierText = themedText("TIER --", 11f, face = PanelFonts.mono(ctx))
        gauge = IntensityGaugeView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(60f), dp(16f)).also { it.marginStart = dp(10f) }
        }
        masthead.addView(brandText)
        masthead.addView(pip)
        masthead.addView(liveText)
        masthead.addView(pollText)
        masthead.addView(attentionChip)
        masthead.addView(statusText)
        masthead.addView(spacer)
        masthead.addView(tierText)
        masthead.addView(gauge)
        return masthead
    }

    /** R6: Android 11 (this device's OS) ships no system camera-in-use indicator (that arrived
     *  in API 31) -- we draw our own, driven by CameraPresenceAdapter's real open/closed
     *  callback via [setCameraIndicator], never by "presence is enabled" alone.
     *
     *  Deliberately NOT a masthead child: the detail overlay is MATCH_PARENT over the whole
     *  panel including the masthead, so a masthead-only indicator goes dark exactly when the
     *  camera is most active (walk-up detail is what presence triggers) -- caught on-device
     *  2026-08-28. Added directly to [root] as its LAST child instead, so it draws above both
     *  `chrome` and `detailRoot` regardless of which is showing. `isClickable = false` (and no
     *  click listener) is load-bearing: a topmost view is exactly what would otherwise steal the
     *  tap-to-show/tap-to-dismiss gesture from the views underneath it. */
    private fun buildCameraIndicator(): View {
        cameraIndicatorDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        return View(ctx).apply {
            background = cameraIndicatorDrawable
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(dp(8f), dp(8f)).also {
                it.gravity = Gravity.TOP or Gravity.END
                it.topMargin = dp(10f)
                it.marginEnd = dp(10f)
            }
        }
    }

    private fun buildFooter(): LinearLayout {
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, FOOTER_WEIGHT)
            setPadding(dp(12f), 0, dp(12f), 0)
            // The OUT jack is a PLUG and therefore glows (mockup `.outjack`); its halo reaches
            // ~4.5px past a 17dp view sitting inside 12dp of padding, so unclipping costs no
            // layout at all -- the room is already there.
            clipChildren = false
            clipToPadding = false
        }
        footerWarn = themedText("", 11f, face = PanelFonts.mono(ctx)).apply {
            visibility = View.GONE
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(12f)
        }
        val spacer = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 0, 1f) }
        outCap = themedText("OUT", 10f)
        outJackView = JackView(ctx).apply {
            setVisual(JackVisual.PLUG)
            layoutParams = LinearLayout.LayoutParams(dp(17f), dp(17f)).also { it.marginStart = dp(7f) }
        }

        footer.addView(footerWarn)
        footer.addView(spacer)
        footer.addView(outCap)
        footer.addView(outJackView)
        return footer
    }

    // ---- render -----------------------------------------------------------------------------

    override fun render(result: FetchResult, anchor: AgeAnchor, forcedIntensity: Double?) {
        when (result) {
            is FetchResult.Failure -> renderFailure(result.message)
            is FetchResult.Success -> renderDoc(result.doc, anchor, forcedIntensity)
        }
    }

    private fun renderFailure(message: String) {
        setStatus(ctx.getString(R.string.relay_unreachable))
        liveText.text = "LIVE --"
        if (FailurePresenter.shouldShowNoDataYet(hasRenderedDocument)) showMessage(ctx.getString(R.string.no_data_yet))
    }

    private fun setStatus(text: String) {
        statusText.text = text
        statusText.setTextColor(theme.oxideLit)
        statusText.visibility = View.VISIBLE
    }

    private fun showMessage(text: String) {
        messageText.text = text
        messageText.visibility = View.VISIBLE
        stripsContainer.visibility = View.GONE
        // The strips are gone, so anything the next document draws must be rebuilt from scratch.
        lastStripsSig = null
    }

    private fun renderDoc(doc: FleetDoc, anchor: AgeAnchor, forcedIntensity: Double?) {
        statusText.visibility = View.GONE
        setTextIfChanged(liveText, doc.relay?.let { relay ->
            when (val age = anchor.currentAgeS(relay.fetchAgeS)) {
                is AgeReading.Known -> "LIVE ${age.ageS.toInt()}s"
                AgeReading.Unknown -> "LIVE --"
                AgeReading.ClockUnsynced -> ctx.getString(R.string.clock_unsynced)
            }
        } ?: "LIVE --")
        setTextIfChanged(pollText, "POLL ${doc.pollIntervalS.toInt()}s")
        setTextIfChanged(tierText, doc.tier?.let { "TIER $it" } ?: "TIER --")
        gauge.update(forcedIntensity ?: doc.intensity, doc.tier)

        // Two distinct failures, never collapsed (rule 4) -- same split as DashboardRenderer.
        if (doc.relay?.fetchOk == false) {
            setStatus(ctx.getString(R.string.relay_unreachable))
        } else if (doc.stale != null) {
            setStatus(ctx.getString(R.string.producer_stale))
        }

        if (doc.warnings.isNotEmpty()) {
            val newWarnings = FooterWarnings.segments(doc.warnings, doc.hosts)
            if (newWarnings != lastWarnings || footerWarn.visibility != View.VISIBLE) {
                footerWarn.visibility = View.VISIBLE
                lastWarnings = newWarnings
                footerWarn.setWarningText(lastWarnings, theme.silkDim, theme.oxideLit)
            }
        } else {
            lastWarnings = emptyList()
            footerWarn.visibility = View.GONE
        }

        lastAnchor = anchor
        val staleThresholdS = staleThresholdS(doc.pollIntervalS)
        lastStaleThresholdS = staleThresholdS
        when (val view = HostsPresenter.of(doc.hosts)) {
            HostsView.NoDataYet -> { lastHosts = emptyList(); showMessage(ctx.getString(R.string.no_data_yet)) }
            HostsView.FleetEmpty -> {
                lastHosts = emptyList()
                showMessage(ctx.getString(R.string.fleet_empty))
                hasRenderedDocument = true
            }
            is HostsView.Hosts -> {
                lastHosts = view.hosts
                val sig = stripsSignature(view.hosts, anchor, staleThresholdS)
                if (sig == lastStripsSig && stripsContainer.childCount == view.hosts.size) {
                    messageText.visibility = View.GONE
                    stripsContainer.visibility = View.VISIBLE
                    refreshMetaInPlace(view.hosts, anchor)
                } else {
                    buildStrips(view.hosts, anchor, staleThresholdS)
                    lastStripsSig = sig
                }
                hasRenderedDocument = true
            }
        }
        if (detailShowing) refreshDetailIfShowing()
    }

    // ---- walk-up detail (Presenter capability, R1) -----------------------------------------

    private fun onRootTapped() {
        if (detailShowing) return // detailRoot itself owns the dismiss tap while visible
        val anchor = lastAnchor ?: return
        val host = rankHostForDetail(lastHosts, anchor, lastStaleThresholdS) ?: return
        showDetail(host)
    }

    /** Manual host pick (idea 17): fires from a strip's own click listener, set in
     *  [buildHostRow]. No `detailShowing` guard, deliberately (device finding 2026-08-29): under
     *  presence-vs-touch arbitration this IS the switch-host-while-showing path -- a row tap
     *  while the overlay is up should pin the new host, not be ignored. In practice the overlay
     *  physically covers `stripsContainer` while visible, so this only actually fires after a
     *  dismissal (see [onDetailTappedToDismiss]); it is correct rather than merely harmless to
     *  drop the guard, since the day a future slice makes rows reachable while detail is showing
     *  (e.g. a translucent overlay), this already does the right thing with no further change.
     *  Resolves [hostId] against [lastHosts] at tap time via [hostForTap] rather than trusting a
     *  captured host, and does nothing on a miss (the tapped host is no longer in the document)
     *  rather than falling back to the ranked pick -- a person asked for a specific host, not
     *  "any host". Pins the choice ([shouldShowDetail]'s doc): without this, presence's
     *  continuous re-ranking would stomp the tapped host back to the ranked one within ~2 s. */
    private fun onHostRowTapped(hostId: String) {
        val host = hostForTap(lastHosts, hostId) ?: return
        pinnedHostId = host.id
        pinnedAtMs = android.os.SystemClock.elapsedRealtime()
        userDismissed = false
        showDetail(host)
    }

    /** Device finding 2026-08-29 (defect C): does NOT route a vanished host through the public
     *  [hideDetail] -- that path is now gated by [shouldHideOnAbsent], and the grace window it
     *  protects a TAP against *presence being blind* must never protect a display against *its
     *  subject no longer existing*. A pin is a request to keep showing one specific host; once
     *  that host is gone from the document the request is void, and honouring grace here would
     *  render frozen, stale readings for up to a minute -- exactly what this app's honesty rules
     *  forbid (a missing reading is "cannot tell", never a stale or fabricated number). Calls
     *  [hideAndClearPin] directly instead, unconditionally. */
    private fun refreshDetailIfShowing() {
        val host = lastHosts.firstOrNull { it.id == detailHostId }
        if (host == null) hideAndClearPin() else renderDetailContent(host)
    }

    override fun supportsWalkUpDetail(): Boolean = true

    /** Presence (MainActivity, on every accepted frame while a person is present) and touch
     *  (this presenter's own [onRootTapped] / [onHostRowTapped]) both funnel through this one
     *  interface method, so [shouldShowDetail] gates it here rather than at either caller: a
     *  tapped/pinned host or an explicit dismissal must survive presence calling this again
     *  moments later with a different (ranked) host. */
    override fun showDetail(host: FleetHost) {
        if (!shouldShowDetail(host.id, pinnedHostId, userDismissed)) return
        applyDetail(host)
    }

    private fun applyDetail(host: FleetHost) {
        detailHostId = host.id
        renderDetailContent(host)
        detailRoot.visibility = View.VISIBLE
        detailShowing = true
    }

    /** The overlay's OWN tap -- the user dismissing what's on screen. Sets [userDismissed] so
     *  the dismissal actually sticks against presence's next call (see [shouldShowDetail]),
     *  unlike the public [hideDetail] below, which must NOT set it -- getting these two swapped
     *  inverts the whole arbitration (a device-left ABSENT would then look like a user
     *  dismissal, or a real dismissal would silently self-clear on the next frame). */
    private fun onDetailTappedToDismiss() {
        userDismissed = true
        applyHide()
    }

    private fun applyHide() {
        detailRoot.visibility = View.GONE
        detailShowing = false
        detailHostId = null
    }

    /** The EXTERNAL path -- MainActivity calls this on presence ABSENT (repeatedly, harmlessly).
     *  Treated as "the person left": clears [pinnedHostId] and [userDismissed] too, so the next
     *  walk-up starts fresh with the ranked host again, same as before this slice existed. Do
     *  NOT route the overlay's own dismiss tap through here -- see [onDetailTappedToDismiss].
     *
     *  Gated by [shouldHideOnAbsent] first (device finding 2026-08-29, [PIN_GRACE_MS]'s doc): a
     *  tap must survive presence reporting ABSENT for a bounded grace period -- that is precisely
     *  the case the design doc's tap fallback exists for (camera can't see the person: dark room,
     *  someone standing still). Inside the grace window this is a no-op -- not just skipping the
     *  hide, but skipping the clear too, so a tap that survives one ABSENT call still has its
     *  full grace window left against the next one. */
    override fun hideDetail() {
        if (!shouldHideOnAbsent(pinnedAtMs, android.os.SystemClock.elapsedRealtime(), PIN_GRACE_MS)) return
        hideAndClearPin()
    }

    /** Mechanics shared by the two callers that mean "actually take this off screen and forget
     *  the pin" -- [hideDetail] (after ITS grace check passes) and [refreshDetailIfShowing]
     *  (which must bypass that check entirely, see its own doc). Kept as one place so the four
     *  assignments below don't drift out of sync between the two call sites. */
    private fun hideAndClearPin() {
        applyHide()
        pinnedHostId = null
        userDismissed = false
        pinnedAtMs = null
    }

    override fun isDetailShowing(): Boolean = detailShowing

    override fun setCameraIndicator(active: Boolean) {
        cameraIndicatorView.visibility = if (active) View.VISIBLE else View.GONE
    }

    /** Idea 27, slice I: absent, not greyed, at zero -- see the chip's own construction doc in
     *  [buildMasthead]. Breathes with [DeckSurfaceView.BREATHE_ANIMATION] while showing, same
     *  start/clear pairing as [CockpitSurfaceView.bindRow]'s attention row so it never keeps
     *  animating once the count drops back to zero. */
    override fun setSessionAttention(count: Int) {
        if (count > 0) {
            attentionChip.text = String.format(Locale.US, "%d ATTN", count)
            attentionChip.visibility = View.VISIBLE
            attentionChip.startAnimation(DeckSurfaceView.BREATHE_ANIMATION)
        } else {
            attentionChip.visibility = View.GONE
            attentionChip.clearAnimation()
        }
    }

    override fun setOnAttentionChipTapped(onTapped: () -> Unit) {
        onAttentionChipTapped = onTapped
    }

    /** 86px readings, not the overview's 9sp jack labels (design doc "Structure") -- the whole
     *  point of walking up is legibility. Reuses [JackView]/[PanelTheme] tokens; no new colours. */
    private fun renderDetailContent(host: FleetHost) {
        val anchor = lastAnchor
        detailHostLabel.text = host.label.uppercase()
        detailHostLabel.setTextColor(hostNameColor(hostNameTone(host)))
        detailMeta.text = anchor?.let { hostMetaText(host, it) } ?: "--"
        detailMeta.setTextColor(theme.silkDim)

        detailSeatsContainer.removeAllViews()
        val seatEntries = host.seats.map { seat ->
            val tone = anchor?.let { SeatPresenter.tone(seat, it, lastStaleThresholdS) } ?: SeatTone.UNKNOWN
            seat.label to jackVisualFor(SeatSemantics.escalate(SeatSemantics.seatClass(tone), host.reachable, host.role))
        }
        val auxEntries = host.aux.map { aux ->
            val tone = anchor?.let { SeatPresenter.auxTone(aux, it, lastStaleThresholdS) } ?: SeatTone.UNKNOWN
            aux.label to jackVisualFor(SeatSemantics.escalate(SeatSemantics.seatClass(tone), host.reachable, host.role))
        }
        for ((label, visual) in seatEntries + auxEntries) {
            detailSeatsContainer.addView(buildDetailSeatRow(label, visual))
        }
    }

    private fun buildDetailSeatRow(label: String, visual: JackVisual): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also {
                it.topMargin = dp(6f)
                // Measured: unclipping the row and its container is NOT enough on this one --
                // the jack sits flush against the ScrollView's left edge, and a ScrollView must
                // keep clipping (its whole job is hiding the rows above and below). 9dp is one
                // dp more than the halo's 8dp cap, so the halo lands inside the container
                // instead of being sliced into a three-quarter arc. It indents the seat rows
                // from the host title above them, which reads as hierarchy rather than as a
                // defect; shrinking the jack instead would cost legibility at exactly the
                // surface a person has walked up to in order to read.
                it.marginStart = dp(9f)
            }
            clipChildren = false
            clipToPadding = false
        }
        val jack = JackView(ctx).apply {
            setVisual(visual)
            applyTheme(theme)
            layoutParams = LinearLayout.LayoutParams(dp(60f), dp(60f))
        }
        val text = TextView(ctx).apply {
            text = label.uppercase()
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 86f) // design doc: ~86px, not the overview's 9sp
            typeface = PanelFonts.mono(ctx)
            setTextColor(jackLabelColor(visual))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.marginStart = dp(12f) }
        }
        row.addView(jack)
        row.addView(text)
        return row
    }

    // ---- strips -----------------------------------------------------------------------------

    /** Everything [buildHostRow] derives that the strips DRAW, except the meta text (whose age
     *  part is the only thing that moves once a second, so it is refreshed in place instead).
     *  One StringBuilder, one pass: this runs on every tick, so it must stay cheap. The JackVisual
     *  for each seat and aux is computed EXACTLY as [buildHostRow] computes it, or a tone change
     *  that only recolours a jack would be missed. */
    private fun stripsSignature(hosts: List<FleetHost>, anchor: AgeAnchor, staleThresholdS: Double): String {
        val sb = StringBuilder()
        for (host in hosts) {
            sb.append(host.id).append('|')
            sb.append(host.label).append('|')
            sb.append(hostNameTone(host).name).append('|')
            sb.append(StripWeights.weightFor(host)).append('|')
            val (thermStr, thermTone) = thermalReading(host, anchor, staleThresholdS)
            sb.append(thermStr).append('|').append(thermTone.toString()).append('|')
            for (seat in host.seats) {
                sb.append(seat.label).append(':')
                sb.append(jackVisualFor(SeatSemantics.escalate(SeatSemantics.seatClass(SeatPresenter.tone(seat, anchor, staleThresholdS)), host.reachable, host.role)).name)
                sb.append(',')
            }
            for (aux in host.aux) {
                sb.append(aux.label).append(':')
                sb.append(jackVisualFor(SeatSemantics.escalate(SeatSemantics.seatClass(SeatPresenter.auxTone(aux, anchor, staleThresholdS)), host.reachable, host.role)).name)
                sb.append(',')
            }
            sb.append(';')
        }
        return sb.toString()
    }

    /** The per-row age/meta line, updated in place on the rows already built, so a tick that
     *  changed nothing else costs a handful of setText calls instead of a full rebuild. Walks
     *  the same child positions [buildHostRow] built: row, then the plate holding the hostname
     *  first and the meta second. Any shape that does not match is skipped rather than cast. */
    /** TextView.setText with an identical string still asks for a new layout pass when the view is
     *  wrap-content, so the once-a-second render must not write text that has not changed. */
    private fun setTextIfChanged(tv: TextView, text: String) {
        if (tv.text.toString() != text) tv.text = text
    }

    private fun refreshMetaInPlace(hosts: List<FleetHost>, anchor: AgeAnchor) {
        for (i in hosts.indices) {
            val row = stripsContainer.getChildAt(i) as? LinearLayout ?: continue
            val plate = row.getChildAt(0) as? LinearLayout ?: continue
            val meta = plate.getChildAt(1) as? TextView ?: continue
            val text = hostMetaText(hosts[i], anchor)
            if (meta.text.toString() != text) meta.text = text
        }
    }

    private fun buildStrips(hosts: List<FleetHost>, anchor: AgeAnchor, staleThresholdS: Double) {
        messageText.visibility = View.GONE
        stripsContainer.visibility = View.VISIBLE
        stripsContainer.removeAllViews()
        val allJacks = ArrayList<JackView>()
        val allVisuals = ArrayList<JackVisual>()
        for (host in hosts) {
            stripsContainer.addView(buildHostRow(host, anchor, staleThresholdS, allJacks, allVisuals))
        }
        cableView.setJacks(allJacks, allVisuals, outJackView)
    }

    /** Backlog idea 17: a strip is now a touch target -- tap it to open walk-up detail for THAT
     *  host, rather than accepting whatever [rankHostForDetail] would have picked. The listener
     *  captures only `host.id` (see [hostForTap]'s doc for why: rows are rebuilt every render, so
     *  a closure over the [FleetHost] itself could fire against a document this panel has already
     *  replaced). `tag` already carries the row's [HostNameTone] for [recolorHostRow] -- host
     *  identity rides the closure instead of `tag`, so it can never collide with that existing
     *  use. The tag carries the CLASSIFICATION rather than the raw `reachable` flag it used to:
     *  a recolour must not have to go back to the document to find out whether this host's
     *  absence was the expected kind, nor whether something on it is still serving. */
    private fun buildHostRow(host: FleetHost, anchor: AgeAnchor, staleThresholdS: Double, allJacks: ArrayList<JackView>, allVisuals: ArrayList<JackVisual>): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, StripWeights.weightFor(host))
            setPadding(dp(14f), dp(2f), dp(12f), dp(2f))
            clipChildren = false
            clipToPadding = false
            tag = hostNameTone(host)
            isClickable = true
            val hostId = host.id
            setOnClickListener { onHostRowTapped(hostId) }
        }

        val plate = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, PLATE_WEIGHT)
        }
        val hostname = themedText(host.label.uppercase(), 16f, face = PanelFonts.display(ctx)).apply { tag = "hostname" }
        // Full column width, not wrap-content: the age in this line ticks every second, and a
        // wrap-content TextView relayouts the whole window each time its text changes (see liveText).
        val meta = themedText(hostMetaText(host, anchor), 10f, face = PanelFonts.mono(ctx)).also {
            (it.layoutParams as LinearLayout.LayoutParams).width = MATCH_PARENT
        }
        plate.addView(hostname)
        plate.addView(meta)

        val therm = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, THERM_WEIGHT)
        }
        val (thermStr, thermTone) = thermalReading(host, anchor, staleThresholdS)
        // The reading is a big number, so display face -- except "no thermals", which is the
        // mockup's own small micro-copy label rather than a reading, and reads as mono with the
        // other small labels. Both cases are decided from the string that was just built, so
        // the two can never drift apart (see [thermalReading]).
        val thermView = themedText(
            thermStr,
            13f,
            face = if (thermStr == NO_THERMALS) PanelFonts.mono(ctx) else PanelFonts.display(ctx),
        ).apply { tag = thermTone }
        therm.addView(thermView)

        val jacksField = JackFieldLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, JACKS_WEIGHT)
            clipChildren = false
            clipToPadding = false
        }
        for (seat in host.seats) {
            val tone = SeatPresenter.tone(seat, anchor, staleThresholdS)
            val visual = jackVisualFor(SeatSemantics.escalate(SeatSemantics.seatClass(tone), host.reachable, host.role))
            val cell = buildJackCell(seat.label, visual)
            jacksField.addView(cell.first)
            allJacks.add(cell.second)
            allVisuals.add(visual)
        }
        for (aux in host.aux) {
            val tone = SeatPresenter.auxTone(aux, anchor, staleThresholdS)
            val visual = jackVisualFor(SeatSemantics.escalate(SeatSemantics.seatClass(tone), host.reachable, host.role))
            val cell = buildJackCell(aux.label, visual)
            jacksField.addView(cell.first)
            allJacks.add(cell.second)
            allVisuals.add(visual)
        }

        row.addView(plate)
        row.addView(therm)
        row.addView(jacksField)
        recolorHostRow(row)
        return row
    }

    private fun buildJackCell(label: String, visual: JackVisual): Pair<View, JackView> {
        val cell = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3f), dp(2f), dp(3f), dp(2f))
            // A PLUG jack's halo leaves this cell -- see [glowsFor] and the clipping note on
            // [stripsContainer]. Unclipping costs no layout; SHRINKING the jack to fit the halo
            // inside 20dp would, and a 20dp jack is already at its legibility floor at 2m.
            clipChildren = false
            clipToPadding = false
        }
        val jack = JackView(ctx).apply {
            setVisual(visual)
            applyTheme(theme)
            layoutParams = LinearLayout.LayoutParams(dp(20f), dp(20f))
        }
        val label2 = themedText(label.uppercase(), 8f, face = PanelFonts.mono(ctx)).apply {
            tag = visual
            gravity = Gravity.CENTER
            maxLines = 1
        }
        cell.addView(jack)
        cell.addView(label2)
        label2.setTextColor(jackLabelColor(visual))
        return cell to jack
    }

    /** This presenter's tokens for [hostNameTone] (a presenter
     *  names its own tokens). ALIVE is the normal headline register, WARN is the theme's amber
     *  (one lane serving, another down: degraded, NOT dead), ALARM is the theme's alarm red,
     *  and ABSENT takes `silkDim`, the quiet middle register the meta lines already use: still
     *  legible from the doorway, but never an alarm colour. Owner ruling 2026-08-30 (the bench
     *  host is expected to be off). No new hex values here: `warm` and `oxideLit` are existing
     *  PanelTheme tokens. */
    private fun hostNameColor(tone: HostNameTone): Int = when (tone) {
        HostNameTone.ALIVE -> theme.silk
        HostNameTone.WARN -> theme.warm
        HostNameTone.ABSENT -> theme.silkDim
        HostNameTone.ALARM -> theme.oxideLit
    }

    private fun jackLabelColor(visual: JackVisual): Int =
        if (visual == JackVisual.PLUG || visual == JackVisual.PLUG_MUTED) theme.silk else theme.silkDim

    private fun hostMetaText(host: FleetHost, anchor: AgeAnchor): String {
        val ageText = when (val age = anchor.currentAgeS(host.ageS)) {
            is AgeReading.Known -> "${age.ageS.toInt()}s"
            AgeReading.Unknown -> "--"
            AgeReading.ClockUnsynced -> ctx.getString(R.string.clock_unsynced)
        }
        // B5a: a host with a live lane is DEGRADED, not dead. It gets its own status line
        // ("router down - forge-comfy up") instead of the document's whole-host error, which
        // read as "everything here is out" while a lane was serving and lit.
        if (hostLiveness(host) == HostLiveness.PARTIAL) return "${partialStatusText(host)} · $ageText"
        return if (!host.reachable) "${host.error ?: "UNREACHABLE"} · $ageText" else "${host.addr ?: "--"} · $ageText"
    }

    /** "no thermals" (the mockup's own micro-copy, lowercase by design -- a quieter label than
     *  the headline text around it) for a host with no thermals object or `available == false`.
     *  A present-but-stale reading still shows its number -- staleness greys the tone via
     *  [ThermTone.stale], it never blanks the value the honesty rules exist to protect. */
    private fun thermalReading(host: FleetHost, anchor: AgeAnchor, staleThresholdS: Double): Pair<String, ThermTone> {
        val t = host.thermals
        if (t == null || !t.available) return NO_THERMALS to ThermTone(null, false)
        val primary = t.cpuTctlC ?: t.gpuEdgeC ?: return NO_THERMALS to ThermTone(null, false)
        val stale = (anchor.currentAgeS(t.ageS) as? AgeReading.Known)?.ageS?.let { it > staleThresholdS } ?: false
        return "${primary.toInt()}°C" to ThermTone(t.status, stale)
    }

    private fun thermColor(tone: ThermTone): Int = when {
        tone.status == null -> theme.silkDim
        tone.stale -> theme.mutedBody
        tone.status == ThermalStatus.HOT || tone.status == ThermalStatus.CRITICAL -> theme.hot
        tone.status == ThermalStatus.WARM -> theme.warm
        tone.status == ThermalStatus.OK -> theme.cool
        else -> theme.silk
    }

    // ---- theme --------------------------------------------------------------------------------

    /** Recolours everything currently on screen in place, same discipline as
     *  DashboardRenderer/HostColumnBinder.recolor -- reads back the state each view was tagged
     *  with at bind time rather than rebuilding, so a theme switch doesn't blink. Unverified by
     *  an instantiated-View test, same caveat as the rest of this app (no Robolectric here). */
    override fun applyTheme(theme: PanelTheme) {
        this.theme = theme
        // The panel's surface is the mockup's `.panel` sheen, not a flat ground fill -- the one
        // gradient that reaches every pixel of the panel, and the reason the port read as black.
        // Recoloured in place; the drawable stays attached, so nothing is rebuilt or blinks.
        sheenDrawable.setColors(theme.sheen, theme.ground)
        brandText.setTextColor(theme.silk)
        // Brass dot, signal halo -- mockup `.pip{background:var(--brass); box-shadow:0 0 7px
        // var(--signal)}`. Two tokens, not one: the lit thing and the light it throws differ.
        pipDrawable.setColors(theme.brass, theme.signal)
        liveText.setTextColor(theme.silkDim)
        pollText.setTextColor(theme.silkDim)
        tierText.setTextColor(theme.silkDim)
        statusText.setTextColor(theme.oxideLit)
        gauge.applyTheme(theme)
        messageText.setTextColor(theme.silkDim)

        for (i in 0 until stripsContainer.childCount) {
            recolorHostRow(stripsContainer.getChildAt(i) as LinearLayout)
        }

        // Rebuild the spans, never a blanket repaint -- otherwise a theme switch silently
        // re-reddens every expected-absent warning (see FooterWarnings.setWarningText).
        footerWarn.setWarningText(lastWarnings, theme.silkDim, theme.oxideLit)
        outCap.setTextColor(theme.silkDim)
        outJackView.applyTheme(theme)
        cableView.setTheme(theme)

        // signal is the same "actively lit" token the masthead's LOADING/gauge pip already uses
        // -- a camera-in-use dot is exactly that kind of transient activity, not an alarm (oxide)
        // or a serving state (brass), so it earns its own semantic use of the token rather than a
        // hardcoded colour literal.
        cameraIndicatorDrawable.setColor(theme.signal)
        detailSheenDrawable.setColors(theme.sheen, theme.ground)
        lastHosts.firstOrNull { it.id == detailHostId }?.let { renderDetailContent(it) }
    }

    private fun recolorHostRow(row: LinearLayout) {
        val tone = row.tag as? HostNameTone ?: HostNameTone.ALIVE
        val plate = row.getChildAt(0) as LinearLayout
        (plate.getChildAt(0) as TextView).setTextColor(hostNameColor(tone))
        (plate.getChildAt(1) as TextView).setTextColor(theme.silkDim)

        val therm = row.getChildAt(1) as LinearLayout
        val thermView = therm.getChildAt(0) as TextView
        thermView.setTextColor(thermColor(thermView.tag as? ThermTone ?: ThermTone(null, false)))

        val jacksField = row.getChildAt(2) as JackFieldLayout
        for (i in 0 until jacksField.childCount) {
            val cell = jacksField.getChildAt(i) as LinearLayout
            val jack = cell.getChildAt(0) as JackView
            val label = cell.getChildAt(1) as TextView
            jack.applyTheme(theme)
            label.setTextColor(jackLabelColor(label.tag as? JackVisual ?: JackVisual.EMPTY))
        }
    }

    // ---- unmount --------------------------------------------------------------------------

    override fun unmount() {
        cableView.stopAnimation()
        mountedRoot?.let { (it.parent as? ViewGroup)?.removeView(it) }
        mountedRoot = null
    }

    private companion object {
        /** The mockup's own micro-copy for a host with no usable thermals, in one place so the
         *  typeface decision made at bind time ([buildHostRow]) and the string made here
         *  ([thermalReading]) cannot drift into two different spellings of the same word. */
        const val NO_THERMALS = "no thermals"

        const val MASTHEAD_WEIGHT = 11.5f
        const val STRIPS_WEIGHT = 75f
        const val FOOTER_WEIGHT = 13.5f
        const val PLATE_WEIGHT = 23f
        const val THERM_WEIGHT = 15f
        const val JACKS_WEIGHT = 62f

        /** Device finding 2026-08-29: presence calls [hideDetail] on every accepted frame while
         *  ABSENT (~3x per 2 s probe), which was tearing a tap-opened detail down within ~1 s --
         *  exactly the "camera can't see the person" case the design doc's tap fallback exists
         *  for (a dark room, someone standing still). Deliberately LONGER than
         *  [app.inferscreen.ui.presence.PresenceTuning.holdMs] (45 s) so a tap always
         *  outlives one full presence hold cycle, and still bounded so the panel eventually goes
         *  back to surfacing whatever needs attention rather than pinning one host forever. */
        const val PIN_GRACE_MS = 60_000L
    }
}
