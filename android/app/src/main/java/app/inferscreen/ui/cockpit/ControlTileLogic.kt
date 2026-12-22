package app.inferscreen.ui.cockpit

import java.util.Locale

/** Idea 27, slice F (visual fidelity port): pure tile-styling logic pulled out of
 *  [DeckSurfaceView] so tone/icon selection is unit-testable without an Android runtime --
 *  ported from `ControlSlot.tsx`'s `resolveModelTile`/`TONE_STYLE`/the `art = tone === 'loading'
 *  || tone === 'loaded' ? active : inactive` pick. View-layer only -- no behavior here, just
 *  which colours/filenames a given tone renders as.
 *
 *  🔴 Fidelity fix slice H5 (owner verdict 2026-08-29, "you got close but you didn't really make
 *  superbird"): every `mb.*` helper this object used to carry is GONE, along with the MB zone
 *  that called them. `isActiveHerald`/`isActivePcreate` encoded the defect itself -- two static
 *  verb tiles, each lighting when it NAMED the current state, so `herald:false` on a live-serving
 *  senior seat lit "HERALD OFF" emerald. `isActiveProfile` compared a flip target against the
 *  worker seat's occupant because a KDoc claimed the wire carries no `leaf` object; it does
 *  (re-verified 2026-08-30 04:34Z), and the leaf tiles moved to the MB surface with it. What
 *  remains here is `ControlSlot.tsx`'s OWN logic, which was correct all along. */
enum class TileTone { CONFIRM, ERROR, LOADING, LOADED, IDLE }

object ControlTileLogic {

    /** Fidelity fix slice H4b (defect 2): the router tile's width/height ratio, applied by
         *  [AspectTileFrame] off the tile's own measured width instead of a hardcoded dp height.
     *
     *  [ASPECT] is MEASURED, not read off the source: `getBoundingClientRect()` over CDP against the
     *  running Car Thing's real CONTROL slot at an 800x480 viewport, 2026-08-30 -- a router tile is
     *  200 x 106.7 px, ratio 1.874. (`ControlSlot.tsx`'s own comments round to ~106/1.89; the device
     *  is the authority.) This app's tile carried `android:layout_height="88dp"`, which on the
     *  960x480 panel at 195dpi (density 1.21875) is 240 x 107 px, ratio 2.24 -- and a 256-square
     *  source `centerCrop`ed into 2.24:1 keeps only the middle 1/2.24 ≈ 44% of its height. At 1.874
     *  it keeps ≈ 53%. That is the whole of defect 2: the art stopped being an image and became a
     *  stripe.
     *
     *  ⚠ Pinning the RATIO is a deliberate translation, not a half-port. The reference grid is
     *  `gridTemplateColumns: repeat(4, 1fr)` + `gridAutoRows: '1fr'` inside a `flex-1` container
     *  (`ControlSlot.tsx:712-718`), so its rows divide whatever height is left below the router
     *  status line and above the device strip -- 106.7 px is what that resolves to with three rows on
     *  their screen, not a number the reference states anywhere. We do NOT reproduce that
     *  fill-the-slot behaviour: this CONTROL surface is a ScrollView, and the row count varies with
     *  whatever button config the server sends, so there is no fixed remainder to divide. The ratio
     *  is the part of that layout which is actually invariant, so the ratio is what we carry over.
     *
     *  Deriving the height here rather than writing the resulting ~104dp into the layout keeps it
     *  correct if the grid's width ever changes (a different panel, a padded container, a column
     *  count other than four). The height is imposed as the EXACTLY spec [FrameLayout] itself
     *  measures with, so the match_parent art/scrim/border children size to the final tile, not to a
     *  pre-override one. */
    const val ROUTER_TILE_ASPECT = 1.874f

    data class ToneResult(val tone: TileTone, val tappable: Boolean)

    /** Idea 27 slice G2: `useOptimisticLoad`'s own render-time guard (`ControlSlot.tsx:379`) --
     *  optimism only fills the gap BEFORE real state has an opinion; the instant either
     *  [realLoading] or [realLoaded] is true this is false on the same render, no dependency on
     *  any cleanup effect having run yet. */
    fun isOptimisticallyLoading(buttonId: String, optimisticModelId: String?, realLoading: Boolean, realLoaded: Boolean): Boolean =
        optimisticModelId == buttonId && !realLoading && !realLoaded

