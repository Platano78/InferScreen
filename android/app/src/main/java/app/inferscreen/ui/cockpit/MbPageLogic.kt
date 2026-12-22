package app.inferscreen.ui.cockpit

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.AgeReading
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import app.inferscreen.ui.SeatTone

/** The MB surface's three pages. THERMALS is deliberately absent (owner ruling 08-30,
 *  de-duplication: the OVERVIEW presenters already render thermals natively and more richly);
 *  COMPOSE stays where it is, on the CONTROL surface. `PageTabs.tsx:4-10`'s own `LABEL` record. */
enum class MbPage(val label: String) { SEATS("SEATS"), LEAVES("LEAVES"), AUX("AUX") }

/**
 * Slice H2: every decision the MB surface makes that is NOT view binding -- seat ordering, the
 * leaf roster, the herald/pcreate verbs and their action ids, tile tone/art selection, and the
 * one piece of measured geometry. Pure Kotlin, no Android imports, so all of it is unit-testable
 * without a device (this project bans Robolectric; every View/touch behaviour is proven on real
 * hardware instead).
 *
 * Ported from the shipped superbird surface -- `fleet/SeatsPage.tsx`, `fleet/LeavesPage.tsx`,
 * `fleet/AuxPage.tsx` and their `fleet/shared.ts` -- not re-derived. Seat *semantics*
 * (bodyText/tone/channeling) are NOT duplicated here: they already live in
 * [app.inferscreen.ui.SeatPresenter], which this surface calls, so the MB surface and
 * the OVERVIEW presenters can never disagree about what a seat's state means.
 *
 * 🔴 The law this whole object exists to keep: `seat.herald` is a QUALIFIER on which verb the
 * senior tile shows, NEVER the occupancy signal. Occupancy is [FleetSeat.state]. Reading the flag
 * as occupancy is the 2026-08-29 defect -- `herald:false` on a senior seat live-serving
 * `flashnext-uncapped` rendered the spot OFF.
 */
object MbPageLogic {

    // ---- hosts -------------------------------------------------------------------------------

    /** `shared.ts:primaryHost` (16-19) -- chosen by ROLE, never a hardcoded host id (that would
     *  bake one deployment's host name into shipped source). Falling back to the first host keeps
     *  a single-host document working even if a producer ever omits `role`. */
    fun primaryHost(doc: FleetDoc?): FleetHost? {
        val hosts = doc?.hosts ?: return null
        return hosts.firstOrNull { it.role == "primary" } ?: hosts.firstOrNull()
    }

    /** `shared.ts:secondaryHosts` (32-36) -- every host that isn't the primary surface, in
     *  document order, rendered monitoring-only. */
    fun secondaryHosts(doc: FleetDoc?): List<FleetHost> {
        val hosts = doc?.hosts ?: return emptyList()
        val primary = primaryHost(doc)
        return hosts.filter { it !== primary }
    }

    // ---- seats -------------------------------------------------------------------------------

    /** `SeatsPage.tsx:8`. */
    private val KNOWN_SEAT_ORDER = listOf("worker", "senior")

    /** `SeatsPage.tsx:orderedSeats` (9-18) -- known seats first in that order, then anything else
     *  the contract adds (e.g. `worker2`) in document order. Law 7, additive evolution: an
     *  unrecognised seat id still renders, it just falls after the known pair instead of being
     *  dropped. That "document order" half needs a STABLE sort, which is what [sortedBy] gives. */
    fun orderedSeats(seats: List<FleetSeat>): List<FleetSeat> =
        seats.sortedBy { seat ->
            val index = KNOWN_SEAT_ORDER.indexOf(seat.id)
            if (index == -1) KNOWN_SEAT_ORDER.size else index
        }

