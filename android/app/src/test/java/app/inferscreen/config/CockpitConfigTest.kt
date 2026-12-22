package app.inferscreen.config

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** Idea 27 (CockpitLink): the two new ConfigStore keys -- null/disabled defaults and round
 *  trips, same discipline as [IdentityConfigTest]. */
class CockpitConfigTest {

    @Test
    fun `cockpit url and token default to null -- disabled until configured`() {
        val store = ConfigStore(FakeSharedPreferences())
        assertNull(store.getCockpitUrl())
        assertNull(store.getCockpitToken())
    }

    @Test
    fun `cockpit url and token round-trip`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setCockpitUrl("ws://gateway-host:8790/ws")
        store.setCockpitToken("a-token")
        assertEquals("ws://gateway-host:8790/ws", store.getCockpitUrl())
        assertEquals("a-token", store.getCockpitToken())
    }

    @Test
    fun `cockpit url and token clear back to null`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setCockpitUrl("ws://gateway-host:8790/ws")
        store.setCockpitToken("a-token")
        store.setCockpitUrl(null)
        store.setCockpitToken(null)
        assertNull(store.getCockpitUrl())
        assertNull(store.getCockpitToken())
    }
}
