package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetMemoryPool
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneAlarmTest {
    private fun host(id: String, reachable: Boolean = true, pools: List<FleetMemoryPool>? = null) = FleetHost(
        id = id, label = id, addr = null, role = null, reachable = reachable, error = null,
        checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
        seats = emptyList(), aux = emptyList(), memory = pools,
    )

    private fun doc(vararg h: FleetHost) = FleetDoc(
        schema = null, generatedAtEpoch = 1L, pollIntervalS = 8.0, intensity = 0.5,
        tier = null, hosts = h.toList(), warnings = emptyList(), relay = null, stale = null,
    )

    private fun pool(used: Long, warn: Double? = 85.0, crit: Double? = 93.0) =
        FleetMemoryPool("ram", "RAM", "ram", used, 100, warn, crit)

    @Test fun `a calm fleet is no alarm`() {
        assertFalse(SceneAlarm.active(doc(host("a", pools = listOf(pool(40)))), veil = false))
    }

    @Test fun `no document without a veil is no alarm`() = assertFalse(SceneAlarm.active(null, veil = false))

    @Test fun `the veil is an alarm with or without a document`() {
        assertTrue(SceneAlarm.active(null, veil = true))
        assertTrue(SceneAlarm.active(doc(host("a")), veil = true))
    }

    @Test fun `a DOWN host is an alarm`() {
        assertTrue(SceneAlarm.active(doc(host("a"), host("b", reachable = false)), veil = false))
    }

    @Test fun `a crit pool is an alarm, warn is not`() {
        assertTrue(SceneAlarm.active(doc(host("a", pools = listOf(pool(40), pool(95)))), veil = false))
        assertFalse(SceneAlarm.active(doc(host("a", pools = listOf(pool(90)))), veil = false))
    }

    @Test fun `a pool with no usable thresholds is never an alarm`() {
        assertFalse(SceneAlarm.active(doc(host("a", pools = listOf(pool(99, warn = null, crit = null)))), veil = false))
    }
}