    /** `SeatsPage.tsx:seatTone` (61-80), literal hex per Tailwind class. Fixed styling, no theme
     *  tokens -- same rule as the CONTROL surface ([ControlTileLogic.styleFor]): this surface is
     *  its own visual family, not a themed presenter. The tone BUCKET itself comes from
     *  [app.inferscreen.ui.SeatPresenter.tone]; this only says what each bucket looks
     *  like here. EMPTY is deliberately neutral grey, never red/amber -- an empty seat is often
     *  intended (a senior-only leaf can empty the worker by design). */
    data class SeatToneStyle(val borderColor: String, val bodyColor: String, val labelColor: String)

    /** The one readable "nothing here right now" grey. Tailwind's stone-500/600/700
     *  (`#78716C`, `#57534E`, `#44403C`) all sit around 3.9-4.2:1 against this panel's near-black
     *  `#0C0A09`, which is under the 4.5:1 floor for 12sp text read standing at arm's length on a
     *  960x480 wall panel. stone-400 `#8A837E` is the same hue family one step lighter and clears
     *  the bar, so every TEXT colour below that was one of those three is lifted to it. Borders
     *  are decoration at 1dp, never text, so [SeatToneStyle.borderColor] keeps its exact source
     *  hex -- this function must not touch it. */
    const val LEGIBLE_MUTED_TEXT = "#8A837E"

    /** UNREACHABLE's body text is the one tone that CHANGES register rather than merely getting
     *  lighter: "unreachable" is a dead reading, and a muted red says that where a grey only ever
     *  read as "empty". Its LABEL (the small caption under the body) stays in the muted grey above
     *  -- one accent on the tile, not two. */
    const val UNREACHABLE_BODY_TEXT = "#F87171"

    fun seatToneStyle(tone: SeatTone): SeatToneStyle = when (tone) {
        // border-emerald-400 / text-stone-50 / text-stone-500(lifted to LEGIBLE_MUTED_TEXT)
        SeatTone.NORMAL -> SeatToneStyle("#34D399", "#FAFAF9", LEGIBLE_MUTED_TEXT)
        // border-stone-700 / text-stone-500(lifted) / text-stone-600(lifted)
        SeatTone.STALE -> SeatToneStyle("#44403C", LEGIBLE_MUTED_TEXT, LEGIBLE_MUTED_TEXT)
        // border-amber-400 / text-amber-300 / text-stone-500(lifted)
        SeatTone.LOADING -> SeatToneStyle("#FBBF24", "#FCD34D", LEGIBLE_MUTED_TEXT)
        SeatTone.NEUTRAL -> SeatToneStyle("#44403C", LEGIBLE_MUTED_TEXT, LEGIBLE_MUTED_TEXT)
        // border-stone-800 / text-red-400 / text-stone-700(lifted)
        SeatTone.UNREACHABLE -> SeatToneStyle("#292524", UNREACHABLE_BODY_TEXT, LEGIBLE_MUTED_TEXT)
        SeatTone.UNKNOWN -> SeatToneStyle("#292524", LEGIBLE_MUTED_TEXT, LEGIBLE_MUTED_TEXT)
    }

    /** `SeatsPage.tsx:84`/`93-95` -- the STALE marker is UNREACHABLE-only, and deliberately so:
     *  a stale SERVING seat is already greyed by its own tone, while an unreachable seat is still
     *  showing its LAST-KNOWN occupant and must say out loud that the reading is old. Age comes
     *  through [AgeAnchor] (monotonic elapsed time since this device received the document), never
     *  a wall-clock delta. */
    fun showStaleMarker(seat: FleetSeat, anchor: AgeAnchor, staleThresholdS: Double): Boolean {
        if (seat.state != SeatState.UNREACHABLE) return false
        val age = anchor.currentAgeS(seat.ageS)
        return age is AgeReading.Known && age.ageS > staleThresholdS
    }

    // ---- herald ------------------------------------------------------------------------------

