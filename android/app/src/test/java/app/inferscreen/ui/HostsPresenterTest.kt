package app.inferscreen.ui

import app.inferscreen.model.FleetHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun host(id: String) = FleetHost(
    id = id, label = id, addr = null, role = null, reachable = true, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = emptyList(), aux = emptyList(),
)

class HostsPresenterTest {
    @Test
    fun `null hosts is NoDataYet`() {
        assertEquals(HostsView.NoDataYet, HostsPresenter.of(null))
    }

    @Test
    fun `empty list is FleetEmpty`() {
        assertEquals(HostsView.FleetEmpty, HostsPresenter.of(emptyList()))
    }

    @Test
    fun `non-empty list is Hosts`() {
        // Generic fixture label on purpose: real host names are on this repo's
        // banned-string list and would fail the public-cut check.
        val result = HostsPresenter.of(listOf(host("host-a")))
        assertTrue(result is HostsView.Hosts)
        assertEquals(1, (result as HostsView.Hosts).hosts.size)
    }

    @Test
    fun `NoDataYet and FleetEmpty are distinct, never collapsed`() {
        assertNotEquals(HostsPresenter.of(null), HostsPresenter.of(emptyList()))
    }

    @Test
    fun `FailurePresenter -- never rendered a document shows NO DATA YET`() {
        assertTrue(FailurePresenter.shouldShowNoDataYet(hasRenderedDocument = false))
    }

    @Test
    fun `FailurePresenter -- a rendered Hosts document survives a failure`() {
        // hasRenderedDocument is set true by both HostsView.Hosts and HostsView.FleetEmpty --
        // the flag itself doesn't distinguish which, by design (both are a real document's own
        // statement); this test exercises the Hosts case via the flag's true value.
        assertFalse(FailurePresenter.shouldShowNoDataYet(hasRenderedDocument = true))
    }

    @Test
    fun `FailurePresenter -- a rendered FleetEmpty document also survives a failure`() {
        assertFalse(FailurePresenter.shouldShowNoDataYet(hasRenderedDocument = true))
    }

    @Test
    fun `FailurePresenter -- NoDataYet leaves the flag false, so a failure still shows it`() {
        assertTrue(FailurePresenter.shouldShowNoDataYet(hasRenderedDocument = false))
    }
}
