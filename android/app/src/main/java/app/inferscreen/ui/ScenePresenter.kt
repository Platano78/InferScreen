package app.inferscreen.ui

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.AgeReading
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.ThermalStatus
import app.inferscreen.net.FetchResult
import app.inferscreen.net.cockpit.CockpitUsage
import java.io.File
import java.util.TimeZone

/** The scene presenter (PresenterKind SCENE): a full-screen looping video
 *  backdrop chosen by the clock and the fleet's intensity, from the installed scene pack
 *  ([SceneLocator]: files/scenes/active). No pack or a bad pack
 *  is a veil, never a black screen. Every decision is [SceneRules]/[SceneDirector]'s; this
 *  class feeds them readings and hands their answers to [SceneVideoView]. No masthead or footer
 *  in this slice: chrome over a full-bleed video needs more glue than the ~30 lines the spec
 *  allows, so it is left to a later slice. */
class ScenePresenter : Presenter {
    private var view: SceneVideoView? = null
    private var ctx: Context? = null
    private var visible = false
    private var started = false
    private var unknownReason: String? = SceneRules.REASON_NO_DOC
    private var problem: String? = null
    private var lastFailMs = 0L
    private var tracker = WeatherTracker()
    private var charge = ChargeDetector()
    private var director = SceneDirector(NO_PACK)
    private var scene: SceneState? = null
    private var lastSceneMs = 0L
    private var lastSwitchCheckMs = 0L
    private var seenActive: String? = null
    private var seenMtime = 0L
    private var debugEvent: EventKind? = null
    private val memory = MemoryStrainTracker()
    private val heat = HeatDetector()
    private val strainGate = StrainGate() // heat and memory share it: one strain clip per host per 10 min
    private val heatOverrides = HashMap<String, ThermalStatus>() // adb debug only
    private var rawDoc: FleetDoc? = null
    private var lastAnchor: AgeAnchor? = null
    private var location: GeoPoint? = null
    private var lastLocationMs = 0L

    // Scene overlays (slice 2): a transparent view above the video, in the same container.
    private var overlay: SceneOverlayView? = null
    private var overlayDoc: FleetDoc? = null
    private var overlayStale: Set<String> = emptySet()
    private var usage: CockpitUsage? = null
    private var slotAssignment: Map<String, Int> = emptyMap()
    private var veilShown = true
    private var shownTod: Tod? = null
    private var detailLevel = app.inferscreen.owner.DetailLevel.FULL
    private var detailSim = false
    private var shutterMuted = false
    private var lowMotion = false
    private var reduceMotion = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val eventRetries = HashMap<EventKind, Runnable>()
    private var suppressSeatUpUntilMs = 0L

    private val viewListener = object : SceneVideoView.Listener {
        override fun onCompleted() {
            play(director.advance(), "advance")
        }

        override fun onClipFailed(clip: Clip) {
            problem = clip.name
            lastFailMs = SystemClock.elapsedRealtime()
            updateVeil()
            director.fail(clip)?.let { play(it, "fallback") }
        }

        override fun onClipShown(clip: Clip) {
            shownTod = clip.tod
            syncOverlayTod()
            if (problem != null) { problem = null; updateVeil() }
            refreshAhead()
        }
    }

