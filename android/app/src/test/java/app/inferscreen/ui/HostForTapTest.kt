package app.inferscreen.ui

import app.inferscreen.model.FleetHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// Generic fixture labels on purpose -- real host names are on this repo's banned-string list
// (see HostsPresenterTest's own note) and would fail the public-cut check.
private fun host(id: String, label: String = id, reachable: Boolean = true) = FleetHost(
    id = id, label = label, addr = null, role = null, reachable = reachable, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = emptyList(), aux = emptyList(),
)

class HostForTapTest {

    @Test
    fun `exact id match returns that host`() {
        val target = host("host-a")
        val other = host("host-b")
        assertSame(target, hostForTap(listOf(other, target), "host-a"))
    }

    @Test
    fun `id absent from the list returns null`() {
        assertNull(hostForTap(listOf(host("host-a")), "host-b"))
    }

    @Test
    fun `empty list returns null`() {
        assertNull(hostForTap(emptyList(), "host-a"))
    }

    @Test
    fun `duplicate ids -- first match wins, same as firstOrNull semantics elsewhere in this file`() {
        // refreshDetailIfShowing (PatchbayPresenter) already does `firstOrNull { it.id == ... }`
        // on the same document shape -- this function stays consistent with that existing
        // tie-break rather than inventing a new one. The document is not expected to contain
        // duplicate ids in practice; this pins the behaviour if it ever does.
        val first = host("dup", label = "FIRST")
        val second = host("dup", label = "SECOND")
        assertSame(first, hostForTap(listOf(first, second), "dup"))
    }

    @Test
    fun `resolves against the CURRENT list, not a stale snapshot with the same id`() {
        // The whole reason this function exists (see its KDoc): a tap listener carries only the
        // id, and must re-resolve against whatever list is passed in at call time -- not whatever
        // FleetHost happened to be in scope when the row was built.
        val stale = host("host-a", label = "STALE", reachable = false)
        val fresh = host("host-a", label = "FRESH", reachable = true)
        assertEquals(stale, hostForTap(listOf(stale), "host-a"))
        assertEquals(fresh, hostForTap(listOf(fresh), "host-a"))
    }
}

class ShouldShowDetailTest {

    @Test
    fun `no pin, not dismissed -- any incoming host is allowed (presence unmodified)`() {
        assertTrue(shouldShowDetail("host-a", pinnedHostId = null, userDismissed = false))
        assertTrue(shouldShowDetail("host-b", pinnedHostId = null, userDismissed = false))
    }

    @Test
    fun `pinned host -- a presence call for the SAME host is allowed through`() {
        assertTrue(shouldShowDetail("host-a", pinnedHostId = "host-a", userDismissed = false))
    }

    @Test
    fun `pinned host -- presence re-ranking a DIFFERENT host is ignored`() {
        // The exact bug this exists to fix: MainActivity calls showDetail(rankedHost) on every
        // accepted camera frame (~3x per 2s probe) while a person is present, which would
        // otherwise stomp a tapped host back to the ranked one within ~2 seconds.
        assertFalse(shouldShowDetail("host-b", pinnedHostId = "host-a", userDismissed = false))
    }

    @Test
    fun `user dismissed -- EVERY incoming host is ignored, pinned or not`() {
        assertFalse(shouldShowDetail("host-a", pinnedHostId = null, userDismissed = true))
        assertFalse(shouldShowDetail("host-a", pinnedHostId = "host-a", userDismissed = true))
        assertFalse(shouldShowDetail("host-b", pinnedHostId = "host-a", userDismissed = true))
    }
}

class ShouldHideOnAbsentTest {

    @Test
    fun `no pin -- ABSENT always hides, nothing to protect`() {
        assertTrue(shouldHideOnAbsent(pinnedAtMs = null, nowMs = 0, graceMs = 60_000))
        assertTrue(shouldHideOnAbsent(pinnedAtMs = null, nowMs = 999_999, graceMs = 60_000))
    }

    @Test
    fun `pinned and inside the grace window -- ABSENT does not hide`() {
        assertFalse(shouldHideOnAbsent(pinnedAtMs = 1_000, nowMs = 1_000 + 59_999, graceMs = 60_000))
    }

    @Test
    fun `pinned and past the grace window -- ABSENT hides`() {
        assertTrue(shouldHideOnAbsent(pinnedAtMs = 1_000, nowMs = 1_000 + 60_001, graceMs = 60_000))
    }

    @Test
    fun `boundary -- exactly graceMs elapsed is still WITHIN grace (exclusive), matching this package's other staleness comparisons ('it greater than threshold', never 'greater-or-equal')`() {
        assertFalse(shouldHideOnAbsent(pinnedAtMs = 1_000, nowMs = 1_000 + 60_000, graceMs = 60_000))
    }

    @Test
    fun `a nowMs before pinnedAtMs -- coerced to zero elapsed, never a negative-elapsed hide`() {
        // Only reachable via a caller bug (elapsedRealtime is monotonic and never goes
        // backwards) -- pins the defensive coercion rather than letting it silently misbehave.
        assertFalse(shouldHideOnAbsent(pinnedAtMs = 10_000, nowMs = 5_000, graceMs = 60_000))
    }
}
