package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Slice 4C (the prefill trap): [app.inferscreen.ui.SetupScreen] cannot be constructed
 *  in a plain JVM unit test -- it takes a real `android.view.View` and calls `findViewById` on
 *  it for real `EditText`/`Button`/`TextView` instances, none of which exist off-device, and this
 *  project runs no Robolectric (banned here). So this does NOT instantiate SetupScreen; it locks
 *  the property that makes its prefill-then-persist design safe instead:
 *
 *  SetupScreen.init sets each EditText's text to `configStore.getXxx() ?: ""`. attemptConnect()
 *  then re-runs that same field's validator over whatever text is currently in the box. For an
 *  untouched field, "whatever text is in the box" IS the prefilled value -- so safety reduces to
 *  a round trip: re-validating an already-validated (or already-null/blank) value must return
 *  that exact same value. If this property ever broke, an untouched Connect press would silently
 *  rewrite or wipe a working config -- the exact bug this slice was built to close.
 *
 *  This is a proxy for the real guarantee, not a substitute for it: on-device verification (long-
 *  press to reopen settings on a device with a real voice_url/voice_token already set, press
 *  Connect without touching either field, confirm both keys are unchanged in shared_prefs) is
 *  still required and is explicitly NOT covered by this test. */
class SetupScreenPrefillTest {

    @Test
    fun `an already-validated voice URL round-trips through prefill unchanged`() {
        val stored = VoiceUrlValidator.validate("ws://inferscreen.local:8766")!!
        // SetupScreen.init: voiceInput.setText(stored) -- the box now holds exactly `stored`.
        // attemptConnect(): VoiceUrlValidator.validate(voiceInput.text.toString())
        assertEquals(stored, VoiceUrlValidator.validate(stored))
    }

    @Test
    fun `a base URL round-trips through prefill unchanged`() {
        val stored = UrlValidator.validate("http://inferscreen.local:8080")!!
        assertEquals(stored, UrlValidator.validate(stored))
    }

    @Test
    fun `an unset voice URL prefills blank and stays off after an untouched Connect`() {
        val stored: String? = null
        val prefillText = stored ?: "" // SetupScreen.init's exact expression
        assertNull(VoiceUrlValidator.validate(prefillText))
    }

    @Test
    fun `an unset voice token prefills blank and stays absent after an untouched Connect`() {
        val stored: String? = null
        val prefillText = stored ?: "" // SetupScreen.init's exact expression
        // SetupScreen.attemptConnect's own persistence rule for the token field (no validator,
        // trim-then-blank-check, mirroring the voice URL's blank-means-off).
        assertNull(prefillText.trim().ifBlank { null })
    }

    @Test
    fun `a set voice token round-trips through prefill unchanged`() {
        val stored = "a-voice-token"
        val prefillText = stored // SetupScreen.init: tokenInput.setText(stored)
        assertEquals(stored, prefillText.trim().ifBlank { null })
    }
}
