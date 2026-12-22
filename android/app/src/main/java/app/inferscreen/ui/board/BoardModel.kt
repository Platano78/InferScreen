package app.inferscreen.ui.board

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetOccupant
import app.inferscreen.model.SeatState
import app.inferscreen.net.cockpit.CockpitSnapshot
import app.inferscreen.net.cockpit.CockpitUsage
import app.inferscreen.ui.HostNameTone
import app.inferscreen.ui.SceneRules
import app.inferscreen.ui.SeatPresenter
import app.inferscreen.ui.SeatSemantics
import app.inferscreen.ui.SemanticClass
import app.inferscreen.ui.Signal
import app.inferscreen.ui.cockpit.cockpitAgeShort
import app.inferscreen.ui.cockpit.paceFraction
import app.inferscreen.ui.cockpit.splitIntoLanes
import app.inferscreen.ui.hostNameTone
import app.inferscreen.ui.staleThresholdS
import java.util.Locale
import java.util.TimeZone

/** The one fleet word in the header. Declaration order is NOT the precedence: [BoardModel.status] is. */
enum class BoardStatus(val word: String) {
    NEEDS_YOU("NEEDS YOU"),
    NO_SIGNAL("NO SIGNAL"),
    HOST_DOWN("HOST DOWN"),
    HEAVY_LOAD("HEAVY LOAD"),
    WORKING("WORKING"),
    ALL_QUIET("ALL QUIET"),
}

/** The status square of a row. UNKNOWN is the hatched square (cannot tell); OFF is flat grey (off by design). */
enum class BoardDot { CYAN, GREY, LOADING, RED, OFF, UNKNOWN }

enum class BoardRowKind { SEAT, EMPTY_BAYS, MORE }

/** One line of the MODELS board, as text plus a few facts: no Android types, no colours. [model] of an
 *  EMPTY_BAYS or MORE row is its whole sentence ("3 EMPTY BAYS", "+4 MORE"); [seatLabel] of an EMPTY_BAYS row
 *  lists the empty seats. [rateFill] null = no reading (empty hatched bar). */
data class BoardRow(
    val key: String,
    val kind: BoardRowKind,
    val dot: BoardDot,
    val dim: Boolean,
    val model: String,
    val machine: String,
    val seatLabel: String,
    val state: String,
    val rate: String,
    val rateFill: Int?,
    val down: Boolean,
)

data class StripCounts(val needs: Int, val working: Int, val done: Int)

data class SessionLine(val name: String, val age: String, val needs: Boolean)

enum class UsageLevel { NORMAL, WARN, CRIT }

/** One limit of the usage rail. [fraction] null = unknown (hatched bar, "--"): never 0. [pace] only when the
 *  cockpit's own pace rule has an answer. */
data class UsageRow(
    val label: String,
    val pct: String,
    val fraction: Double?,
    val level: UsageLevel,
    val pace: Double?,
    val detail: String?,
)

/** Everything the board draws that is not a clock. [usage] null = no usage reading at all. */
data class BoardFrame(
    val status: BoardStatus,
    val downTag: String?,
    val sim: Boolean,
    val rows: List<BoardRow>,
    val strip: StripCounts?,
    val sessionLines: List<SessionLine>,
    val usage: List<UsageRow>?,
    /** "GPU-HOST 100%": which host's load is behind a HEAVY LOAD / WORKING word. Null when none is named. */
    val loadTag: String? = null,
    /** False = agents are not set up (no cockpit URL, or the public build): the view draws no NEEDS YOU / WORKING /
     *  DONE tiles, no sessions text and no usage rows. Distinct from a null [strip], which is "should know, do not". */
    val agents: Boolean = true,
)

/** What the Board's agents area shows: [shown] false = nothing at all. */
data class AgentsPart(val shown: Boolean, val strip: StripCounts?, val sessionLines: List<SessionLine>, val usage: List<UsageRow>?)

/** Design-space layout, in px of a 960-wide board (the view scales width to fit; height follows). Kept here, pure,
 *  so the number of rows that fit is one tested function and not a guess inside onDraw. */