    /** `shared.ts:heraldCapable` (149-151) -- true when this host's senior seat can take a
     *  summon/dismiss verb at all. Hosts with no summon verb (every secondary host on the live
     *  document) render their seats read-only. */
    fun heraldCapable(host: FleetHost?): Boolean = host?.commands?.summon?.contains("herald") == true

    /** `shared.ts:heraldActive` (156-158) -- read straight off the senior seat's own `herald`
     *  flag, never inferred from `occupant.short` (never parsed, contract law).
     *
     *  🔴 This drives DISMISS-vs-SUMMON and NOTHING else. It is not, and must never become, the
     *  senior seat's occupancy signal -- see this object's own KDoc. */
    fun heraldActive(host: FleetHost?): Boolean =
        host?.seats?.firstOrNull { it.id == "senior" }?.herald == true

    /** `SeatsPage.tsx:129`. */
    fun heraldActionId(heraldActive: Boolean): String =
        if (heraldActive) "mb.herald.dismiss" else "mb.herald.summon"

    /** `SeatsPage.tsx:147` -- the verb line under the SILVER SURFER identity label. Unlike a leaf
     *  tile this never goes inert: herald-active is precisely the state DISMISS must fire from. */
    fun heraldVerb(heraldActive: Boolean, pending: Boolean, latched: Boolean): String = when {
        pending -> "TAP AGAIN"
        latched -> "SENT"
        heraldActive -> "DISMISS"
        else -> "SUMMON"
    }

    /** `SeatsPage.tsx:145` -- the identity label above the verb. The verb alone isn't
     *  identifiable (owner feedback on the old flat verb tiles: "what is START?"). */
    const val HERALD_IDENTITY = "SILVER SURFER"

    // ---- leaves ------------------------------------------------------------------------------

    /** `shared.ts:116`. Grouping is DEVICE-SIDE theme (fleet-state/1 carries no tier field); the
     *  roster itself always comes from `commands.flip`. */
    private val DAILY_LEAVES = listOf("chat", "prod", "pair")

    /** `shared.ts:isReadyForDuty` (117-119) -- anything outside the dailies gets the RFD badge. */
    fun isReadyForDuty(id: String): Boolean = !DAILY_LEAVES.contains(id)

    /** `shared.ts:isUncensoredLeaf` (120-122). */
    fun isUncensoredLeaf(id: String): Boolean = id == "q38h"

    /** `shared.ts:orderedFlipTargets` (129-135) -- `commands.flip` ordered dailies-first, then
     *  everything else in the order the contract gave it.
     *
     *  🔴 The roster is NEVER hardcoded (`LeavesPage.tsx:95-99`'s own rule): an unrecognised leaf
     *  still renders, and a host that offers none (`flip: []`, every non-primary host on the live
     *  document) renders monitoring-only rather than a guessed list. The seven-profile array the
     *  CONTROL surface ships is itself the divergence this replaces. */
    fun orderedFlipTargets(host: FleetHost?): List<String> {
        val flip = host?.commands?.flip ?: return emptyList()
        return DAILY_LEAVES.filter { flip.contains(it) } + flip.filter { !DAILY_LEAVES.contains(it) }
    }

    /** `shared.ts:leafDisplayName` (105-108) -- display names are THEME, wire ids are CONTRACT:
     *  the wire id is what every action POST carries; the tile shows it upper-cased. */
    fun leafDisplayName(id: String): String = when (id) {
        "pcreate" -> "P-CREATE"
        "drama" -> "DRAMA 3"
        else -> id.uppercase()
    }

    /** `LeavesPage.tsx:126`. */
    fun leafActionId(id: String): String = "mb.profile.$id"

    /** `LeavesPage.tsx:131`: `active={id === host?.leaf?.name}`.
     *
     *  🔴 Compared against `leaf.name`, NOT the worker seat's occupant. The CONTROL surface
     *  substituted the occupant on the strength of a KDoc claim that `leaf` is absent from the
     *  live wire; that claim is false and was corrected in slice H1 -- `leaf` is present on the
     *  primary host of every captured document. */
    fun isActiveLeaf(id: String, host: FleetHost?): Boolean = host?.leaf?.name == id

