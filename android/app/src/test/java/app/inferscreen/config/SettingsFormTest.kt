package app.inferscreen.config

import app.inferscreen.ui.GeoPoint
import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import app.inferscreen.owner.PresenceThresholds
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsFormTest {
    private val cur = SettingsCurrent(
        baseUrl = "http://h:8080", voiceUrl = "ws://h:8766", voiceToken = "vt",
        cockpitUrl = "ws://10.0.0.5:8793/ws", cockpitToken = "ct",
        shelfUrl = "http://10.0.0.5:8097",
        presenter = PresenterKind.SCENE, theme = ThemeKind.ORIGINAL,
        location = GeoPoint(51.5, -0.12), ownerAddress = "AA:BB:CC:DD:EE:FF", scene = "rail",
    )

    /** The boxes exactly as SetupScreen prefills them. */
    private fun untouched() = SettingsInput(
        baseUrl = cur.baseUrl!!, voiceUrl = cur.voiceUrl!!, voiceToken = cur.voiceToken!!,
        cockpitUrl = cur.cockpitUrl!!, cockpitToken = cur.cockpitToken!!, shelfUrl = cur.shelfUrl!!,
        location = SettingsForm.formatLocation(cur.location), ownerPhone = cur.ownerAddress!!,
        presenter = cur.presenter, theme = cur.theme, scene = cur.scene,
    )

    private fun ok(i: SettingsInput) = (SettingsForm.evaluate(i, cur) as SettingsResult.Ok).plan
    private fun invalid(i: SettingsInput) = (SettingsForm.evaluate(i, cur) as SettingsResult.Invalid).fields

    @Test fun `untouched form changes nothing and does no file ops`() {
        val p = ok(untouched())
        assertFalse(p.presenterChanged); assertFalse(p.themeChanged); assertFalse(p.locationChanged)
        assertFalse(p.ownerChanged); assertFalse(p.sceneChanged)
        assertEquals(FileOp.Keep, p.locationOp); assertEquals(FileOp.Keep, p.ownerOp)
        assertNull(p.sceneToWrite)
        assertEquals(cur.cockpitUrl, p.cockpitUrl); assertEquals(cur.voiceUrl, p.voiceUrl)
        assertEquals(cur.shelfUrl, p.shelfUrl)
    }

    @Test fun `untouched form with nothing configured stays a no-op`() {
        val empty = cur.copy(voiceUrl = null, voiceToken = null, cockpitUrl = null, cockpitToken = null, shelfUrl = null, location = null, ownerAddress = null)
        val i = SettingsInput(cur.baseUrl!!, "", "", "", "", "", "", "", cur.presenter, cur.theme, cur.scene)
        val p = (SettingsForm.evaluate(i, empty) as SettingsResult.Ok).plan
        assertEquals(FileOp.Keep, p.locationOp); assertEquals(FileOp.Keep, p.ownerOp)
        assertFalse(p.locationChanged || p.ownerChanged)
    }

    @Test fun `invalid location blocks everything`() {
        val f = invalid(untouched().copy(location = "95,10", presenter = PresenterKind.CLASSIC))
        assertEquals(listOf(SettingsField.LOCATION), f)
    }

    @Test fun `every invalid field is reported`() {
        val f = invalid(untouched().copy(baseUrl = "x", voiceUrl = "http://v", cockpitUrl = "http://c", location = "z", ownerPhone = "nope"))
        assertEquals(
            listOf(SettingsField.BASE_URL, SettingsField.VOICE_URL, SettingsField.COCKPIT_URL, SettingsField.LOCATION, SettingsField.OWNER_PHONE), f,
        )
    }

    @Test fun `blank location deletes the file`() {
        val p = ok(untouched().copy(location = "  "))
        assertEquals(FileOp.Delete, p.locationOp); assertTrue(p.locationChanged)
    }

    @Test fun `blank owner phone deletes the file`() {
        val p = ok(untouched().copy(ownerPhone = ""))
        assertEquals(FileOp.Delete, p.ownerOp); assertTrue(p.ownerChanged)
    }

    @Test fun `new location is written as lat,lon`() {
        val p = ok(untouched().copy(location = " 48.86 , 2.35 "))
        assertEquals(FileOp.Write("48.86,2.35\n"), p.locationOp)
    }

    @Test fun `lower-case mac is written upper-case`() {
        val p = ok(untouched().copy(ownerPhone = "11:22:33:44:55:66".lowercase()))
        assertEquals(FileOp.Write("11:22:33:44:55:66\n"), p.ownerOp)
        val q = ok(untouched().copy(ownerPhone = "aa:bb:cc:dd:ee:00"))
        assertEquals(FileOp.Write("AA:BB:CC:DD:EE:00\n"), q.ownerOp)
        assertTrue(q.ownerChanged)
    }

    @Test fun `same mac in other case is no change`() {
        assertFalse(ok(untouched().copy(ownerPhone = "aa:bb:cc:dd:ee:ff")).ownerChanged)
    }

    @Test fun `invalid mac blocks`() {
        assertEquals(listOf(SettingsField.OWNER_PHONE), invalid(untouched().copy(ownerPhone = "AA:BB:CC")))
    }

    @Test fun `presenter change flags presenterChanged`() {
        val p = ok(untouched().copy(presenter = PresenterKind.CLASSIC))
        assertTrue(p.presenterChanged); assertFalse(p.themeChanged)
    }

    @Test fun `an unknown stored presenter name falls back to Classic and an untouched SAVE writes nothing`() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putString("presenter_kind", "NO_SUCH_KIND").apply()
        val store = ConfigStore(prefs)
        assertEquals(PresenterKind.CLASSIC, store.getPresenterKind())
        val now = cur.copy(presenter = store.getPresenterKind())
        val input = untouched().copy(presenter = now.presenter)
        val p = (SettingsForm.evaluate(input, now) as SettingsResult.Ok).plan
        assertFalse(p.presenterChanged)
        assertEquals(PresenterKind.CLASSIC, p.presenter)
        assertEquals("NO_SUCH_KIND", prefs.getString("presenter_kind", null))
    }

    @Test fun `retired presenter names no longer parse and a device that stored one comes up Classic`() {
        for (gone in listOf("KERF", "ORGANISM", "STRATA")) {
            assertNull(gone, PresenterKind.parse(gone))
            val prefs = FakeSharedPreferences()
            prefs.edit().putString("presenter_kind", gone).apply()
            assertEquals(gone, PresenterKind.CLASSIC, ConfigStore(prefs).getPresenterKind())
        }
    }

    @Test fun `presenter names parse, unknown names are null`() {
        assertEquals(PresenterKind.PATCHBAY, PresenterKind.parse("PATCHBAY"))
        assertEquals(PresenterKind.SCENE, PresenterKind.parse("SCENE"))
        assertNull(PresenterKind.parse("NOPE"))
        assertNull(PresenterKind.parse(""))
    }

    @Test fun `leaving stored Scene for Classic is a change`() {
        val g = cur.copy(presenter = PresenterKind.SCENE)
        val p = (SettingsForm.evaluate(untouched().copy(presenter = PresenterKind.CLASSIC), g) as SettingsResult.Ok).plan
        assertTrue(p.presenterChanged); assertEquals(PresenterKind.CLASSIC, p.presenter)
    }

    @Test fun `theme-only change flags themeChanged only`() {
        val p = ok(untouched().copy(theme = ThemeKind.DAYLIGHT))
        assertTrue(p.themeChanged)
        assertFalse(p.presenterChanged || p.locationChanged || p.ownerChanged || p.sceneChanged)
    }

    @Test fun `scene card change is reported`() {
        val p = ok(untouched().copy(scene = "other"))
        assertTrue(p.sceneChanged); assertEquals("other", p.sceneToWrite)
    }

    @Test fun `blank cockpit fields become null`() {
        val p = ok(untouched().copy(cockpitUrl = "", cockpitToken = "  "))
        assertNull(p.cockpitUrl); assertNull(p.cockpitToken)
    }

    @Test fun `cockpit url keeps its path`() {
        assertEquals("ws://h:1/ws", ok(untouched().copy(cockpitUrl = "ws://h:1/ws")).cockpitUrl)
    }

    @Test fun `applyFiles writes atomically and deletes`() {
        val dir = createTempDir("settings")
        try {
            File(dir, "owner_ble").writeText("old\n")
            val p = ok(untouched().copy(location = "1,2", ownerPhone = ""))
            p.applyFiles(dir)
            assertEquals("1.0,2.0\n", File(dir, "location").readText())
            assertFalse(File(dir, "owner_ble").exists())
            assertFalse(File(dir, "location.tmp").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun `blank shelf url becomes null`() {
        assertNull(ok(untouched().copy(shelfUrl = "")).shelfUrl)
        assertNull(ok(untouched().copy(shelfUrl = "   ")).shelfUrl)
    }

    @Test fun `shelf url is normalised to scheme host port`() {
        assertEquals("http://h:8097", ok(untouched().copy(shelfUrl = " http://h:8097/ ")).shelfUrl)
    }

    @Test fun `invalid non-blank shelf url blocks the save and is the only error`() {
        assertEquals(listOf(SettingsField.SHELF_URL), invalid(untouched().copy(shelfUrl = "ftp://h")))
        assertEquals(listOf(SettingsField.SHELF_URL), invalid(untouched().copy(shelfUrl = "10.0.0.5:8097", presenter = PresenterKind.CLASSIC)))
    }

    @Test fun `phone signal blank deletes a stored file and flags thresholdsChanged only`() {
        val c = cur.copy(thresholds = PresenceThresholds(-90))
        val p = (SettingsForm.evaluate(untouched().copy(phoneSignal = ""), c) as SettingsResult.Ok).plan
        assertEquals(FileOp.Delete, p.thresholdsOp)
        assertTrue(p.thresholdsChanged)
        assertFalse(p.ownerChanged); assertFalse(p.locationChanged); assertFalse(p.sceneChanged)
    }

    @Test fun `phone signal untouched keeps, blank with nothing stored keeps`() {
        val c = cur.copy(thresholds = PresenceThresholds(-90))
        val p = (SettingsForm.evaluate(untouched().copy(phoneSignal = " -90 "), c) as SettingsResult.Ok).plan
        assertEquals(FileOp.Keep, p.thresholdsOp); assertFalse(p.thresholdsChanged)
        assertEquals(FileOp.Keep, ok(untouched()).thresholdsOp)
    }

    @Test fun `phone signal change writes the normalised line`() {
        val p = ok(untouched().copy(phoneSignal = " -90 "))
        assertEquals(FileOp.Write("-90\n"), p.thresholdsOp)
        assertTrue(p.thresholdsChanged)
        assertFalse(p.ownerChanged); assertFalse(p.locationChanged)
    }

    @Test fun `invalid phone signal blocks save`() {
        for (bad in listOf("-68,-78", "-86,-92", "abc", "-30", "-111", "-86.5"))
            assertEquals(bad, listOf(SettingsField.PHONE_SIGNAL), invalid(untouched().copy(phoneSignal = bad)))
    }

    // Slice 5: source kind
    @Test fun `untouched form leaves the source unchanged`() {
        val p = ok(untouched())
        assertEquals(SourceKind.FLEET_STATE, p.sourceKind)
        assertFalse(p.sourceKindChanged); assertFalse(p.llamaEndpointsChanged)
    }

    @Test fun `llama cpp with no valid endpoint is refused and names the bad entry`() {
        val r = SettingsForm.evaluate(untouched().copy(sourceKind = SourceKind.LLAMA_CPP, llamaEndpoints = "ftp://h:1"), cur)
        val inv = r as SettingsResult.Invalid
        assertEquals(listOf(SettingsField.LLAMA_ENDPOINTS), inv.fields)
        assertTrue(inv.details.getValue(SettingsField.LLAMA_ENDPOINTS).contains("ftp://h:1"))
        assertEquals(listOf(SettingsField.LLAMA_ENDPOINTS), invalid(untouched().copy(sourceKind = SourceKind.LLAMA_CPP, llamaEndpoints = "")))
    }

    @Test fun `llama cpp with one bad entry among good ones is refused too`() {
        val f = invalid(untouched().copy(sourceKind = SourceKind.LLAMA_CPP, llamaEndpoints = "http://h:1, nope"))
        assertEquals(listOf(SettingsField.LLAMA_ENDPOINTS), f)
    }

    @Test fun `llama cpp with valid endpoints saves without any fleet base URL`() {
        val p = ok(untouched().copy(baseUrl = "", sourceKind = SourceKind.LLAMA_CPP, llamaEndpoints = "http://h:1=desk"))
        assertEquals(SourceKind.LLAMA_CPP, p.sourceKind); assertTrue(p.sourceKindChanged)
        assertEquals("http://h:1=desk", p.llamaEndpoints); assertTrue(p.llamaEndpointsChanged)
        assertNull(p.baseUrl)
    }

    @Test fun `demo needs no URL at all`() {
        val p = ok(untouched().copy(baseUrl = "", sourceKind = SourceKind.DEMO))
        assertEquals(SourceKind.DEMO, p.sourceKind); assertNull(p.baseUrl)
    }

    @Test fun `fleet feed still requires a valid base URL`() {
        assertEquals(listOf(SettingsField.BASE_URL), invalid(untouched().copy(baseUrl = "")))
    }

    @Test fun `bad endpoints are not checked while another source is selected`() {
        val p = ok(untouched().copy(llamaEndpoints = "junk"))
        assertEquals(SourceKind.FLEET_STATE, p.sourceKind)
    }
}