object BoardLayout {
    const val DESIGN_W = 960f
    const val FULL_HEADER_H = 112f
    const val FULL_COLHEAD_H = 22f
    const val FULL_ROW_H = 32f
    /** Agents strip (62) + usage rail (two rows) + padding, under the board. */
    const val FULL_BOTTOM_H = 146f
    const val AMB_HEADER_H = 124f
    const val AMB_ROW_H = 54f
    const val AMB_BOTTOM_PAD = 16f

    /** Index of the row under design-space y [y], or null for the header, the column heads, the gap under the last of
     *  [rowCount] rows, or the area below the rows. */
    fun rowAt(y: Float, ambient: Boolean, rowCount: Int): Int? {
        val top = if (ambient) AMB_HEADER_H + 8f else FULL_HEADER_H + FULL_COLHEAD_H
        val h = if (ambient) AMB_ROW_H else FULL_ROW_H
        if (y < top) return null
        val i = ((y - top) / h).toInt()
        return if (i in 0 until rowCount) i else null
    }

    /** Rows that fit under the header for a board [designH] design-px tall. Always at least one. */
    fun maxRows(designH: Float, ambient: Boolean): Int {
        val avail = if (ambient) designH - AMB_HEADER_H - AMB_BOTTOM_PAD else designH - FULL_HEADER_H - FULL_COLHEAD_H - FULL_BOTTOM_H
        val rowH = if (ambient) AMB_ROW_H else FULL_ROW_H
        return (avail / rowH).toInt().coerceAtLeast(1)
    }
}

/** Per-seat highest `decodesPerS` seen this session, the scale of the rate bar. Starts at 1.0 so an idle seat that
 *  reads 0.4 is not a full bar. Held by the presenter, so a remount starts a fresh scale. */
class RateScale {
    private val max = HashMap<String, Double>()

    /** Bar segments 0..[BoardModel.RATE_SEGMENTS] for [v]; null for no reading. A reading above zero is never
     *  rounded down to an empty bar. */
    fun fill(key: String, v: Double?): Int? {
        if (v == null || v.isNaN() || v < 0.0 || v.isInfinite()) return null
        val m = maxOf(max[key] ?: 1.0, v)
        max[key] = m
        val seg = Math.round(v / m * BoardModel.RATE_SEGMENTS).toInt()
        return if (v > 0.0 && seg == 0) 1 else seg.coerceIn(0, BoardModel.RATE_SEGMENTS)
    }
}

object BoardModel {
    const val STATUS_CELLS = 10
    const val MODEL_CELLS = 10
    const val MACHINE_CELLS = 11
    const val STATE_CELLS = 8
    const val RATE_CELLS = 3
    const val RATE_SEGMENTS = 10
    const val STRIP_CELLS = 2
    const val HEAVY_LOAD_AT = 0.75
    const val MAX_SESSION_LINES = 3

    /** Is the fleet document a live reading? The scene's NO SIGNAL rule ([SceneRules.signal]), reused, except that
     *  a missing intensity does not matter here (the board shows no gauge; it only reads intensity for HEAVY LOAD). */
    fun feedKnown(doc: FleetDoc?, forcedIntensity: Double?): Boolean {
        val s = SceneRules.signal(doc, forcedIntensity)
        return s is Signal.Known || (s is Signal.Unknown && s.reason == SceneRules.REASON_NO_INTENSITY)
    }

    /** A host the scene would draw DOWN: [HostNameTone.ALARM]. An expected-absent (bench) host, and a host with
     *  a lane still serving, are not. */
    fun hostDown(doc: FleetDoc?): Boolean = downHosts(doc).isNotEmpty()

    private fun downHosts(doc: FleetDoc?) = doc?.hosts.orEmpty().filter { hostNameTone(it) == HostNameTone.ALARM }

