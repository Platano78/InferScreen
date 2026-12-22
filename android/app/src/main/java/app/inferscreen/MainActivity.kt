package app.inferscreen

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.view.Gravity
import android.widget.FrameLayout
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.inferscreen.config.forcedIntensityForBuild
import app.inferscreen.config.mustResetDisplay
import app.inferscreen.config.sourceIdentity
import app.inferscreen.config.ConfigStore
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.RealElapsedClock
import app.inferscreen.net.DemoFleetSource
import app.inferscreen.net.FetchResult
import app.inferscreen.net.FleetClient
import app.inferscreen.net.FleetSource
import app.inferscreen.net.llamacpp.LlamaCppSource
import app.inferscreen.net.llamacpp.LlamaEndpoints
import app.inferscreen.net.llamacpp.ModelControlEntry
import app.inferscreen.ui.board.BoardModel
import app.inferscreen.ui.board.BoardPresenter
import app.inferscreen.ui.board.ModelControlRunner
import app.inferscreen.ui.board.ModelSheet
import app.inferscreen.config.SourceKind
import app.inferscreen.owner.AwayDigest
import app.inferscreen.owner.AwayDigestFormat
import app.inferscreen.owner.AwayLedger
import app.inferscreen.owner.AwayReason
import app.inferscreen.owner.awayLogLine
import app.inferscreen.owner.awayLogReason
import app.inferscreen.owner.awayModeFor
import app.inferscreen.owner.brightnessFor
import app.inferscreen.owner.DetailLevel
import app.inferscreen.owner.JobDoneDetector
import app.inferscreen.owner.DetailReason
import app.inferscreen.owner.detailFor
import app.inferscreen.owner.detailLogLine
import app.inferscreen.owner.OwnerArrivalPolicy
import app.inferscreen.owner.OwnerBleScanner
import app.inferscreen.owner.OwnerPresenceTracker
import app.inferscreen.owner.PresenceThresholds
import app.inferscreen.owner.ShutterProbe
import app.inferscreen.owner.ShutterState
import app.inferscreen.voice.ShutterGatedPlayback
import app.inferscreen.net.cockpit.ChangeOnlyLog
import app.inferscreen.net.cockpit.CockpitLink
import app.inferscreen.net.cockpit.CockpitLinkListener
import app.inferscreen.net.cockpit.CockpitPermissionAsk
import app.inferscreen.net.cockpit.CockpitSessionSummary
import app.inferscreen.net.cockpit.CockpitSnapshot
import app.inferscreen.net.cockpit.CockpitUsage
import app.inferscreen.net.cockpit.DeviceInfoClient
import app.inferscreen.net.cockpit.DeviceInfoProtocol
import app.inferscreen.ui.cockpit.AskCardView
import app.inferscreen.ui.firstrun.FirstRunDecision
import app.inferscreen.ui.firstrun.FirstRunScreen
import app.inferscreen.ui.cockpit.AskQueue
import app.inferscreen.ui.cockpit.resolveAskSessionLabel
import app.inferscreen.ui.cockpit.CockpitSurfaceView
import app.inferscreen.ui.cockpit.CockpitSwipeRoot
import app.inferscreen.ui.cockpit.CornerHoldGesture
import app.inferscreen.ui.cockpit.DeckSurfaceView
import app.inferscreen.ui.cockpit.MbFlipGuard
import app.inferscreen.ui.cockpit.orderSessionsForCockpit
import app.inferscreen.ui.cockpit.sessionsAttentionCount
import app.inferscreen.ui.cockpit.sessionsNeedAttention
import app.inferscreen.ui.PanelTheme
import app.inferscreen.ui.Presenter
import app.inferscreen.ui.PermissionRows
import app.inferscreen.ui.SetupScreen
import android.os.Build
import app.inferscreen.ui.arbiter.ArtFrameView
import app.inferscreen.ui.arbiter.Surface
import app.inferscreen.ui.arbiter.SurfaceArbiter
import app.inferscreen.ui.arbiter.VolumeKeyPager
import app.inferscreen.ui.arbiter.shouldRescanArtCache
import app.inferscreen.ui.arbiter.surfaceWayfindingText
import app.inferscreen.ui.createPresenter
import app.inferscreen.ui.staleThresholdS
import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import app.inferscreen.ui.identity.IdentityController
import app.inferscreen.ui.identity.IdentityView
import app.inferscreen.ui.presence.CameraPresenceAdapter
import app.inferscreen.ui.presence.PresenceState
import app.inferscreen.ui.presence.PresenceTuning
import app.inferscreen.ui.presence.anyHostAlarm
import app.inferscreen.ui.presence.rankHostForPresenceDetail
import app.inferscreen.ui.voice.VoiceSurfaceView
import app.inferscreen.voice.ArmAction
import app.inferscreen.voice.ArmLatch
import app.inferscreen.voice.HandlerPttScheduler
import app.inferscreen.voice.LevelTapCapture
import app.inferscreen.voice.PcmAudioCapture
import app.inferscreen.voice.PcmAudioPlayer
import app.inferscreen.voice.PttState
import app.inferscreen.voice.PushToTalkController
import app.inferscreen.voice.ImageChoice
import app.inferscreen.voice.ImageReassembler
import app.inferscreen.voice.PttUi
import app.inferscreen.voice.ReceivedImage
import app.inferscreen.voice.VoiceEvent
import app.inferscreen.voice.VoiceLink
import app.inferscreen.ui.ImageSaver
import android.widget.Toast
import app.inferscreen.voice.WakeState
import java.io.File
import java.util.Locale

/** D3/D6: the ONE fixed surface. D4: designed for SIGKILL -- the only thing persisted across a
 *  process death is the base URL in ConfigStore; everything else (last doc, connection state)
 *  lives only in memory and a cold start always lands in a safe disconnected state, never a
 *  guessed "still connected". Polling starts in onStart and stops in onStop -- no background
 *  service, nothing survives past the activity being backgrounded. */
class MainActivity : AppCompatActivity() {
    private lateinit var configStore: ConfigStore
    private lateinit var presenter: Presenter
    /** The one live data source (fleet feed, llama.cpp or demo), chosen by [effectiveSourceKind]. */
    private var source: FleetSource? = null
    private var lastResult: FetchResult? = null
    /** [sourceIdentity] of the source whose data [lastResult] holds; null before the first start. */
    private var shownSourceIdentity: String? = null
    private var lastAnchor: AgeAnchor? = null
    private var forcedIntensity: Double? = null
    private var demoMode = false

    // Idea 27, slice B: log-only this slice (see cockpitListener) -- rebuilt on each
    // showDashboard(), stopped in onStop(), same lifecycle as [client].
    private var cockpitLink: CockpitLink? = null

    // Idea 27, slice C: the ask card's data model + the id it currently has rendered (so
    // refreshAskCard only calls AskCardView.show on an actual head change, never every tick).
    // Rebuilt fresh in setupCockpit() -- a reconnect starts from an empty queue, same as every
    // other cockpit field.
    private var askQueue = AskQueue()
    private var shownAskId: String? = null
    private lateinit var askCard: AskCardView
    private lateinit var imageCard: app.inferscreen.ui.ImageCardView
    private val imageReassembler = app.inferscreen.voice.ImageReassembler()
    private val imageQueue = app.inferscreen.voice.ImageCardQueue()

    // Idea 27 slice G3/G4: the full (untruncated) sessions snapshot, for the ask-card name join
    // (resolveAskSessionLabel) and the session-detail drill-in's own lookup by id -- the
    // view renders only what fits, never what these joins can find.
    private var lastSessions: List<CockpitSessionSummary> = emptyList()
    // Idea 27, slice I: [Presenter.setSessionAttention]'s pushed value, kept here (mirroring
    // lastResult) so a presenter/theme remount re-pushes it immediately instead of the chip
    // sitting stale-absent until the next cockpit snapshot arrives.
    private var lastAttentionCount: Int = 0
    // The board look's sessions strip: the last snapshot, kept the same way (null = none yet or reset).
    private var lastSnapshot: app.inferscreen.net.cockpit.CockpitSnapshot? = null
    // Idea 27 slice G4: last ask seen per sessionId, kept after it leaves askQueue -- mirrors
    // `daemon.ts`'s own `lastAskBySession` cache (SessionDetail.tsx's `cachedAsk` prop), never
    // cleared on resolve so a closed session's detail can still show what it was waiting on.
    private val lastAskBySession = HashMap<String, CockpitPermissionAsk>()

    // Idea 27, slice D: the COCKPIT surface -- built from the latest snapshot every push
    // (cheap at this session count), regardless of whether it's currently visible, so it's
    // already current the instant the arbiter switches to it. lastUsage is kept the same way;
    // requestUsage() itself is only called on the OVERVIEW/ART->COCKPIT transition (see
    // evaluateAndApplySurface) -- see CockpitLink.requestUsage's KDoc for why that alone is
    // "fetch only while visible" without needing a timer of this activity's own.
    private lateinit var cockpitSurface: CockpitSurfaceView
    private lateinit var cockpitSwipeRoot: CockpitSwipeRoot
    private var lastUsage: CockpitUsage? = null

    // Idea 27, slice E (now slice 4's DECK surface, which replaced CONTROL and MB). Reached through the SAME gateway/token as
    // cockpitLink -- deviceInfoClient is null whenever the derived http(s) base is unavailable
    // (cockpit_url/token unset or unparseable), same "no guessed/default endpoint" rule as
    // cockpitLink. Started only on the transition into DECK and stopped on
    // the way back out or on onStop -- "fetch only while visible", CockpitLink.requestUsage's
    // same discipline.
    private lateinit var deckSurface: DeckSurfaceView
    private var deviceInfoClient: DeviceInfoClient? = null

    // Idea 27, slice D: `lastActivityTs` is a wall-clock epoch (protocol.ts's SessionSummary),
    // but this device's own wall clock has no RTC/NTP -- same problem AgeAnchor solves for the
    // fleet doc's age_s fields, so the same trick applies: anchor the daemon's own serverNowMs
    // to THIS device's monotonic elapsedRealtime at receipt, then re-derive "now" (in the
    // daemon's wall-clock frame) from elapsed time alone, never from System.currentTimeMillis()
    // directly.
    private var cockpitServerNowMs: Long? = null
    private var cockpitServerAnchorElapsedMs: Long = 0

    private fun cockpitNowMs(elapsedMs: Long): Long =
        cockpitServerNowMs?.let { it + (elapsedMs - cockpitServerAnchorElapsedMs) } ?: System.currentTimeMillis()

    // Slice 4B / voice port: the voice channel. Re-created on each showDashboard() (mirrors
    // client/demoSource) so a voice URL saved via SetupScreen takes effect without an activity
    // restart. Voice is no longer presenter-bound -- it used to render into whatever footer band
    // the mounted Presenter exposed, and it now renders into [voiceSurface], which is one of the
    // swipe cycle's stops and outlives every presenter remount.
    private lateinit var voiceSurface: VoiceSurfaceView
    private var pttController: PushToTalkController? = null