    /** Whether this art tile carries the text tag naming it the ACTIVE leaf.
     *
     *  Pure, and deliberately NOT the same boolean as the green border: the AUX pcreate tile
     *  passes its own `active` (pcreate-up) into [artTileStyle] and gets the green border, but
     *  it is a controller toggle, not a leaf, so it never claims to be THE active leaf. The tag
     *  is also the non-colour half of "this is the active tile" -- the border alone is a colour
     *  difference, which is not an accessible signal on its own. */
    fun showActiveTag(active: Boolean, leafTile: Boolean): Boolean = active && leafTile

    /** The tag's own text. One constant so the view and any test cannot drift apart. */
    const val ACTIVE_TAG_TEXT = "ACTIVE"

    /** `shared.ts:hostLoading` (141-144) -- true while ANY seat on the host is `loading`. LEAVES
     *  suppresses its flip controls for the WHOLE host while this holds, not just the one seat
     *  that's loading: a flip issued into a loading seat is how you get a half-up leaf. */
    fun hostLoading(host: FleetHost?): Boolean = host?.seats?.any { it.state == SeatState.LOADING } == true

    /** `LeavesPage.tsx:50` -- re-flipping to the already-active leaf is a no-op, and a flip
     *  suppressed by a loading seat is inert too. */
    fun leafTapInert(active: Boolean, loading: Boolean): Boolean = active || loading

    /** `LeavesPage.tsx:7-15`, filenames verbatim. q38/q38h have no dedicated art -- they reuse
     *  the closest existing set and are distinguished by border tone plus the RFD/UNCENSORED
     *  labels, not by unique art. An id the table doesn't know falls back to `chat`'s art, same
     *  as the reference's `LEAF_ICONS[id] ?? LEAF_ICONS.chat` (`LeavesPage.tsx:66`) -- law 7: a
     *  new leaf renders rather than blanking. */
    private val LEAF_ICONS: Map<String, Pair<String, String>> = mapOf(
        "chat" to ("icon_mb_chat_active.png" to "icon_mb_chat_inactive.png"),
        "prod" to ("icon_mb_prod_active.png" to "icon_mb_prod_inactive.png"),
        "pair" to ("icon_mb_pair_active.png" to "icon_mb_pair_inactive.png"),
        "q38" to ("icon_qwen35_active.png" to "icon_qwen35_off.png"),
        "q38h" to ("icon_qwen35_35b_active.png" to "icon_qwen35_35b_off.png"),
        // A leaf one-to-one with a model shows that model's fleet-console character everywhere
        // (plate-galactus / plate-magus); regenerate with android/tools/make_leaf_icons.py.
        "flashnext" to ("icon_mb_flashnext_active.png" to "icon_mb_flashnext_inactive.png"),
        "g31" to ("icon_mb_g31_active.png" to "icon_mb_g31_inactive.png"),
        // pcreate leaf (2026-11-23): same art pair as the AUX toggle ([pcreateIconFile]).
        "pcreate" to ("icon_mb_pcreate_active.png" to "icon_mb_pcreate_inactive.png"),
        // drama leaf (2026-12-13): Fish Drama 3 TTS. PLACEHOLDER art (programmatic mic + waveform on amber); replace the PNG pair.
        "drama" to ("icon_mb_drama_active.png" to "icon_mb_drama_inactive.png"),
        // nemochonk leaf (2026-12-18): Mistral 5 Nano on Loom, senior-solo. Art = Stardust, owner pick 2026-12-18
        // (the fleet relay plate-nemochonk.webp, batch 2026-12-18-nemochonk-plate take sdf23).
        "nemochonk" to ("icon_mb_nemochonk_active.png" to "icon_mb_nemochonk_inactive.png"),
    )