    override fun mount(container: ViewGroup, theme: PanelTheme) {
        val c = container.context
        ctx = c
        tracker = WeatherTracker()
        charge = ChargeDetector()
        director = SceneDirector(NO_PACK)
        started = false
        problem = null
        unknownReason = SceneRules.REASON_NO_DOC
        scene = null
        readLocation(force = true)
        val v = SceneVideoView(c, File(c.filesDir, SceneLocator.SCENES_DIR)).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            listener = viewListener
        }
        container.addView(v)
        view = v
        overlayDoc = null
        overlayStale = emptySet()
        slotAssignment = emptyMap()
        shownTod = null
        val o = SceneOverlayView(c).apply { layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT) }
        container.addView(o)
        overlay = o
        applyTheme(theme)
        v.setVisibleToUser(visible)
        o.setActive(visible)
        o.setDetailLevel(detailLevel)
        o.setDetailSim(detailSim)
        o.setShutterMuted(shutterMuted)
        o.setLowMotion(lowMotion)
        updateVeil()
        consumeDebugEvent(c)
        resolveScene()
    }

    /** filesDir/location, at mount and then at most once a minute, so an adb push takes effect
     *  without a restart. */
    private fun readLocation(force: Boolean = false) {
        val c = ctx ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastLocationMs < LOCATION_REREAD_MS) return
        lastLocationMs = now
        location = GeoPoint.load(c.filesDir)
    }

    /** At most every [SWITCH_CHECK_MS] while mounted: if files/scenes/active or the active pack.json moved, remount
     *  the scene in place (one [resolveScene], no activity restart). A switch that SceneSwitch.write already logged
     *  (settings, debug) does not log again as `source=file`. */
    private fun checkSceneSwitch() {
        val c = ctx ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSwitchCheckMs < SWITCH_CHECK_MS) return
        lastSwitchCheckMs = now
        val active = SceneLocator.activeId(c.filesDir)
        val mtime = SceneLocator.activeMtime(c.filesDir, active)
        if (!SceneLocator.shouldReload(seenActive, seenMtime, active, mtime)) return
        val from = seenActive
        if (SceneSwitch.announced == active) SceneSwitch.announced = null
        else Log.i(TAG, "switch from=${from ?: "-"} to=${active ?: "-"} source=file")
        slotAssignment = emptyMap()
        shownTod = null
        resolveScene()
    }

    /** Read the device files and, if a pack is ready, build a director for it. Cheap (one small
     *  file); repeated from [render] while nothing is ready so a pack pushed later is picked up. */
    private fun resolveScene() {
        val c = ctx ?: return
        lastSceneMs = SystemClock.elapsedRealtime()
        seenActive = SceneLocator.activeId(c.filesDir)
        seenMtime = SceneLocator.activeMtime(c.filesDir, seenActive)
        val st = SceneLocator.load(c.filesDir)
        scene = st
        if (st is SceneState.Ready) {
            director = SceneDirector(st.pack)
            view?.newPack(st.dir)
            started = false
            problem = null
            debugEvent?.let { director.queueEvent(it, muted = it != EventKind.ARRIVAL) }
            debugEvent = null
        }
        updateVeil()
    }

    /** Debug trigger: intent extra scene_event = roar|charge|breath (or the aliases seat_up|job_done), fired once per Intent
     *  (a remount inside the same activity does not replay it). Roar asks for sound, and gets it
     *  only if the pack marks it audio; the director decides. */
    private fun consumeDebugEvent(c: Context) {
        val intent = (c as? Activity)?.intent ?: return
        val kind = SceneRules.parseEventKind(intent.getStringExtra(EXTRA_EVENT)) ?: return
        val id = System.identityHashCode(intent)
        if (id == consumedIntentId) return
        consumedIntentId = id
        debugEvent = kind
    }

    /** Debug broadcast path: same queueing as the launch extra. If the pack is not Ready yet the
     *  kind is parked in [debugEvent] and [resolveScene] queues it once it is. */
    override fun onDebugEvent(name: String) {
        val kind = SceneRules.parseEventKind(name) ?: return
        debugEvent = kind
        if (scene is SceneState.Ready) {
            val queued = director.queueEvent(kind, muted = kind != EventKind.ARRIVAL)
            if (kind == EventKind.STRAIN) Log.i(MEMORY_TAG, "debug strain queued=$queued")
            debugEvent = null
        }
    }

    /** Owner arrival: the roar, silent when [muted]. Dropped unless the scene is on screen and
     *  ready: an event held while nobody can see it would play later, with a stale mute decision. */
    override fun onOwnerArrival(muted: Boolean) {
        if (!visible || scene !is SceneState.Ready) {
            Log.i("Owner", "arrival roar dropped: visible=$visible ready=${scene is SceneState.Ready}")
            return
        }
        val accepted = director.queueEvent(EventKind.ARRIVAL, muted)
        Log.i("Owner", "arrival roar queued=$accepted muted=$muted")
    }

    /** The quiet window ended: the quiet_end clip, silent when [muted]. Dropped unless the scene is on screen and
     *  ready; a pack that does not declare the kind is refused by the director (queued=false). When the director
     *  is merely busy (another event pending or playing) the clip waits: one retry per second for up to 60 s. */
    override fun onQuietEnd(muted: Boolean) {
        if (!visible || scene !is SceneState.Ready) {
            Log.i("Owner", "quiet_end dropped: visible=$visible ready=${scene is SceneState.Ready}")
            return
        }
        queueWithRetry(EventKind.QUIET_END, muted, "quiet_end", QUIET_END_WAIT_MS)
    }

    /** Queues [kind] now, or when the director is merely busy keeps trying once a second for up to [waitMs]. A kind
     *  the pack does not declare, and reduce motion, are not retried (the director would refuse every time). One
     *  retry per kind: a newer request replaces the older one, so a single clip plays. Logs `<name> queued=...`. */
    private fun queueWithRetry(kind: EventKind, muted: Boolean, name: String, waitMs: Long) {
        cancelRetry(kind)
        val accepted = director.queueEvent(kind, muted)
        val declared = kind in (scene as SceneState.Ready).pack.events
        if (accepted || !declared || reduceMotion) {
            Log.i("Owner", "$name queued=$accepted muted=$muted")
            return
        }
        Log.i("Owner", "$name deferred")
        val startMs = SystemClock.elapsedRealtime()
        val retry = object : Runnable {
            override fun run() {
                val waited = SystemClock.elapsedRealtime() - startMs
                val ready = scene is SceneState.Ready
                if (ready && director.queueEvent(kind, muted)) {
                    eventRetries.remove(kind)
                    Log.i("Owner", "$name queued=true muted=$muted after_s=${waited / 1000}")
                } else if (!ready || reduceMotion || waited >= waitMs) {
                    eventRetries.remove(kind)
                    Log.i("Owner", "$name dropped: busy ${waitMs / 1000}s")
                } else {
                    mainHandler.postDelayed(this, EVENT_RETRY_MS)
                }
            }
        }
        eventRetries[kind] = retry
        mainHandler.postDelayed(retry, EVENT_RETRY_MS)
    }

    private fun cancelRetry(kind: EventKind) {
        eventRetries.remove(kind)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun cancelAllRetries() {
        for (r in eventRetries.values) mainHandler.removeCallbacks(r)
        eventRetries.clear()
    }

    /** Model flips: the boards flip at once (the overlay needs no pack to be ready beyond its placement), and this
     *  document's seat_up is held back: [onModelSwap] plays the one clip for it. */
    override fun onModelFlips(flips: List<ModelFlip>) {
        suppressSeatUpUntilMs = SystemClock.elapsedRealtime() + SEAT_UP_SUPPRESS_MS
        overlay?.startFlips(flips)
    }

    /** The model_swap clip, once per document with flips, silent when [muted]. Dropped unless the scene is on screen
     *  and ready. A model_swap already waiting for its clip boundary already covers this one. A pack without the
     *  kind plays no clip (the board flip happened anyway). Busy director: retried for up to 30 s. */
    override fun onModelSwap(muted: Boolean) {
        if (!visible || scene !is SceneState.Ready) {
            Log.i("Owner", "model_swap dropped: visible=$visible ready=${scene is SceneState.Ready}")
            return
        }
        if (director.pendingEventKind() == EventKind.MODEL_SWAP) {
            Log.i("Owner", "model_swap queued=true muted=$muted coalesced")
            return
        }
        queueWithRetry(EventKind.MODEL_SWAP, muted, "model_swap", MODEL_SWAP_WAIT_MS)
    }

    /** A session finished a turn: the silent job_done clip, dropped unless the scene is on screen and ready. */
    override fun onJobDone() {
        if (!visible || scene !is SceneState.Ready) {
            Log.i("Jobs", "job_done clip dropped: visible=$visible ready=${scene is SceneState.Ready}")
            return
        }
        director.queueEvent(EventKind.JOB_DONE, muted = true)
    }

    /** Memory pools: log every state change, and on a pool entering crit (tracker: edge, once per pool per 10 min)
     *  play the silent `strain` clip. A pack that does not declare it is logged and skipped, never asked. Runs on
     *  every document the presenter sees, visible or not, so the log and the gate do not depend on the screen. */
    private fun trackMemory(doc: FleetDoc, nowMs: Long) {
        val r = memory.onDoc(doc, nowMs)
        for (c in r.changes) Log.i(MEMORY_TAG, MemoryStrainTracker.logLine(c))
        if (r.strain && strainGate.admit(r.strainHosts, nowMs)) queueStrain()
    }

    /** Heat: log every hot/not-hot change, and on a host ENTERING hot queue the same silent `strain` clip as memory,
     *  through the same per-host gate. [doc] is the document the overlay shows (debug overrides applied). */
    private fun trackHeat(doc: FleetDoc, nowMs: Long) {
        val r = heat.onDoc(doc)
        for (c in r.changes) Log.i(TAG, HeatDetector.logLine(c))
        if (r.entered.isNotEmpty() && strainGate.admit(r.entered, nowMs)) queueStrain()
    }

    /** One silent strain clip. A pack that does not declare it is logged and skipped, never asked. */
    private fun queueStrain() {
        val pack = (scene as? SceneState.Ready)?.pack
        when {
            pack == null || !visible -> Log.i(MEMORY_TAG, "strain dropped: visible=$visible ready=${pack != null}")
            EventKind.STRAIN !in pack.events -> Log.i(MEMORY_TAG, "strain skipped: pack=${pack.id} does not declare it")
            else -> Log.i(MEMORY_TAG, "strain queued=${director.queueEvent(EventKind.STRAIN, muted = true)}")
        }
    }

    /** Debug `heat` extra (`<host>:<status>` or `<host>:clear`): overrides that host's thermals status on the next
     *  document and right now, through the same overlay and detector path as a real one. */
    override fun onDebugHeat(spec: HeatDebug.Spec) {
        if (spec.status == null) heatOverrides.remove(spec.hostId) else heatOverrides[spec.hostId] = spec.status
        val doc = rawDoc ?: return
        val shown = HeatDebug.apply(doc, heatOverrides)
        trackHeat(shown, SystemClock.elapsedRealtime())
        updateOverlay(shown, lastAnchor ?: return)
    }

    /** Drawn by the overlay for 10 s then a 1 s fade. Dropped (and logged) while the overlay is not on screen. */
    override fun showAwayDigest(d: app.inferscreen.owner.AwayDigest) {
        val o = overlay
        if (o == null || !visible || o.visibility != android.view.View.VISIBLE) {
            Log.i("Owner", "digest dropped: visible=$visible overlay=${o?.visibility == android.view.View.VISIBLE}")
            return
        }
        o.showDigest(d)
    }

    /** Detail by distance, remembered so a remounted overlay starts at the right level. */
    override fun setDetailLevel(level: app.inferscreen.owner.DetailLevel) {
        detailLevel = level
        overlay?.setDetailLevel(level)
    }

    override fun setDetailSim(forced: Boolean) {
        detailSim = forced
        overlay?.setDetailSim(forced)
    }

    override fun setShutterMuted(muted: Boolean) {
        shutterMuted = muted
        overlay?.setShutterMuted(muted)
    }

    /** Away mode: freeze the video on its frame and hold the overlay's ambient animation (alarm animation keeps going). */
    override fun setLowMotion(on: Boolean) {
        lowMotion = on
        view?.setStill(reduceMotion || on)
        overlay?.setLowMotion(on)
    }

    override fun hasAlarm(): Boolean = SceneAlarm.active(overlayDoc, veilShown)

    override fun render(result: FetchResult, anchor: AgeAnchor, forcedIntensity: Double?) {
        val v = view ?: return
        val c = ctx ?: return
        val nowMs = SystemClock.elapsedRealtime()
        val suppressSeatUp = nowMs < suppressSeatUpUntilMs
        suppressSeatUpUntilMs = 0L
        checkSceneSwitch()
        if (scene !is SceneState.Ready) {
            if (nowMs - lastSceneMs >= RETRY_MS) resolveScene()
            if (scene !is SceneState.Ready) return
        }
        val doc = (result as? FetchResult.Success)?.doc

        val signal = SceneRules.signal(doc, forcedIntensity)
        val weather = tracker.update((signal as? Signal.Known)?.intensity, nowMs)
        unknownReason = (signal as? Signal.Unknown)?.reason

        val reduce = isReduceMotion(c)
        reduceMotion = reduce
        readLocation()
        director.wantTod = SceneRules.wantedTod(System.currentTimeMillis(), TimeZone.getDefault(), location)
        director.reduceMotion = reduce
        director.setTarget(weather)
        // charge.onDoc always runs (it keeps its baseline); a document with model flips plays model_swap instead.
        if (doc != null && charge.onDoc(doc) && !suppressSeatUp) director.queueEvent(EventKind.SEAT_UP, muted = true)
        if (doc != null) trackMemory(doc, nowMs)
        rawDoc = doc
        val shown = doc?.let { HeatDebug.apply(it, heatOverrides) }
        if (shown != null) trackHeat(shown, nowMs)
        lastAnchor = anchor

        v.setSim(forcedIntensity != null)
        v.setStill(reduce || lowMotion)
        updateVeil()
        updateOverlay(shown, anchor)
        syncOverlayTod()

        if (!started) {
            started = true
            play(director.begin(), "begin")
        } else if (SceneRules.shouldRetry(v.isIdle(), v.isPreparing(), nowMs, lastFailMs, RETRY_MS)) {
            // Nothing is playing (a clip failed): try again now and then, so clips pushed
            // while the app runs are picked up.
            lastFailMs = nowMs
            play(director.advance(), "retry")
        }
        refreshAhead()
    }

    /** Every clip switch goes through here: one INFO line, then the view plays it. */
    private fun play(clip: Clip, reason: String) {
        lastFailMs = SystemClock.elapsedRealtime() // every switch restarts the retry clock
        Log.i(TAG, SceneRules.playLine(clip, reason, System.currentTimeMillis(), TimeZone.getDefault(),
            SceneRules.sunAltAt(System.currentTimeMillis(), location)))
        view?.switchTo(clip)
    }

    private fun refreshAhead() {
        val v = view ?: return
        val cur = director.current ?: return
        val next = director.nextAfterCurrent()
        v.prepareAhead(next)
        v.setCurrentLooping(cur.kind == ClipKind.LOOP && next == null)
    }

    /** Hosts whose age is Known and beyond the document's own stale threshold; an unknown or
     *  unsynced age is not "stale" (no claim either way). */
    private fun staleHosts(doc: FleetDoc?, anchor: AgeAnchor): Set<String> {
        val hosts = doc?.hosts ?: return emptySet()
        val limit = staleThresholdS(doc.pollIntervalS)
        return hosts.filter { (anchor.currentAgeS(it.ageS) as? AgeReading.Known)?.let { r -> r.ageS > limit } == true }
            .map { it.id }.toSet()
    }

    private fun updateOverlay(doc: FleetDoc?, anchor: AgeAnchor) {
        overlayDoc = doc
        overlayStale = staleHosts(doc, anchor)
        pushOverlay()
    }

    /** The overlay's time of day is the tod of the clip being played (until one is shown, the tod wanted), so the
     *  neon signs switch on with the night clips, not with the wall clock ahead of the video. */
    private fun syncOverlayTod() {
        overlay?.setTod(shownTod ?: director.wantTod)
    }

    private fun pushOverlay() {
        val o = overlay ?: return
        val pack = (scene as? SceneState.Ready)?.pack ?: return
        val m = SceneOverlayModel.build(overlayDoc, usage, pack.placement, overlayStale, slotAssignment)
        slotAssignment = m.assignment
        o.setModel(m, pack.frameW, pack.frameH)
        // The video takes the same frame size, so both crop by the same cover fit.
        view?.setFrameSize(pack.frameW, pack.frameH)
    }

    /** The weekly usage, pushed by MainActivity on every cockpit usage update and on mount. */
    override fun setUsage(usage: CockpitUsage?) {
        this.usage = usage
        pushOverlay()
    }

    private fun updateVeil() {
        val v = view ?: return
        val o = overlay
        veilShown = true
        try { updateVeilInner(v) } finally {
            o?.visibility = if (veilShown) android.view.View.GONE else android.view.View.VISIBLE
        }
    }

    private fun updateVeilInner(v: SceneVideoView) {
        val unk = unknownReason
        val p = problem
        when (val st = scene) {
            is SceneState.None -> { v.setVeil("NO SCENE PACK", st.detail); return }
            is SceneState.Bad -> { v.setVeil("BAD SCENE PACK: ${st.reason}", null); return }
            else -> {}
        }
        when {
            p != null -> v.setVeil("CLIPS MISSING: $p", unk?.let { "NO SIGNAL: $it" })
            unk != null -> v.setVeil("NO SIGNAL", unk)
            else -> { v.setVeil(null, null); veilShown = false }
        }
    }

    private fun isReduceMotion(c: Context): Boolean =
        Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    override fun setVisible(visible: Boolean) {
        this.visible = visible
        view?.setVisibleToUser(visible)
        overlay?.setActive(visible)
    }

    override fun applyTheme(theme: PanelTheme) {
        view?.setTextColors(theme.silk, theme.silkDim)
    }

    override fun unmount() {
        cancelAllRetries()
        val v = view ?: return
        v.releaseAll()
        (v.parent as? ViewGroup)?.removeView(v)
        overlay?.let { it.setActive(false); (it.parent as? ViewGroup)?.removeView(it) }
        overlay = null
        view = null
        ctx = null
    }

    private companion object {
        const val TAG = "Scene"
        /** Inert stand-in director pack until [SceneLocator] yields a real one; declares no events. */
        val NO_PACK = ScenePack(
            id = "none", title = null, frameW = 960, frameH = 480,
            tods = Tod.values().toSet(), weathers = Weather.values().toSet(), events = emptyMap(),
            clips = ClipTemplates("loop_{tod}_{weather}.mp4", "tr_{tod}_{from}_to_{to}.mp4", "ev_{kind}_{tod}_{weather}.mp4", 24, 97),
            placement = null,
        )
        const val MEMORY_TAG = "Memory"
        const val EXTRA_EVENT = "scene_event"
        const val RETRY_MS = 5_000L
        const val EVENT_RETRY_MS = 1_000L
        const val QUIET_END_WAIT_MS = 60_000L
        const val MODEL_SWAP_WAIT_MS = 30_000L
        const val SEAT_UP_SUPPRESS_MS = 1_000L
        const val SWITCH_CHECK_MS = 5_000L
        const val LOCATION_REREAD_MS = 60_000L
        var consumedIntentId = 0
    }
}