    /** Ported verbatim from `ControlSlot.tsx`'s `resolveModelTile` -- same branch order, same
     *  precedence (disabled beats everything, pending/error beat loading/loaded). */
    fun resolveTone(pending: Boolean, error: Boolean, loading: Boolean, loaded: Boolean, disabled: Boolean): ToneResult = when {
        disabled -> ToneResult(TileTone.IDLE, false)
        pending -> ToneResult(TileTone.CONFIRM, true)
        error -> ToneResult(TileTone.ERROR, true)
        loading -> ToneResult(TileTone.LOADING, false)
        loaded -> ToneResult(TileTone.LOADED, false)
        else -> ToneResult(TileTone.IDLE, true)
    }

    /** `ControlSlot.tsx` ModelTile: `tone === 'loading' || tone === 'loaded' ? active : inactive`.
     *  Returns null when the caller has no filename for that slot at all -- ruling 3's first
     *  branch ("missing icon file"), the caller falls back to the text-row tile style. */
    fun iconFileFor(tone: TileTone, active: String?, inactive: String?): String? =
        if (tone == TileTone.LOADING || tone == TileTone.LOADED) active else inactive

    /** `TONE_STYLE` (`ControlSlot.tsx:253-259`), literal hex for each Tailwind class: border
     *  colour, scrim alpha (0-255, applied over stone-950 `rgba(12,10,9,a)`), and the tone's
     *  label-text colour. */
    data class ToneStyle(val borderColor: String, val scrimAlpha: Int, val labelColor: String)

    fun styleFor(tone: TileTone): ToneStyle = when (tone) {
        TileTone.CONFIRM -> ToneStyle("#FBBF24", 102, "#FDE68A") // border-amber-400 / scrimAlpha .4 / text-amber-200
        TileTone.ERROR -> ToneStyle("#EF4444", 128, "#FECACA") // border-red-500 / .5 / text-red-200
        TileTone.LOADING -> ToneStyle("#0EA5E9", 115, "#BAE6FD") // border-sky-500 / .45 / text-sky-200
        TileTone.LOADED -> ToneStyle("#10B981", 115, "#A7F3D0") // border-emerald-500 / .45 / text-emerald-200
        TileTone.IDLE -> ToneStyle("#292524", 173, "#F5F5F4") // border-stone-800 / .68 / text-stone-100
    }

    /** Finding 13 (adversarial pass 2026-08-30): `borderWidthClass` (`ControlSlot.tsx:263-265`) --
     *  `border-l`/`border-t` (1px) for IDLE, `border-l-2`/`border-t-2` (2px) for every other tone,
     *  with the reference's own note that *"width itself is a cue, not just colour"*. The port
     *  carried the tone COLOUR vocabulary across but flattened the WIDTH channel to a fixed 2dp,
     *  which is a state signal deleted -- the same category as finding 1, so it is promoted out of
     *  LOW here.
     *
     *  Kept as its own function rather than a field on [ToneStyle] because that is how the
     *  reference keeps it: a separate `borderWidthClass(tone)` sitting beside `TONE_STYLE`, not a
     *  member of it. `ToggleTile` (`:574`) inlines the identical expression against its own
     *  effective tone, which [DeckSurfaceView.bindRouterTile] already reproduces by folding
     *  `available` into `loadedForTone` -- so keying on the resolved tone covers all three kinds.
     *
     *  dp, not px: at this panel's 1.21875 density 1dp/2dp land on 1px/2px physical, the
     *  reference's own difference, where a literal 1px would be a sub-pixel hairline. Same
     *  medium-adaptation rule as the 44dp compose row. */
    fun toneStripDp(tone: TileTone): Int = if (tone == TileTone.IDLE) 1 else 2

    /** Defect 1 (adversarial pass 2026-08-30): `ActionTile` is the ONE kind that dims when it
     *  cannot be tapped -- `scrimAlpha={tappable ? style.scrimAlpha : 0.82}` (`ControlSlot.tsx:522`)
     *  and `${tappable ? style.label : 'text-stone-600'}` (`:528`). Our KILL tile, inert because
     *  `requiresLoadedModel` holds and the router is unreachable, painted near-white `#F5F5F4`
     *  over the ordinary 0.68 scrim -- indistinguishable from a tile you can press, which is the
     *  named direction's "colour is STATE" broken outright.
     *
     *  ⚠ Scoped to `action` DELIBERATELY. `ModelTile` passes `scrimAlpha={style.scrimAlpha}`
     *  unconditionally (`:394`) and colours its label `${style.label}` with no tappable branch
     *  (`:400`) -- a disabled model tile reads as inert purely through tone being forced to IDLE.
     *  `ToggleTile` computes its own alpha from `available` (`:570`) and is never disabled at all.
     *  Applying the dim treatment to all three would diverge from the reference in the other
     *  direction, so the kind is part of the question. */
    data class TileSurface(val scrimAlpha: Int, val labelColor: String)

