package app.inferscreen.owner

import app.inferscreen.net.cockpit.CockpitSessionSummary

/** A session that just finished a turn. [agent] null = a Claude session from an older daemon. */
data class FinishedJob(val id: String, val name: String, val agent: String?)

/** Spots `job_done`: a session whose state became `celebrate` from a different state we SAW it in. Pure, no
 *  Android types. The first snapshot after [reset] is a baseline and fires nothing; a session first seen
 *  already in `celebrate` does not fire (we did not see it work); ended sessions are ignored. A session that
 *  drops out of a snapshot is forgotten, so its return is a first sighting again. */
class JobDoneDetector {
    private val known = HashMap<String, String>()
    private var baselined = false
    private var lastPlayMs: Long? = null

    /** Forget everything: the next snapshot is a baseline. Call on every (re)connect. The rate gate is kept. */
    fun reset() {
        known.clear()
        baselined = false
    }

    /** [nowMs] is accepted for the caller's symmetry with [shouldPlay]; detection does not depend on time. */
    @Suppress("UNUSED_PARAMETER")
    fun onSnapshot(sessions: List<CockpitSessionSummary>, nowMs: Long): List<FinishedJob> {
        val finished = ArrayList<FinishedJob>()
        val seen = HashMap<String, String>()
        for (s in sessions) {
            if (s.ended) continue
            val state = s.state ?: ""
            seen[s.id] = state
            val prev = known[s.id]
            if (baselined && prev != null && prev != CELEBRATE && state == CELEBRATE) {
                finished.add(FinishedJob(s.id, s.name?.takeIf { it.isNotBlank() } ?: s.id, s.agent))
            }
        }
        known.clear()
        known.putAll(seen)
        baselined = true
        return finished
    }

    /** True at most once per [GATE_MS]; true consumes the slot. */
    fun shouldPlay(nowMs: Long): Boolean {
        val last = lastPlayMs
        if (last != null && nowMs - last < GATE_MS) return false
        lastPlayMs = nowMs
        return true
    }

    companion object {
        const val CELEBRATE = "celebrate"
        const val GATE_MS = 60_000L
    }
}
