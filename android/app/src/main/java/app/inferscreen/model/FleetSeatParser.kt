package app.inferscreen.model

import org.json.JSONObject

/** Parsing helpers for the seat/aux/occupant leaves of the document. Kept framework-free (pure
 *  org.json + Kotlin) so unit tests can exercise it directly. Every reader is null-safe -- a
 *  missing/malformed field degrades to null/UNKNOWN rather than throwing (law 7). */
internal object FleetSeatParser {

    fun occupant(obj: JSONObject?): FleetOccupant? {
        if (obj == null) return null
        val caps = mutableListOf<String>()
        obj.optJSONArray("capabilities")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i, null)?.let(caps::add)
        }
        return FleetOccupant(
            id = obj.optStringOrNull("id"),
            shortDisplay = obj.optStringOrNull("short_display"),
            short = obj.optStringOrNull("short"),
            capabilities = caps,
        )
    }

    fun seat(obj: JSONObject): FleetSeat = FleetSeat(
        id = obj.optString("id", "?"),
        label = obj.optString("label", obj.optString("id", "?")),
        port = obj.optIntOrNull("port"),
        state = parseSeatState(obj.optStringOrNull("state")),
        httpOk = obj.optBoolean("http_ok", false),
        ready = obj.optBooleanOrNull("ready"),
        readyGate = obj.optStringOrNull("ready_gate"),
        reason = obj.optStringOrNull("reason"),
        occupant = occupant(obj.optJSONObject("occupant")),
        busy = obj.optBooleanOrNull("busy"),
        busySlots = obj.optIntOrNull("busy_slots"),
        slots = obj.optIntOrNull("slots"),
        decodesPerS = obj.optDoubleOrNull("decodes_per_s"),
        windowS = obj.optDoubleOrNull("window_s"),
        requestsProcessing = obj.optIntOrNull("requests_processing"),
        requestsDeferred = obj.optIntOrNull("requests_deferred"),
        tasksDelta = obj.optIntOrNull("tasks_delta"),
        checkedAtEpoch = obj.optLongOrNull("checked_at_epoch"),
        ageS = obj.optDoubleOrNull("age_s"),
        herald = obj.optBooleanOrNull("herald"),
    )

    fun aux(obj: JSONObject): FleetAux = FleetAux(
        id = obj.optString("id", "?"),
        label = obj.optString("label", obj.optString("id", "?")),
        port = obj.optIntOrNull("port"),
        kind = obj.optStringOrNull("kind"),
        state = parseSeatState(obj.optStringOrNull("state")),
        occupant = occupant(obj.optJSONObject("occupant")),
        unit = obj.optStringOrNull("unit"),
        unitActive = obj.optStringOrNull("unit_active"),
        checkedAtEpoch = obj.optLongOrNull("checked_at_epoch"),
        ageS = obj.optDoubleOrNull("age_s"),
    )
}