    fun leafIconFile(id: String, active: Boolean): String {
        val pair = LEAF_ICONS[id] ?: LEAF_ICONS.getValue("chat")
        return if (active) pair.first else pair.second
    }

    // ---- pcreate -----------------------------------------------------------------------------

    /** `AuxPage.tsx:26`. */
    fun pcreateActionId(up: Boolean): String = if (up) "mb.pcreate.stop" else "mb.pcreate.start"

    /** `AuxPage.tsx:56` -- ONE state-driven toggle, never the two peer PCREATE ON / PCREATE OFF
     *  tiles the CONTROL surface shipped (the same flattening defect as the herald pair). Stays
     *  actionable while active: pcreate-up is precisely the state STOP must fire from.
     *
     *  Unlike [heraldVerb], the verb is NOT replaced while armed or latched: `AuxPage.tsx:56-58`
     *  keeps STOP/START on screen and puts TAP AGAIN / SENT on their own line under it
     *  ([artTileStateText]), where `SeatsPage.tsx:147` substitutes them into the one verb line.
     *  Two different reference treatments, ported as each actually is. */
    fun pcreateVerb(up: Boolean): String = if (up) "STOP" else "START"

    /** The confirm/latch line an art tile shows under its own label -- `LeavesPage.tsx:89-90` and
     *  `AuxPage.tsx:57-58`, which are identical. Null when the tile is at rest. */
    data class ArtTileState(val text: String, val color: String)

    fun artTileStateText(pending: Boolean, latched: Boolean): ArtTileState? = when {
        pending -> ArtTileState("TAP AGAIN", "#FBBF24") // text-amber-400
        latched -> ArtTileState("SENT", "#7DD3FC") // text-sky-300
        else -> null
    }

    /** `AuxPage.tsx:49`. */
    fun pcreateIconFile(up: Boolean): String =
        if (up) "icon_mb_pcreate_active.png" else "icon_mb_pcreate_inactive.png"

    /** `AuxPage.tsx:64` -- read-only liveness for `host.aux[]`, rendered by `state` exactly as a
     *  seat tile is, never a hardcoded `up` dot. Stale wins over serving (the reference's own
     *  `stale ? 'bg-stone-600' : 'bg-emerald-400'`), which is why this takes the already-resolved
     *  [SeatTone] from [app.inferscreen.ui.SeatPresenter.auxTone] rather than the raw
     *  state. */
    fun auxDotColor(tone: SeatTone): String = when (tone) {
        SeatTone.NORMAL -> "#34D399" // bg-emerald-400
        SeatTone.STALE -> "#57534E" // bg-stone-600
        SeatTone.LOADING -> "#FBBF24" // bg-amber-400
        SeatTone.NEUTRAL, SeatTone.UNREACHABLE, SeatTone.UNKNOWN -> "#44403C" // bg-stone-700
    }

    /** `SeatsPage.tsx:164-166` -- a secondary host's one-line reading. An UNREACHABLE host says so
     *  rather than quietly showing its last-known occupant; a REACHABLE host with no seats at all
     *  (the laptop on the live document, which carries only aux units) reads "--", which is a
     *  real answer, not an error. Uppercased here because the reference's chip is CSS
     *  `uppercase` and [app.inferscreen.ui.SeatPresenter] returns the occupant name as
     *  the producer spelled it.
     *
     *  ONE WORD for this state, on every host. An expected-absent bench host (owner ruling
     *  2026-08-30) briefly said STANDBY here instead; that was reverted, because a second
     *  client-authored word for one state -- one swipe from CONTROL's own "ROUTER UNREACHABLE"
     *  -- reads worse than one word, and the colour already carries the whole ruling. The
     *  expected-absent treatment is a COLOUR everywhere, never a substituted string. */
    fun chipBodyText(reachable: Boolean, seatBodyText: String?): String = when {
        !reachable -> "UNREACHABLE"
        seatBodyText != null -> seatBodyText.uppercase()
        else -> "--"
    }

