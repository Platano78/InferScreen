package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Idea 01 (identity): the four new ConfigStore keys -- null/disabled defaults, round trips,
 *  and the threshold's lenient-fallback contract (spec: "default 0.80 when absent/unparsable"). */
class IdentityConfigTest {

    @Test
    fun `identity url and api key default to null -- disabled until configured`() {
        val store = ConfigStore(FakeSharedPreferences())
        assertNull(store.getIdentityUrl())
        assertNull(store.getIdentityApiKey())
    }

    @Test
    fun `identity url and api key round-trip`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setIdentityUrl("http://host-a:8000")
        store.setIdentityApiKey("a-key")
        assertEquals("http://host-a:8000", store.getIdentityUrl())
        assertEquals("a-key", store.getIdentityApiKey())
    }

    @Test
    fun `identity threshold defaults to 0-80 when nothing is saved`() {
        val store = ConfigStore(FakeSharedPreferences())
        assertEquals(0.80, store.getIdentityThreshold(), 1e-9)
    }

    @Test
    fun `identity threshold round-trips a valid stored string`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setIdentityThreshold("0.92")
        assertEquals(0.92, store.getIdentityThreshold(), 1e-9)
    }

    @Test
    fun `identity threshold falls back to 0-80 on an unparsable stored string`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setIdentityThreshold("not-a-number")
        assertEquals(0.80, store.getIdentityThreshold(), 1e-9)
    }

    @Test
    fun `identity map defaults to null and round-trips`() {
        val store = ConfigStore(FakeSharedPreferences())
        assertNull(store.getIdentityMap())
        store.setIdentityMap("alice=PATCHBAY:BANTAM")
        assertEquals("alice=PATCHBAY:BANTAM", store.getIdentityMap())
    }
}
