package app.inferscreen.ui.cockpit

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import app.inferscreen.net.cockpit.DeviceInfoProtocol
import app.inferscreen.ui.SeatPresenter
import app.inferscreen.ui.SeatTone
import app.inferscreen.ui.board.RateScale
import java.util.Locale

/**
 * Everything the DECK page decides that is not view binding: the ON AIR band's cells (one per seat
 * plus the rig), the flipping text, the tab list, and the one arm wording. Pure Kotlin so every
 * state of every cell has a JVM test.
 *
 * The honesty rule this object exists to keep: a cell never shows a number the app does not have.
 * Anything it cannot read (a failed poll, a stale document, a stale or unreachable seat, a missing
 * router block) is "?" on a [CellTone.UNKNOWN] cell, which the view hatches, and is never drawn as
 * EMPTY or as a zero. The decode bar uses the same per-seat session scale as the board
 * ([RateScale]), so no fixed "full" rate is invented. There is no percent, no fit estimate and no
 * time estimate here: the flipping text is ELAPSED time only.
 *
 * Seat semantics are not re-derived: [SeatPresenter] and [MbPageLogic] (seat order, primary and
 * secondary hosts) are called, so the band, the OVERVIEW presenters and the old pages cannot
 * disagree about what a seat's state means.
 */
object DeckLogic {

    /** The deck's machine tabs. COMPOSE stays reachable here because the owner has not ruled on it. */
    enum class DeckTab(val label: String) {
        GPU_HOST("GPU-HOST"),
        RIG("RIG"),
        COMPOSE("COMPOSE"),
    }

    /** What colour family a band cell wears. UNKNOWN is the hatched one. DOWN is a quiet grey, not
     *  an alarm: the 5080 is a gaming rig that is often off (owner ruling 2026-08-30). */
    enum class CellTone { ON_AIR, LOADING, EMPTY, DOWN, UNKNOWN }

    /** What the last `/deviceinfo/state` poll did: never answered yet, answered, or failed. */
    enum class Feed { NEVER, OK, FAILED }

    /** One ON AIR cell. [title] is the large line. [flipText] replaces the rate and busy lines
     *  while a flip is running. [rateSegments] is 0..[app.inferscreen.ui.board.BoardModel.RATE_SEGMENTS]. */
    data class BandCell(
        val key: String,
        val label: String,
        val title: String,
        val stateWord: String,
        val tone: CellTone,
        val flipText: String?,
        val rateText: String?,
        val rateSegments: Int?,
        val busyText: String?,
    ) {
        val hatched: Boolean get() = tone == CellTone.UNKNOWN
    }

    /** `ACTIVE` on the old LEAVES grid; the deck says what it means. */
    const val ON_AIR_TAG = "ON AIR"

    /** The one arm word, on every tab. Two confirm mechanisms sit underneath (the server token for
     *  `mb.*`, the local two-tap for router tiles) and both now read the same. */
    const val TAP_AGAIN = "TAP AGAIN"

    private const val ROUTER_SEAT_ID = "router"

