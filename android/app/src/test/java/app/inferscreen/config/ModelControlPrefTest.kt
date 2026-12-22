package app.inferscreen.config

import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Loading and unloading models is a switch that is off until the user turns it on in settings. */
class ModelControlPrefTest {
    private val cur = SettingsCurrent(
        baseUrl = null, voiceUrl = null, voiceToken = null, cockpitUrl = null, cockpitToken = null, shelfUrl = null,
        presenter = PresenterKind.BOARD, theme = ThemeKind.BANTAM, location = null, ownerAddress = null, scene = null,
        sourceKind = SourceKind.LLAMA_CPP, llamaEndpoints = "http://10.0.0.5:8080",
    )
    private fun input(allow: Boolean, kind: SourceKind = SourceKind.LLAMA_CPP) = SettingsInput(
        "", "", "", "", "", "", "", "", PresenterKind.BOARD, ThemeKind.BANTAM, null,
        sourceKind = kind, llamaEndpoints = "http://10.0.0.5:8080", allowModelControl = allow,
    )

    @Test fun `off when nothing is stored`() {
        assertFalse(ConfigStore(FakeSharedPreferences()).getAllowModelControl())
    }

    @Test fun `round trip`() {
        val s = ConfigStore(FakeSharedPreferences())
        s.setAllowModelControl(true); assertTrue(s.getAllowModelControl())
        s.setAllowModelControl(false); assertFalse(s.getAllowModelControl())
    }

    @Test fun `an untouched save changes nothing, in both builds`() {
        for (pub in listOf(false, true)) {
            val p = (SettingsForm.evaluate(input(false), cur, pub) as SettingsResult.Ok).plan
            assertFalse(p.allowModelControl); assertFalse(p.allowModelControlChanged)
        }
    }

    @Test fun `ticking the box is a change, in both builds`() {
        for (pub in listOf(false, true)) {
            val p = (SettingsForm.evaluate(input(true), cur, pub) as SettingsResult.Ok).plan
            assertTrue(p.allowModelControl); assertTrue(p.allowModelControlChanged)
        }
    }

    @Test fun `another source can not change it, the box is hidden there`() {
        val on = cur.copy(allowModelControl = true)
        val p = (SettingsForm.evaluate(input(false, SourceKind.DEMO), on, true) as SettingsResult.Ok).plan
        assertTrue(p.allowModelControl); assertFalse(p.allowModelControlChanged)
        assertEquals(SourceKind.DEMO, p.sourceKind)
    }
}