    /** The small red tag beside INFERSCREEN while a host is down but a higher word owns the band: "RIG DOWN" or
     *  "2 HOSTS DOWN". Null when none is down. */
    fun downTag(doc: FleetDoc?): String? {
        val d = downHosts(doc)
        return when (d.size) {
            0 -> null
            1 -> (d[0].id.ifBlank { d[0].label }).uppercase(Locale.US).take(8) + " DOWN"
            else -> "${d.size} HOSTS DOWN"
        }
    }

    /** Explains HEAVY LOAD / WORKING: the host with the highest `activity.intensity` and its percent, e.g.
     *  "GPU-HOST 100%". Null for any other word, or when no host reports an intensity above zero (a word that
     *  comes from sessions only names no host). */
    fun loadTag(doc: FleetDoc?, status: BoardStatus): String? {
        if (status != BoardStatus.HEAVY_LOAD && status != BoardStatus.WORKING) return null
        var best: app.inferscreen.model.FleetHost? = null
        var bestI = 0.0
        for (h in doc?.hosts.orEmpty()) {
            val i = h.activity?.intensity ?: continue
            if (!i.isNaN() && i > bestI) { best = h; bestI = i }
        }
        val h = best ?: return null
        return (h.label.ifBlank { h.id }).uppercase(Locale.US).take(MACHINE_CELLS) + " ${Math.round(bestI * 100)}%"
    }

    /** The one fleet status word. Precedence (owner ruling, plan section 5): NEEDS YOU, NO SIGNAL, HOST DOWN,
     *  HEAVY LOAD, WORKING, ALL QUIET. Unknown is never quiet: with no live feed the word is NO SIGNAL, so ALL
     *  QUIET is only reachable from a known feed. [feedKnown] comes from [feedKnown] (or false when the fetch just
     *  failed); [forcedIntensity] replaces the document's. */
    fun status(
        feedKnown: Boolean, doc: FleetDoc?, forcedIntensity: Double?,
        attention: Int, seatBusy: Boolean, sessionWorking: Boolean,
    ): BoardStatus {
        if (attention > 0) return BoardStatus.NEEDS_YOU
        if (!feedKnown || doc == null) return BoardStatus.NO_SIGNAL
        if (hostDown(doc)) return BoardStatus.HOST_DOWN
        val intensity = forcedIntensity ?: doc.intensity
        if (intensity != null && !intensity.isNaN() && intensity >= HEAVY_LOAD_AT) return BoardStatus.HEAVY_LOAD
        if (seatBusy || sessionWorking) return BoardStatus.WORKING
        return BoardStatus.ALL_QUIET
    }

    /** The text a model cell field spells: the basename of the name (a raw `short` can be a path), `.gguf` dropped,
     *  upper-cased, cut to [MODEL_CELLS]. */
    fun cellText(raw: String?): String =
        raw.orEmpty().substringAfterLast('/').removeSuffix(".gguf").removeSuffix(".GGUF")
            .uppercase(Locale.US).take(MODEL_CELLS)

    private fun occupantText(o: FleetOccupant?): String {
        val raw = o?.shortDisplay?.takeIf { it.isNotBlank() } ?: o?.short?.takeIf { it.isNotBlank() }
            ?: o?.id?.takeIf { it.isNotBlank() }
        return cellText(raw)
    }

    private class Pending(val row: BoardRow, val units: Int = 1)

    /** The public build's words for the grouped row of servers with nothing loaded: an invitation when a tap on it
     *  opens the load sheet, else the plain fact. */
    fun emptyText(tapLoads: Boolean): String = if (tapLoads) "LOAD MODEL" else "NO MODEL"

