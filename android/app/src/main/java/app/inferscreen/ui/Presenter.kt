package app.inferscreen.ui

import android.view.ViewGroup
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.FleetHost
import app.inferscreen.net.FetchResult

/** The seam every fleet-encoding presenter (Classic, Patchbay, Scene) plugs into. Modeled on how DashboardRenderer already behaved --
 *  stateless per `render` call, one presenter mounted at a time, a separate `applyTheme` path
 *  so a theme switch recolours in place by construction rather than rebuilding the view tree
 *  (unverified by an instantiated-View test -- see DashboardRenderer.applyTheme's note).
 *
 *  `mount` returns Unit, not the mounted root View: a presenter's view tree is private, and
 *  since the voice port there is no longer any seam through it. Voice used to be a footer band
 *  each presenter hosted, reached via a `pttAnchor()` on this interface; it is now its own
 *  surface in the swipe cycle
 *  ([app.inferscreen.ui.voice.VoiceSurfaceView]) and no presenter carries any part
 *  of it. */
interface Presenter {
    fun mount(container: ViewGroup, theme: PanelTheme)
    fun render(result: FetchResult, anchor: AgeAnchor, forcedIntensity: Double?)
    fun applyTheme(theme: PanelTheme)

    fun unmount()

    /** Slice 4 (walk-up detail + camera presence, R1): presence/detail is a PRESENTER
     *  CAPABILITY, never a `when (kind)` check -- a rule listing what to hide silently fails
     *  open the moment a fourth presenter arrives; opting IN is safe by construction. Default
     *  implementations mean the other three presenters need no edit; only PatchbayPresenter
     *  overrides these today. */
    fun supportsWalkUpDetail(): Boolean = false

    /** Show a full-panel detail view for [host]. No-op unless [supportsWalkUpDetail] is true. */
    fun showDetail(host: FleetHost) {}

    /** Dismiss the detail view back to overview. No-op unless [supportsWalkUpDetail] is true. */
    fun hideDetail() {}

    fun isDetailShowing(): Boolean = false

    /** R6: driven by real adapter open/closed state, never by "presence is enabled" -- the
     *  default no-op means a presenter with no camera-in-use indicator of its own is simply
     *  never told about it. */
    fun setCameraIndicator(active: Boolean) {}

    /** Idea 27, slice I: sessions needing a human right now
     *  ([app.inferscreen.ui.cockpit.sessionsAttentionCount]), pushed on every cockpit
     *  snapshot regardless of which surface is currently showing -- same "always current" rule
     *  [app.inferscreen.ui.cockpit.CockpitSurfaceView.showSessions] already follows,
     *  so a presenter's own attention chip is correct the instant it becomes visible rather than
     *  catching up a tick later. A presenter capability like [supportsWalkUpDetail]: default
     *  no-op, only [PatchbayPresenter] (the always-on OVERVIEW surface) renders anything for it
     *  today. */
    fun setSessionAttention(count: Int) {}

    /** Idea 27, slice I: wires a callback a presenter's own attention chip can invoke to ask
     *  MainActivity for the COCKPIT surface, without the presenter reaching into
     *  [app.inferscreen.ui.arbiter.SurfaceArbiter] itself -- same seam shape as
     *  [setCameraIndicator]'s data-in setter, just carrying a callback instead of a value.
     *  Default no-op; only [PatchbayPresenter] calls it today. */
    fun setOnAttentionChipTapped(onTapped: () -> Unit) {}

    /** True only while this presenter's surface (OVERVIEW) is actually on screen and the
     *  activity is started. A presenter that decodes video pauses it when false, so a 1 GB
     *  device never decodes frames nobody sees. Default no-op: the other presenters ignore it. */
    fun setVisible(visible: Boolean) {}

    /** Scene overlays: the latest cockpit usage (null = none yet), pushed from MainActivity on
     *  every usage update and again on mount, like [setSessionAttention]. Default no-op; only the
     *  scene presenter (the moon's eclipse) reads it. */
    fun setUsage(usage: app.inferscreen.net.cockpit.CockpitUsage?) {}

    /** Debug-only: the adb DEBUG broadcast's `event` (roar|charge|breath, or seat_up|job_done). Default no-op; a
     *  presenter with scene events queues it, the rest ignore it. */
    fun onDebugEvent(name: String) {}

    /** Debug-only: the adb DEBUG broadcast's `heat` override. Default no-op; only the scene presenter reads it. */
    fun onDebugHeat(spec: app.inferscreen.ui.HeatDebug.Spec) {}

