package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitPermissionElsewhere
import app.inferscreen.net.cockpit.CockpitSessionSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class CockpitStateLabelTest {
    private fun s(state: String?, pending: Boolean = false, elsewhere: CockpitPermissionElsewhere? = null) =
        CockpitSessionSummary(
            id = "a", name = null, state = state, lastActivityTs = 0L, tokensIn = 0L, tokensOut = 0L,
            context = null, pendingPermission = pending, permissionMode = null, ended = false,
            permissionElsewhere = elsewhere,
        )

    private val elsewhere = CockpitPermissionElsewhere("Bash", "ls", 1L)

    @Test
    fun `attention with a pending ask is APPROVE even if elsewhere is set`() {
        assertEquals("APPROVE", cockpitStateLabel(s("attention", pending = true, elsewhere = elsewhere)))
    }

    @Test
    fun `attention without a pending ask but with elsewhere is AT TERMINAL`() {
        assertEquals("AT TERMINAL", cockpitStateLabel(s("attention", elsewhere = elsewhere)))
    }

    @Test
    fun `plain attention is WAITING and other states are unchanged`() {
        assertEquals("WAITING", cockpitStateLabel(s("attention")))
        assertEquals("BUSY", cockpitStateLabel(s("busy", elsewhere = elsewhere)))
        assertEquals("IDLE", cockpitStateLabel(s(null)))
    }
}