    // ---- art tiles (LEAVES + the AUX pcreate toggle) ------------------------------------------

    /** Border colour and scrim alpha for one full-bleed art tile. [scrimAlpha] is 0-255 over
     *  stone-950 (`rgba(12,10,9,a)`), same convention as [ControlTileLogic.ToneStyle]. */
    data class ArtTileStyle(val borderColor: String, val scrimAlpha: Int)

    /**
     * `LeavesPage.tsx:57-68` (border chain + `scrimAlpha`) and `AuxPage.tsx:30-39`, which are the
     * same chain -- one function rather than two near-copies. The BORDER carries status only; the
     * reference's cursor RING has no analogue here (no dial on this device, touch only), and
     * `AuxPage`'s own cursor branch is dropped for the same reason.
     *
     * [uncensored] and [loading] are always false for the pcreate tile, which is exactly what
     * collapses this to `AuxPage`'s three-branch chain.
     */
    fun artTileStyle(pending: Boolean, latched: Boolean, active: Boolean, uncensored: Boolean, loading: Boolean): ArtTileStyle {
        val border = when {
            pending -> "#FBBF24" // border-amber-400
            latched -> "#38BDF8" // border-sky-400
            active -> "#34D399" // border-emerald-400
            uncensored -> "#991B1B" // border-red-800
            else -> "#292524" // border-stone-800
        }
        val alpha = when {
            pending -> 102 // .4
            active -> 115 // .45
            loading -> 191 // .75
            else -> 173 // .68
        }
        return ArtTileStyle(border, alpha)
    }

    // ---- fire latch --------------------------------------------------------------------------

    /**
     * `useFireLatch.ts:26-32` -- feedback tier 1: the confirmed control latches to a visibly
     * committed state ("SENT") the moment the POST fires, so a press never looks ignored in the
     * gap before the next poll. A PURE derivation off the current `mb` block, exactly as the
     * reference has it: there is no timer to clear, the server catching up (a switch starting, or
     * `lastResult` naming this id) simply makes it read false again.
     *
     * [firedId] is set on the CONFIRMING tap here rather than the first one -- on this app the
     * two-step is split across two taps (POST #1 requests the token, POST #2 runs), where the
     * reference fires both from one tap inside `runTwoStep`. "SENT" still means the same thing:
     * the POST that actually runs has gone out.
     */
    fun isLatched(id: String, firedId: String?, switching: Boolean, lastResultId: String?): Boolean {
        if (firedId != id) return false
        if (switching) return false
        if (lastResultId == id) return false
        return true
    }

    // ---- geometry ----------------------------------------------------------------------------

    /**
     * 🔴 Defect 2. These two aspects are OBSERVATIONS, not arithmetic: read off the running Car
     * Thing via CDP `getBoundingClientRect()` at an 800x480 viewport, 2026-08-30.
     *
     *  - LEAVES: `gridTemplateColumns: 188px x4`, `gridTemplateRows: 169px x2`, `gap 8px`.
     *    Tile 188 x 169 -> aspect **1.112**.
     *  - SEATS: `gridTemplateColumns: 384px 384px`, `gap 8px`, 2 rows.
     *    Tile 384 x 149.5 -> aspect **2.569**.
     *
     * What shipped instead was 240 x 105, aspect 2.29. The art is a 256-square source,
     * centre-cropped: at 2.29:1 that shows the middle ~44% band, at 1.112 it shows ~90%. That band
     * is the whole defect -- the art stops being an image and becomes a stripe.
     *
     * Heights are derived from each tile's MEASURED width at layout time ([AspectTileFrame])
     * rather than written down as a dp, because the width itself falls out of the column count and
     * the panel it lands on. On this 960-wide panel, with the reference's own 8px gap carried as
     * a 4px page padding plus a 4px margin per tile side (so the run reads 8 | tile | 8 | tile |
     * ... | 8, exactly the reference's model):
     *
     *  - LEAVES: (960 - 5*8) / 4 = 230px wide -> 230 / 1.112 = **207px** tall.
     *  - SEATS:  (960 - 3*8) / 2 = 468px wide -> 468 / 2.569 = **182px** tall.
     *
     * ⚠ px, not dp, throughout the tile geometry: these are measured pixel distances on a
     * 480-tall panel, and this panel's density (195dpi, scale 1.21875) would turn a 4dp margin
     * into a 9.75px gap. Text sizes DO go through the density -- see `layout_mb.xml`.
     */
    const val LEAF_TILE_ASPECT = 1.112f

