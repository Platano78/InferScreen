package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.SeatState

/** One seat whose served model changed. [to] and [from] are occupant ids (the identity compared);
 *  [display] is what the board spells: the new occupant's short_display, else short, else its id. */
data class ModelFlip(
    val hostId: String,
    val seatId: String,
    val from: String,
    val to: String,
    val display: String,
)

/** Finds seats that changed the model they serve. Per seat it remembers the LAST SERVED occupant id and keeps it
 *  across empty and loading documents, so A -> empty -> B is one flip (reported on B's document) and
 *  A -> empty -> A is none (the seat_up event already covers a seat coming back). The first document is only a
 *  baseline. Same epoch dedup as [ChargeDetector]; the result is state-based, so a repeated document can never
 *  report the same flip twice. A seat serving with no occupant id is ignored (it neither flips nor updates). */
class ModelFlipDetector {
    private var lastEpoch: Long? = null
    private var seen = false
    private val lastServed = HashMap<String, String>()

    fun onDoc(doc: FleetDoc): List<ModelFlip> {
        val hosts = doc.hosts ?: return emptyList()
        val epoch = doc.generatedAtEpoch
        if (epoch != null && epoch == lastEpoch) return emptyList()
        lastEpoch = epoch
        val baseline = !seen
        seen = true
        val out = ArrayList<ModelFlip>(2)
        for (h in hosts) for (s in h.seats) {
            if (s.state != SeatState.SERVING) continue
            val occ = s.occupant ?: continue
            val id = occ.id?.takeIf { it.isNotBlank() } ?: continue
            val key = "${h.id}/${s.id}"
            val prev = lastServed.put(key, id)
            if (!baseline && prev != null && prev != id) {
                val shown = occ.shortDisplay?.takeIf { it.isNotBlank() } ?: occ.short?.takeIf { it.isNotBlank() } ?: id
                out.add(ModelFlip(h.id, s.id, prev, id, shown))
            }
        }
        return out
    }

    /** `model_flip host=<h> seat=<s> from=<A> to=<B>` (tag Scene). */
    companion object {
        fun logLine(f: ModelFlip) = "model_flip host=${f.hostId} seat=${f.seatId} from=${f.from} to=${f.to}"
    }
}

/** The split-flap character stepping, pure. Characters flip left to right through [RING] to their target; a
 *  position whose character does not change stays put. At progress >= 1 the result is exactly the target. */
object SplitFlap {
    const val RING = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._"

    /** Share of the whole flip each character spends turning; the rest is the left-to-right stagger. */
    private const val CHAR_SHARE = 0.55

    fun frame(from: String, to: String, progress: Double): String {
        if (progress <= 0.0) return from
        if (progress >= 1.0) return to
        val n = maxOf(from.length, to.length)
        val sb = StringBuilder(n)
        for (i in 0 until n) {
            val a = from.getOrElse(i) { ' ' }
            val b = to.getOrElse(i) { ' ' }
            if (a == b) { sb.append(b); continue }
            val start = if (n > 1) i.toDouble() / (n - 1) * (1.0 - CHAR_SHARE) else 0.0
            val local = (progress - start) / CHAR_SHARE
            sb.append(
                when {
                    local <= 0.0 -> a
                    local >= 1.0 -> b
                    else -> {
                        val ai = RING.indexOf(a)
                        val bi = RING.indexOf(b)
                        val dist = if (ai >= 0 && bi >= 0) Math.floorMod(bi - ai, RING.length) else RING.length / 2
                        RING[Math.floorMod(maxOf(ai, 0) + (local * dist).toInt(), RING.length)]
                    }
                },
            )
        }
        return sb.toString().trimEnd()
    }
}

/** One board's whole show: flip [from] -> [to], hold, flip back to [label]. */
object FlipTimeline {
    const val FLIP_MS = 700L
    const val HOLD_MS = 10_000L
    const val TOTAL_MS = FLIP_MS + HOLD_MS + FLIP_MS

    /** What the board spells [elapsedMs] after the flip started, or null once it is over (the board shows its
     *  normal label again). With [animate] false (reduce motion, away mode) the text just swaps: [to] for
     *  [HOLD_MS], then null. */
    fun text(from: String, to: String, label: String, elapsedMs: Long, animate: Boolean): String? {
        if (elapsedMs < 0) return from
        if (!animate) return if (elapsedMs < HOLD_MS) to else null
        return when {
            elapsedMs < FLIP_MS -> SplitFlap.frame(from, to, elapsedMs.toDouble() / FLIP_MS)
            elapsedMs < FLIP_MS + HOLD_MS -> to
            elapsedMs < TOTAL_MS -> SplitFlap.frame(to, label, (elapsedMs - FLIP_MS - HOLD_MS).toDouble() / FLIP_MS)
            else -> null
        }
    }

    /** The board text a tower shows: the name the board is capped to (uppercased, 12 chars). */
    fun boardName(model: String): String = model.uppercase().take(SceneOverlayModel.MAX_NAME)
}
