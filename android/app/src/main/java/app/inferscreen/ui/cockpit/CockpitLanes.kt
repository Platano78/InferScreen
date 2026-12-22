package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitSessionSummary
import java.util.Locale

/** Pure helpers for [CockpitSurfaceView]'s three-lane layout (NEEDS YOU | WORKING | DONE + IDLE).
 *  No Android imports, so every rule here is unit tested on the JVM. */

/** The sessions split into lanes. `needs`, `working`, `done` and `idle` are already ordered;
 *  `dormant` (idle for more than [DORMANT_AFTER_MS]) is kept apart because the rest lane shows
 *  it collapsed behind one row. */
data class LaneSplit(
    val needs: List<CockpitSessionSummary>,
    val working: List<CockpitSessionSummary>,
    val done: List<CockpitSessionSummary>,
    val idle: List<CockpitSessionSummary>,
    val dormant: List<CockpitSessionSummary>,
) {
    /** Everything the DONE + IDLE lane stands for, dormant included. */
    val restCount: Int get() = done.size + idle.size + dormant.size
}

/** NEEDS: attention, newest activity first. WORKING: busy, by `startedTs` ascending (null falls
 *  back to `lastActivityTs`) so rows do not jump while their activity ticks. REST: celebrate, then
 *  idle by activity descending, then dormant by activity descending. A null timestamp sorts last.
 *  The sorts are stable, so ties keep the daemon's order. */
fun splitIntoLanes(sessions: List<CockpitSessionSummary>, nowMs: Long): LaneSplit {
    val byActivityDesc = compareByDescending<CockpitSessionSummary> { it.lastActivityTs ?: Long.MIN_VALUE }
    val byStart = compareBy<CockpitSessionSummary> { it.startedTs ?: it.lastActivityTs ?: Long.MAX_VALUE }
    return LaneSplit(
        needs = sessions.filter { it.state == "attention" }.sortedWith(byActivityDesc),
        working = sessions.filter { it.state == "busy" }.sortedWith(byStart),
        done = sessions.filter { it.state == "celebrate" }.sortedWith(byActivityDesc),
        idle = sessions.filter {
            it.state != "attention" && it.state != "busy" && it.state != "celebrate" && !isDormant(it, nowMs)
        }.sortedWith(byActivityDesc),
        dormant = sessions.filter { isDormant(it, nowMs) }.sortedWith(byActivityDesc),
    )
}

/** One slot of the rest lane: a session row, or (session == null) the single dormant toggle row. */
class RestItem(val session: CockpitSessionSummary?, val dormantCount: Int, val expanded: Boolean) {
    /** Stable identity for the in-place restamp check; the toggle's key cannot collide with an id. */
    val key: String get() = session?.id ?: DORMANT_KEY

    companion object {
        const val DORMANT_KEY = "\u0000dormant"
    }
}

/** The rest lane in display order: done, idle, then (when any are dormant) the one toggle row,
 *  then the dormant rows themselves only while [expanded]. */
fun restItems(split: LaneSplit, expanded: Boolean): List<RestItem> {
    val out = ArrayList<RestItem>(split.restCount + 1)
    for (s in split.done) out.add(RestItem(s, 0, false))
    for (s in split.idle) out.add(RestItem(s, 0, false))
    if (split.dormant.isNotEmpty()) {
        out.add(RestItem(null, split.dormant.size, expanded))
        if (expanded) for (s in split.dormant) out.add(RestItem(s, 0, false))
    }
    return out
}

fun dormantToggleText(count: Int, expanded: Boolean): String =
    if (expanded) "$count dormant · hide" else "$count dormant"

/** "1 done · 6 idle"; dormant counts as idle here. */
fun restSubLine(split: LaneSplit): String = "${split.done.size} done · ${split.idle.size + split.dormant.size} idle"

fun sessionCountText(total: Int): String = if (total == 1) "1 session" else "$total sessions"

/** The amber half of the page header; null (omitted) when nothing needs the owner. */
fun needYouText(needs: Int): String? = if (needs > 0) "$needs need you" else null

private val FAMILIES = listOf("fable", "opus", "sonnet", "haiku")
private const val MODEL_WORD_MAX = 10

/** Short upper-case model word for a row. The four Claude families by name; anything else is the
 *  last path segment, upper-cased, cut to [MODEL_WORD_MAX]. Null or blank is null: the row shows
 *  nothing rather than a guess. */
fun modelWord(model: String?): String? {
    val m = model?.trim().orEmpty()
    if (m.isEmpty()) return null
    val lower = m.lowercase(Locale.US)
    for (f in FAMILIES) if (lower.startsWith("claude-$f")) return f.uppercase(Locale.US)
    val seg = m.substringAfterLast('/').trim()
    if (seg.isEmpty()) return null
    return seg.uppercase(Locale.US).take(MODEL_WORD_MAX).trimEnd('-', '_').ifEmpty { null }
}

/** 950 -> "950", 401_400 -> "401k", 1_400_000 -> "1.4M" (one decimal, ".0" dropped). Null is "--":
 *  unknown is not zero. */
fun fmtTokens(n: Long?): String {
    if (n == null) return "--"
    if (n < 1000) return n.toString()
    val k = Math.round(n / 1000.0)
    if (k < 1000) return "${k}k"
    val m = Math.round(n / 100_000.0) / 10.0
    val s = String.format(Locale.US, "%.1f", m)
    return (if (s.endsWith(".0")) s.dropLast(2) else s) + "M"
}

fun tokensText(tokensIn: Long?, tokensOut: Long?): String = "${fmtTokens(tokensIn)} in · ${fmtTokens(tokensOut)} out"

/** How far through its window a usage limit is: elapsed / window, clamped 0..1. Null when either
 *  input is missing or the window is not positive. */
fun paceFraction(resetsAtMs: Long?, windowMs: Long?, nowMs: Long): Double? {
    if (resetsAtMs == null || windowMs == null || windowMs <= 0) return null
    val elapsed = windowMs - (resetsAtMs - nowMs)
    return (elapsed.toDouble() / windowMs).coerceIn(0.0, 1.0)
}

/** The usage tile's detail line: the daemon's detail, then " · pace NN%" when there is a pace,
 *  all behind "STALE · " when the usage reading is stale. */
fun usageDetailLine(detail: String?, pacePct: Int?, stale: Boolean): String {
    val body = listOfNotNull(detail?.takeIf { it.isNotBlank() }, pacePct?.let { "pace $it%" }).joinToString(" · ")
    return if (stale) "STALE · $body" else body
}

/** The state word at the right of a row's first line. */
fun rowStateWord(s: CockpitSessionSummary): String =
    when (s.state) {
        "celebrate" -> "DONE"
        "busy" -> "WORKING"
        else -> cockpitStateLabel(s)
    }

/** Line 2's lead text: the model word, and for a pi row with a provider " · PROVIDER" after it;
 *  with no model just the provider. Null when there is nothing to show. */
fun modelLine(model: String?, via: String?, isPi: Boolean): String? {
    val word = modelWord(model)
    val provider = if (isPi) via?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US) else null
    return when {
        word != null && provider != null -> "$word · $provider"
        else -> word ?: provider
    }
}

/** The row's age: [cockpitAgeLabel] without the " ago" suffix ("7s", "7m", "13h"; null is "--"). */
fun cockpitAgeShort(tsMs: Long?, nowMs: Long): String = cockpitAgeLabel(tsMs, nowMs).removeSuffix(" ago")