    /** 0.82 * 255. `text-stone-600` is `#57534E`. */
    fun surfaceFor(kind: String?, tone: TileTone, tappable: Boolean): TileSurface {
        val style = styleFor(tone)
        if (kind == "action" && !tappable) return TileSurface(209, "#57534E")
        return TileSurface(style.scrimAlpha, style.labelColor)
    }

    /** Defect 3: each tile kind's own TYPE SCALE, which the port had collapsed into one.
     *
     *  `ToggleTile` (`ControlSlot.tsx:579-586`) is the odd one out and the port had it exactly
     *  backwards: the reference renders the display name SMALL and quiet (`text-[9px]
     *  tracking-widest text-stone-400`) and the STATE word large and tone-coloured
     *  (`fontSize: 13`, bold, `text-red-200` / `text-emerald-300` / `text-stone-300`). Ours put
     *  the name in the 12sp near-white line and the state in the 9sp one, so ROUTER read as big
     *  "ROUTER" over small "STOPPED" -- the identity word dominating the state word on the one
     *  tile whose entire job is reporting state.
     *
     *  `ActionTile`'s name is `text-lg` = 18px (`:528`), against `ModelTile`'s `fontSize: 12`
     *  (`:400`) -- so the reference makes an action tile's name **1.5x** a model tile's, and on
     *  this grid the action tile is KILL, the one button that runs something irreversible. The
     *  port had it at the model tile's 12, flattening that hierarchy away.
     *
     *  All four numbers here are a DIRECT px->sp mapping, which is CONTROL's established
     *  convention (12->12, 9->9, 13->13, 18->18). ⚠ The MB surface deliberately uses a different
     *  one -- it divides by this panel's 1.21875 density (`layout_mb.xml`: 30px -> 25sp) -- so
     *  CONTROL's type renders ~22% physically larger than the reference's while MB's renders at
     *  parity. Owner-visible divergence, recorded rather than reconciled (ruling 2026-08-30):
     *  CONTROL's is what slice F shipped and what the owner has already reviewed, and re-scaling
     *  a whole surface's type at the end of a fidelity pass is a bigger change than the defect.
     *
     *  A null [color] means "use whatever the tone/surface already resolved" -- only the toggle
     *  pins literal colours, because only the reference's toggle does. */
    data class LineStyle(val sizeSp: Float, val color: String?)

    data class TypeScale(val name: LineStyle, val state: LineStyle)

    fun typeScaleFor(kind: String?, tone: TileTone, available: Boolean): TypeScale {
        if (kind == "action") return TypeScale(LineStyle(18f, null), LineStyle(9f, null))
        if (kind != "toggle") return TypeScale(LineStyle(12f, null), LineStyle(9f, null))
        val stateColor = when {
            tone == TileTone.ERROR -> "#FECACA" // text-red-200
            available -> "#6EE7B7" // text-emerald-300
            else -> "#D6D3D1" // text-stone-300
        }
        return TypeScale(LineStyle(9f, "#A8A29E"), LineStyle(13f, stateColor)) // text-stone-400
    }

    /** Defect 4: `ControlSlot.tsx:372` -- `expectedModel !== undefined && roster.length > 0 &&
     *  !roster.includes(expectedModel)`.
     *
     *  🔴 Read `:363-371` before touching this. It encodes an observed 2026-08-16 hardware
     *  defect: the router renamed `reasoning-qwen36-27b-mtp` to `...qwen38...`, the renamed model
     *  loaded, and its tile "sat dark and tappable, indistinguishable from a model that simply was
     *  not running". Matching stays EXACT -- the reference's own note says a fuzzy match would
     *  light the wrong box, which is worse than lighting none. An empty roster is "no opinion"
     *  (router down, or a service too old to send `ids`), NEVER "every tile is dead". */
    fun isMissingPreset(expectedModel: String?, roster: List<String>): Boolean =
        expectedModel != null && roster.isNotEmpty() && !roster.contains(expectedModel)

    /** `ControlSlot.tsx:403-406`'s badge for that case -- a DIM one, same shape as an inert
     *  action tile's `subLabel` badge, never an `ActionPill`. */
    const val NO_PRESET = "NO PRESET"

