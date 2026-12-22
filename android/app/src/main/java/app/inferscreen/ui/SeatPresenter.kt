package app.inferscreen.ui

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.AgeReading
import app.inferscreen.model.FleetAux
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState

/** Multiplier measured 2026-08-28 against the live relay (240 samples, 4 hosts, poll=8s): host
 *  ages topped out at exactly 4x the poll interval in normal operation, so 4x is the first
 *  threshold at which zero normal readings flag. The old hardcoded STALE_S = 15.0 (car-thing's
 *  constant, ported verbatim for a producer with a different cadence) flagged 52.5% of readings
 *  as stale on this producer's actual 8s cadence. */
const val STALE_CYCLES = 4.0

/** Fallback threshold, only reachable from a malformed document (`pollIntervalS` non-positive,
 *  NaN, or infinite) -- the previous shipped constant, kept so a bad document doesn't make every
 *  tile simultaneously stale (nor never stale). */
const val STALE_FALLBACK_S = 15.0

/** Derives the per-probe staleness threshold from the document's own poll cadence -- see
 *  FleetDoc.pollIntervalS's doc: callers must read the reported cadence and never hardcode a
 *  poll interval. Grey the individual tile that went stale, never the whole page (law 5). */
fun staleThresholdS(pollIntervalS: Double): Double =
    if (pollIntervalS.isFinite() && pollIntervalS > 0.0) pollIntervalS * STALE_CYCLES else STALE_FALLBACK_S

/** Visual tone bucket for a seat tile -- framework-free so it's unit testable; MainActivity maps
 *  each value to a colour resource. Mirrors car-thing SeatsPage.tsx's seatTone, ported to Kotlin
 *  rather than re-derived: EMPTY is deliberately its own NEUTRAL tone, never styled as a fault
 *  (a seat can be empty by design). */
enum class SeatTone { NORMAL, STALE, LOADING, NEUTRAL, UNREACHABLE, UNKNOWN }

object SeatPresenter {

    /** The five-way switch every seat tile renders its body text from. An unrecognised
     *  (UNKNOWN) state renders "--", never crashes (law 7). */
    fun bodyText(seat: FleetSeat): String = when (seat.state) {
        SeatState.SERVING -> truncateOccupant(seat.occupant?.shortDisplay ?: seat.occupant?.short)
        SeatState.LOADING -> "LOADING"
        SeatState.EMPTY -> "SEAT EMPTY"
        SeatState.UNREACHABLE ->
            (seat.occupant?.shortDisplay ?: seat.occupant?.short)?.let(::truncateOccupant) ?: "--"
        SeatState.UNKNOWN -> "--"
    }

    fun tone(seat: FleetSeat, anchor: AgeAnchor, staleThresholdS: Double): SeatTone {
        val stale = (anchor.currentAgeS(seat.ageS) as? AgeReading.Known)?.ageS?.let { it > staleThresholdS } ?: false
        return when (seat.state) {
            SeatState.SERVING -> if (stale) SeatTone.STALE else SeatTone.NORMAL
            SeatState.LOADING -> SeatTone.LOADING
            SeatState.EMPTY -> SeatTone.NEUTRAL
            SeatState.UNREACHABLE -> SeatTone.UNREACHABLE
            SeatState.UNKNOWN -> SeatTone.UNKNOWN
        }
    }

    /** Rule 2 (`busy: null` is NOT `false`): renders ONLY on `busy == true`. `false` and `null`
     *  must both suppress this identically -- the distinction between them belongs to the tile's
     *  own "cannot tell" affordance, not to this micro-line. Stale wins over busy: a busy
     *  reading older than staleThresholdS is a claim about the past. */
    fun channelingText(seat: FleetSeat, anchor: AgeAnchor, staleThresholdS: Double): String? {
        if (seat.busy != true) return null
        val age = anchor.currentAgeS(seat.ageS)
        if (age is AgeReading.Known && age.ageS > staleThresholdS) return null
        if (age is AgeReading.ClockUnsynced) return null
        return if ((seat.slots ?: 0) > 1) "CHANNELING ${seat.busySlots ?: "?"}/${seat.slots}" else "CHANNELING"
    }

    /** Rule 2's other half: `busy == null` must render its OWN "cannot tell" affordance,
     *  never silently fall through to looking idle. */
    fun busyUnknown(seat: FleetSeat): Boolean = seat.busy == null && seat.state == SeatState.SERVING

    /** Basename-then-clip, ported from car-thing's truncateOccupant: `short_display` is
     *  already <=12 chars on the live producer, but `short` (the fallback) can be a raw
     *  slash-bearing path -- take the basename BEFORE clipping or every long path renders as
     *  its identical directory prefix. `max = 12` matches the producer's documented
     *  `short_display` bound exactly, so a full-length live name (e.g. "QWEN38-FLASH") survives
     *  intact instead of losing its last two characters to a stricter local limit. */
    fun truncateOccupant(raw: String?, max: Int = 12): String {
        if (raw.isNullOrEmpty()) return "--"
        val base = raw.substringAfterLast('/').removeSuffix(".gguf").removeSuffix(".GGUF")
        return if (base.length > max) base.take(max - 1) + "…" else base
    }

    /** Same state->tone rules as `tone()`, applied to an aux unit -- `FleetAux.state` is the
     *  same `SeatState` enum. EMPTY stays NEUTRAL here too (rule 1 applies to aux exactly as it
     *  does to seats: an empty aux slot is not a fault). */
    fun auxTone(aux: FleetAux, anchor: AgeAnchor, staleThresholdS: Double): SeatTone {
        val stale = (anchor.currentAgeS(aux.ageS) as? AgeReading.Known)?.ageS?.let { it > staleThresholdS } ?: false
        return when (aux.state) {
            SeatState.SERVING -> if (stale) SeatTone.STALE else SeatTone.NORMAL
            SeatState.LOADING -> SeatTone.LOADING
            SeatState.EMPTY -> SeatTone.NEUTRAL
            SeatState.UNREACHABLE -> SeatTone.UNREACHABLE
            SeatState.UNKNOWN -> SeatTone.UNKNOWN
        }
    }
}
