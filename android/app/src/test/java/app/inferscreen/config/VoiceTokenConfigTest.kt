package app.inferscreen.config

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** Slice 4C: the voice gateway's bearer token -- null/disabled default and round trip, same
 *  discipline as [CockpitConfigTest] (the pattern this key mirrors). */
class VoiceTokenConfigTest {

    @Test
    fun `voice token defaults to null -- no token sent until configured`() {
        val store = ConfigStore(FakeSharedPreferences())
        assertNull(store.getVoiceToken())
    }

    @Test
    fun `voice token round-trips`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setVoiceToken("a-voice-token")
        assertEquals("a-voice-token", store.getVoiceToken())
    }

    @Test
    fun `voice token clears back to null`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setVoiceToken("a-voice-token")
        store.setVoiceToken(null)
        assertNull(store.getVoiceToken())
    }
}