    /** See [LEAF_TILE_ASPECT] for provenance. `SeatsPage.tsx:214` sizes this grid with `flex-1`,
     *  so 149.5px is what the reference's own remaining height resolved to rather than a number
     *  it states -- the RATIO is the invariant, which is why it is what we carry over.
     *  [AspectTileFrame] additionally clamps to the height the row actually has, so a panel with
     *  a smaller remainder shrinks the tiles instead of clipping the secondary-host chips off the
     *  bottom of the page. */
    const val SEAT_TILE_ASPECT = 2.569f

    /** `AuxPage.tsx:45`'s literal `height: 110`. Both panels are 480 physical pixels tall, so the
     *  reference's CSS pixel is this panel's pixel for a vertical measure -- carried across as-is
     *  rather than through a density conversion that would only distort it. The AUX tile is the
     *  one tile with no aspect: it is full width by a stated height, so [AspectTileFrame]'s
     *  override is switched off for it. */
    const val PCREATE_TILE_HEIGHT_PX = 110

    /** The height [AspectTileFrame] actually imposes: the measured-aspect height, capped at the
     *  height the row has to give ([availableHeightPx]; pass a negative value for an unbounded
     *  measure). The aspect is a CEILING, not a floor -- on a panel whose remainder is short, the
     *  tile shrinks rather than overhanging the page and getting its bottom border clipped, or
     *  pushing the secondary-host chip row off the SEATS page entirely.
     *
     *  Pulled out of `onMeasure` so the achieved aspect on this panel's real vertical budget is a
     *  number a test can assert, rather than something only a device can tell you. */
    /** The SEATS page's empty-state word. Three DISTINCT facts were being collapsed into one
     *  "NO FLEET DATA", and the first two are the ones that flash on every swipe: no poll has
     *  answered yet (LOADING) and a poll FAILED (check the hub). Only the third -- a document
     *  that arrived and simply carries no host -- is the old text, and its caller decides that
     *  separately by passing [lastPollFailed] = false against a non-null document.
     *
     *  Plain ASCII hyphen only, per the panel's copy rules. */
    fun emptyStateText(everPolled: Boolean, lastPollFailed: Boolean): String = when {
        !everPolled -> "LOADING"
        lastPollFailed -> "NO FLEET DATA - CHECK THE HUB"
        else -> "NO FLEET DATA"
    }

    fun clampedTileHeight(widthPx: Int, aspect: Float, availableHeightPx: Int): Int {
        val target = tileHeightForWidth(widthPx, aspect)
        if (target <= 0) return 0
        return if (availableHeightPx < 0) target else minOf(target, availableHeightPx)
    }

    /** Height for a tile of [widthPx] at [aspect] (width/height). ROUNDED, not truncated -- both
     *  aspects are measured to three decimals and truncating throws most of that precision away
     *  for free (230 / 1.112 is 206.8, which is a 207px tile, not a 206px one). A zero or negative
     *  width happens on the first measure pass of a weighted row and must produce zero, never a
     *  crash or a negative height; a zero [aspect] is the AUX tile's disabled override. */
    fun tileHeightForWidth(widthPx: Int, aspect: Float): Int {
        if (widthPx <= 0 || aspect <= 0f) return 0
        return kotlin.math.round(widthPx / aspect).toInt()
    }
}
