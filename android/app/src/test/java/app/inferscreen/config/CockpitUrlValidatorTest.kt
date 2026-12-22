package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CockpitUrlValidatorTest {
    @Test fun `keeps port and path`() =
        assertEquals("ws://10.0.0.5:8793/ws", CockpitUrlValidator.validate("ws://10.0.0.5:8793/ws"))

    @Test fun `wss is accepted and input trimmed`() =
        assertEquals("wss://h.example/ws", CockpitUrlValidator.validate("  WSS://h.example/ws  "))

    @Test fun `query and fragment are dropped`() =
        assertEquals("ws://h:1/ws", CockpitUrlValidator.validate("ws://h:1/ws?a=b#frag"))

    @Test fun `rejects http no host and garbage`() {
        assertNull(CockpitUrlValidator.validate("http://h:1/ws"))
        assertNull(CockpitUrlValidator.validate("ws://"))
        assertNull(CockpitUrlValidator.validate("ws:///ws"))
        assertNull(CockpitUrlValidator.validate("not a url"))
    }

    @Test fun `blank is null`() {
        assertNull(CockpitUrlValidator.validate(""))
        assertNull(CockpitUrlValidator.validate("   "))
    }

    @Test fun `output round-trips unchanged`() {
        for (s in listOf("ws://h:8793/ws", "ws://h", "wss://h.example:9/a/b", "ws://h:1/ws?x=1")) {
            val once = CockpitUrlValidator.validate(s)!!
            assertEquals(once, CockpitUrlValidator.validate(once))
        }
    }
}
