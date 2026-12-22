package app.inferscreen.config

import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `open` (public) build's source and look rules, as pure functions, plus its settings evaluation. */
class PublicBuildTest {

    @Test
    fun `source kind is untouched in the private builds`() {
        for (k in SourceKind.values()) assertEquals(k, SourceKind.forBuild(k, false))
    }

    @Test
    fun `fleet feed becomes local servers in the public build, the rest stay`() {
        assertEquals(SourceKind.LLAMA_CPP, SourceKind.forBuild(SourceKind.FLEET_STATE, true))
        assertEquals(SourceKind.LLAMA_CPP, SourceKind.forBuild(SourceKind.LLAMA_CPP, true))
        assertEquals(SourceKind.DEMO, SourceKind.forBuild(SourceKind.DEMO, true))
    }

    @Test
    fun `chooser offers fleet feed only in the private builds`() {
        assertEquals(listOf(SourceKind.FLEET_STATE, SourceKind.LLAMA_CPP, SourceKind.DEMO), offeredSources(false))
        assertEquals(listOf(SourceKind.LLAMA_CPP, SourceKind.DEMO), offeredSources(true))
    }

    @Test
    fun `look default is classic privately and board publicly`() {
        assertEquals(PresenterKind.CLASSIC, lookForBuild(null, false))
        assertEquals(PresenterKind.BOARD, lookForBuild(null, true))
    }

    @Test
    fun `private builds keep every stored look`() {
        for (k in PresenterKind.values()) assertEquals(k, lookForBuild(k, false))
    }

    @Test
    fun `public build uses the board whatever look is stored`() {
        assertEquals(PresenterKind.BOARD, lookForBuild(PresenterKind.SCENE, true))
        assertEquals(PresenterKind.BOARD, lookForBuild(PresenterKind.CLASSIC, true))
        assertEquals(PresenterKind.BOARD, lookForBuild(PresenterKind.PATCHBAY, true))
        assertEquals(PresenterKind.BOARD, lookForBuild(PresenterKind.BOARD, true))
    }

    @Test
    fun `looks offered`() {
        assertEquals(PresenterKind.values().toList(), offeredLooks(false))
        assertEquals(listOf(PresenterKind.BOARD), offeredLooks(true))
    }

    // ---- settings evaluation ----

    private val cur = SettingsCurrent(
        baseUrl = null, voiceUrl = null, voiceToken = null, cockpitUrl = null, cockpitToken = null, shelfUrl = null,
        presenter = PresenterKind.BOARD, theme = ThemeKind.BANTAM, location = null, ownerAddress = null, scene = null,
        sourceKind = SourceKind.FLEET_STATE, llamaEndpoints = null,
    )

    /** What a public SetupScreen hands over: hidden rows blank, everything else as chosen. */
    private fun input(servers: String, kind: SourceKind = SourceKind.LLAMA_CPP) = SettingsInput(
        baseUrl = "", voiceUrl = "", voiceToken = "", cockpitUrl = "", cockpitToken = "", shelfUrl = "",
        location = "", ownerPhone = "", presenter = PresenterKind.BOARD, theme = ThemeKind.BANTAM, scene = null,
        sourceKind = kind, llamaEndpoints = servers,
    )

    @Test
    fun `public save with only servers filled is accepted`() {
        val r = SettingsForm.evaluate(input("http://10.0.1.50:8080=desk"), cur, publicBuild = true)
        val plan = (r as SettingsResult.Ok).plan
        assertEquals(SourceKind.LLAMA_CPP, plan.sourceKind)
        assertEquals("http://10.0.1.50:8080=desk", plan.llamaEndpoints)
        assertTrue(plan.llamaEndpointsChanged)
    }

