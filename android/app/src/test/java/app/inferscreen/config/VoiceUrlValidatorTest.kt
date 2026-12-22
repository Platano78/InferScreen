package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceUrlValidatorTest {

    @Test
    fun `accepts a ws host-port`() {
        assertEquals("ws://inferscreen.local:8766", VoiceUrlValidator.validate("ws://inferscreen.local:8766"))
    }

    @Test
    fun `accepts a wss host-port`() {
        assertEquals("wss://inferscreen.local:8766", VoiceUrlValidator.validate("wss://inferscreen.local:8766"))
    }

    @Test
    fun `rejects http -- never silently swapped for ws`() {
        assertNull(VoiceUrlValidator.validate("http://inferscreen.local:8766"))
    }

    @Test
    fun `rejects a scheme-less hostless input`() {
        assertNull(VoiceUrlValidator.validate("inferscreen.local:8766"))
        assertNull(VoiceUrlValidator.validate("ws://"))
    }

    @Test
    fun `blank means voice off, not an error`() {
        assertNull(VoiceUrlValidator.validate(""))
        assertNull(VoiceUrlValidator.validate("   "))
    }
}