    /** `ActionPill` (`ControlSlot.tsx:474-486`)'s two tones -- `bg-emerald-700`/`bg-red-700`,
     *  always `text-stone-50` -- plus the dim `bg-stone-800`/`text-stone-500` badge every
     *  non-pill sublabel (an inert action tile's own `subLabel`) renders as instead.
     *
     *  Defect 2: [glyph] is the reference's own `{tone === 'go' ? '▶ ' : '■ '}` (`:483`), and it
     *  is LOAD-BEARING, not decoration -- `:466-473`'s KDoc records it as the deliberate answer to
     *  the owner's complaint *"if I am seeing router stop doesn't it mean its running?"*: a plain
     *  verb stacked under a plain identity word reads as either "the state IS X" or "tap to do X"
     *  and fails at a glance, so the ACTION got a glyph and a filled-pill shape nothing else on
     *  the tile has. The port dropped both the glyph and the `uppercase`, which put us back at the
     *  exact ambiguity that change was made to kill. DIM is the badge, not the pill, so it takes
     *  the uppercase but no glyph (`:540`). */
    enum class PillTone(val backgroundColor: String, val textColor: String, val glyph: String) {
        GO("#047857", "#FAFAF9", "▶ "),
        STOP("#B91C1C", "#FAFAF9", "■ "),
        DIM("#292524", "#78716C", ""),
    }

    /** What a pill/badge actually prints: the glyph, then the label uppercased (the reference's
     *  `uppercase` class). Plain text (CONFIRM?/FAILED/LOADING and a model tile's own sub-line)
     *  has no pill and is passed through untouched -- those are already literals. */
    fun pillLabel(text: String, pill: PillTone?): String =
        if (pill == null) text else pill.glyph + text.uppercase(Locale.US)

    data class SubLabel(val text: String, val pill: PillTone?)

    /** `ActionTile` (`ControlSlot.tsx:494-548`): CONFIRM?/FAILED render as plain tone-coloured
     *  text (no pill, same as [ModelTile's own branches]); an inert tile's `subLabel` is a DIM
     *  badge; a tappable tile always gets the red `ActionPill` (`tone="stop"`, hardcoded --
     *  the reference never varies it per action). */
    fun actionSubLabel(tone: TileTone, tappable: Boolean, subLabel: String?): SubLabel = when {
        tone == TileTone.CONFIRM -> SubLabel("CONFIRM?", null)
        tone == TileTone.ERROR -> SubLabel("FAILED", null)
        !tappable -> SubLabel(subLabel ?: "", PillTone.DIM)
        else -> SubLabel(subLabel ?: "go", PillTone.STOP)
    }

    /** `ToggleTile` (`ControlSlot.tsx:554-597`)'s own second line -- pending renders plain
     *  "CONFIRM?"; otherwise an `ActionPill` whose verb/tone flips with `available`
     *  (`start`/go vs `stop`/stop). Rendered BELOW the RUNNING/STOPPED state line, never in
     *  place of it -- the reference shows both at once. */
    fun toggleSubLabel(isPending: Boolean, available: Boolean, swap: Boolean = false): SubLabel = when {
        isPending -> SubLabel("CONFIRM?", null)
        available -> SubLabel("stop", PillTone.STOP)
        // A swappable tile is not starting the lane in isolation, it is handing the 5080 over from
        // the rival lane. Same green go pill (one tap, same confirm), but the verb says which.
        swap -> SubLabel("swap", PillTone.GO)
        else -> SubLabel("start", PillTone.GO)
    }

    /** Is the source a button names currently on? `"router"` (or null) reads the router's
     *  availability; `"aux:<host>:<aux>"` asks [auxServing] whether that lane is serving. An
     *  unknown spec is off, never on: a typo must not light a tile or block one. */
    fun isSourceOn(spec: String?, routerAvailable: Boolean, auxServing: (host: String, aux: String) -> Boolean): Boolean {
        if (spec == null || spec == "router") return routerAvailable
        val parts = spec.split(":")
        if (parts.size == 3 && parts[0] == "aux") return auxServing(parts[1], parts[2])
        return false
    }

    /** A toggle is blocked when the lane it excludes is on and it is not itself on. Only toggles
     *  can be blocked: a model tile already goes inert through `requiresRouter`. */
    fun isBlocked(kind: String?, blockedOn: Boolean, selfOn: Boolean, canSwap: Boolean = false): Boolean =
        // A swappable tile is never blocked: the host helper (`lane.sh <lane>`) stops the rival lane
        // and starts this one, so "the rival is on" is the tile's normal resting state, not a wall.
        !canSwap && kind == "toggle" && blockedOn && !selfOn

    /** Is this tile offering the confirmed one-tap SWAP right now? Exactly the state
     *  [isBlocked] used to call dead: a toggle, its rival lane on, itself off, and the server
     *  telling us it has a swap command for this tile. */
    fun isSwap(kind: String?, blockedOn: Boolean, selfOn: Boolean, canSwap: Boolean): Boolean =
        kind == "toggle" && blockedOn && !selfOn && canSwap
}
