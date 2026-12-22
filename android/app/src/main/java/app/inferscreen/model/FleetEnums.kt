package app.inferscreen.model

/**
 * fleet-state/1 -- THE SCHEMA OF RECORD, owned by the fleet-state aggregator this app is a
 * consumer of. These types mirror the contract's document shape (ported from the semantics of
 * car-thing's deviceInfo.ts, not its React code).
 *
 * Law 7 (additive evolution): an unrecognised enum value or an added-later field must still
 * render, never crash. Every `when` on a state enum in this app has an UNKNOWN arm that
 * degrades to "--", never a `when` that can throw on a value it doesn't recognise.
 *
 * Law: `null` is its own value, not a stand-in for false/zero. `busy: Boolean?` -- null means
 * "could not ask", never idle.
 */

/** Exactly five values on the wire. Anything else parses to UNKNOWN and renders as "--". */
enum class SeatState { SERVING, LOADING, EMPTY, UNREACHABLE, UNKNOWN }

fun parseSeatState(raw: String?): SeatState = when (raw) {
    "serving" -> SeatState.SERVING
    "loading" -> SeatState.LOADING
    "empty" -> SeatState.EMPTY
    "unreachable" -> SeatState.UNREACHABLE
    else -> SeatState.UNKNOWN
}

enum class ThermalStatus { OK, WARM, HOT, CRITICAL, UNKNOWN }

fun parseThermalStatus(raw: String?): ThermalStatus = when (raw) {
    "ok" -> ThermalStatus.OK
    "warm" -> ThermalStatus.WARM
    "hot" -> ThermalStatus.HOT
    "critical" -> ThermalStatus.CRITICAL
    else -> ThermalStatus.UNKNOWN
}
