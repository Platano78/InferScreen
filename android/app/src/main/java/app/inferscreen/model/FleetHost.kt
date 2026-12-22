package app.inferscreen.model

/** `name` may be "unknown" -- must render, not crash. `inferredFrom` is the basis for the
 *  inference and is shown small next to the headline reading (never hidden -- law 2: the leaf
 *  name is inferred, never reported as fact by the producer). */
data class FleetLeaf(
    val name: String,
    val inferredFrom: String?,
    val knownLeaves: List<String>,
)

data class FleetActivity(
    val busySlots: Int?,
    val slots: Int?,
    val decodesPerS: Double?,
    val queueDepth: Int?,
    val intensity: Double?,
)

data class FleetThermals(
    val available: Boolean,
    val status: ThermalStatus,
    val cpuTctlC: Double?,
    val gpuEdgeC: Double?,
    val gpuPptW: Double?,
    val gpuBusyPct: Double?,
    val fanControl: String?,
    val checkedAtEpoch: Long?,
    val ageS: Double?,
)

data class FleetHost(
    val id: String,
    val label: String,
    val addr: String?,
    val role: String?,
    val reachable: Boolean,
    val error: String?,
    val checkedAtEpoch: Long?,
    val ageS: Double?,
    val leaf: FleetLeaf?,
    val activity: FleetActivity?,
    val thermals: FleetThermals?,
    val seats: List<FleetSeat>,
    val aux: List<FleetAux>,
    /** The host's own verb roster. Empty (not null) on a host that offers none -- a lifeline or
     *  bench host renders monitoring-only. Never hardcoded client-side: `LeavesPage.tsx`'s own
     *  rule is that the flip roster always comes from `commands.flip`, so an unrecognised leaf
     *  still renders instead of being dropped, and a fleet with different leaves needs no client
     *  change. */
    val commands: FleetCommands = FleetCommands(),
    /** `hosts[].memory` (F8): the host's memory pools in the producer's order. Null = the producer did not
     *  say (field absent on an older document, `null` on the wire, or not a list): never "no pressure".
     *  [memoryReason] is the producer's `memory_reason` for a null. */
    val memory: List<FleetMemoryPool>? = null,
    val memoryReason: String? = null,
)

/** One memory pool as the producer's exporter reports it. The thresholds are the PRODUCER's (the panel never
 *  invents one); null = absent or unreadable, which makes the pool's state UNKNOWN, never an alarm. */
data class FleetMemoryPool(
    val id: String,
    val label: String,
    val kind: String?,
    val usedBytes: Long,
    val totalBytes: Long,
    val warnPct: Double?,
    val critPct: Double?,
)

/** `hosts[].commands` -- the server-declared verb roster for one host.
 *  [flip] is the leaf/profile roster, [summon] the seat-summon verbs (today: "herald"), and
 *  [dismiss] whether a summoned occupant can be dismissed. */
data class FleetCommands(
    val flip: List<String> = emptyList(),
    val summon: List<String> = emptyList(),
    val dismiss: Boolean = false,
)