    @Test
    fun `public save leaves hidden fields as stored and writes no file`() {
        val stored = cur.copy(
            baseUrl = "http://old:1", voiceUrl = "ws://v:1/ws", voiceToken = "vt", cockpitUrl = "ws://c:1/ws", cockpitToken = "ct",
            shelfUrl = "http://shelf:8097",
        )
        val plan = (SettingsForm.evaluate(input("http://h:8080"), stored, publicBuild = true) as SettingsResult.Ok).plan
        assertEquals("ws://v:1/ws", plan.voiceUrl)
        assertEquals("vt", plan.voiceToken)
        assertEquals("ws://c:1/ws", plan.cockpitUrl)
        assertEquals("ct", plan.cockpitToken)
        assertEquals("http://shelf:8097", plan.shelfUrl)
        assertEquals(null, plan.baseUrl)
        assertEquals(FileOp.Keep, plan.locationOp)
        assertEquals(FileOp.Keep, plan.ownerOp)
        assertEquals(FileOp.Keep, plan.thresholdsOp)
        assertEquals(null, plan.sceneToWrite)
        assertTrue(!plan.locationChanged && !plan.ownerChanged && !plan.thresholdsChanged && !plan.sceneChanged)
    }

    @Test
    fun `public save is not blocked by garbage in hidden boxes`() {
        val junk = input("http://h:8080").copy(baseUrl = "nope", voiceUrl = "x", cockpitUrl = "y", shelfUrl = "z", location = "q", ownerPhone = "r", phoneSignal = "s")
        assertTrue(SettingsForm.evaluate(junk, cur, publicBuild = true) is SettingsResult.Ok)
    }

    @Test
    fun `public build still rejects a bad servers box`() {
        assertTrue(SettingsForm.evaluate(input("not a url"), cur, publicBuild = true) is SettingsResult.Invalid)
        assertTrue(SettingsForm.evaluate(input(""), cur, publicBuild = true) is SettingsResult.Invalid)
    }

    @Test
    fun `public demo needs no servers`() {
        val plan = (SettingsForm.evaluate(input("", SourceKind.DEMO), cur, publicBuild = true) as SettingsResult.Ok).plan
        assertEquals(SourceKind.DEMO, plan.sourceKind)
    }

    @Test
    fun `public evaluation maps a fleet feed or scene input defensively`() {
        val i = input("http://h:8080", SourceKind.FLEET_STATE).copy(presenter = PresenterKind.SCENE)
        val plan = (SettingsForm.evaluate(i, cur, publicBuild = true) as SettingsResult.Ok).plan
        assertEquals(SourceKind.LLAMA_CPP, plan.sourceKind)
        assertEquals(PresenterKind.BOARD, plan.presenter)
        assertTrue(!plan.presenterChanged)
    }

    @Test
    fun `private evaluation is unchanged by the new parameter`() {
        val i = input("", SourceKind.FLEET_STATE).copy(baseUrl = "http://<build-host-ip>:8095")
        assertEquals(SettingsForm.evaluate(i, cur), SettingsForm.evaluate(i, cur, publicBuild = false))
    }

    @Test fun `the public build ignores the forced intensity launcher extra and the private builds keep it`() {
        assertEquals(null, forcedIntensityForBuild(true, 0.9))
        assertEquals(null, forcedIntensityForBuild(true, null))
        assertEquals(0.9, forcedIntensityForBuild(false, 0.9)!!, 0.0)
        assertEquals(null, forcedIntensityForBuild(false, null))
    }

    @Test fun `switching from demo to local servers resets the display, an unchanged source does not`() {
        val demo = sourceIdentity(SourceKind.DEMO, emptyList(), null)
        val local = sourceIdentity(SourceKind.LLAMA_CPP, listOf("http://10.0.0.5:8080"), null)
        assertTrue(mustResetDisplay(demo, local))
        assertTrue(mustResetDisplay(local, demo))
        assertTrue(mustResetDisplay(local, sourceIdentity(SourceKind.LLAMA_CPP, listOf("http://10.0.0.6:8080"), null)))
        assertTrue(!mustResetDisplay(local, sourceIdentity(SourceKind.LLAMA_CPP, listOf("http://10.0.0.5:8080"), null)))
        assertTrue(!mustResetDisplay(null, demo))
        assertTrue(mustResetDisplay(sourceIdentity(SourceKind.FLEET_STATE, emptyList(), "http://a"), sourceIdentity(SourceKind.FLEET_STATE, emptyList(), "http://b")))
    }
}
