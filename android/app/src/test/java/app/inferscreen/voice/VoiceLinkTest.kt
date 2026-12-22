package app.inferscreen.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Slice 4C: [VoiceLink.buildRequest] is the ONE place the gateway's bearer token is applied
 *  (VoiceLink's own KDoc) -- pure, so it's tested directly without opening a real socket. */
class VoiceLinkTest {

    @Test
    fun `no token means no Authorization header -- unauthenticated, same as before slice 4C`() {
        val request = VoiceLink(token = null).buildRequest("ws://host:8766")
        assertNull(request.header("Authorization"))
    }

    @Test
    fun `blank token means no Authorization header`() {
        val request = VoiceLink(token = "   ").buildRequest("ws://host:8766")
        assertNull(request.header("Authorization"))
    }

    @Test
    fun `a real token rides as Bearer on the upgrade request`() {
        val request = VoiceLink(token = "a-voice-token").buildRequest("ws://host:8766")
        assertEquals("Bearer a-voice-token", request.header("Authorization"))
    }
}
