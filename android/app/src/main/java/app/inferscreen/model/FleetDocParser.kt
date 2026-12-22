package app.inferscreen.model

import org.json.JSONObject

/** Entry point: parses one `fleet-state.json` document. Never throws on a malformed or
 *  additively-evolved document (law 7) -- `JSONObject`'s own `opt*` family already degrades
 *  missing/wrong-typed fields to a default; a truly unparseable body (not JSON at all) is the
 *  caller's problem (FleetClient reports that as a fetch failure, not a parsed doc). */
object FleetDocParser {

    fun parse(json: String): FleetDoc = parse(JSONObject(json))

    /** Same parse from an already-decoded object -- the deviceinfo path (`/deviceinfo/state`'s
     *  own embedded `fleet_state`, a whole fleet-state/1 document) has the object in hand and
     *  must not re-serialise it just to re-parse it. */
    fun parse(root: JSONObject): FleetDoc {

        val hosts: List<FleetHost>? = root.optJSONArray("hosts")?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(FleetHostParser::host) }
        }

        val warnings = mutableListOf<FleetWarning>()
        root.optJSONArray("warnings")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let {
                warnings.add(
                    FleetWarning(
                        host = it.optStringOrNull("host"),
                        level = it.optStringOrNull("level"),
                        code = it.optStringOrNull("code"),
                        text = it.optStringOrNull("text"),
                    ),
                )
            }
        }

        val relayObj = root.optJSONObject("relay")
        val relay = relayObj?.let {
            FleetRelay(
                fetchOk = it.optBooleanOrNull("fetch_ok"),
                fetchError = it.optStringOrNull("fetch_error"),
                fetchedAtEpoch = it.optLongOrNull("fetched_at_epoch"),
                fetchAgeS = it.optDoubleOrNull("fetch_age_s"),
                consecutiveFailures = it.optIntOrNull("consecutive_failures"),
                neverSucceeded = it.optBooleanOrNull("never_succeeded"),
                servedAtEpoch = it.optLongOrNull("served_at_epoch"),
                pollIntervalS = it.optDoubleOrNull("poll_interval_s"),
                producerUrl = it.optStringOrNull("producer_url"),
            )
        }

        val staleObj = root.optJSONObject("stale")
        val stale = staleObj?.let {
            FleetStaleInfo(
                refreshFailed = it.optBoolean("refresh_failed", true),
                lastGoodEpoch = it.optLongOrNull("last_good_epoch"),
                ageS = it.optDoubleOrNull("age_s"),
            )
        }

        // Poll cadence: read from the top-level doc first, fall back to the relay's own copy,
        // and only then to 8.0 -- never a caller-side hardcode (spec requirement).
        val pollIntervalS = root.optDoubleOrNull("poll_interval_s")
            ?: relay?.pollIntervalS
            ?: 8.0

        return FleetDoc(
            schema = root.optStringOrNull("schema"),
            generatedAtEpoch = root.optLongOrNull("generated_at_epoch"),
            pollIntervalS = pollIntervalS,
            intensity = root.optDoubleOrNull("intensity"),
            tier = root.optIntOrNull("tier"),
            hosts = hosts,
            warnings = warnings,
            relay = relay,
            stale = stale,
        )
    }
}