    /** The MODELS board rows. Order: occupied and loading seats (document order), then seats of down, off or
     *  unanswering hosts, then ONE row for all empty seats. More than [maxRows] ends with "+N MORE" (N = seats and
     *  empty bays not shown). With an unknown feed ([feedKnown] false) the structure stays but every seat is
     *  unknown: dim, hatched, "NO DATA", no rate. A seat is stale by the existing rule (its age beyond
     *  [staleThresholdS]); a stale seat is dim with a hatched square and no rate, because a reading older than the
     *  poll is a claim about the past. [emptyText] replaces the counted "N EMPTY BAYS" wording when given. */
    fun buildRows(
        doc: FleetDoc?, feedKnown: Boolean, anchor: AgeAnchor, scale: RateScale, maxRows: Int, emptyText: String? = null,
    ): List<BoardRow> {
        val hosts = doc?.hosts ?: return emptyList()
        val limit = staleThresholdS(doc.pollIntervalS)
        val occupied = ArrayList<BoardRow>()
        val downRows = ArrayList<BoardRow>()
        val emptyLabels = ArrayList<String>()
        for (h in hosts) {
            val machine = (h.label.ifBlank { h.id }).uppercase(Locale.US).take(MACHINE_CELLS)
            for (s in h.seats) {
                val key = "${h.id}/${s.id}"
                val seatLabel = s.label.ifBlank { s.id }
                if (!feedKnown) {
                    occupied.add(
                        BoardRow(key, BoardRowKind.SEAT, BoardDot.UNKNOWN, true, occupantText(s.occupant), machine, seatLabel,
                            "NO DATA", "--", null, false),
                    )
                    continue
                }
                val tone = SeatPresenter.tone(s, anchor, limit)
                val cls = SeatSemantics.escalate(SeatSemantics.seatClass(tone), h.reachable, h.role)
                when (cls) {
                    SemanticClass.DELIBERATE_EMPTY -> emptyLabels.add(seatLabel)
                    SemanticClass.NORMAL, SemanticClass.LOADING -> {
                        val loading = cls == SemanticClass.LOADING
                        val dot = when {
                            loading -> BoardDot.LOADING
                            s.busy == true -> BoardDot.CYAN
                            s.busy == false -> BoardDot.GREY
                            else -> BoardDot.UNKNOWN // busy null = could not be asked, NOT idle
                        }
                        val fill = scale.fill(key, s.decodesPerS)
                        val rate = if (fill == null) "--" else Math.round(s.decodesPerS!!).toString()
                        occupied.add(
                            BoardRow(key, BoardRowKind.SEAT, dot, false, occupantText(s.occupant), machine, seatLabel,
                                if (loading) "LOADING" else "SERVING", rate, fill, false),
                        )
                    }
                    SemanticClass.STALE -> occupied.add(
                        BoardRow(key, BoardRowKind.SEAT, BoardDot.UNKNOWN, true, occupantText(s.occupant), machine, seatLabel,
                            "SERVING", "--", null, false),
                    )
                    SemanticClass.ALARM -> downRows.add(
                        BoardRow(key, BoardRowKind.SEAT, BoardDot.RED, false, "", machine, seatLabel, "DOWN", "--", null, true),
                    )
                    SemanticClass.EXPECTED_ABSENT -> downRows.add(
                        BoardRow(key, BoardRowKind.SEAT, BoardDot.OFF, false, "", machine, seatLabel, "OFF", "--", null, false),
                    )
                    SemanticClass.QUIET_FAULT -> downRows.add(
                        if (s.state == SeatState.UNKNOWN) {
                            BoardRow(key, BoardRowKind.SEAT, BoardDot.UNKNOWN, false, "", machine, seatLabel, "?", "--", null, false)
                        } else {
                            // One seat not answering on a host that answers: a fact, but not an alarm (SeatSemantics).
                            BoardRow(key, BoardRowKind.SEAT, BoardDot.UNKNOWN, false, "", machine, seatLabel, "DOWN", "--", null, false)
                        },
                    )
                }
            }
        }
        val all = ArrayList<Pending>(occupied.size + downRows.size + 1)
        for (r in occupied) all.add(Pending(r))
        for (r in downRows) all.add(Pending(r))
        if (emptyLabels.isNotEmpty()) {
            val n = emptyLabels.size
            all.add(
                Pending(
                    BoardRow("~empty", BoardRowKind.EMPTY_BAYS, BoardDot.OFF, true, emptyText ?: if (n == 1) "1 EMPTY BAY" else "$n EMPTY BAYS", "",
                        emptyLabels.joinToString(" "), "", "", null, false),
                    n,
                ),
            )
        }
        val cap = maxRows.coerceAtLeast(1)
        if (all.size <= cap) return all.map { it.row }
        val shown = all.take(cap - 1)
        val hidden = all.drop(cap - 1).sumOf { it.units }
        val out = ArrayList<BoardRow>(cap)
        for (p in shown) out.add(p.row)
        out.add(BoardRow("~more", BoardRowKind.MORE, BoardDot.OFF, true, "+$hidden MORE", "", "", "", "", null, false))
        return out
    }

