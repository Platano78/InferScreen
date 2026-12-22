package app.inferscreen.ui

import app.inferscreen.model.FleetDoc

/** Is anything on the scene an alarm that must be seen from the door? Pure. A host whose sign is DOWN (the same test
 *  as the overlay's DOWN: [HostNameTone.ALARM]), any memory pool at crit, or a veil standing in for the scene
 *  ([veil]: NO SIGNAL, missing clips, no pack). A host that is down reports no live memory, so its pools never count. */
object SceneAlarm {
    fun active(doc: FleetDoc?, veil: Boolean): Boolean {
        if (veil) return true
        val hosts = doc?.hosts ?: return false
        return hosts.any { h ->
            val down = hostNameTone(h) == HostNameTone.ALARM
            down || (h.memory.orEmpty().any { MemoryPressure.state(it) == PoolState.CRIT })
        }
    }
}
