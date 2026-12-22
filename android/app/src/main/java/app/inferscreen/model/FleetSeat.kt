package app.inferscreen.model

/** `shortDisplay` is the <=12-char field meant for small tiles; `short` is the older
 *  best-effort name kept as a fallback (never parsed further -- see truncateOccupant note in
 *  car-thing's shared.ts for why: a raw basename can still contain a slash-bearing path). */
data class FleetOccupant(
    val id: String?,
    val shortDisplay: String?,
    val short: String?,
    val capabilities: List<String>,
)

data class FleetSeat(
    val id: String,
    val label: String,
    val port: Int?,
    val state: SeatState,
    val httpOk: Boolean,
    /** true only once a real completion came back; null = not gate-tested. */
    val ready: Boolean?,
    val readyGate: String?,
    val reason: String?,
    val occupant: FleetOccupant?,
    /** true = actively generating right now. null = could not be asked -- NOT idle. */
    val busy: Boolean?,
    val busySlots: Int?,
    val slots: Int?,
    val decodesPerS: Double?,
    /** The interval `decodesPerS` was measured over -- must always be shown paired with the
     *  rate it qualifies (rule 7: a rate against an unstated interval is a lie). */
    val windowS: Double?,
    val requestsProcessing: Int?,
    val requestsDeferred: Int?,
    val tasksDelta: Int?,
    val checkedAtEpoch: Long?,
    /** Per-probe staleness, as reported by the document at generation time. Combined with
     *  AgeClock at render time -- elapsed real time drives the display, never a
     *  currentTimeMillis() delta against this. */
    val ageS: Double?,
    /** Senior-seat-only: true when the occupant is a herald-class (122B+) model. A QUALIFIER on
     *  the seat's verb (SUMMON vs DISMISS), never the seat's occupancy signal -- occupancy is
     *  [state]. Reading this flag AS occupancy is the 2026-08-29 defect: `herald:false` on a
     *  senior seat that was live-serving `flashnext-uncapped` rendered the spot OFF. Owner ruling
     *  2026-08-30: "in superbird we made the models irrelevant, just that the seat was occupied."
     *  null on every seat the producer does not report it for. */
    val herald: Boolean? = null,
)

data class FleetAux(
    val id: String,
    val label: String,
    val port: Int?,
    val kind: String?,
    val state: SeatState,
    val occupant: FleetOccupant?,
    val unit: String?,
    val unitActive: String?,
    val checkedAtEpoch: Long?,
    val ageS: Double?,
)
