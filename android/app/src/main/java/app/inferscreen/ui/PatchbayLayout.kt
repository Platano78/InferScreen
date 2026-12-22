package app.inferscreen.ui

import app.inferscreen.model.FleetHost

/** How much vertical space a host strip earns in [PatchbayPresenter] -- weighted by what the
 *  host actually holds (seats + aux), never equal columns (design doc: "the GPU host's seven
 *  jacks earn flex:2.1 against the laptop's two at flex:1" -- the whole point of the redesign,
 *  computed from the document, not hardcoded per host). [WEIGHT_PER_JACK] is derived from that
 *  one calibration point in the mockup, not an independently chosen constant: 7 jacks * 0.3 =
 *  2.1 exactly; 2 jacks * 0.3 = 0.6, floored to the [MIN_WEIGHT] every host gets regardless of
 *  how little it holds (a strip must never collapse to zero height, and an empty host still
 *  needs to be readable). Framework-free so the weighting itself, not a rendered pixel count,
 *  is what's unit tested. */
object StripWeights {
    private const val WEIGHT_PER_JACK = 0.3f
    private const val MIN_WEIGHT = 1f

    fun jackCount(host: FleetHost): Int = host.seats.size + host.aux.size

    fun weightFor(host: FleetHost): Float = (jackCount(host) * WEIGHT_PER_JACK).coerceAtLeast(MIN_WEIGHT)

    fun weights(hosts: List<FleetHost>): List<Float> = hosts.map(::weightFor)
}

/** The physical jack shapes the design doc names -- "serving = plugged... empty = a bare
 *  well, unlit... unreachable = a severed cord" -- plus the ALARM/QUIET split [SeatSemantics]
 *  requires: a severed cord can mean "one seat not answering" (everyday, non-alarm) or "this
 *  whole host is down" (a fault someone must repair), and those must render differently or the
 *  panel lies about which one it is. Mapped FROM [SemanticClass], never straight from
 *  [SeatTone]/[app.inferscreen.model.SeatState] -- see SeatSemantics' class doc for
 *  why classification lives in exactly one place. */
enum class JackVisual { PLUG, PLUG_MUTED, EMPTY, DEAD_QUIET, DEAD_ALARM, UNLIT }

/** The ring's physical FORM, split out of [JackView] so it is observable from a pure-JVM test --
 *  the only part of the UNLIT/EMPTY distinction that a theme cannot move.
 *
 *  Measured defect (2026-08-30): separating UNLIT from EMPTY by colour alone FAILS this project's
 *  own CIE76 dE >= 6.0 floor (PanelThemeContrastTest) on two of the four themes --
 *  edge vs inert is dE 9.6 ORIGINAL / 3.9 BANTAM / 7.5 BLUEPRINT / 4.1 DAYLIGHT. On Bantam and
 *  Daylight an expected-absent seat and a DELIBERATE_EMPTY one were perceptually the same colour,
 *  which is exactly what [SeatSemantics.isDeliberateEmpty]'s honesty rule forbids, and exactly the
 *  failure PanelTheme's class doc already records from an earlier pass. Colour cannot carry this
 *  distinction, because a theme is free to move `edge` and `inert` for its own reasons -- so the
 *  distinction is carried by SHAPE, which is theme-proof by construction. Same reasoning
 *  [JackView] already applies one step down, to UNLIT vs DEAD_QUIET (the severed slash). */
enum class RingForm { SOLID, DASHED }

/** A solid ring is a real jack you could patch into; a dashed one is a jack on a panel that is
 *  powered down. UNLIT is the only dashed visual. */
fun ringFormFor(visual: JackVisual): RingForm =
    if (visual == JackVisual.UNLIT) RingForm.DASHED else RingForm.SOLID

/** Which jacks earn a halo. Split out of [JackView] for the same reason [ringFormFor] was --
 *  it is the one part of the material pass that carries MEANING rather than depth, so it must
 *  be observable from a pure-JVM test rather than only at the wall.
 *
 *  [JackVisual.PLUG] alone, and the exclusions are the point:
 *   - [JackVisual.PLUG_MUTED] is a STALE seat -- still physically plugged, but the reading is
 *     old. A halo reads as "actively carrying signal", so lighting one here would say the seat
 *     is live when the whole reason it is muted is that we do not know that. It keeps the plug
 *     body and loses the glow: the same "the tile that went stale greys" rule
 *     [jackVisualFor] already applies one level up.
 *   - [JackVisual.DEAD_QUIET]/[JackVisual.DEAD_ALARM]/[JackVisual.UNLIT]/[JackVisual.EMPTY]
 *     carry no signal at all, and the mockup gives none of them a `box-shadow` either.
 *  Reference: only `.jk.plug .hole` and `.outjack` have a glow in
 *  the unpublished panel mockup. */
fun glowsFor(visual: JackVisual): Boolean = visual == JackVisual.PLUG

/** STALE maps to [JackVisual.PLUG_MUTED], not a fourth physical shape: the seat is still
 *  physically plugged ([app.inferscreen.model.SeatState.SERVING]), only the READING
 *  is old -- "staleness greys the individual tile that went stale" (design doc), realised here
 *  as a muted, non-animated cord rather than a new jack shape the mockup never draws.
 *  QUIET_FAULT (UNREACHABLE/UNKNOWN merged -- see SeatSemantics) maps to [JackVisual.DEAD_QUIET]:
 *  a severed cord, so the fault is still visible from the doorway, but coloured non-alarm
 *  ([PanelTheme.inert]/[PanelTheme.inertBody]) -- one seat not answering is not an emergency.
 *  It only becomes [JackVisual.DEAD_ALARM] (oxide/oxideLit) once [SeatSemantics.escalate] has
 *  turned it into [SemanticClass.ALARM], which only happens when the seat's own HOST is
 *  unreachable.
 *  [SemanticClass.EXPECTED_ABSENT] -- a bench host, whose absence is the expected state -- maps
 *  to [JackVisual.UNLIT]: the owner's own words for it are that it isn't broken, it's just not
 *  patched in, so it keeps the well and drops the severed cord entirely rather than drawing a
 *  quieter cut. It is NOT [JackVisual.EMPTY]: SeatSemantics.isDeliberateEmpty's honesty rule
 *  holds here too -- a host we cannot reach must never look like a seat left empty on purpose. */
fun jackVisualFor(seatClass: SemanticClass): JackVisual = when (seatClass) {
    SemanticClass.NORMAL, SemanticClass.LOADING -> JackVisual.PLUG
    SemanticClass.STALE -> JackVisual.PLUG_MUTED
    SemanticClass.DELIBERATE_EMPTY -> JackVisual.EMPTY
    SemanticClass.QUIET_FAULT -> JackVisual.DEAD_QUIET
    SemanticClass.ALARM -> JackVisual.DEAD_ALARM
    SemanticClass.EXPECTED_ABSENT -> JackVisual.UNLIT
}
