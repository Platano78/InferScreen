package app.inferscreen.owner

import app.inferscreen.model.FleetHost
import app.inferscreen.model.ThermalStatus

/** Tag kinds in severity order (most severe first): the order [AwayDigestFormat.tags] sorts by. */
enum class TagKind { DOWN_NOW, CRIT, WAS_DOWN, BACK_UP, HOT, SWAP }

data class DigestTag(val kind: TagKind, val text: String)

/** The words of the away digest. Pure: the overlay only draws what these return. */
object AwayDigestFormat {
    const val MAX_TAG_LINES = 2
    const val HOLD_MS = 10_000L
    const val FADE_MS = 1_000L
    const val UNCHANGED_ALPHA = 0.5f

    /** Tags for one host, most severe first, at most [MAX_TAG_LINES]. */
    fun tags(h: HostDigest): List<DigestTag> {
        val out = ArrayList<DigestTag>()
        val m = if (h.minutesDown > 0) " ${h.minutesDown}M" else ""
        if (h.downNow) out.add(DigestTag(TagKind.DOWN_NOW, "DOWN$m"))
        else if (h.minutesDown > 0) out.add(DigestTag(TagKind.WAS_DOWN, "WAS DOWN$m"))
        if (h.backUp) out.add(DigestTag(TagKind.BACK_UP, "BACK UP"))
        when (h.thermalPeak) {
            ThermalStatus.CRITICAL -> out.add(DigestTag(TagKind.CRIT, "CRIT"))
            ThermalStatus.HOT -> out.add(DigestTag(TagKind.HOT, "HOT"))
            else -> {}
        }
        for (s in h.swaps) out.add(DigestTag(TagKind.SWAP, "SWAP ${s.to.uppercase()}"))
        return out.sortedBy { it.kind.ordinal }.take(MAX_TAG_LINES)
    }

    private fun dur(ms: Long): String {
        val m = AwayLedger.minutes(ms)
        return if (m >= 60) "${m / 60}H ${m % 60}M" else "${m}M"
    }

    /** The caption line: AWAY, CHANGED (every changed host, tower or not), JOBS DONE, STORM, NO DATA, in that
     *  order. ALL QUIET only when no host changed, there was no storm time and no job finished. */
    fun caption(d: AwayDigest): String {
        val sim = if (d.sim) "SIM \u00B7 " else ""
        if (!d.known) return sim + "AWAY ?"
        if (d.usableDocs == 0) return sim + "NO DATA WHILE AWAY"
        val sb = StringBuilder(sim).append("AWAY ").append(dur(d.awayMs))
        val storm = AwayLedger.minutes(d.stormMs) >= 1
        if (d.hosts.isNotEmpty()) sb.append(" \u00B7 ").append(d.hosts.size).append(" CHANGED")
        if (d.jobsDone > 0) sb.append(" \u00B7 ").append(d.jobsDone).append(if (d.jobsDone == 1) " JOB DONE" else " JOBS DONE")
        if (storm) sb.append(" \u00B7 STORM ").append(dur(d.stormMs))
        if (d.hosts.isEmpty() && !storm && d.jobsDone == 0) sb.append(" \u00B7 ALL QUIET")
        if (AwayLedger.minutes(d.noDataMs) >= 1) sb.append(" \u00B7 NO DATA ").append(dur(d.noDataMs))
        return sb.toString()
    }

    /** 1 while held, linear to 0 over the fade, 0 after. [elapsedMs] since the digest was shown. */
    fun alpha(elapsedMs: Long): Float = when {
        elapsedMs < HOLD_MS -> 1f
        elapsedMs >= HOLD_MS + FADE_MS -> 0f
        else -> 1f - (elapsedMs - HOLD_MS).toFloat() / FADE_MS
    }

    /** The `Owner` log line written when a digest is shown. */
    fun logLine(d: AwayDigest): String {
        val changed = d.hosts.joinToString(",", "[", "]") { h -> "${h.id}:${tags(h).firstOrNull()?.text ?: "-"}" }
        return "digest away_min=${AwayLedger.minutes(d.awayMs)} storm_min=${AwayLedger.minutes(d.stormMs)} " +
            "nodata_min=${AwayLedger.minutes(d.noDataMs)} jobs=${d.jobsDone} changed=${d.hosts.size} $changed" +
            (if (d.sim) " sim=true" else "") + (if (!d.known) " known=false" else "")
    }

    /** Canned debug digest on the CURRENT hosts: first DOWN 14M, second WAS DOWN 6M, third SWAP to its
     *  current occupant. Always [AwayDigest.sim]. */
    fun demo(hosts: List<FleetHost>): AwayDigest {
        val out = ArrayList<HostDigest>()
        hosts.getOrNull(0)?.let { out.add(HostDigest(it.id, it.label, 14, true, emptyList(), null)) }
        hosts.getOrNull(1)?.let { out.add(HostDigest(it.id, it.label, 6, false, emptyList(), null)) }
        hosts.getOrNull(2)?.let { h ->
            val seat = h.seats.firstOrNull { (it.occupant?.short ?: it.occupant?.shortDisplay) != null }
            val now = seat?.occupant?.let { it.short ?: it.shortDisplay }
            if (seat != null && now != null) {
                out.add(HostDigest(h.id, h.label, 0, false, listOf(SeatSwap(seat.id, "PREVIOUS", now)), null))
            }
        }
        return AwayDigest(2 * 3_600_000L + 14 * 60_000L, 23 * 60_000L, 0L, 1, out, sim = true, jobsDone = 3)
    }
}