    /** The owner sat down at the panel after being away (BLE presence, never fleet state).
     *  [muted] is MainActivity's decision (quiet window or closed shutter or unknown shutter);
     *  a presenter that reacts plays its clip video-only when true. Default no-op. */
    fun onOwnerArrival(muted: Boolean) {}

    /** A session finished a turn (`job_done`, already rate-gated by MainActivity). Silent. Default no-op;
     *  only the scene presenter plays the clip. */
    fun onJobDone() {}

    /** The weekday quiet window just ended (17:30). [muted] is MainActivity's decision (owner not NEAR, shutter
     *  closed or unknown, or the panel in away mode). Default no-op; only the scene presenter plays the clip. */
    fun onQuietEnd(muted: Boolean) {}

    /** A seat changed the model it serves (one call per document that has flips, before that document's [render]).
     *  The presenter draws the board flip at once and holds back this document's seat_up clip. Default no-op; only
     *  the scene presenter draws signs. */
    fun onModelFlips(flips: List<ModelFlip>) {}

    /** The model_swap clip for the flips just reported, once. [muted] is MainActivity's decision (quiet window, owner
     *  not NEAR, away mode or shutter closed). Default no-op; only the scene presenter plays the clip. */
    fun onModelSwap(muted: Boolean) {}

    /** What the fleet did while the owner was away, shown right after [onOwnerArrival] (silent, so it
     *  shows regardless of mute). Default no-op; only the scene presenter draws it. */
    fun showAwayDigest(d: app.inferscreen.owner.AwayDigest) {}

    /** Detail by distance: AMBIENT while the owner is away (no sign text, a DOWN host keeps its red word), FULL
     *  otherwise. MainActivity pushes it only when the level changes (and again on mount). Default no-op;
     *  only the scene presenter reads it. */
    fun setDetailLevel(level: app.inferscreen.owner.DetailLevel) {}

    /** Debug: true while the level is forced (`--es detail ambient|full`), so the scene wears a small SIM badge. */
    fun setDetailSim(forced: Boolean) {}

    /** Away mode: the scene holds ambient motion still (video frozen on its frame, birds, steam; alarm animation keeps
     *  moving). MainActivity pushes it only on change (and again on mount). Default no-op. */
    fun setLowMotion(on: Boolean) {}

    /** Shutter = do not disturb: true while the last known shutter state is CLOSED, so the scene wears a small muted-speaker
     *  badge (silence is never unexplained). Default no-op; only the scene presenter draws it. */
    fun setShutterMuted(muted: Boolean) {}

    /** The latest cockpit sessions snapshot (null = none yet, or the link was reset), pushed from MainActivity
     *  beside [setSessionAttention]. Default no-op; only the board presenter counts and names sessions from it. */
    fun setSessions(snapshot: app.inferscreen.net.cockpit.CockpitSnapshot?) {}

    /** False when agents are not set up at all (no cockpit URL, or the public build), so there is nothing to know:
     *  a presenter that draws sessions or usage draws none of it. Different from `setSessions(null)`, which means
     *  "should know, do not" and is rightly drawn as unknown. Default true and a no-op; only the board reads it. */
    fun setAgentsAvailable(available: Boolean) {}

    /** True while something on the scene is an alarm (a DOWN host, a memory pool at crit, the NO SIGNAL veil): away mode
     *  restores full brightness. Polled by MainActivity; default false. */
    fun hasAlarm(): Boolean = false
}

/** Which shipped [Presenter] is selected -- persisted by ConfigStore. ConfigStore's default stays
 *  CLASSIC -- switching the wall panel's default is a decision for the owner, not something a
 *  presenter slice makes unilaterally. A stored name this build no longer knows (the retired
 *  looks) parses to null and the panel comes up on CLASSIC. */
enum class PresenterKind { CLASSIC, PATCHBAY, SCENE, BOARD;

    companion object {
        /** The stored/typed name as a kind, or null when this build does not know it. */
        fun parse(raw: String): PresenterKind? = runCatching { valueOf(raw) }.getOrNull()
    }
}

fun createPresenter(kind: PresenterKind): Presenter = when (kind) {
    PresenterKind.CLASSIC -> ClassicPresenter()
    PresenterKind.PATCHBAY -> PatchbayPresenter()
    PresenterKind.SCENE -> ScenePresenter()
    PresenterKind.BOARD -> app.inferscreen.ui.board.BoardPresenter()
}