    fun bandCells(
        fleet: FleetDoc?,
        router: DeviceInfoProtocol.RouterState?,
        switching: DeviceInfoProtocol.MbSwitching?,
        feed: Feed,
        anchor: AgeAnchor,
        staleThreshold: Double,
        scale: RateScale,
    ): List<BandCell> {
        val unknownWord: String? = when {
            feed == Feed.FAILED -> "NO FEED"
            fleet?.stale != null -> "FEED STALE"
            else -> null
        }
        if (fleet == null || fleet.hosts == null) {
            val word = when (feed) {
                Feed.NEVER -> "WAITING"
                Feed.FAILED -> "NO FEED"
                Feed.OK -> "NO FLEET DATA"
            }
            val cells = mutableListOf(unknown("fleet", "FLEET", word))
            if (feed == Feed.OK && router != null) cells += rigCell(router, null, null, anchor, staleThreshold, scale)
            return cells
        }

        val primary = MbPageLogic.primaryHost(fleet)
        val secondary = MbPageLogic.secondaryHosts(fleet)
        val mbSeats = MbPageLogic.orderedSeats(primary?.seats.orEmpty())
        val mbCells = mbSeats.map { seatCell(primary!!, it, unknownWord, anchor, staleThreshold, scale) }
        val rigSeat = secondary.firstNotNullOfOrNull { host -> host.seats.firstOrNull { it.id == ROUTER_SEAT_ID } }
        val rig = rigCell(router, rigSeat, unknownWord, anchor, staleThreshold, scale)
        // The router host's own seat is folded into the RIG cell above, so it must not appear twice.
        val others = secondary.flatMap { host ->
            host.seats.filter { it.id != ROUTER_SEAT_ID }.map { seatCell(host, it, unknownWord, anchor, staleThreshold, scale) }
        }

        val flipped = if (switching != null && unknownWord == null) applyFlip(mbCells, switching) else mbCells
        return flipped + rig + others
    }

    /** The flip text goes on every loading the GPU host seat; when none is loading yet (the switch
     *  has just been accepted) it goes on the band's left end, the first the GPU host cell. */
    private fun applyFlip(mbCells: List<BandCell>, switching: DeviceInfoProtocol.MbSwitching): List<BandCell> {
        if (mbCells.isEmpty()) return mbCells
        val text = flipText(switching)
        val loading = mbCells.indices.filter { mbCells[it].tone == CellTone.LOADING }
        val targets = if (loading.isEmpty()) listOf(0) else loading
        return mbCells.mapIndexed { i, cell -> if (i in targets) cell.copy(flipText = text) else cell }
    }

    private fun unknown(key: String, label: String, word: String) =
        BandCell(key, label, "?", word, CellTone.UNKNOWN, null, null, null, null)

    private fun seatCell(
        host: FleetHost,
        seat: FleetSeat,
        unknownWord: String?,
        anchor: AgeAnchor,
        staleThreshold: Double,
        scale: RateScale,
    ): BandCell {
        val key = "${host.id}:${seat.id}"
        val label = "${host.label.uppercase(Locale.US)} ${seat.label}"
        if (unknownWord != null) return unknown(key, label, unknownWord)
        val tone = SeatPresenter.tone(seat, anchor, staleThreshold)
        return when {
            seat.state == SeatState.UNREACHABLE -> unknown(key, label, "UNREACHABLE")
            seat.state == SeatState.UNKNOWN -> unknown(key, label, "UNKNOWN")
            tone == SeatTone.STALE -> unknown(key, label, "STALE")
            seat.state == SeatState.EMPTY -> BandCell(key, label, "EMPTY", "FREE", CellTone.EMPTY, null, null, null, null)
            seat.state == SeatState.LOADING ->
                BandCell(key, label, SeatPresenter.bodyText(seat).uppercase(Locale.US), "LOADING", CellTone.LOADING, null, null, null, null)
            else -> {
                val rate = rateReading(key, seat, scale)
                BandCell(
                    key, label, SeatPresenter.bodyText(seat).uppercase(Locale.US), "SERVING", CellTone.ON_AIR,
                    null, rate?.first, rate?.second, busyText(seat),
                )
            }
        }
    }

