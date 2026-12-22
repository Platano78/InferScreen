package app.inferscreen.model

data class FleetWarning(
    val host: String?,
    val level: String?,
    val code: String?,
    val text: String?,
)

/** The relay's OWN transport health -- distinct from a top-level `stale` object (see below).
 *  `fetchOk == false` means the relay cannot reach the producer at all; that is a different
 *  fault, with a different repair, from the producer successfully answering with a stale
 *  snapshot of its own (rule 4: never collapse the two). */
data class FleetRelay(
    val fetchOk: Boolean?,
    val fetchError: String?,
    val fetchedAtEpoch: Long?,
    val fetchAgeS: Double?,
    val consecutiveFailures: Int?,
    val neverSucceeded: Boolean?,
    val servedAtEpoch: Long?,
    val pollIntervalS: Double?,
    val producerUrl: String?,
)

/** Present only when the PRODUCER's own probe cycle failed and it fell back to serving its
 *  last-good snapshot. NOT the same fault as `relay.fetchOk == false` -- see FleetRelay's doc. */
data class FleetStaleInfo(
    val refreshFailed: Boolean,
    val lastGoodEpoch: Long?,
    val ageS: Double?,
)

data class FleetDoc(
    val schema: String?,
    val generatedAtEpoch: Long?,
    /** Poll cadence as reported by the document itself -- callers must read this and never
     *  hardcode a poll interval. Falls back to 8.0 only when the document omits the field
     *  entirely, which the live producer has never been observed to do. */
    val pollIntervalS: Double,
    val intensity: Double?,
    val tier: Int?,
    /** null = the relay has never had a successful fetch -- NOT an empty fleet (rule 3). */
    val hosts: List<FleetHost>?,
    val warnings: List<FleetWarning>,
    val relay: FleetRelay?,
    val stale: FleetStaleInfo?,
)