    /** The agents area for one frame. Not [available] (no cockpit to ask): nothing, whatever data is held. Available:
     *  the old rules, so a null snapshot is still unknown (null strip) and not hidden. [ambient] drops the lines and
     *  the usage, as before. */
    fun agents(available: Boolean, snapshot: CockpitSnapshot?, usage: CockpitUsage?, nowMs: Long, ambient: Boolean): AgentsPart {
        if (!available) return AgentsPart(false, null, emptyList(), null)
        return AgentsPart(
            true, stripCounts(snapshot, nowMs),
            if (ambient) emptyList() else sessionLines(snapshot, nowMs),
            if (ambient) null else usageRows(usage, nowMs),
        )
    }

    /** NEEDS YOU / WORKING / DONE counts by the cockpit's own lane rule ([splitIntoLanes]). Null before any snapshot:
     *  unknown, not zero. */
    fun stripCounts(snapshot: CockpitSnapshot?, nowMs: Long): StripCounts? {
        snapshot ?: return null
        val l = splitIntoLanes(snapshot.sessions, nowMs)
        return StripCounts(l.needs.size, l.working.size, l.done.size)
    }

    /** Up to [max] session names, needs-you first, then working, with the cockpit's short age. */
    fun sessionLines(snapshot: CockpitSnapshot?, nowMs: Long, max: Int = MAX_SESSION_LINES): List<SessionLine> {
        snapshot ?: return emptyList()
        val l = splitIntoLanes(snapshot.sessions, nowMs)
        val out = ArrayList<SessionLine>(max)
        for (s in l.needs + l.working) {
            if (out.size >= max) break
            val name = s.name?.trim()?.takeIf { it.isNotEmpty() } ?: s.id.take(12)
            out.add(SessionLine(name, cockpitAgeShort(s.lastActivityTs, nowMs), s.state == "attention"))
        }
        return out
    }

    /** Usage rail rows, null when there is no usage reading yet. A stale or errored reading, or a limit with no
     *  `used`, is "--" with no fraction (hatched), never 0%. Tone thresholds are the cockpit's (0.75 warn, 0.9 crit). */
    fun usageRows(usage: CockpitUsage?, nowMs: Long): List<UsageRow>? {
        usage ?: return null
        val unusable = usage.stale || usage.error != null
        return usage.limits.map { l ->
            val label = (l.label ?: l.key ?: "").uppercase(Locale.US)
            val used = l.used
            if (unusable || used == null || used.isNaN() || used < 0.0) {
                UsageRow(label, "--", null, UsageLevel.NORMAL, null, null)
            } else {
                UsageRow(
                    label, "${Math.round(used * 100)}%", used.coerceIn(0.0, 1.0),
                    when {
                        used >= 0.9 -> UsageLevel.CRIT
                        used >= 0.75 -> UsageLevel.WARN
                        else -> UsageLevel.NORMAL
                    },
                    paceFraction(l.resetsAtMs, l.windowMs, nowMs),
                    l.detail?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    /** HH:MM of [epochMs] in [zone]. */
    fun clockText(epochMs: Long, zone: TimeZone): String {
        val local = epochMs + zone.getOffset(epochMs)
        val minOfDay = Math.floorMod(Math.floorDiv(local, 60_000L), 1440L).toInt()
        return String.format(Locale.US, "%02d:%02d", minOfDay / 60, minOfDay % 60)
    }
}