    // The ARM switch's hands-free latch. Holds no voice state of its own -- it decides, the
    // controller acts. FOREGROUND-ONLY by construction: [onStop] and any move off the VOICE
    // surface disarm it, and the manifest has no foreground service that could hold a mic
    // otherwise.
    private val armLatch = ArmLatch()
    private var lastVoiceState: PttState = PttState.UNCONFIGURED
    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val wasArming = pendingArmAfterPermission
            pendingArmAfterPermission = false
            when {
                !granted -> pttController?.onPermissionDenied()
                // What was asked for was a LATCH, not one turn, so a grant that arrived on the
                // ARM path re-enters the arm and never presses: pressing here would open one turn
                // and leave the switch showing OFF over it.
                wasArming -> onArmToggle(wantArmed = true)
                else -> pttController?.onPress()
            }
        }

    /** True while a permission prompt raised by the ARM switch is outstanding -- see
     *  [micPermissionLauncher]. */
    private var pendingArmAfterPermission = false

    // Slice 4C: settings-reachability. There is no dedicated header View -- a long-press
    // anywhere in the top strip opens settings, peeked at the Activity level in
    // dispatchTouchEvent rather than consumed by a touch listener, so it never steals a tap
    // meant for artFrame's poke or cockpitSwipeRoot's horizontal fling underneath it.
    private val headerLongPressHandler = Handler(Looper.getMainLooper())
    private var headerLongPressDownX = 0f
    private var headerLongPressDownY = 0f
    private val headerLongPressOpenSetup = Runnable {
        if (findViewById<View>(R.id.setupInclude).visibility != View.VISIBLE) showSetup()
    }

    // P2: the settings gear. Any touch while settings is closed reveals it for GEAR_VISIBLE_MS; it is
    // re-armed on every DOWN and UP. The revealing touch's target was decided while the gear was GONE,
    // so it cannot open settings by itself.
    private val gearHandler = Handler(Looper.getMainLooper())
    private val hideGear = Runnable { findViewById<View>(R.id.settingsGear).visibility = View.GONE }
    private var setupScreen: SetupScreen? = null

    // Slice 4: the HOME corner hold that opens VOICE (owner ruling 2026-12-18; voice left the swipe
    // cycle). Peeked at in dispatchTouchEvent like the header long press above, never consumed, so a
    // tap or a page drag is untouched. The timing and geometry live in CornerHoldGesture (pure).
    private val cornerHold = CornerHoldGesture()
    private val cornerHoldHandler = Handler(Looper.getMainLooper())
    private val cornerHoldDue = Runnable { onCornerHoldDue() }
    private lateinit var homeCornerMark: View

    // Slice 4 (walk-up detail + camera presence). R1: only wired when the mounted presenter
    // opts in via supportsWalkUpDetail() -- never a PresenterKind check. R5: CameraPresenceAdapter
    // itself stays dormant if CAMERA isn't granted; this activity never requests it.
    private var presenceAdapter: CameraPresenceAdapter? = null

    // Idea 01 (identity): which presenter/theme is actually mounted right now -- tracked here,
    // NOT read back from ConfigStore, because an identity-driven switch is runtime-only and must
    // never be confused with the owner's persisted default (see IdentityController's class doc).
    private lateinit var mountedPresenterKind: PresenterKind
    private lateinit var mountedThemeKind: ThemeKind
    private var identityController: IdentityController? = null

    // R8 (identity remount contract): presenceAdapter.start() only fires when the activity is
    // actually started -- onCreate's initial mountPresenter() call runs before onStart, and must
    // NOT start probing early.
    private var activityStarted = false

    // Idea 22 (tablet-half backlog): the ONE explicit "who has the screen" decision -- see
    // SurfaceArbiter's class doc for the hierarchy. currentSurface is this activity's own
    // record of what was last applied, so evaluateAndApplySurface only logs/toggles visibility
    // on an actual change, never every call.
    private val surfaceArbiter = SurfaceArbiter()
    private lateinit var artFrame: ArtFrameView
    private var currentSurface: Surface = Surface.OVERVIEW
    private val swipePagerHost = object : CockpitSwipeRoot.PagerHost {
        // Every surface the pager can drag FROM: the three stops, and VOICE (which is off the cycle but
        // still swipes away, to HOME, so showNeighbour below answers OVERVIEW for it in both directions).
        // ART and ASK have no page view, so the drag is off there, as before.
        override fun currentPage(): View? = pageViewFor(currentSurface)
        override fun showNeighbour(forward: Boolean): View? {
            // A page drag has begun: it is not a corner hold, however it started.
            cornerHold.dragStarted()
            cornerHoldHandler.removeCallbacks(cornerHoldDue)
            val target = surfaceArbiter.swipeTarget(forward)
            if (target == currentSurface) return null
            val view = pageViewFor(target) ?: return null
            when (target) {
                Surface.COCKPIT -> {
                    cockpitLink?.requestUsage()
                    lastUsage?.let { cockpitSurface.showUsage(it) }
                }
                Surface.DECK -> startDeviceInfoClient()
                Surface.OVERVIEW -> {
                    lastResult?.let { r -> lastAnchor?.let { a -> presenter.render(r, a, forcedIntensity) } }
                    if (activityStarted) presenter.setVisible(true) // dragging it into view
                }
                else -> Unit // VOICE and the rest: nothing to prime
            }
            view.visibility = View.VISIBLE
            return view
        }
        override fun abandonNeighbour(view: View) {
            if (view.id == R.id.dashboardContainer) { updatePresenterVisible(); return }
            view.visibility = View.GONE
            if (view == deckSurface && currentSurface != Surface.DECK) {
                stopDeviceInfoClient()
            }
        }
        override fun commit(forward: Boolean) { onCockpitSwipeGesture(forward) }
    }

    // The swipe pager's transient "where am I" chip (activity_main.xml's LAST child). It fades in
    // for a moment after every surface CHANGE so two swipes in a row can't leave you lost, and it
    // never sits on screen at rest -- permanent chrome would be one more thing to read past.
    private lateinit var surfaceWayfinding: TextView

    // The FIRST assignment to currentSurface after launch shows no chip: at cold start there is
    // nothing to be lost yet, so a label would only announce a surface nobody asked for. Every
    // change after that one does.
    private var wayfindingArmed = false

    // Bumped per call to [showSurfaceWayfinding] so a cancelled animation's end action can tell
    // it has been superseded (see that method's doc).
    private var wayfindingGeneration = 0

    // Idea 22 cache rescan: how often the tick re-lists filesDir/artframe, in ticks. listFiles()
    // allocates a File[] plus a File per entry -- doing that every second forever is the kind of
    // allocation churn this 1 GB device's zero-allocation discipline doesn't extend to (unlike
    // onDraw's hot path, this is a cold ~once/tick call, but "forever" still adds up). The cache
    // is filled by an external process (FORGE) only occasionally, so ~once/minute is plenty
    // responsive; rescanning on tick 0 (cold start) means a cache already populated before this
    // activity ever ran is picked up immediately rather than waiting up to a minute.
    private var tickCount = 0
    private var cachedArtAvailable = false

    // Ticks the on-screen ages up between poll ticks -- rule 6: driven by elapsedRealtime via
    // AgeAnchor, never by re-fetching or by a wall-clock delta. Also the arbiter's clock for
    // every AMBIENT input (idea 22: time-based transitions -- the idle dwell -- ride this
    // existing tick, no new timer; presence/alarm/fetch already arrive on their own cadences, so
    // riding the 1s tick adds at most an invisible ~1s lag). A poke or a PTT press is NOT
    // ambient -- see [evaluateAndApplySurface]'s call sites in the poke callback and
    // requestMicAndPress, which run it synchronously instead of waiting for this tick.
    private val tickHandler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            if (shouldRescanArtCache(tickCount, CACHE_RESCAN_EVERY_N_TICKS)) cachedArtAvailable = artCacheHasFiles()
            tickCount++
            surfaceArbiter.onCacheAvailable(cachedArtAvailable)
            val elapsedMs = RealElapsedClock.elapsedRealtimeMs()
            evaluateAndApplySurface(elapsedMs)
            // Idea 27: countdown + two-tap-window visual expiry, driven off this existing 1s
            // loop -- AskCardView owns no timer of its own. A no-op while no ask is shown.
            askCard.tick(elapsedMs)
            updateImageCard(elapsedMs)
            // Idea 27, slice D: restamps session ages while the COCKPIT surface is showing --
            // a no-op otherwise, see CockpitSurfaceView.tick's own visibility guard.
            cockpitSurface.tick(cockpitNowMs(elapsedMs))
            // Slice 4: DECK's confirm_token TTL, router two-tap window and flipping clock -- a no-op
            // while hidden, see DeckSurfaceView.tick's own visibility guard.
            deckSurface.tick(elapsedMs)
            ownerTracker?.tick(elapsedMs)?.let { handleOwnerChange(it) }
            if (quietEndDetector.onTick(java.time.LocalDateTime.now())) onQuietEnd()
            updateAwayMode()
            pushShutterBadge()
            tickHandler.postDelayed(this, 1000)
        }
    }

    // ---- Owner arrival (BLE presence -> arrival event) --------------------------------------
    // Reacts to the OWNER only, never to fleet state. A fresh tracker per onStart: a gap while
    // stopped is unobserved time and must never be bridged into an "away 10 min" claim.
    private var ownerScanner: OwnerBleScanner? = null
    private var ownerTracker: OwnerPresenceTracker? = null
    private var shutterProbe: ShutterProbe? = null

    /** The away ledger: opened when the tracker enters AWAY (or by the debug `depart`), closed by the
     *  arrival, discarded by a non-qualifying NEAR or by onStop. Fed from the fleet document path. */
    private val awayLedger = AwayLedger()
    private val jobDoneDetector = JobDoneDetector()

    private fun openAwayLedger(source: String) {
        if (awayLedger.start(RealElapsedClock.elapsedRealtimeMs())) Log.i(OWNER_TAG, "ledger open source=$source")
    }

    private fun discardAwayLedger(reason: String) {
        if (awayLedger.discard()) Log.i(OWNER_TAG, "ledger discard reason=$reason")
    }

    // Detail by distance: the level the tracker (or the debug `detail` extra) calls for. AMBIENT only while the
    // tracker says AWAY; no tracker, UNKNOWN and NEAR are FULL. [pushedDetail]/[pushedSim] are what the presenter
    // was last told (it starts at FULL, no sim).
    private var forcedDetail: DetailLevel? = null
    private var loggedDetail: Pair<DetailLevel, DetailReason>? = null
    private var pushedDetail = DetailLevel.FULL
    private var pushedSim = false

    /** Recomputes the level; logs on every (level, reason) change and tells the presenter only when the level
     *  (or the SIM flag) changed. Not called from onStop: the next onStart recomputes from a fresh tracker. */
    private fun updateDetail() {
        val decision = detailFor(ownerTracker?.state, forcedDetail)
        if (decision != loggedDetail) {
            loggedDetail = decision
            Log.i(OWNER_TAG, detailLogLine(decision.first, decision.second))
        }
        pushDetailToPresenter()
    }

    private fun pushDetailToPresenter() {
        if (!::presenter.isInitialized) return
        val level = loggedDetail?.first ?: DetailLevel.FULL
        val sim = forcedDetail != null || forcedAway != null
        if (sim != pushedSim) { pushedSim = sim; presenter.setDetailSim(sim) }
        if (level != pushedDetail) { pushedDetail = level; presenter.setDetailLevel(level) }
    }

    // Away mode (slice A2): dim + hold ambient motion still once the tracker has said AWAY for AWAY_MODE_AFTER_MS.
    // [awaySinceMs] is when the TRACKER entered AWAY. An alarm on the scene restores brightness (motion stays low).
    // Evaluated every tick (cheap; writes only on change) and on every tracker change.
    private var awaySinceMs: Long? = null
    private var forcedAway: Boolean? = null
    private var loggedAway: Pair<Boolean, AwayReason>? = null
    private var pushedLowMotion = false
    private var appliedBrightness: Float? = null

    private fun updateAwayMode() {
        val on = awayModeFor(ownerTracker?.state, awaySinceMs, RealElapsedClock.elapsedRealtimeMs(), forcedAway)
        val alarm = on.first && ::presenter.isInitialized && presenter.hasAlarm()
        val shown = on.first to awayLogReason(on.first, alarm, on.second)
        if (shown != loggedAway) {
            loggedAway = shown
            Log.i(OWNER_TAG, awayLogLine(shown.first, shown.second))
        }
        pushAwayToPresenter(on.first)
        applyBrightness(brightnessFor(on.first, alarm))
    }

    private fun pushAwayToPresenter(low: Boolean) {
        if (!::presenter.isInitialized || low == pushedLowMotion) return
        pushedLowMotion = low
        presenter.setLowMotion(low)
    }

    private fun applyBrightness(b: Float?) {
        if (b == appliedBrightness) return
        appliedBrightness = b
        val lp = window.attributes
        lp.screenBrightness = b ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
    }

    /** onStop: away mode ends at once (brightness back to the system's, motion normal). */
    private fun stopAwayMode() {
        awaySinceMs = null
        val wasOn = loggedAway?.first == true
        loggedAway = false to AwayReason.STOP
        if (wasOn) Log.i(OWNER_TAG, awayLogLine(false, AwayReason.STOP))
        pushAwayToPresenter(false)
        applyBrightness(null)
    }

    private fun startOwnerPresence() {
        // Public build: no Bluetooth scan, ever (the manifest does not even declare the permissions).
        if (BuildConfig.PUBLIC_BUILD) return
        val address = OwnerArrivalPolicy.loadOwnerAddress(filesDir)
        if (address == null) {
            Log.i(OWNER_TAG, "owner presence off: no valid ${OwnerArrivalPolicy.OWNER_FILE} file")
            updateDetail()
            return
        }
        val raw = PresenceThresholds.readRaw(filesDir)
        val file = PresenceThresholds.parse(raw)
        val th = file ?: PresenceThresholds.DEFAULT
        Log.i(OWNER_TAG, "thresholds floor=${th.floorDbm} source=${if (file != null) "file" else "default"}")
        if (raw != null && file == null) Log.i(OWNER_TAG, "owner_rssi ignored: ${raw.trim()}")
        val tracker = OwnerPresenceTracker(th.floorDbm)
        ownerTracker = tracker
        updateDetail()
        ownerScanner = OwnerBleScanner(this, address) { rssi ->
            tracker.onReport(RealElapsedClock.elapsedRealtimeMs(), rssi)?.let { handleOwnerChange(it) }
        }.also { it.start() }
    }

    private fun stopOwnerPresence() {
        ownerScanner?.stop(); ownerScanner = null
        ownerTracker = null
        shutterProbe?.cancel(); shutterProbe = null
        discardAwayLedger("stop")
    }

    private fun handleOwnerChange(c: OwnerPresenceTracker.Change) {
        Log.i(OWNER_TAG, "state=${c.state} median=${c.medianDbm ?: "none"} n=${c.reports}")
        updateDetail() // before the arrival: the digest it triggers is only drawn at FULL
        awaySinceMs = if (c.state == OwnerPresenceTracker.State.AWAY) RealElapsedClock.elapsedRealtimeMs() else null
        updateAwayMode() // NEAR or unknown ends away mode here, before the arrival roar plays
        val (outcome, digest) = awayLedger.onOwnerChange(c, RealElapsedClock.elapsedRealtimeMs())
        when (outcome) {
            AwayLedger.Outcome.OPENED -> Log.i(OWNER_TAG, "ledger open source=tracker")
            AwayLedger.Outcome.DISCARDED -> Log.i(OWNER_TAG, "ledger discard reason=near_not_arrival")
            else -> {}
        }
        if (c.arrival) onOwnerArrival(c.awayMs / 60_000L, digest)
    }

    private val quietEndDetector = app.inferscreen.owner.QuietEndDetector()

    /** The weekday quiet window ended (or the debug hook). Sound only when the owner is NEAR, the shutter is open
     *  and the panel is not in away mode; the window itself is over, so it does not mute. Shutter check as the
     *  arrival path does it; a probe already running means unknown, so muted. */
    private fun onQuietEnd() {
        val state = ownerTracker?.state?.name ?: "off"
        Log.i(OWNER_TAG, "quiet_end fired owner=$state")
        withShutterLuma { luma ->
            val away = loggedAway?.first == true
            val muted = state != OwnerPresenceTracker.State.NEAR.name || away || OwnerArrivalPolicy.shutterClosed(luma)
            presenter.onQuietEnd(muted)
        }
    }

    /** One shutter reading for a decision made now: no lens cover (phone) means open, the presence adapter's last luma
     *  while it holds the camera, null (unknown, so muted) while a probe is already running, else one probe frame. */
    private fun withShutterLuma(finish: (Double?) -> Unit) {
        when {
            !BuildConfig.WALL_PANEL -> finish(OwnerArrivalPolicy.NO_SHUTTER_LUMA)
            presenceAdapter != null -> finish(presenceAdapter?.lastMeanLuma)
            shutterProbe != null -> finish(null)
            else -> shutterProbe = ShutterProbe(this) { luma ->
                shutterProbe = null
                if (activityStarted) finish(luma)
            }.also { it.start() }
        }
    }

    private val modelFlipDetector = app.inferscreen.ui.ModelFlipDetector()

    /** A seat changed its served model. The activity owns the detector (it sees every fetched document exactly once,
     *  even while the ART surface skips rendering and across a presenter switch, so no swap is missed and the
     *  baseline survives a remount) and the sound rule (it holds the owner tracker, away mode and shutter): the
     *  boards flip at once, then the presenter is told once whether the clip may be heard. Muted when the quiet
     *  window is on, the owner is not NEAR, the panel is in away mode or the shutter is closed or unknown; the
     *  shutter is only probed when everything else would allow sound. */
    private fun onModelFlips(flips: List<app.inferscreen.ui.ModelFlip>) {
        for (f in flips) Log.i(SCENE_TAG, app.inferscreen.ui.ModelFlipDetector.logLine(f))
        if (!::presenter.isInitialized) return
        presenter.onModelFlips(flips)
        val near = ownerTracker?.state == OwnerPresenceTracker.State.NEAR
        val away = loggedAway?.first == true
        if (OwnerArrivalPolicy.isQuietWindow(java.time.LocalDateTime.now()) || !near || away) {
            presenter.onModelSwap(true)
            return
        }
        withShutterLuma { luma -> presenter.onModelSwap(OwnerArrivalPolicy.shutterClosed(luma)) }
    }

    /** The full arrival path: quiet window, shutter (one probe frame, or the presence adapter's
     *  last luma while it holds the camera), mute decision, then the presenter. [awayMin] is -1
     *  for the debug hook. Unknown shutter means muted. */
    private fun onOwnerArrival(awayMin: Long, digest: AwayDigest?) {
        if (!BuildConfig.WALL_PANEL) {
            // No lens cover: no probe, no camera. The luma that means OPEN keeps only the quiet
            // window in charge of the mute decision.
            finishOwnerArrival(OwnerArrivalPolicy.NO_SHUTTER_LUMA, awayMin, digest)
            return
        }
        val adapter = presenceAdapter
        if (adapter != null) {
            finishOwnerArrival(adapter.lastMeanLuma, awayMin, digest)
            return
        }
        if (shutterProbe != null) { Log.i(OWNER_TAG, "arrival ignored: shutter probe already running"); return }
        shutterProbe = ShutterProbe(this) { luma ->
            shutterProbe = null
            if (activityStarted) finishOwnerArrival(luma, awayMin, digest)
        }.also { it.start() }
    }

    private fun finishOwnerArrival(luma: Double?, awayMin: Long, digest: AwayDigest?) {
        // Judged at decision time, after the shutter probe (up to 2 s), not at detection.
        val quiet = OwnerArrivalPolicy.isQuietWindow(java.time.LocalDateTime.now())
        val muted = OwnerArrivalPolicy.muted(quiet, OwnerArrivalPolicy.shutterClosed(luma))
        noteShutterProbe(luma, "arrival", RealElapsedClock.elapsedRealtimeMs())
        val lumaText = luma?.let { String.format(Locale.US, "%.1f", it) } ?: "unavailable"
        Log.i(OWNER_TAG, "arrival muted=$muted quiet=$quiet shutter_luma=$lumaText away_min=$awayMin")
        presenter.onOwnerArrival(muted)
        if (digest != null) showAwayDigest(digest)
    }

    // Shutter = do not disturb: ShutterState is the shared memory of the lens cover, [pushedShutterBadge] what the presenter
    // was last told (it starts at no badge).
    private var pushedShutterBadge = false

    /** Records one probe result (stamped with the time the probe STARTED) and logs it. */
    private fun noteShutterProbe(luma: Double?, forWhat: String, startMs: Long) {
        val closed = OwnerArrivalPolicy.shutterClosed(luma)
        ShutterState.recordProbe(closed, startMs)
        val lumaText = luma?.let { String.format(Locale.US, "%.1f", it) } ?: "unavailable"
        Log.i(SHUTTER_TAG, "probe luma=$lumaText closed=$closed for=$forWhat")
        pushShutterBadge()
    }

    /** The badge is ShutterState.knownClosed(); the trampoline activity changes it from outside, so the tick polls it. */
    private fun pushShutterBadge() {
        if (!::presenter.isInitialized) return
        val closed = ShutterState.knownClosed()
        if (closed != pushedShutterBadge) {
            pushedShutterBadge = closed
            // A device with no lens cover never shows the muted badge.
            if (BuildConfig.WALL_PANEL) presenter.setShutterMuted(closed)
        }
    }

    /** One shutter check for a voice reply: the presence adapter's luma while it holds the camera, else a one-frame probe.
     *  Returns a canceller. Called from the voice thread; ShutterProbe.start is thread-safe. */
    private fun startVoiceShutterCheck(onResult: (Double?) -> Unit): () -> Unit {
        val startMs = RealElapsedClock.elapsedRealtimeMs()
        val done: (Double?) -> Unit = { luma -> noteShutterProbe(luma, "voice", startMs); onResult(luma) }
        val adapter = presenceAdapter
        if (adapter != null && adapter.holdsCamera) {
            val luma = adapter.lastMeanLuma
            runOnUiThread { done(luma) }
            return {}
        }
        val probe = ShutterProbe(this, done)
        probe.start()
        return { probe.cancel() }
    }

    /** Silent, so it shows regardless of [finishOwnerArrival]'s mute decision. */
    private fun showAwayDigest(d: AwayDigest) {
        Log.i(OWNER_TAG, AwayDigestFormat.logLine(d))
        presenter.showAwayDigest(d)
    }

    private fun artCacheHasFiles(): Boolean = File(filesDir, "artframe").listFiles()?.isNotEmpty() == true

    /** Flash "n/N  NAME" for [surface] and fade it back out. The text itself is
     *  [surfaceWayfindingText]'s, a pure function over the arbiter's own cycle order, so the
     *  chip can never name a different set of stops than the swipe walks; a surface the swipe
     *  cannot reach (ART, ASK) yields null and this shows nothing at all.
     *
     *  Any in-flight animation is cancelled first: a second swipe landing inside the previous
     *  chip's hold would otherwise restart the fade from a half-faded alpha and cut its own
     *  display short. The hold (1500ms) is timed from the animation callback rather than with a
     *  second Handler, so there is exactly one clock here. Cancelling an animation still runs its
     *  end action, so each call also takes a generation number and every callback checks it --
     *  without that, a cancelled fade-in would schedule its own fade-out over the chip the next
     *  swipe had just put up. */
    private fun showSurfaceWayfinding(surface: Surface) {
        val generation = ++wayfindingGeneration
        val text = surfaceWayfindingText(surface, SurfaceArbiter.swipeOrder(cockpitConfigured()))
        surfaceWayfinding.animate().cancel()
        if (text == null) {
            surfaceWayfinding.visibility = View.GONE
            return
        }
        surfaceWayfinding.text = text
        surfaceWayfinding.visibility = View.VISIBLE
        surfaceWayfinding.alpha = 0f
        surfaceWayfinding.animate()
            .alpha(1f)
            .setDuration(WAYFINDING_FADE_IN_MS)
            .withEndAction {
                if (generation != wayfindingGeneration) return@withEndAction
                surfaceWayfinding.animate()
                    .alpha(0f)
                    .setStartDelay(WAYFINDING_HOLD_MS)
                    .setDuration(WAYFINDING_FADE_OUT_MS)
                    .withEndAction {
                        if (generation == wayfindingGeneration) surfaceWayfinding.visibility = View.GONE
                    }
                    .start()
            }
            .start()
    }

    /** The one place [SurfaceArbiter.evaluate] is called and its [SurfaceArbiter.Decision]
     *  applied -- shared by [tickRunnable] (ambient inputs) and the poke/PTT-press call sites
     *  (deliberate user actions, applied synchronously rather than waiting up to 1s for the next
     *  tick -- a wall-panel tap that does nothing for a second reads as dead). Toggles
     *  [artFrame]'s visibility, logs exactly once per actual change (`tag=Surface`, the
     *  orchestrator's device-verification contract), and renders [lastResult] whenever the
     *  decision is OVERVIEW -- whether that's a fresh ART->OVERVIEW transition (no stale pixels
     *  for up to a second) or a continuing OVERVIEW tick (the ordinary per-second age refresh).
     *  Skipped entirely while the decision is ART: the presenter stays mounted and keeps
     *  polling/probing underneath, it just isn't drawn.
     *
     *  A presenter remount (idea 01 identity view switch) while ART is showing never happens by
     *  construction: presence PRESENT always precedes an identity match, and PRESENT already
     *  forces OVERVIEW before any identity capture could fire -- nothing here needs to special-
     *  case a remount racing ART. */
    private fun evaluateAndApplySurface(elapsedMs: Long) {
        val decision = surfaceArbiter.evaluate(elapsedMs)
        if (decision.surface != currentSurface) {
            Log.i("Surface", "surface from=$currentSurface to=${decision.surface} reason=${decision.reason}")
            currentSurface = decision.surface
            updatePresenterVisible()
            if (wayfindingArmed) showSurfaceWayfinding(decision.surface) else wayfindingArmed = true
            artFrame.visibility = if (decision.surface == Surface.ART) View.VISIBLE else View.GONE
            // Idea 27: ART and ASK are mutually exclusive by SurfaceArbiter's rule order alone
            // (ASK is checked first and outranks everything) -- nothing here needs to assert it.
            askCard.visibility = if (decision.surface == Surface.ASK) View.VISIBLE else View.GONE
            cockpitSurface.visibility = if (decision.surface == Surface.COCKPIT) View.VISIBLE else View.GONE
            if (decision.surface == Surface.COCKPIT) {
                // Idea 27, slice D: "fetch only while visible" -- one request on the transition
                // in, primed with whatever's already cached so the rail isn't blank for the
                // ~minute until the daemon's next unprompted push.
                cockpitLink?.requestUsage()
                lastUsage?.let { cockpitSurface.showUsage(it) }
            }
            deckSurface.visibility = if (decision.surface == Surface.DECK) View.VISIBLE else View.GONE
            // DECK is the only reader of the `/deviceinfo/state` poll (it replaced MB and CONTROL,
            // which shared one client), so the client lives exactly while DECK is the decision.
            if (decision.surface == Surface.DECK) {
                startDeviceInfoClient()
            } else {
                stopDeviceInfoClient()
            }
            voiceSurface.visibility = if (decision.surface == Surface.VOICE) View.VISIBLE else View.GONE
            // Leaving the instrument disarms it. ARM is honest about being foreground-only, and
            // "foreground" has to mean the surface that SHOWS the mic is open -- a latch that
            // outlived the swipe away from it would be a hot mic with no lamp anywhere on the
            // panel to say so. A press-and-hold turn is left alone: the finger is on the key, so
            // the surface it is on cannot have gone away underneath it.
            //
            // Owner ruling 2026-08-30: this line is unchanged, and now only ever fires for a
            // departure the OWNER caused -- SurfaceArbiter.onVoiceArmed pins VOICE while the
            // latch is up, so the arbiter can no longer walk off the surface on its own and
            // trigger this. A manual swipe still lands here and still kills the mic, which is
            // the half of the behaviour that was always right.
            if (decision.surface != Surface.VOICE) disarmVoice()
            // The swipe cycle must stop stealing press-and-hold on the TALK key while it is
            // reachable, and must stop excluding a dead rect once it isn't.
            refreshTalkKeyBounds()
        }
        if (decision.surface == Surface.OVERVIEW) {
            lastResult?.let { r -> lastAnchor?.let { a -> presenter.render(r, a, forcedIntensity) } }
        }
        updateDebugHoldBadge(elapsedMs)
    }

    // ---- Debug broadcast (adb only) -------------------------------------------------------
    // `adb shell am broadcast -a app.inferscreen.DEBUG [--es surface S] [--ei hold_s N]
    // [--es event roar|charge|breath|arrival|depart] [--es forced_intensity 0.0..1.0|clear] [--ez release true]
    // [--ez digest_demo true] [--es detail ambient|full|auto] [--es scene <pack id>] [--es away_mode on|off|auto]
    // [--es heat <host>:ok|warm|hot|critical|unknown|clear]`. `heat` overrides that host's thermals status until `<host>:clear`.
    // `scene` makes an installed, parsing pack active (refused otherwise); the presenter remounts within 5 s.
    // `detail` forces the scene's detail level (auto = back to the owner tracker); a forced level wears a SIM badge.
    // `event depart` opens the away ledger now. `event arrival` runs the FULL owner-arrival path (quiet
    // window, shutter probe, onOwnerArrival) without the tracker and closes the ledger into the away digest
    // (no ledger open: an `AWAY ?` caption, nothing claimed). `digest_demo true` shows a canned digest on the
    // current hosts, captioned SIM.
    // Registered at runtime between onStart and onStop WITH broadcastPermission DUMP, which the
    // adb shell holds and ordinary apps cannot obtain. A held surface always wears the
    // `DEBUG HOLD m:ss` badge (own view, added in code: demoBadge is absent on most layouts).

    private var debugBadge: TextView? = null
    private var debugBadgeWarned = false

    private val debugReceiver = object : BroadcastReceiver() {
        // Never throws: a debug aid must not be able to take the panel down.
        override fun onReceive(context: Context, intent: Intent) {
            try {
                handleDebugIntent(intent)
            } catch (t: Throwable) {
                Log.w(DEBUG_TAG, "debug command failed: $t", t)
            }
        }
    }

    private fun handleDebugIntent(intent: Intent) {
        val ex = intent.extras
        fun str(key: String): String? = ex?.get(key)?.let { it as? String ?: run { Log.w(DEBUG_TAG, "refused $key: not a string"); null } }
        val now = RealElapsedClock.elapsedRealtimeMs()
        val surfaceRaw = str("surface")
        val holdRaw = ex?.get("hold_s")
        val eventRaw = str("event")
        val forcedRaw = str("forced_intensity")
        val releaseRaw = ex?.get("release")
        val demoRaw = ex?.get("digest_demo")
        val detailRaw = str("detail")
        val sceneRaw = str("scene")
        val awayRaw = str("away_mode")
        val flipRaw = str("flip")
        val heatRaw = str("heat")
        Log.i(DEBUG_TAG, "Debug: surface=$surfaceRaw hold_s=$holdRaw event=$eventRaw forced_intensity=$forcedRaw release=$releaseRaw digest_demo=$demoRaw detail=$detailRaw scene=$sceneRaw away_mode=$awayRaw flip=$flipRaw heat=$heatRaw")

        if (sceneRaw != null && !BuildConfig.PUBLIC_BUILD) { // the public build has no scenes: the command does nothing there
            app.inferscreen.ui.SceneSwitch.write(filesDir, sceneRaw, "debug")
                ?.let { Log.w(DEBUG_TAG, "refused scene=$sceneRaw: $it") }
        }

        if (awayRaw != null) {
            when (awayRaw.lowercase(Locale.US)) {
                "on" -> forcedAway = true
                "off" -> forcedAway = false
                "auto" -> forcedAway = null
                else -> Log.w(DEBUG_TAG, "refused away_mode=$awayRaw: need on|off|auto")
            }
            pushDetailToPresenter() // the SIM badge follows the forced flag
            updateAwayMode()
        }

        if (heatRaw != null) {
            val spec = app.inferscreen.ui.HeatDebug.parse(heatRaw)
            if (spec == null) Log.w(DEBUG_TAG, "refused heat=$heatRaw: need host:ok|warm|hot|critical|unknown|clear")
            else presenter.onDebugHeat(spec)
        }

        if (flipRaw != null) {
            // host:seat:MODEL, one simulated flip through the same path as a real one (board, clip, sound rule).
            val parts = flipRaw.split(":", limit = 3)
            if (parts.size != 3 || parts.any { it.isBlank() }) {
                Log.w(DEBUG_TAG, "refused flip=$flipRaw: need host:seat:MODEL")
            } else {
                onModelFlips(listOf(app.inferscreen.ui.ModelFlip(parts[0], parts[1], "debug", parts[2], parts[2])))
            }
        }

        if (detailRaw != null) {
            when (detailRaw.lowercase(Locale.US)) {
                "ambient" -> { forcedDetail = DetailLevel.AMBIENT; updateDetail() }
                "full" -> { forcedDetail = DetailLevel.FULL; updateDetail() }
                "auto" -> { forcedDetail = null; updateDetail() }
                else -> Log.w(DEBUG_TAG, "refused detail=$detailRaw: need ambient|full|auto")
            }
        }

        if (demoRaw != null) {
            val hosts = (lastResult as? FetchResult.Success)?.doc?.hosts
            if (demoRaw != true) Log.w(DEBUG_TAG, "refused digest_demo=$demoRaw: only true is accepted")
            else if (hosts.isNullOrEmpty()) Log.w(DEBUG_TAG, "refused digest_demo: no hosts in the latest document")
            else showAwayDigest(AwayDigestFormat.demo(hosts))
        }

        if (releaseRaw != null) {
            if (releaseRaw == true) {
                surfaceArbiter.onDebugRelease()
                Log.i(DEBUG_TAG, "Debug: released")
                evaluateAndApplySurface(now)
                return
            }
            Log.w(DEBUG_TAG, "refused release=$releaseRaw: only true is accepted")
        }
        if (forcedRaw != null) {
            if (forcedRaw == "clear") {
                forcedIntensity = null
            } else {
                val v = forcedRaw.toDoubleOrNull()
                if (v == null || v.isNaN() || v < 0.0 || v > 1.0) {
                    Log.w(DEBUG_TAG, "refused forced_intensity=$forcedRaw: need 0.0..1.0 or clear")
                } else {
                    forcedIntensity = v
                }
            }
            lastResult?.let { r -> lastAnchor?.let { a -> presenter.render(r, a, forcedIntensity) } }
        }
        if (eventRaw == "arrival") {
            onOwnerArrival(-1L, awayLedger.close(RealElapsedClock.elapsedRealtimeMs()) ?: AwayDigest.UNKNOWN)
        } else if (eventRaw == "quiet_end") {
            onQuietEnd()
        } else if (eventRaw == "depart") {
            discardAwayLedger("debug_depart_restart")
            openAwayLedger("debug")
        } else if (eventRaw != null) {
            if (app.inferscreen.ui.SceneRules.parseEventKind(eventRaw) == null) {
                Log.w(DEBUG_TAG, "refused event=$eventRaw: need roar|charge|breath|seat_up|job_done|strain|quiet_end|model_swap|arrival|depart")
            } else {
                presenter.onDebugEvent(eventRaw)
            }
        }
        if (holdRaw != null && surfaceRaw == null) Log.w(DEBUG_TAG, "refused hold_s=$holdRaw: no surface given")
        if (surfaceRaw != null) {
            val surface = DEBUG_SURFACES[surfaceRaw.uppercase(Locale.US)]
            val holdS = if (holdRaw == null) DEBUG_HOLD_DEFAULT_S else (holdRaw as? Int)
            if (surface == null) {
                Log.w(DEBUG_TAG, "refused surface=$surfaceRaw: need OVERVIEW|HOME|COCKPIT|AGENTS|DECK|VOICE")
            } else if (holdS == null) {
                Log.w(DEBUG_TAG, "refused hold_s=$holdRaw: need an int (--ei)")
            } else {
                val clamped = holdS.coerceIn(DEBUG_HOLD_MIN_S, DEBUG_HOLD_MAX_S)
                surfaceArbiter.onDebugHold(surface, clamped * 1000L, now)
                Log.i(DEBUG_TAG, "Debug: hold surface=$surface hold_s=$clamped")
                evaluateAndApplySurface(now)
            }
        }
    }

    private var demoBadgeView: TextView? = null

    /** The "DEMO DATA" badge, on every look and page: a view of its own added in code above the presenters (like the
     *  DEBUG HOLD badge), bottom-left, not clickable or focusable. Shown while the effective source is the demo. */
    private fun updateDemoBadge() {
        val show = app.inferscreen.ui.firstrun.DemoBadgeRule.visible(effectiveSourceKind(), demoMode)
        val badge = demoBadgeView ?: run {
            if (!show) return
            val container = findViewById<View?>(R.id.cockpitSwipeRoot) as? android.view.ViewGroup ?: return
            val m = (12 * resources.displayMetrics.density).toInt()
            TextView(this).apply {
                setText(R.string.demo_badge)
                setTextColor(0xFFFFC107.toInt())
                setBackgroundColor(0xB3000000.toInt())
                textSize = 12f
                setPadding(m / 2, m / 4, m / 2, m / 4)
                elevation = 999f
                isClickable = false
                isFocusable = false
                container.addView(
                    this,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.START,
                    ).apply { setMargins(m, m, m, m) },
                )
                demoBadgeView = this
            }
        }
        badge.visibility = if (show) View.VISIBLE else View.GONE
    }

    /** Shows `DEBUG HOLD m:ss` while the arbiter has a hold, hides it otherwise. Called from the
     *  end of every [evaluateAndApplySurface] (tick, swipe, poke), so the countdown and the
     *  swipe-ends-hold case need no timer of their own. */
    private fun updateDebugHoldBadge(elapsedMs: Long) {
        val left = surfaceArbiter.debugHoldRemainingMs(elapsedMs)
        if (left == null) {
            debugBadge?.visibility = View.GONE
            return
        }
        val badge = debugBadge ?: run {
            // The container is looked up on the ACTIVITY here, never inside a view's own
            // apply{} block: there `findViewById` resolves against the new TextView itself and
            // returns null (this was the first-broadcast crash). The layout's own root
            // (CockpitSwipeRoot, a ViewGroup) provably exists after setContentView; the badge is
            // appended as its LAST child, so it draws after every sibling (video TextureViews,
            // surfaces, ask card, identity badge), and elevation is raised as a second guard.
            val container = findViewById<View?>(R.id.cockpitSwipeRoot) as? android.view.ViewGroup
            if (container == null) {
                if (!debugBadgeWarned) {
                    debugBadgeWarned = true
                    Log.w(DEBUG_TAG, "no container for the DEBUG HOLD badge; hold applies without it")
                }
                return
            }
            TextView(this).apply {
                setTextColor(0xFF000000.toInt())
                setBackgroundColor(0xFFFFC107.toInt())
                textSize = 14f
                setPadding(12, 4, 12, 4)
                elevation = 1000f
                isClickable = false
                container.addView(
                    this,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END,
                    ),
                )
                debugBadge = this
            }
        }
        val secs = (left + 999) / 1000
        badge.text = String.format(Locale.US, "DEBUG HOLD %d:%02d", secs / 60, secs % 60)
        badge.visibility = View.VISIBLE
    }

    /** Tells the presenter whether it is actually on screen: OVERVIEW showing, activity started,
     *  setup screen not up. A video presenter pauses itself on false. */
    private fun updatePresenterVisible() {
        if (::homeCornerMark.isInitialized) {
            homeCornerMark.visibility =
                if (currentSurface == Surface.OVERVIEW && findViewById<View>(R.id.setupInclude).visibility != View.VISIBLE) View.VISIBLE else View.GONE
        }
        if (!::presenter.isInitialized) return
        presenter.setVisible(
            activityStarted && currentSurface == Surface.OVERVIEW &&
                findViewById<View>(R.id.setupInclude).visibility != View.VISIBLE,
        )
    }

    private fun pageViewFor(surface: Surface): View? = when (surface) {
        Surface.OVERVIEW -> findViewById(R.id.dashboardContainer)
        Surface.COCKPIT -> cockpitSurface
        Surface.DECK -> deckSurface
        Surface.VOICE -> voiceSurface
        else -> null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.settingsGear).setOnClickListener { showSetup() }
        if (android.os.Build.VERSION.SDK_INT >= 28) { // display cutouts arrived in Android 9; the open build runs on 8
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideNavigationBar()

        configStore = ConfigStore(this)
        refreshPageAvailability()
        // Slice 1 (presenter seam): mounted via mountPresenter -- the same path an idea-01
        // identity-driven view switch uses later, so cold start and a runtime switch can't drift
        // apart into two different mounting sequences.
        mountPresenter(configStore.getPresenterKind(BuildConfig.PUBLIC_BUILD), configStore.getThemeKind())

        // Idea 22: cache dir created lazily so it exists (even empty) rather than being absent --
        // an absent or empty dir both read as "cache unavailable" to the arbiter either way.
        File(filesDir, "artframe").mkdirs()
        artFrame = findViewById(R.id.artFrame)
        artFrame.setOnPoke {
            // Synchronous, not tick-driven -- a tap on the art frame is the ONE deliberate user
            // action here; the panel must answer now, not up to a second later.
            val elapsedMs = RealElapsedClock.elapsedRealtimeMs()
            surfaceArbiter.onPoke(elapsedMs)
            evaluateAndApplySurface(elapsedMs)
        }

        // Idea 27, slice C: wired once here, not recreated on a presenter remount -- same
        // reasoning as identityBadge/identityController above (this overlays every presenter).
        askCard = findViewById(R.id.askCard)
        askCard.onDecision = { requestId, decision ->
            cockpitLink?.answerPermission(requestId, decision)
            Log.i(COCKPIT_TAG, String.format(Locale.US, "cockpit answer sent id=%s decision=%s", requestId, decision))
        }

        imageCard = findViewById(R.id.imageCard)
        imageCard.onChoice = { choice -> onImageChoice(choice) }

        // Idea 27, slice D: wired once here, same lifecycle as askCard above.
        cockpitSurface = findViewById(R.id.cockpitSurface)
        // Idea 27 slice G4: session-detail drill-in -- this activity owns the AskQueue/ask cache
        // the detail's liveAsk/cachedAsk branches need, so it resolves them here rather than
        // handing either data structure to the view.
        cockpitSurface.onSessionTapped = { session -> openCockpitSessionDetail(session) }
        cockpitSurface.onSessionDecision = { requestId, decision ->
            cockpitLink?.answerPermission(requestId, decision)
            Log.i(COCKPIT_TAG, String.format(Locale.US, "cockpit answer sent id=%s decision=%s", requestId, decision))
        }
        cockpitSwipeRoot = findViewById(R.id.cockpitSwipeRoot)
        cockpitSwipeRoot.onHorizontalFling = { forward -> onCockpitSwipeGesture(forward) }
        cockpitSwipeRoot.pagerHost = swipePagerHost

        // The swipe wayfinding chip, wired once here like every other root-level overlay: it
        // outlives a presenter remount (it is not any presenter's child) and it is a plain
        // TextView -- no listener, no touch handling at all.
        surfaceWayfinding = findViewById(R.id.surfaceWayfinding)
        homeCornerMark = findViewById(R.id.homeCornerMark)
        updatePresenterVisible()

        // Slice 4: the one DECK surface, wired once here, same lifecycle as cockpitSurface above.
        // Every action it fires (`mb.*` two-step and router) goes through [onControlFireAction],
        // the single choke point that also enforces MbFlipGuard.
        deckSurface = findViewById(R.id.deckSurface)
        deckSurface.onFireAction = { id, confirmToken, extra -> onControlFireAction(id, confirmToken, extra) }

        // Voice port: wired once here, same lifecycle as its sibling surfaces above -- NOT on a
        // presenter remount, which is the whole point of voice having stopped being a presenter's
        // footer. setupPtt() below builds the controller that renders into it.
        voiceSurface = findViewById(R.id.voiceSurface)
        voiceSurface.onTalkPress = ::requestMicAndPress
        voiceSurface.onTalkRelease = ::onPttReleased
        voiceSurface.onArmToggle = { want -> onArmToggle(want) }
        voiceSurface.onStateChanged = { state, _ -> onVoiceState(state) }
        voiceSurface.onWakeChanged = { wake, phrase -> onVoiceWake(wake, phrase) }

        // Idea 01 (identity): the badge lives in activity_main.xml, not any presenter's own
        // layout, so it overlays all four (see the layout's comment) -- constructed once here,
        // NOT recreated on a presenter remount, unlike presenceAdapter.
        identityController = IdentityController(
            context = this,
            configStore = configStore,
            badge = findViewById(R.id.identityBadge),
            suspendPresence = { suspended -> presenceAdapter?.setSuspended(suspended) },
            onCameraOpenChanged = { active -> presenter.setCameraIndicator(active) },
            currentPresenterKind = { mountedPresenterKind },
            currentThemeKind = { mountedThemeKind },
            applyView = { view -> applyIdentityView(view) },
        )

        demoMode = intent.getBooleanExtra(EXTRA_DEMO, BuildConfig.DEMO_MODE)
        forcedIntensity = forcedIntensityForBuild(BuildConfig.PUBLIC_BUILD, intent.getDoubleExtra(EXTRA_FORCED_INTENSITY, Double.NaN).takeIf { !it.isNaN() })

        // 🔴 Null-safe on purpose, and this WAS a crash: `demoBadge` lives in
        // `layout_dashboard.xml`, which a presenter mounts into `dashboardContainer` inside
        // [showDashboard] -- i.e. AFTER this line -- and which the presenters added since do not
        // all use. So the lookup is legitimately null here and the badge is purely cosmetic.
        // Before this guard, EVERY demo build died on launch with an NPE at this line
        // (`Attempt to invoke virtual method 'void android.view.View.setVisibility(int)' on a
        // null object reference`), which is why DEMO_MODE looked like a broken feature rather
        // than a broken line. Found 2026-08-31 by building with the flag on and watching the
        // device, not by reading. A missing cosmetic badge must never be fatal.
        // The layout's own demoBadge (Classic only) stays GONE; the one badge is drawn by updateDemoBadge().

        if (FirstRunDecision.isFirstRun(
                publicBuild = BuildConfig.PUBLIC_BUILD && !demoMode,
                hasStoredServers = LlamaEndpoints.parse(configStore.getLlamaEndpoints()).endpoints.isNotEmpty(),
                storedSourceIsDemo = configStore.getSourceKind() == SourceKind.DEMO,
            )
        ) {
            showFirstRun()
        } else if (!sourceConfigured()) {
            showSetup()
        } else {
            showDashboard(configStore.getBaseUrl())
        }
    }

    // Loading and unloading models from the Board (off by default, see ModelControl). The pref is read at tap time,
    // so switching it in settings needs no remount. Only the Board look has row taps at all.
    private var modelRunner: ModelControlRunner? = null
    private var modelSheet: ModelSheet? = null
    private val modelSheetBack = object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() { modelSheet?.onBack() }
    }

    private fun modelTapsOpen(): Boolean =
        modelSheet == null && firstRunScreen == null && findViewById<View>(R.id.setupInclude).visibility != View.VISIBLE &&
            ModelControlEntry.allowed(configStore.getAllowModelControl(), effectiveSourceKind(), demoMode)

    /** A tap on a Board row: resolved against the CURRENT document, then (when a server is named) the sheet. */
    private fun onBoardRowTap(rowKey: String) {
        if (!modelTapsOpen()) return
        val doc = (lastResult as? FetchResult.Success)?.doc
        val target = ModelControlEntry.resolve(rowKey, doc, LlamaEndpoints.parse(configStore.getLlamaEndpoints()).endpoints) ?: return
        val runner = modelRunner ?: ModelControlRunner().also { modelRunner = it }
        onBackPressedDispatcher.addCallback(this, modelSheetBack)
        modelSheet = ModelSheet(
            context = this, host = findViewById(R.id.cockpitSwipeRoot), runner = runner, targets = target.endpoints,
            hideBars = { hideNavigationBar() }, onClosed = { closeModelSheet() },
        )
    }

    private fun closeModelSheet() {
        modelSheet?.dispose()
        modelSheet = null
        modelSheetBack.remove()
    }

    /** Public build, nothing stored: the welcome screen sits over everything until the user picks a path. What it
     *  hands back is stored through the same ConfigStore calls the setup screen uses, then the dashboard starts. */
    private var firstRunScreen: FirstRunScreen? = null
    private val firstRunBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { firstRunScreen?.onBack() }
    }

    private fun showFirstRun() {
        dismissGear()
        findViewById<View>(R.id.setupInclude).visibility = View.GONE
        findViewById<View>(R.id.dashboardContainer).visibility = View.GONE
        updatePresenterVisible()
        onBackPressedDispatcher.addCallback(this, firstRunBack)
        firstRunScreen = FirstRunScreen(
            context = this,
            host = findViewById(R.id.cockpitSwipeRoot),
            onDemo = { configStore.setSourceKind(SourceKind.DEMO); endFirstRun() },
            onContinue = { raw ->
                configStore.setLlamaEndpoints(raw)
                configStore.setSourceKind(SourceKind.LLAMA_CPP)
                endFirstRun()
            },
            onResultsShown = { firstRunBack.isEnabled = it },
        )
    }

    private fun endFirstRun() {
        firstRunBack.isEnabled = false
        firstRunScreen?.dispose()
        firstRunScreen = null
        showDashboard(configStore.getBaseUrl())
    }

    /** DEMO_MODE / the demo intent extra force the demo; otherwise the stored source kind (FLEET_STATE when unset). */
    private fun effectiveSourceKind(): SourceKind = if (demoMode) SourceKind.DEMO else configStore.getSourceKind(BuildConfig.PUBLIC_BUILD)

    /** Whether the chosen source has what it needs to start. False lands on the setup screen, never a guessed endpoint. */
    private fun sourceConfigured(): Boolean = when (effectiveSourceKind()) {
        SourceKind.DEMO -> true
        SourceKind.LLAMA_CPP -> LlamaEndpoints.parse(configStore.getLlamaEndpoints()).endpoints.isNotEmpty()
        SourceKind.FLEET_STATE -> configStore.getBaseUrl() != null
    }

    /** Extracted so an idea-01 identity view switch and the cold-start mount in onCreate share
     *  ONE mounting sequence (spec requirement) instead of two that could silently drift apart.
     *  A remount: unmounts the old presenter, stops the old presenceAdapter, mounts+tracks the
     *  new presenter/theme, recreates presenceAdapter iff the
     *  new presenter opts in via [Presenter.supportsWalkUpDetail] (R1: capability-based, never a
     *  `when (kind)` check) and walk-up presence is enabled, starts it iff the activity is
     *  currently started, and re-renders [lastResult] immediately so the panel doesn't sit empty
     *  until the next poll tick.
     *
     *  Known, accepted consequence: switching to a presenter without walk-up support tears down
     *  presence AND identity capture until the next remount (or activity restart) -- capability-
     *  based design working as intended, not a bug to special-case around here. */
    private fun mountPresenter(kind: PresenterKind, themeKind: ThemeKind) {
        if (::presenter.isInitialized) presenter.unmount()
        presenceAdapter?.stop()
        val newPresenter = createPresenter(kind)
        newPresenter.mount(findViewById(R.id.dashboardContainer), PanelTheme.forKind(themeKind))
        presenter = newPresenter
        (newPresenter as? BoardPresenter)?.let { b ->
            b.setRowTap({ modelTapsOpen() }, { key -> onBoardRowTap(key) })
            if (BuildConfig.PUBLIC_BUILD) b.emptyText = {
                BoardModel.emptyText(ModelControlEntry.allowed(configStore.getAllowModelControl(), effectiveSourceKind(), demoMode))
            }
        }
        mountedPresenterKind = kind
        mountedThemeKind = themeKind
        presenceAdapter = if (BuildConfig.WALL_PANEL && presenter.supportsWalkUpDetail() && configStore.getWalkUpPresenceEnabled()) {
            CameraPresenceAdapter(
                context = this,
                tuning = presenceTuningFromIntent(),
                onState = { state, _ -> onPresenceState(state) },
                onCameraOpenChanged = { active -> presenter.setCameraIndicator(active) },
            )
        } else {
            null
        }
        if (activityStarted) presenceAdapter?.start()
        updatePresenterVisible()
        // Idea 27, slice I: chip tap -> ask THIS ACTIVITY to re-evaluate, never the arbiter
        // directly -- the chip is only ever visible while sessionsAttention is already true and
        // manualSurface is null (nothing else can be showing OVERVIEW then), so re-running
        // evaluate() is enough to land on COCKPIT; the presenter never touches SurfaceArbiter.
        presenter.setOnAttentionChipTapped { evaluateAndApplySurface(RealElapsedClock.elapsedRealtimeMs()) }
        presenter.setSessionAttention(lastAttentionCount)
        presenter.setSessions(lastSnapshot)
        presenter.setAgentsAvailable(cockpitConfigured())
        presenter.setUsage(lastUsage)
        // A fresh presenter starts at FULL, no sim: tell it where the level really is.
        pushedDetail = DetailLevel.FULL
        pushedSim = false
        pushDetailToPresenter()
        pushedShutterBadge = false
        pushShutterBadge()
        pushedLowMotion = false
        pushAwayToPresenter(loggedAway?.first == true)
        lastResult?.let { r -> lastAnchor?.let { a -> presenter.render(r, a, forcedIntensity) } }
    }

    /** Idea 01 (identity): a theme-only difference recolours the mounted presenter IN PLACE via
     *  [Presenter.applyTheme] -- [mountPresenter] is a full rebuild (view tree, PTT, presence
     *  camera adapter) and is the wrong tool for what may be nothing more than a recolour.
     *  [Presenter.applyTheme]'s own KDoc says exactly this: "a theme switch recolours in place
     *  by construction rather than rebuilding the view tree." A presenter difference (with or
     *  without a theme difference) still goes through the full [mountPresenter] remount. */
    private fun applyIdentityView(view: IdentityView) {
        if (view.presenter == mountedPresenterKind && view.theme != mountedThemeKind) {
            presenter.applyTheme(PanelTheme.forKind(view.theme))
            mountedThemeKind = view.theme
        } else {
            mountPresenter(view.presenter, view.theme)
        }
    }

    /** Slice 4C: peeks at every touch stream for a ~3s hold started in the top header strip,
     *  without consuming the event -- `return super.dispatchTouchEvent(ev)` always runs, so
     *  every existing gesture (the poke, the horizontal fling, the PTT band) sees exactly what
     *  it saw before this slice. Long-press, not a tap or a swipe: the owner's own reasoning
     *  ("I am the only person that will know what is what") -- those gestures are already
     *  spoken for elsewhere on this screen, and only a deliberate hold should reach settings. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        peekCornerHold(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (findViewById<View>(R.id.setupInclude).visibility != View.VISIBLE) revealGear()
                if (ev.y <= headerLongPressHeightPx()) {
                    headerLongPressDownX = ev.x
                    headerLongPressDownY = ev.y
                    headerLongPressHandler.postDelayed(headerLongPressOpenSetup, HEADER_LONG_PRESS_MS)
                } else {
                    headerLongPressHandler.removeCallbacks(headerLongPressOpenSetup)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val movedPx = Math.hypot((ev.x - headerLongPressDownX).toDouble(), (ev.y - headerLongPressDownY).toDouble())
                if (movedPx > HEADER_LONG_PRESS_SLOP_PX) headerLongPressHandler.removeCallbacks(headerLongPressOpenSetup)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                headerLongPressHandler.removeCallbacks(headerLongPressOpenSetup)
                if (findViewById<View>(R.id.settingsGear).visibility == View.VISIBLE) armGearHide()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Feeds the touch stream to [cornerHold] without consuming it. Only HOME with settings closed can
     *  arm; any movement past the touch slop, a second finger, a lift or a cancel disarms. The hold
     *  itself fires from [cornerHoldDue], 600 ms after the press. */
    private fun peekCornerHold(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cornerHoldHandler.removeCallbacks(cornerHoldDue)
                val root = window.decorView
                val eligible = voiceHoldEligible()
                val armed = eligible && cornerHold.down(
                    ev.x, ev.y, ev.eventTime, root.width.toFloat(), root.height.toFloat(),
                    CORNER_HOLD_SIZE_DP * resources.displayMetrics.density,
                    ViewConfiguration.get(this).scaledTouchSlop.toFloat(),
                )
                if (armed) cornerHoldHandler.postDelayed(cornerHoldDue, CornerHoldGesture.HOLD_MS)
                else cornerHold.up()
            }
            MotionEvent.ACTION_MOVE -> cornerHold.move(ev.x, ev.y)
            MotionEvent.ACTION_POINTER_DOWN -> {
                cornerHold.pointerDown()
                cornerHoldHandler.removeCallbacks(cornerHoldDue)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cornerHold.up()
                cornerHoldHandler.removeCallbacks(cornerHoldDue)
            }
        }
    }

    /** The corner hold opens VOICE, which is empty without a voice server: it works only on HOME with settings
     *  closed AND while a voice URL is configured (read live, so a settings save takes effect at once). Never in
     *  the public build. */
    private fun voiceHoldEligible(): Boolean =
        !BuildConfig.PUBLIC_BUILD && voiceConfigured() &&
            currentSurface == Surface.OVERVIEW &&
            findViewById<View>(R.id.setupInclude).visibility != View.VISIBLE

    private fun voiceConfigured(): Boolean = !configStore.getVoiceUrl().isNullOrBlank()

    /** DECK and AGENTS both need the cockpit URL; without one they are not swipe stops. */
    private fun cockpitConfigured(): Boolean = !BuildConfig.PUBLIC_BUILD && !configStore.getCockpitUrl().isNullOrBlank()

    /** Pushes the cockpit setting into the arbiter. Called at start and after every settings save. */
    private fun refreshPageAvailability() {
        surfaceArbiter.setCockpitConfigured(cockpitConfigured())
        if (::presenter.isInitialized) presenter.setAgentsAvailable(cockpitConfigured())
    }

    /** The 600 ms hold completed inside the corner, on HOME: tick, then open VOICE like a swipe lands. */
    private fun onCornerHoldDue() {
        val eligible = voiceHoldEligible()
        if (!cornerHold.fire(android.os.SystemClock.uptimeMillis(), eligible)) return
        // One haptic tick where the device has a vibrator that honours it; a no-op elsewhere.
        window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val elapsedMs = RealElapsedClock.elapsedRealtimeMs()
        surfaceArbiter.onOpenSurface(Surface.VOICE, elapsedMs)
        evaluateAndApplySurface(elapsedMs)
        Log.i(COCKPIT_TAG, "cockpit corner hold opens voice")
    }

    private fun revealGear() {
        findViewById<View>(R.id.settingsGear).visibility = View.VISIBLE
        armGearHide()
    }

    private fun armGearHide() {
        gearHandler.removeCallbacks(hideGear)
        gearHandler.postDelayed(hideGear, GEAR_VISIBLE_MS)
    }

    private fun dismissGear() {
        gearHandler.removeCallbacks(hideGear)
        findViewById<View>(R.id.settingsGear).visibility = View.GONE
    }

    private fun headerLongPressHeightPx(): Float = HEADER_LONG_PRESS_HEIGHT_DP * resources.displayMetrics.density

    private fun showSetup() {
        if (firstRunScreen != null) return // the welcome screen is up: settings wait until the user has chosen
        dismissGear()
        closeModelSheet()
        demoBadgeView?.visibility = View.GONE
        findViewById<View>(R.id.setupInclude).visibility = View.VISIBLE
        findViewById<View>(R.id.dashboardContainer).visibility = View.GONE
        updatePresenterVisible()
        setupScreen?.dispose()
        setupScreen = SetupScreen(
            root = findViewById(R.id.setupInclude),
            configStore = configStore,
            filesDir = filesDir,
            onSaved = { plan -> applySettings(plan) },
            // A deliberate tap is the only Bluetooth prompt this app makes.
            requestBluetooth = {
                ActivityCompat.requestPermissions(this, PermissionRows.rows(Build.VERSION.SDK_INT, false).first { it.kind == PermissionRows.Kind.NEARBY }.permissions.toTypedArray(), REQ_BLUETOOTH)
            },
            // Same rule: a tap on a PERMISSIONS row is the only way a row asks.
            requestPermissions = { perms, code -> ActivityCompat.requestPermissions(this, perms, code) },
            // Slice 4C: CANCEL's entire meaning is "I changed nothing", so it must be
            // observably a no-op -- just re-reveal the dashboard that showSetup() above never
            // tore down (unlike Connect, which rebuilds client/PTT/cockpit via showDashboard).
            // Tearing those down here would cost a live PTT turn to undo an accidental
            // long-press, for zero benefit since nothing changed. Only reachable once a
            // dashboard already exists underneath -- SetupScreen hides CANCEL on first run.
            onCancelled = {
                setupScreen?.dispose()
                findViewById<View>(R.id.setupInclude).visibility = View.GONE
                findViewById<View>(R.id.dashboardContainer).visibility = View.VISIBLE
                updateDemoBadge()
                updatePresenterVisible()
            },
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val kind = if (requestCode == REQ_BLUETOOTH) PermissionRows.Kind.NEARBY else PermissionRows.kindForCode(requestCode)
        if (kind != null) setupScreen?.onPermissionResult(kind, permissions, grantResults)
        // CAMERA: nothing to rewire. CameraPresenceAdapter.runProbe() and ShutterProbe re-check the permission
        // on every probe, so a grant is picked up by the next scheduled probe without a restart.
    }

    override fun onResume() {
        super.onResume()
        // Back from the system's app-settings page: re-read the grants (settings visible only).
        if (findViewById<View>(R.id.setupInclude).visibility == View.VISIBLE) {
            setupScreen?.refreshPermissions()
            setupScreen?.refreshBonded()
        }
    }

    /** P2: apply a validated settings plan. Only what changed is touched: an untouched SAVE does not
     *  remount the presenter, restart owner presence (which would reset the away ledger) or rewrite a file. */
    private fun applySettings(plan: app.inferscreen.config.SettingsPlan) {
        plan.baseUrl?.let { configStore.setBaseUrl(it) }
        if (plan.sourceKindChanged) configStore.setSourceKind(plan.sourceKind)
        if (plan.llamaEndpointsChanged) configStore.setLlamaEndpoints(plan.llamaEndpoints)
        if (plan.allowModelControlChanged) configStore.setAllowModelControl(plan.allowModelControl)
        configStore.setVoiceUrl(plan.voiceUrl)
        configStore.setVoiceToken(plan.voiceToken)
        configStore.setCockpitUrl(plan.cockpitUrl)
        configStore.setCockpitToken(plan.cockpitToken)
        configStore.setShelfUrl(plan.shelfUrl)
        refreshPageAvailability()
        if (plan.presenterChanged) configStore.setPresenterKind(plan.presenter)
        if (plan.themeChanged) configStore.setThemeKind(plan.theme)
        try { plan.applyFiles(filesDir) } catch (e: java.io.IOException) {
            Log.w("Settings", "file write failed: ${e.message}")
            android.widget.Toast.makeText(this, "Could not save location or phone: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
        plan.sceneToWrite?.let { id ->
            app.inferscreen.ui.SceneSwitch.write(filesDir, id, "settings")?.let { why ->
                android.widget.Toast.makeText(this, "Scene not changed: $why", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        showDashboard(configStore.getBaseUrl())
        val sceneMounted = mountedPresenterKind == PresenterKind.SCENE
        when {
            plan.presenterChanged -> mountPresenter(plan.presenter, plan.theme)
            plan.themeChanged -> {
                presenter.applyTheme(PanelTheme.forKind(plan.theme))
                mountedThemeKind = plan.theme
            }
            plan.locationChanged && sceneMounted -> mountPresenter(mountedPresenterKind, mountedThemeKind)
        }
        if ((plan.ownerChanged || plan.thresholdsChanged) && activityStarted) { stopOwnerPresence(); startOwnerPresence() }
    }

    private fun showDashboard(baseUrl: String?) {
        // Coming from first run or settings with the keyboard up, Android 8 leaves the system bars showing over the
        // right edge and sends no focus change to hide them again (seen on an API 26 device), so hide them here too.
        closeModelSheet()
        hideNavigationBar()
        setupScreen?.dispose()
        findViewById<View>(R.id.setupInclude).visibility = View.GONE
        findViewById<View>(R.id.dashboardContainer).visibility = View.VISIBLE
        updatePresenterVisible()
        source?.stop(); source = null
        val onResult: (FetchResult) -> Unit = { result ->
            lastResult = result
            lastAnchor = AgeAnchor(RealElapsedClock)
            if (result is FetchResult.Success) awayLedger.onDoc(result.doc, RealElapsedClock.elapsedRealtimeMs())
            if (result is FetchResult.Success) modelFlipDetector.onDoc(result.doc).let { if (it.isNotEmpty()) onModelFlips(it) }
            // Idea 22: honesty law -- art must never sit over a broken poll, so every fetch
            // outcome (not just failures) feeds the arbiter. Alarm is only recomputed on a
            // Success (a Failure carries no host list to recompute it from -- the prior value,
            // whatever it was, is moot anyway since fetchSuccess=false already forces OVERVIEW).
            surfaceArbiter.onFetchResult(result is FetchResult.Success)
            if (result is FetchResult.Success) {
                val hosts = result.doc.hosts
                surfaceArbiter.onHostAlarm(
                    hosts != null && anyHostAlarm(hosts, lastAnchor!!, staleThresholdS(result.doc.pollIntervalS)),
                )
            }
            // Idea 22: a VISIBLE view under an opaque overlay still draws -- skip rendering the
            // presenter while ART covers the screen, same gate the tick uses. The ART->OVERVIEW
            // transition already re-renders via evaluateAndApplySurface, so nothing is missed.
            // Kept current on every surface except ART (which covers it fully): the strips only
            // rebuild when what they draw changed, so this is cheap, and it means a swipe BACK to
            // the overview finds it already up to date instead of rebuilding it inside the drag
            // (that rebuild was a 46 ms stall at the start of the drag).
            if (currentSurface != Surface.ART) {
                presenter.render(result, lastAnchor!!, forcedIntensity)
            }
        }
        val kind = effectiveSourceKind()
        updateDemoBadge()
        // Rows of the previous source (the demo's, or another server's) must not outlive it: the badge goes at once, so
        // the looks go back to their no-data state at once too. A fresh presenter holds no document.
        val identity = sourceIdentity(kind, LlamaEndpoints.parse(configStore.getLlamaEndpoints()).endpoints.map { it.baseUrl }, baseUrl)
        if (mustResetDisplay(shownSourceIdentity, identity)) {
            lastResult = null
            lastAnchor = null
            mountPresenter(mountedPresenterKind, mountedThemeKind)
        }
        shownSourceIdentity = identity
        source = when (kind) {
            SourceKind.DEMO -> DemoFleetSource(this, onResult)
            SourceKind.LLAMA_CPP -> LlamaEndpoints.parse(configStore.getLlamaEndpoints()).endpoints
                .takeIf { it.isNotEmpty() }?.let { LlamaCppSource(it, onResult) }
            SourceKind.FLEET_STATE -> baseUrl?.let { FleetClient(it, onResult) }
        }?.also { it.start() }
        setupPtt()
        setupCockpit()
    }

    /** Idea 27, slice B: rebuilt on every showDashboard() so cockpit_url/cockpit_token saved via
     *  adb prefs take effect on the next dashboard entry -- mirrors [client]'s lifecycle. Both
     *  keys must be set (D2's "no guessed/default endpoint" rule) or the feature stays off. */
    private fun setupCockpit() {
        cockpitLink?.stop()
        cockpitLink = null
        // Idea 27, slice C: a reconnect starts from an empty queue -- the daemon doesn't replay
        // pending asks on connect (only claude.sessions.update is pushed unprompted), so a stale
        // queue from a dropped connection would otherwise linger with no way to clear itself.
        askQueue = AskQueue()
        shownAskId = null
        lastAskBySession.clear()
        surfaceArbiter.onPendingAsk(false)
        askCard.hide()
        // Idea 27, slice D: same reasoning -- a reconnect starts from an empty session list
        // rather than showing whatever the last connection happened to leave on screen.
        surfaceArbiter.onSessionsAttention(false)
        lastSessions = emptyList()
        jobDoneDetector.reset()
        lastAttentionCount = 0
        presenter.setSessionAttention(0)
        lastSnapshot = null
        presenter.setSessions(null)
        cockpitSurface.showSessions(emptyList(), RealElapsedClock.elapsedRealtimeMs())
        cockpitServerNowMs = null
        val url = configStore.getCockpitUrl()
        val token = configStore.getCockpitToken()
        if (url == null || token == null || BuildConfig.PUBLIC_BUILD) return
        cockpitLink = CockpitLink(url, token, cockpitListener).also { it.start() }
    }

    /** Idea 27, slice E: derives the deviceinfo http(s) base fresh from the SAME
     *  cockpit_url/cockpit_token every DECK entry (never cached statically) -- mirrors
     *  [setupCockpit]'s own "both keys must be set or the feature stays off" rule. A null base
     *  (unset config, or a cockpit_url that doesn't parse as `ws(s)://host[:port]`) leaves
     *  [deckSurface] showing its own null-state panels; nothing here substitutes a guess. */
    private fun startDeviceInfoClient() {
        if (deviceInfoClient != null || BuildConfig.PUBLIC_BUILD) return
        val wsUrl = configStore.getCockpitUrl() ?: return
        val token = configStore.getCockpitToken() ?: return
        val httpBase = DeviceInfoProtocol.deriveDeviceInfoHttpBase(wsUrl) ?: return
        val client = DeviceInfoClient(httpBase, token) { state ->
            val now = RealElapsedClock.elapsedRealtimeMs()
            deckSurface.showState(state, now)
            Log.i(COCKPIT_TAG, "control state")
        }
        deviceInfoClient = client
        client.start()
        client.fetchButtonsConfig { buttons -> deckSurface.showButtons(buttons) }
    }

    private fun stopDeviceInfoClient() {
        deviceInfoClient?.stop()
        deviceInfoClient = null
    }

    /** Wired to [DeckSurfaceView.onFireAction] -- fires the action, then routes the parsed
     *  result back to the view iff it was an `mb.*` id (ROUTER actions already resolved their
     *  own local confirm state before this was ever called, see
     *  DeckSurfaceView's router tile tap; only the server round-trip half needs a callback
     *  back into the view). Logs `control action id= phase=` per the doc's lifecycle vocabulary. */
    private fun onControlFireAction(id: String, confirmToken: String?, extra: org.json.JSONObject?) {
        val client = deviceInfoClient ?: return
        // Owner ruling 2026-08-30 (see MbFlipGuard): closes the race where voice goes live
        // BETWEEN the arming tap and the confirming tap -- the tiles render inert too, but a tap
        // that lands in that gap reaches this choke point before either surface re-renders.
        if (MbFlipGuard.blocks(id, isVoiceLive())) {
            Log.i(COCKPIT_TAG, String.format(Locale.US, "control action id=%s phase=blocked_voice_live", id))
            return
        }
        val phase = if (confirmToken == null) "request" else "confirm"
        Log.i(COCKPIT_TAG, String.format(Locale.US, "control action id=%s phase=%s", id, phase))
        // G1: `deviceInfo.ts`'s `postAction`/`fireAction` call `requestFastPoll()` BEFORE the POST
        // -- every real network fire reaches here (a router local-only arm never does, matching
        // the reference's "a confirm, not a bare arm").
        client.requestFastPoll(RealElapsedClock.elapsedRealtimeMs())
        client.fireAction(id, confirmToken, extra = extra) { result ->
            val resultPhase = when (result) {
                is DeviceInfoProtocol.ActionResult.ConfirmRequired -> "confirm_required"
                is DeviceInfoProtocol.ActionResult.Accepted -> "accepted"
                is DeviceInfoProtocol.ActionResult.Rejected -> "rejected error=${result.error}"
                is DeviceInfoProtocol.ActionResult.Unknown -> "unknown"
            }
            Log.i(COCKPIT_TAG, String.format(Locale.US, "control action id=%s phase=%s", id, resultPhase))
            if (id.startsWith("mb.")) {
                // The server's single-use confirm token goes back to the deck, which arms that id.
                // Dropping it would strand the second tap: the 2026-08-15 "POST #1 only" no-op that
                // `shared.ts:runTwoStep` documents.
                deckSurface.onMbActionResult(id, result, RealElapsedClock.elapsedRealtimeMs())
            } else if (result is DeviceInfoProtocol.ActionResult.Rejected || result is DeviceInfoProtocol.ActionResult.Unknown) {
                // G2: `postAction`'s `onFail` (`ControlSlot.tsx:106-113,129-142`) -- a rejected
                // (non-2xx) or failed-to-send router action flashes that tile's transient error.
                deckSurface.onRouterActionFailed(id, RealElapsedClock.elapsedRealtimeMs())
            }
        }
    }

    /** Idea 27 slice G4: resolves [CockpitSessionDetailView]'s liveAsk/cachedAsk/sessionName from
     *  this activity's own data (askQueue, lastAskBySession, lastSessions) and opens the detail --
     *  a plain session lookup, matching `session.name`'s own reference fallback (SessionDetail.tsx
     *  never joins against the id; here the tapped row already IS the exact [session] record). */
    private fun openCockpitSessionDetail(session: CockpitSessionSummary) {
        val liveAsk = askQueue.forSession(session.id)
        val cachedAsk = lastAskBySession[session.id]
        val sessionName = session.name?.takeIf { it.isNotBlank() } ?: session.id
        cockpitSurface.showSessionDetail(session, liveAsk, cachedAsk, sessionName, RealElapsedClock.elapsedRealtimeMs())
    }

    /** Shows the head of [askQueue] iff it isn't already what [askCard] has rendered -- called
     *  after every queue mutation, not on a fixed cadence, so a new ask (or the next one after
     *  the shown one resolves) appears immediately rather than waiting for the next tick. */
    private fun refreshAskCard() {
        val ask = askQueue.current
        if (ask == null) {
            shownAskId = null
            return
        }
        if (ask.requestId != shownAskId) {
            shownAskId = ask.requestId
            askCard.show(ask, RealElapsedClock.elapsedRealtimeMs(), resolveAskSessionLabel(ask.sessionId, lastSessions))
            Log.i(COCKPIT_TAG, String.format(Locale.US, "cockpit ask shown id=%s", ask.requestId))
        }
    }

    /** Slice 4B: rebuilt on every showDashboard() so a voice URL saved via SetupScreen (or
     *  cleared) takes effect immediately -- unconfigured is a normal, working state (R2), and
     *  the instrument renders it as one (dead lamps, `NO LINK` on the state tag, TALK key and
     *  ARM switch both visibly unavailable) rather than as an error.
     *
     *  The capture is wrapped in a [LevelTapCapture] so the VU meter and the ARM latch read the
     *  SAME frames that go on the wire, measured on their way past -- not a second AudioRecord
     *  and not a timer. Nothing below [PushToTalkController] changed: same transport, same EOT
     *  block, same events.
     *
     *  Tearing the old controller down before replacing it is what makes ARM's OFF a true kill
     *  rather than a mute -- see [onArmToggle]. [PushToTalkController.teardown] also renders the
     *  old instance inert, so the socket close it just asked for cannot arrive afterwards and
     *  paint "CONNECTION CLOSED" over a channel the user deliberately shut. */
    private fun setupPtt() {
        pttController?.teardown()
        // Public build: no voice link and no capture object at all.
        if (BuildConfig.PUBLIC_BUILD) { pttController = null; return }
        val audioSource = intent.getIntExtra(EXTRA_AUDIO_SOURCE, PcmAudioCapture.DEFAULT_AUDIO_SOURCE)
        val controller = PushToTalkController(
            voiceUrl = configStore.getVoiceUrl(),
            capture = LevelTapCapture(PcmAudioCapture(audioSource)) { level -> voiceSurface.submitLevel(level) },
            playback = if (BuildConfig.WALL_PANEL) {
                ShutterGatedPlayback(PcmAudioPlayer(), ::startVoiceShutterCheck)
            } else {
                // No lens cover on a phone: there is no shutter to gate the reply on.
                PcmAudioPlayer()
            },
            // Slice 4C: the gateway now 401s an unauthenticated upgrade -- the token travels to
            // VoiceLink only (its own KDoc), constructed here same as the URL above.
            transport = VoiceLink(token = configStore.getVoiceToken()),
            ui = object : PttUi by voiceSurface {
                override fun onImageEvent(event: VoiceEvent) = onImageEventFromSocket(event)
            },
            scheduler = HandlerPttScheduler(),
        )
        pttController = controller
    }

    // ---- PatchBay images (Keep / Toss) ----------------------------------------------------

    /** Socket thread. Reassembles; a finished image is handed to the UI thread. */
    private fun onImageEventFromSocket(event: VoiceEvent) {
        val now = RealElapsedClock.elapsedRealtimeMs()
        val outcome = when (event) {
            is VoiceEvent.ImageBegin -> imageReassembler.onBegin(event, now)
            is VoiceEvent.ImageChunk -> imageReassembler.onChunk(event, now)
            is VoiceEvent.ImageEnd -> imageReassembler.onEnd(event, now)
            else -> return
        }
        when (outcome) {
            is ImageReassembler.Outcome.Ready -> runOnUiThread { offerImage(outcome.image) }
            is ImageReassembler.Outcome.Dropped -> Log.i(IMAGE_TAG, "image dropped id=${outcome.id} reason=${outcome.reason}")
            ImageReassembler.Outcome.None -> {}
        }
    }

    /** The panel hides overlays while away (dim, low motion) or while a permission ask owns the
     *  screen; the newest image waits for that to end. */
    private fun imageOverlaysHidden(): Boolean = pushedLowMotion || currentSurface == Surface.ASK

    private fun offerImage(img: ReceivedImage) {
        val now = RealElapsedClock.elapsedRealtimeMs()
        if (imageQueue.offer(img, imageOverlaysHidden(), now)) showShownImage()
    }

    private fun showShownImage() {
        val img = imageQueue.shown ?: return
        if (!imageCard.show(img.jpeg, img.caption)) {
            Log.i(IMAGE_TAG, "image undecodable id=${img.id}")
            imageQueue.choose(Long.MAX_VALUE)
            imageCard.hide()
        }
    }

    /** 1 s tick: stalled reassembly times out, a held image appears once overlays are allowed. */
    private fun updateImageCard(nowMs: Long) {
        (imageReassembler.expire(nowMs) as? ImageReassembler.Outcome.Dropped)?.let {
            Log.i(IMAGE_TAG, "image dropped id=${it.id} reason=${it.reason}")
        }
        val hidden = imageOverlaysHidden()
        if (hidden && imageQueue.hideShown()) imageCard.hide()
        if (imageQueue.tick(hidden, nowMs)) showShownImage()
    }

    private fun onImageChoice(choice: ImageChoice) {
        val img = imageQueue.choose(RealElapsedClock.elapsedRealtimeMs()) ?: return // inside the 700 ms guard
        imageCard.hide()
        if (choice == ImageChoice.KEEP) {
            Thread {
                val ok = ImageSaver.save(applicationContext, img.id, img.jpeg)
                runOnUiThread {
                    Toast.makeText(this, if (ok) R.string.image_saved else R.string.image_save_failed, Toast.LENGTH_SHORT).show()
                    if (ok) pttController?.sendImageChoice(img.id, choice)
                }
            }.start()
        } else {
            pttController?.sendImageChoice(img.id, choice)
        }
    }

    /** The ARM switch was thrown. The switch does not latch itself: it asks, and the position it
     *  ends up showing is the one this method could actually deliver.
     *
     *  ARM without RECORD_AUDIO would be a switch that latches over a mic that never opens, so an
     *  ungranted permission is requested first and the switch stays OFF until it is granted --
     *  [micPermissionLauncher] re-enters here rather than pressing, because what was asked for was
     *  a latch, not one turn. */
    private fun onArmToggle(wantArmed: Boolean) {
        if (BuildConfig.PUBLIC_BUILD) return // no microphone in the public build
        if (!wantArmed) {
            disarmVoice()
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            pendingArmAfterPermission = true
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        presenceAdapter?.setSuspended(true)
        surfaceArbiter.onPtt(true)
        applyArmAction(armLatch.arm(lastVoiceState))
        voiceSurface.setArmed(armLatch.isArmed)
        surfaceArbiter.onVoiceArmed(armLatch.isArmed)
        publishVoiceLive()
        Log.i(COCKPIT_TAG, String.format(Locale.US, "voice arm armed=%b", armLatch.isArmed))
    }

    /** OFF is a true kill, never a mute: capture stops, playback stops, the transport closes,
     *  and a fresh controller is built in the old one's place. Gating output while the mic stayed
     *  open would leave the consent gesture meaning nothing. Idempotent -- called on the switch,
     *  on leaving the VOICE surface, and on [onStop]. */
    private fun disarmVoice() {
        // Cheap when there is nothing to disarm, and it has to be: this is called on EVERY
        // surface change away from VOICE, including the ones that never touched voice at all.
        // Rebuilding the controller (and with it an OkHttpClient and its pools) on every swipe
        // would be a real cost on a 331MB-free device, paid for nothing.
        if (!armLatch.isArmed) {
            if (::voiceSurface.isInitialized) voiceSurface.setArmed(false)
            surfaceArbiter.onVoiceArmed(false)
            publishVoiceLive()
            return
        }
        applyArmAction(armLatch.disarm())
        voiceSurface.setArmed(false)
        surfaceArbiter.onVoiceArmed(false)
        publishVoiceLive()
        Log.i(COCKPIT_TAG, "voice arm armed=false")
    }

    private fun applyArmAction(action: ArmAction) {
        when (action) {
            ArmAction.NONE -> Unit
            ArmAction.ARM -> pttController?.arm()
            ArmAction.KILL -> {
                // The gate is turned off on the LIVE socket first, then the socket is closed:
                // OkHttp writes queued messages before the close frame, so the server learns the
                // panel disarmed rather than inferring it from a dropped client.
                pttController?.disarm()
                presenceAdapter?.setSuspended(false)
                surfaceArbiter.onPtt(false)
                setupPtt()
            }
        }
    }

    /** Every controller state change, already marshalled onto the main thread by
     *  [VoiceSurfaceView]. The latch reads it for one thing only now -- dropping itself on a
     *  fault. Re-opening the mic between turns is not its job any more: while armed the mic
     *  never closed. */
    private fun onVoiceState(state: PttState) {
        lastVoiceState = state
        val action = armLatch.onState(state)
        applyArmAction(action)
        voiceSurface.setArmed(armLatch.isArmed)
        // The latch drops itself on a fault (see ArmLatch's "a fault drops the latch"), so the
        // arbiter's pin has to follow it here too, not only at the two deliberate call sites --
        // otherwise a dead channel would hold the panel on VOICE with nothing to say.
        surfaceArbiter.onVoiceArmed(armLatch.isArmed)
        publishVoiceLive()
    }

    /** [MbFlipGuard.isVoiceLive] off this activity's own armed/state pair, pushed into the DECK
     *  surface so its tiles render inert the instant voice goes live -- called from every site
     *  that can change either half (arm, disarm, [onVoiceState]). The choke point in
     *  [onControlFireAction] is what actually enforces the ruling; this only keeps the tiles
     *  honest about it. */
    private fun isVoiceLive(): Boolean = MbFlipGuard.isVoiceLive(lastVoiceState, armLatch.isArmed)

    private fun publishVoiceLive() {
        // Guarded like [disarmVoice]'s own early return: disarmVoice reaches here from the
        // arbiter and from teardown, both of which can run before the dashboard has inflated its
        // surfaces. They are assigned in one block, so an uninitialized voiceSurface means an
        // uninitialized deckSurface too, and touching a lateinit there throws.
        if (!::deckSurface.isInitialized) return
        deckSurface.setVoiceLive(isVoiceLive())
    }

    /** The SERVER's wake-word gate moved. [WakeState.OFF] while the switch reads ARMED means
     *  the gate went off without this panel asking -- another client turned it off, or the
     *  server restarted -- so the switch springs back rather than latching over a dead gate.
     *  The reference does exactly this with its own toggle
     *  (`voice-agent-cockpit/webclient/index.html:6469-6472`). */
    private fun onVoiceWake(wake: WakeState, phrase: String?) {
        Log.i(COCKPIT_TAG, String.format(Locale.US, "voice wake state=%s phrase=%s", wake, phrase ?: "-"))
        if (wake == WakeState.OFF && armLatch.isArmed) disarmVoice()
    }

    private fun requestMicAndPress() {
        if (BuildConfig.PUBLIC_BUILD) return // no microphone in the public build
        // R3: a person holding the TALK key is present by definition, and the probe competes
        // with the voice path for memory on a 1 GB device -- suspend for the whole press/release
        // window, not just while audio is actually flowing.
        presenceAdapter?.setSuspended(true)
        surfaceArbiter.onPtt(true)
        // Kept from the strip this replaces, though it can no longer change anything: the TALK
        // key is only reachable on the VOICE surface, which already outranks every rung this
        // could have preempted. It stays because it is the arbiter's ONE application point, and
        // routing a deliberate user action around it is how the two get out of step.
        evaluateAndApplySurface(RealElapsedClock.elapsedRealtimeMs())
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) pttController?.onPress() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    /** A TALK release ends the turn -- on the push-to-talk path. While ARMED the key has no
     *  hold semantics at all (the controller's own [PushToTalkController.onRelease] bails, and
     *  the reference's key does the same over an open mic), so nothing is sent and neither the
     *  presence suspend nor the arbiter's voice flag is lifted: both belong to the LATCH's
     *  lifetime there, not to this one press. */
    private fun onPttReleased() {
        pttController?.onRelease()
        if (armLatch.isArmed) return
        presenceAdapter?.setSuspended(false)
        surfaceArbiter.onPtt(false)
    }

    // Wall panel only: the two volume buttons flip pages like a swipe. See VolumeKeyPager for the
    // rule; anything it declines is left to Android as a normal volume key.
    private val volumeKeyPairing = VolumeKeyPager.KeyPairing()

    private fun volumeKeyFlipTarget(keyCode: Int): Surface? {
        if (!BuildConfig.WALL_PANEL || !::askCard.isInitialized) return null
        return VolumeKeyPager.volumeKeyTarget(
            keyCode = keyCode,
            current = currentSurface,
            order = SurfaceArbiter.swipeOrder(cockpitConfigured()),
            dashboardShowing = firstRunScreen == null &&
                findViewById<View>(R.id.setupInclude).visibility != View.VISIBLE,
            askShowing = askCard.visibility == View.VISIBLE || askQueue.current != null,
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val owns = volumeKeyFlipTarget(keyCode) != null
        return when (volumeKeyPairing.onDown(keyCode, event.repeatCount, owns)) {
            VolumeKeyPager.Down.ACT -> {
                onCockpitSwipeGesture(forward = keyCode == VolumeKeyPager.KEYCODE_VOLUME_UP)
                true
            }
            VolumeKeyPager.Down.SWALLOW -> true
            VolumeKeyPager.Down.NONE -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (volumeKeyPairing.onUp(keyCode)) true else super.onKeyUp(keyCode, event)

    /** Idea 27, slice D/E: a confirmed horizontal fling walks the arbiter's 3-stop manual-surface
     *  cycle (HOME/DECK/AGENTS) one step, or leaves VOICE for HOME -- synchronous, not tick-driven, same reasoning
     *  as the poke/PTT call sites (a swipe that does nothing for up to a second reads as dead). */
    private fun onCockpitSwipeGesture(forward: Boolean) {
        val elapsedMs = RealElapsedClock.elapsedRealtimeMs()
        surfaceArbiter.onSwipe(forward, elapsedMs)
        evaluateAndApplySurface(elapsedMs)
        Log.i(COCKPIT_TAG, String.format(Locale.US, "cockpit swipe forward=%b", forward))
    }

    /** Idea 27, slice D: keeps [CockpitSwipeRoot.holdKeyBounds] current with whatever the voice
     *  instrument's TALK key occupies on screen, so a press-and-hold on it is never stolen by the
     *  swipe cycle. Null whenever the VOICE surface is not the one showing -- the key is not
     *  reachable then, and a stale rect would carve a dead zone out of the middle of every OTHER
     *  surface's swipe. Posted rather than read synchronously: right after a visibility change the
     *  key has not been through a layout pass yet, so [View.getGlobalVisibleRect] would read a
     *  stale (often zero) rect. */
    private fun refreshTalkKeyBounds() {
        if (!::voiceSurface.isInitialized || currentSurface != Surface.VOICE) {
            cockpitSwipeRoot.holdKeyBounds = null
            return
        }
        val key = voiceSurface.talkKey
        key.post {
            val rect = Rect()
            if (key.getGlobalVisibleRect(rect)) cockpitSwipeRoot.holdKeyBounds = rect
        }
    }

    /** R4: the escalated-ALARM-first, seat-count-descending, name-ascending ranking, applied to
     *  whatever hosts the last successful document reported -- never re-derived here.
     *
     *  Owner ruling 2026-08-30 ("topology unless something needs attention"): the pick now goes
     *  through [rankHostForPresenceDetail], which answers null on a quiet fleet, so walking up no
     *  longer expands a host detail just because somebody is standing there. This is the ONLY
     *  presence-driven caller of showDetail; the touch callers inside PatchbayPresenter
     *  (onRootTapped / onHostRowTapped) are untouched and still open on a quiet fleet. */
    private fun onPresenceState(state: PresenceState) {
        // Idea 01: every presence transition is also an identity trigger input -- IdentityTrigger
        // decides on its own whether this particular tick fires a capture (see its class doc).
        identityController?.onPresenceState(state == PresenceState.PRESENT)
        // Idea 22: presence PRESENT is one of the arbiter's immediate-OVERVIEW conditions; the
        // luma reading rides along on the same callback since both are per-accepted-frame inputs
        // from the same adapter.
        surfaceArbiter.onPresence(state == PresenceState.PRESENT, RealElapsedClock.elapsedRealtimeMs())
        presenceAdapter?.let { surfaceArbiter.onLuma(it.lastMeanLuma) }
        val presenter = this.presenter
        if (state == PresenceState.ABSENT) {
            presenter.hideDetail()
            return
        }
        val doc = (lastResult as? FetchResult.Success)?.doc ?: return
        val hosts = doc.hosts ?: return
        val anchor = lastAnchor ?: return
        val host = rankHostForPresenceDetail(hosts, anchor, staleThresholdS(doc.pollIntervalS)) ?: return
        presenter.showDetail(host)
    }

    /** R7: every [PresenceTuning] number is overridable from adb without a rebuild -- these
     *  thresholds can only be calibrated by a person standing in the room in front of the real
     *  camera. Any extra not supplied falls back to [PresenceTuning]'s own default. */
    private fun presenceTuningFromIntent(): PresenceTuning {
        val defaults = PresenceTuning()
        return PresenceTuning(
            probeIntervalMs = intent.getLongExtra(EXTRA_PRESENCE_PROBE_INTERVAL_MS, defaults.probeIntervalMs),
            framesPerProbe = intent.getIntExtra(EXTRA_PRESENCE_FRAMES_PER_PROBE, defaults.framesPerProbe),
            cellThreshold = intent.getIntExtra(EXTRA_PRESENCE_CELL_THRESHOLD, defaults.cellThreshold),
            enterFraction = intent.getDoubleExtra(EXTRA_PRESENCE_ENTER_FRACTION, defaults.enterFraction),
            enterConsecutive = intent.getIntExtra(EXTRA_PRESENCE_ENTER_CONSECUTIVE, defaults.enterConsecutive),
            holdMs = intent.getLongExtra(EXTRA_PRESENCE_HOLD_MS, defaults.holdMs),
            gridW = intent.getIntExtra(EXTRA_PRESENCE_GRID_W, defaults.gridW),
            gridH = intent.getIntExtra(EXTRA_PRESENCE_GRID_H, defaults.gridH),
            maxConsecutiveFailures = intent.getIntExtra(EXTRA_PRESENCE_MAX_FAILURES, defaults.maxConsecutiveFailures),
        )
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        updatePresenterVisible()
        tickHandler.post(tickRunnable)
        ContextCompat.registerReceiver(this, debugReceiver, IntentFilter(ACTION_DEBUG), PERMISSION_DUMP, null, ContextCompat.RECEIVER_EXPORTED)
        if (source == null && sourceConfigured()) showDashboard(configStore.getBaseUrl())
        // R3: probing starts/stops with the activity -- nothing outlives it, no service.
        presenceAdapter?.start()
        startOwnerPresence()
    }

    override fun onDestroy() {
        modelRunner?.stop(); modelRunner = null
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        volumeKeyPairing.clear()
        closeModelSheet()
        firstRunScreen?.onLeaveForeground()
        activityStarted = false
        updatePresenterVisible()
        tickHandler.removeCallbacks(tickRunnable)
        unregisterReceiver(debugReceiver)
        // Slice 4C: a finger held down through a backgrounding must not open settings later.
        headerLongPressHandler.removeCallbacks(headerLongPressOpenSetup)
        cornerHoldHandler.removeCallbacks(cornerHoldDue)
        cornerHold.up()
        dismissGear()
        source?.stop(); source = null
        cockpitLink?.stop(); cockpitLink = null
        // Idea 27, slice E: unconditional, including if the activity stopped while DECK was
        // showing (e.g. backgrounded mid-surface) rather than via a surface transition.
        stopDeviceInfoClient()
        // Voice port: the ARM latch is FOREGROUND-ONLY, and this is the line that makes that
        // literally true rather than a claim in a comment. There is no service to hand the mic
        // to; a latch that survived onStop would be background capture by accident.
        disarmVoice()
        pttController?.teardown()
        // R3: unconditional, including mid-probe -- the camera must never stay open past onStop.
        presenceAdapter?.stop()
        stopOwnerPresence()
        stopAwayMode()
        // Idea 01 (identity, R3): same discipline -- a pending NO_FACE retry must never fire
        // (and open the camera) after the activity has stopped. See IdentityController.stop's
        // KDoc for why an in-flight capture itself is left alone.
        identityController?.stop()
    }

    // Sticky-immersive hides the nav bar; the system re-shows it on any focus change (e.g. a
    // notification shade drag), so it must be reapplied here or it comes back for good (R5d).
    // This is also load-bearing for slice 4: the reserved PUSH-TO-TALK strip needs the bottom
    // edge this reclaims.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) volumeKeyPairing.clear()
        if (hasFocus) {
            hideNavigationBar()
            // The nav-bar reclaim above shifts the bottom edge the instrument is laid out against.
            if (::cockpitSwipeRoot.isInitialized) refreshTalkKeyBounds()
        }
    }

    private fun hideNavigationBar() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private val sessionsLog = ChangeOnlyLog()

    /** Idea 27, slice B: log-only -- tag `Cockpit`, `key=value`, [Locale.US]. This slice's whole
     *  device-verification surface is these lines; UI/arbiter wiring is the next slice. */
    private val cockpitListener = object : CockpitLinkListener {
        override fun onConnected() {
            Log.i(COCKPIT_TAG, "cockpit connected")
            sessionsLog.reset() // first snapshot after every (re)connect is always logged
            // The next snapshot is a baseline: sessions already in celebrate must not read as job_done.
            jobDoneDetector.reset() // the link already delivers on the main thread
            // One request on connect so the usage rail is built in the background right after
            // startup (the daemon's own push only comes about once a minute); see onUsage.
            cockpitLink?.requestUsage()
        }

        override fun onSessions(snapshot: CockpitSnapshot) {
            val pending = snapshot.sessions.count { it.pendingPermission }
            // `pending` counts pendingPermission ONLY. Attention is the WIDER state (superbird's
            // `state === 'attention'` splits into APPROVE when a permission is pending and
            // WAITING when it is not), and it is what drives the arbiter's auto-COCKPIT rung --
            // so a line that reports only `pending` is blind to the case the owner actually
            // notices, and read `pending=0` as "nothing needs you" when a session might be
            // WAITING. Added 2026-08-31 after that exact misreading.
            val attention = snapshot.attentionCount ?: snapshot.sessions.count { it.state == "attention" }
            val sessionsLine = String.format(
                Locale.US,
                "cockpit sessions n=%d pending=%d attention=%d states=%s",
                snapshot.sessions.size, pending, attention,
                snapshot.sessions.mapNotNull { it.state }.joinToString(",").ifEmpty { "-" },
            )
            // Logged on change or every 60 s only: the gateway pushes ~1/s and logd prunes the
            // noisiest uid first, which was eating our Owner/Scene/Jobs lines.
            if (sessionsLog.shouldLog(sessionsLine, RealElapsedClock.elapsedRealtimeMs())) {
                Log.i(COCKPIT_TAG, sessionsLine)
            }
            lastSessions = snapshot.sessions
            val elapsedMs = RealElapsedClock.elapsedRealtimeMs()
            val finished = jobDoneDetector.onSnapshot(snapshot.sessions, elapsedMs)
            if (finished.isNotEmpty()) {
                val play = jobDoneDetector.shouldPlay(elapsedMs)
                for (j in finished) {
                    Log.i("Jobs", "job_done session=${j.name} agent=${j.agent ?: "claude"} played=$play")
                }
                if (play) presenter.onJobDone()
                awayLedger.onJobsDone(finished.size)
            }
            snapshot.serverNowMs?.let {
                cockpitServerNowMs = it
                cockpitServerAnchorElapsedMs = elapsedMs
            }
            // Idea 27, slice D: rebuilt on every push regardless of visibility (cheap at this
            // session count) so the view is already current the instant the arbiter switches to
            // it -- see the field's own KDoc.
            cockpitSurface.showSessions(
                orderSessionsForCockpit(snapshot.sessions, cockpitNowMs(elapsedMs)),
                cockpitNowMs(elapsedMs),
            )
            surfaceArbiter.onSessionsAttention(sessionsNeedAttention(snapshot))
            // Idea 27, slice I: the OVERVIEW surface's own attention chip -- same source of
            // truth as the arbiter's boolean above (sessionsAttentionCount agrees with
            // sessionsNeedAttention by construction, see both functions' doc), pushed regardless
            // of which surface is currently showing, same discipline as cockpitSurface.showSessions.
            lastAttentionCount = sessionsAttentionCount(snapshot)
            presenter.setSessionAttention(lastAttentionCount)
            lastSnapshot = snapshot
            presenter.setSessions(snapshot)
            evaluateAndApplySurface(elapsedMs)
        }

        override fun onUsage(usage: CockpitUsage) {
            lastUsage = usage
            presenter.setUsage(usage)
            // Always applied, not only while COCKPIT is showing: the first showUsage inflates the
            // rail's tiles (about 40 ms), and doing that lazily put the cost in the middle of the
            // first swipe toward COCKPIT. showUsage is a no-op when nothing changed and updates
            // the tiles in place otherwise, so applying it in the background is cheap.
            cockpitSurface.showUsage(usage)
            if (currentSurface == Surface.COCKPIT) {
                Log.i(COCKPIT_TAG, String.format(Locale.US, "cockpit rail limits=%d stale=%b", usage.limits.size, usage.stale))
            }
        }

        override fun onPermissionAsk(ask: CockpitPermissionAsk) {
            Log.i(COCKPIT_TAG, String.format(Locale.US, "cockpit permission ask id=%s", ask.requestId))
            ask.sessionId?.let { lastAskBySession[it] = ask }
            askQueue.add(ask)
            surfaceArbiter.onPendingAsk(askQueue.size > 0)
            refreshAskCard()
            evaluateAndApplySurface(RealElapsedClock.elapsedRealtimeMs())
        }

        override fun onPermissionResolved(requestId: String, resolution: String?) {
            Log.i(
                COCKPIT_TAG,
                String.format(Locale.US, "cockpit permission resolved id=%s resolution=%s", requestId, resolution ?: "null"),
            )
            // null means this id was never in the queue (e.g. resolved before this panel ever
            // saw the ask) -- nothing to clear, so no ask-cleared log and no re-evaluation.
            val wasHead = askQueue.remove(requestId) ?: return
            surfaceArbiter.onPendingAsk(askQueue.size > 0)
            Log.i(
                COCKPIT_TAG,
                String.format(
                    Locale.US, "cockpit ask cleared id=%s reason=%s", requestId,
                    if (wasHead) "resolved" else "answered_elsewhere",
                ),
            )
            refreshAskCard()
            evaluateAndApplySurface(RealElapsedClock.elapsedRealtimeMs())
        }

        override fun onFailure(reason: String) {
            Log.i(COCKPIT_TAG, String.format(Locale.US, "cockpit failure reason=%s", reason))
        }

        override fun onClosed() {
            Log.i(COCKPIT_TAG, "cockpit closed")
        }
    }

    companion object {
        private const val COCKPIT_TAG = "Cockpit"
        const val EXTRA_DEMO = "demo"
        const val EXTRA_FORCED_INTENSITY = "forced_intensity"
        const val ACTION_DEBUG = "app.inferscreen.DEBUG"
        const val PERMISSION_DUMP = "android.permission.DUMP"
        const val DEBUG_TAG = "Debug"
        const val OWNER_TAG = "Owner"
        const val IMAGE_TAG = "Image"
        const val SCENE_TAG = "Scene"
        const val SHUTTER_TAG = "Shutter"
        const val DEBUG_HOLD_DEFAULT_S = 600
        const val DEBUG_HOLD_MIN_S = 10
        const val DEBUG_HOLD_MAX_S = 3600
        private val DEBUG_SURFACES = mapOf(
            "OVERVIEW" to Surface.OVERVIEW, "HOME" to Surface.OVERVIEW,
            "COCKPIT" to Surface.COCKPIT, "AGENTS" to Surface.COCKPIT,
            "DECK" to Surface.DECK, "VOICE" to Surface.VOICE,
        )

        // Idea 22: see tickRunnable's class doc for why this isn't every tick.
        const val CACHE_RESCAN_EVERY_N_TICKS = 60

        // The swipe wayfinding chip's timing, restated here as literals per this file's own
        // style. Fast in (a swipe's own motion is still finishing), a beat long enough to read
        // "3/5  SEATS" standing at arm's length, slow out so it does not blink. Roughly 1.9s
        // end to end -- short enough that it is never mistaken for permanent chrome.
        private const val WAYFINDING_FADE_IN_MS = 120L
        private const val WAYFINDING_HOLD_MS = 1500L
        private const val WAYFINDING_FADE_OUT_MS = 300L

        // Slice 4C: settings-reachability long-press. Roughly the identityBadge's own top band
        // (24dp margin + its own height) -- a strip, not a pinpoint target, since this is a
        // fingertip on a fixed panel, not a mouse cursor.
        private const val HEADER_LONG_PRESS_HEIGHT_DP = 80f

        /** The HOME corner-hold zone, bottom-right (owner ruling 2026-12-18). */
        private const val CORNER_HOLD_SIZE_DP = 96f
        private const val HEADER_LONG_PRESS_MS = 3000L
        private const val GEAR_VISIBLE_MS = 5000L
        private const val REQ_BLUETOOTH = 4101
        private const val HEADER_LONG_PRESS_SLOP_PX = 40f

        /** Slice 4B (R3): overrides the default `VOICE_RECOGNITION` audio source to `MIC` --
         *  what makes the room-scale "capture via both and compare" gate (slice 8) runnable
         *  without a rebuild. `int` extra; pass `android.media.MediaRecorder.AudioSource.MIC`. */
        const val EXTRA_AUDIO_SOURCE = "audio_source"

        // Slice 4 (R7): PresenceTuning overrides, adb-settable without a rebuild.
        const val EXTRA_PRESENCE_PROBE_INTERVAL_MS = "presence_probe_interval_ms"
        const val EXTRA_PRESENCE_FRAMES_PER_PROBE = "presence_frames_per_probe"
        const val EXTRA_PRESENCE_CELL_THRESHOLD = "presence_cell_threshold"
        const val EXTRA_PRESENCE_ENTER_FRACTION = "presence_enter_fraction"
        const val EXTRA_PRESENCE_ENTER_CONSECUTIVE = "presence_enter_consecutive"
        const val EXTRA_PRESENCE_HOLD_MS = "presence_hold_ms"
        const val EXTRA_PRESENCE_GRID_W = "presence_grid_w"
        const val EXTRA_PRESENCE_GRID_H = "presence_grid_h"
        const val EXTRA_PRESENCE_MAX_FAILURES = "presence_max_failures"
    }
}