    private fun rigCell(
        router: DeviceInfoProtocol.RouterState?,
        rigSeat: FleetSeat?,
        unknownWord: String?,
        anchor: AgeAnchor,
        staleThreshold: Double,
        scale: RateScale,
    ): BandCell {
        val label = "RIG"
        if (unknownWord != null) return unknown("rig", label, unknownWord)
        if (router == null) return unknown("rig", label, "NO DATA")
        if (!router.available) return BandCell("rig", label, "UNREACHABLE", "NO ANSWER", CellTone.DOWN, null, null, null, null)
        val loading = router.loading
        val loaded = router.loaded
        return when {
            loading != null ->
                BandCell("rig", label, "LOADING ${modelName(loading)}", "LOADING", CellTone.LOADING, null, null, null, null)
            loaded != null -> {
                // The rig's own host seat, when the fleet document carries one, supplies the rate and
                // the slots; the router block alone has neither. A stale or non-serving reading adds nothing.
                val usable = rigSeat != null && rigSeat.state == SeatState.SERVING &&
                    SeatPresenter.tone(rigSeat, anchor, staleThreshold) != SeatTone.STALE
                val rate = if (usable) rateReading("rig", rigSeat!!, scale) else null
                BandCell(
                    "rig", label, modelName(loaded), "SERVING", CellTone.ON_AIR, null,
                    rate?.first, rate?.second, if (usable) busyText(rigSeat!!) else null,
                )
            }
            else -> BandCell("rig", label, "NO MODEL", "ROUTER UP", CellTone.EMPTY, null, null, null, null)
        }
    }

    private fun modelName(raw: String): String = SeatPresenter.truncateOccupant(raw).uppercase(Locale.US)

    /** "NN dec/s" plus the bar segments, or null when the seat has no rate (never a zero). */
    private fun rateReading(key: String, seat: FleetSeat, scale: RateScale): Pair<String, Int>? {
        val rate = seat.decodesPerS
        val fill = scale.fill(key, rate) ?: return null
        return "${Math.round(rate!!)} dec/s" to fill
    }

    /** "N/M busy" when the slot counts are known, "busy ?" when the seat could not be asked
     *  (`busy: null` is NOT idle, rule 2), otherwise nothing. */
    private fun busyText(seat: FleetSeat): String? {
        val busy = seat.busySlots
        val slots = seat.slots
        if (busy != null && slots != null) return "$busy/$slots busy"
        return if (SeatPresenter.busyUnknown(seat)) "busy ?" else null
    }

    /** `m:ss` of ELAPSED time. Unknown is a placeholder, never `0:00`. */
    fun elapsedText(ms: Long?): String {
        if (ms == null) return "?:??"
        val totalS = (ms.coerceAtLeast(0L)) / 1000
        return String.format(Locale.US, "%d:%02d", totalS / 60, totalS % 60)
    }

    /** "FLIPPING PROD 0:42". Elapsed time, not a percentage: `budgetMs` is not a progress measure. */
    fun flipText(switching: DeviceInfoProtocol.MbSwitching): String {
        val target = (switching.target ?: switching.id?.substringAfterLast('.'))?.takeIf { it.isNotBlank() }
        return "FLIPPING ${target?.uppercase(Locale.US) ?: "?"} ${elapsedText(switching.elapsedMs)}"
    }

    /** The label of a compact tab-row control (SUMMON, DISMISS, P-CREATE START/STOP). Blocked wins
     *  over armed and latched: a voice-live control must read as refused, not as a pending confirm
     *  it can no longer honour. */
    fun compactLabel(base: String, pending: Boolean, latched: Boolean, blocked: Boolean): String = when {
        blocked -> MbFlipGuard.REFUSAL_REASON
        pending -> TAP_AGAIN
        latched -> "SENT"
        else -> base
    }

    /** The old router tiles and compose verbs armed as "CONFIRM?"; the deck says [TAP_AGAIN]
     *  everywhere. Applied to text the frozen [ControlTileLogic] produces. */
    fun armWording(text: String): String = if (text == "CONFIRM?") TAP_AGAIN else text

    /** `inSampleSize` for decoding a [srcPx] icon into a tile about [targetPx] wide: the largest
     *  power of two that keeps the decoded bitmap at least tile size (so it is never upscaled) and
     *  therefore under twice it. Degenerate sizes decode whole. A 256 px source in a 230 px tile is
     *  decoded whole; the same source in a 14 dp status mark is decoded at an eighth. */
    fun iconSampleSize(srcPx: Int, targetPx: Int): Int {
        if (srcPx <= 0 || targetPx <= 0) return 1
        var sample = 1
        while (srcPx / (sample * 2) >= targetPx) sample *= 2
        return sample
    }
}
