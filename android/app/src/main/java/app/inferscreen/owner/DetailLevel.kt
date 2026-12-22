package app.inferscreen.owner

/** How much text the scene shows, driven by where the owner is. Pure (no Android types).
 *  AMBIENT: sign plates keep their status colour but carry no text (a DOWN host keeps its red DOWN).
 *  FULL: today's signs. */
enum class DetailLevel { AMBIENT, FULL }

enum class DetailReason(val logName: String) {
    AWAY("away"), NEAR("near"), UNKNOWN("unknown"), FORCED("forced"),
}

/** The level for the tracker's state. [trackerState] null = no tracker (feature off). Only AWAY lowers
 *  detail: unknown never hides information. A [forced] level (debug) wins. */
fun detailFor(trackerState: OwnerPresenceTracker.State?, forced: DetailLevel?): Pair<DetailLevel, DetailReason> {
    if (forced != null) return forced to DetailReason.FORCED
    return when (trackerState) {
        OwnerPresenceTracker.State.AWAY -> DetailLevel.AMBIENT to DetailReason.AWAY
        OwnerPresenceTracker.State.NEAR -> DetailLevel.FULL to DetailReason.NEAR
        OwnerPresenceTracker.State.UNKNOWN, null -> DetailLevel.FULL to DetailReason.UNKNOWN
    }
}

fun detailLogLine(level: DetailLevel, reason: DetailReason): String = "detail=${level.name} reason=${reason.logName}"
