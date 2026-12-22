package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScenePackTest {

    @get:Rule val tmp = TemporaryFolder()

    /** The v1 fixture (creature words, creature box); the public railyard manifest is read in its own test. */
    private fun realPackText(): String = TestPacks.V1_TEXT

    private fun realPack(): ScenePack = (ScenePack.parse(realPackText()) as PackParse.Ok).pack

    private fun err(text: String): ScenePackError = (ScenePack.parse(text) as PackParse.Err).error

    /** The real manifest with one edit applied to its parsed JSON. */
    private fun mutated(edit: (org.json.JSONObject) -> Unit): String {
        val o = org.json.JSONObject(realPackText())
        edit(o)
        return o.toString()
    }

    // --- the real pack ---

    @Test
    fun `railyard pack parses`() {
        val p = (ScenePack.parse(TestPacks.railyardText()) as PackParse.Ok).pack
        assertEquals("railyard", p.id)
        assertEquals(2, p.schemaVersion)
        assertEquals(960, p.frameW); assertEquals(480, p.frameH)
        assertEquals(Tod.values().toSet(), p.tods)
        assertEquals(Weather.values().toSet(), p.weathers)
        assertEquals(EventKind.values().toSet(), p.events.keys)
    }

    @Test
    fun `v1 fixture pack parses with every field`() {
        val p = realPack()
        assertEquals(TestPacks.V1_ID, p.id)
        assertEquals(960, p.frameW); assertEquals(480, p.frameH)
        assertEquals(Tod.values().toSet(), p.tods)
        assertEquals(Weather.values().toSet(), p.weathers)
        assertEquals(mapOf(EventKind.ARRIVAL to true, EventKind.SEAT_UP to false, EventKind.JOB_DONE to false, EventKind.STRAIN to false, EventKind.QUIET_END to true, EventKind.MODEL_SWAP to true), p.events)
        assertEquals(24, p.clips.fps); assertEquals(97, p.clips.frames)
        val pl = p.placement!!
        assertEquals(299, pl.horizonY)
        assertEquals(Moon(221, 56, 61), pl.moon)
        assertEquals(listOf(354, 52, 300, 313), pl.creatureBox)
        assertEquals(5, pl.towers.size)
        assertEquals(Tower(5, listOf(725, 109, 177, 227), 335, -16.1, listOf(835, 109)), pl.towers.last())
    }

    // --- optional rooftop-sign fields: lean_deg and roof ---

    private fun tower(text: String, i: Int = 0) = (ScenePack.parse(text) as PackParse.Ok).pack.placement!!.towers[i]
    private fun towerJson(o: org.json.JSONObject, i: Int = 0) = o.getJSONObject("placement").getJSONArray("towers").getJSONObject(i)

    @Test
    fun `lean and roof are parsed when present, for every real tower`() {
        val towers = realPack().placement!!.towers
        assertEquals(listOf(-10.1, -10.8, -14.4, 12.9, -16.1), towers.map { it.leanDeg })
        assertEquals(listOf(88, 130), towers[0].roof)
        assertTrue(towers.all { it.roof != null && it.roof!!.size == 2 })
    }

    @Test
    fun `lean and roof are absent for an older pack, not an error`() {
        val t = tower(mutated { o -> for (i in 0 until 5) towerJson(o, i).apply { remove("lean_deg"); remove("roof") } })
        assertNull(t.leanDeg)
        assertNull(t.roof)
    }

    @Test
    fun `a null lean or roof counts as absent and an integer lean is a number`() {
        val t = tower(mutated { o -> towerJson(o).put("lean_deg", org.json.JSONObject.NULL).put("roof", org.json.JSONObject.NULL) })
        assertNull(t.leanDeg); assertNull(t.roof)
        assertEquals(-9.0, tower(mutated { o -> towerJson(o).put("lean_deg", -9) }).leanDeg!!, 0.0)
    }

    @Test
    fun `a malformed lean or roof is refused with its path`() {
        assertEquals(ScenePackError.WrongType("placement.towers[0].lean_deg", "a number"),
            err(mutated { towerJson(it).put("lean_deg", "steep") }))
        assertEquals(ScenePackError.WrongType("placement.towers[0].lean_deg", "a number from -90 to 90"),
            err(mutated { towerJson(it).put("lean_deg", 120.0) }))
        assertEquals(ScenePackError.WrongType("placement.towers[0].roof", "two integers"),
            err(mutated { towerJson(it).put("roof", org.json.JSONArray(listOf(1))) }))
        assertEquals(ScenePackError.WrongType("placement.towers[0].roof", "two integers"),
            err(mutated { towerJson(it).put("roof", org.json.JSONArray(listOf("a", "b"))) }))
    }

    @Test
    fun `every slice 1 clip name is reproduced from the real pack templates`() {
        val p = realPack()
        // Slice 1's names, built independently of the pack code: 9 loops, 12 transitions, 27 events.
        val expected = LinkedHashSet<String>()
        val got = LinkedHashSet<String>()
        val tods = listOf("day" to Tod.DAY, "dusk" to Tod.DUSK, "night" to Tod.NIGHT)
        val wxs = listOf("calm" to Weather.CALM, "choppy" to Weather.CHOPPY, "storm" to Weather.STORM)
        val kinds = listOf("roar" to EventKind.ARRIVAL, "charge" to EventKind.SEAT_UP, "breath" to EventKind.JOB_DONE)
        var loops = 0; var trs = 0; var evs = 0
        for ((tn, t) in tods) for ((wn, w) in wxs) {
            expected.add("loop_${tn}_$wn.mp4"); got.add(p.loopName(t, w)); loops++
            for ((kn, k) in kinds) {
                expected.add("ev_${kn}_${tn}_$wn.mp4"); got.add(p.eventName(k, t, w)); evs++
            }
        }
        for ((tn, t) in tods) for ((fn, f) in wxs) for ((on, o) in wxs) {
            val tr = p.transitionName(t, f, o)
            if (kotlin.math.abs(f.ordinal - o.ordinal) == 1) {
                expected.add("tr_${tn}_${fn}_to_$on.mp4"); got.add(tr!!); trs++
            } else assertNull(tr)
        }
        assertEquals(9, loops); assertEquals(12, trs); assertEquals(27, evs)
        assertEquals(48, expected.size)
        assertEquals(expected, got)
        // Spot literals, so the test cannot drift with its own formula.
        assertEquals("loop_night_storm.mp4", p.loopName(Tod.NIGHT, Weather.STORM))
        assertEquals("tr_dusk_storm_to_choppy.mp4", p.transitionName(Tod.DUSK, Weather.STORM, Weather.CHOPPY))
        assertEquals("ev_breath_day_calm.mp4", p.eventName(EventKind.JOB_DONE, Tod.DAY, Weather.CALM))
        // The SceneRules wrapper gives the same names.
        for ((_, t) in tods) for ((_, w) in wxs) {
            assertEquals(p.loopName(t, w), SceneRules.loopName(t, w, p))
        }
    }

    // --- typed errors ---

    @Test
    fun `not json is a typed error`() {
        assertTrue(err("{nope") is ScenePackError.NotJson)
        assertTrue(err("") is ScenePackError.NotJson)
    }

    @Test
    fun `unknown or absent schema is a typed error`() {
        assertEquals(ScenePackError.UnknownSchema("inferscreen-scene-pack/3"),
            err(mutated { it.put("schema", "inferscreen-scene-pack/3") }))
        assertEquals(ScenePackError.MissingField("schema"), err(mutated { it.remove("schema") }))
        assertEquals(ScenePackError.WrongType("schema", "a string"), err(mutated { it.put("schema", 1) }))
    }

    @Test
    fun `each required field missing gives MissingField with its path`() {
        assertEquals(ScenePackError.MissingField("id"), err(mutated { it.remove("id") }))
        assertEquals(ScenePackError.MissingField("frame"), err(mutated { it.remove("frame") }))
        assertEquals(ScenePackError.MissingField("tods"), err(mutated { it.remove("tods") }))
        assertEquals(ScenePackError.MissingField("weathers"), err(mutated { it.remove("weathers") }))
        assertEquals(ScenePackError.MissingField("events"), err(mutated { it.remove("events") }))
        assertEquals(ScenePackError.MissingField("clips"), err(mutated { it.remove("clips") }))
        assertEquals(ScenePackError.MissingField("clips.loop"), err(mutated { it.getJSONObject("clips").remove("loop") }))
        assertEquals(ScenePackError.MissingField("clips.frames"), err(mutated { it.getJSONObject("clips").remove("frames") }))
        assertEquals(ScenePackError.MissingField("frame.w"), err(mutated { it.getJSONObject("frame").remove("w") }))
        assertEquals(ScenePackError.MissingField("events.roar.audio"),
            err(mutated { it.getJSONObject("events").getJSONObject("roar").remove("audio") }))
        assertEquals(ScenePackError.MissingField("placement.moon"),
            err(mutated { it.getJSONObject("placement").remove("moon") }))
    }

    @Test
    fun `wrong types and unknown names are typed errors`() {
        assertEquals(ScenePackError.WrongType("clips.fps", "a positive integer"),
            err(mutated { it.getJSONObject("clips").put("fps", 0) }))
        assertEquals(ScenePackError.WrongType("clips.fps", "an integer"),
            err(mutated { it.getJSONObject("clips").put("fps", "24") }))
        assertEquals(ScenePackError.UnknownName("tods", "noon"),
            err(mutated { it.put("tods", org.json.JSONArray(listOf("day", "noon"))) }))
        assertEquals(ScenePackError.UnknownName("weathers", "hail"),
            err(mutated { it.put("weathers", org.json.JSONArray(listOf("hail"))) }))
        assertEquals(ScenePackError.WrongType("tods", "a non-empty array"),
            err(mutated { it.put("tods", org.json.JSONArray()) }))
        assertEquals(ScenePackError.WrongType("placement.creature.box", "four integers"),
            err(mutated { it.getJSONObject("placement").getJSONObject("creature").put("box", org.json.JSONArray(listOf(1, 2))) }))
    }

    @Test
    fun `a template with an unknown placeholder is a typed error`() {
        assertEquals(ScenePackError.UnknownPlaceholder("clips.loop", "mood"),
            err(mutated { it.getJSONObject("clips").put("loop", "loop_{tod}_{mood}.mp4") }))
        // {kind} is valid for events only.
        assertEquals(ScenePackError.UnknownPlaceholder("clips.loop", "kind"),
            err(mutated { it.getJSONObject("clips").put("loop", "{kind}_{tod}.mp4") }))
        assertEquals(ScenePackError.UnknownPlaceholder("clips.transition", "weather"),
            err(mutated { it.getJSONObject("clips").put("transition", "tr_{weather}.mp4") }))
        assertEquals(ScenePackError.UnknownPlaceholder("clips.event", "from"),
            err(mutated { it.getJSONObject("clips").put("event", "ev_{from}.mp4") }))
    }

    @Test
    fun `templates that are not plain file names are refused`() {
        for (bad in listOf("../loop_{tod}_{weather}.mp4", "a/b_{tod}_{weather}.mp4", ".hidden.mp4", "", "loop_{tod_{weather}.mp4", "loop_{tod}}.mp4")) {
            val e = err(mutated { it.getJSONObject("clips").put("loop", bad) })
            assertTrue("$bad -> $e", e is ScenePackError.BadTemplate || e is ScenePackError.UnknownPlaceholder)
        }
    }

    @Test
    fun `an event kind the presenter does not know is skipped and placement is optional`() {
        val p = (ScenePack.parse(mutated {
            it.getJSONObject("events").put("sneeze", org.json.JSONObject().put("audio", true))
            it.remove("placement")
        }) as PackParse.Ok).pack
        assertEquals(6, p.events.size) // arrival, seat_up, job_done, strain, quiet_end, model_swap; "sneeze" is skipped
        assertNull(p.placement)
    }

    @Test
    fun `a non-json or garbage manifest never throws`() {
        for (t in listOf("[]", "null", "{\"schema\":null}", "{\"schema\":\"inferscreen-scene-pack/1\",\"id\":5}", "\u0000")) {
            assertTrue(t, ScenePack.parse(t) is PackParse.Err)
        }
    }

    // --- director honours the pack ---

    private val packNoBreath: ScenePack get() = realPack().copy(
        events = mapOf(EventKind.ARRIVAL to true, EventKind.SEAT_UP to false),
        clips = realPack().clips.copy(loop = "L_{tod}-{weather}.mp4"),
    )

    @Test
    fun `an event absent from the pack is never requested`() {
        val d = SceneDirector(packNoBreath)
        d.wantTod = Tod.DAY
        d.setTarget(Weather.CALM)
        d.begin()
        assertFalse(d.queueEvent(EventKind.JOB_DONE, true))
        assertFalse(d.hasPendingEvent())
        assertEquals("L_day-calm.mp4", d.advance().name) // clip names come from the pack's templates
        assertTrue(d.queueEvent(EventKind.SEAT_UP, true))
    }

    @Test
    fun `audio false events play muted even when sound is asked for`() {
        val d = SceneDirector(realPack())
        d.setTarget(Weather.CALM)
        d.begin()
        assertTrue(d.queueEvent(EventKind.SEAT_UP, muted = false))
        assertTrue(d.advance().muted)
    }

    @Test
    fun `only an audio true event can play with sound and only when asked`() {
        val d = SceneDirector(realPack())
        d.setTarget(Weather.CALM)
        d.begin()
        assertTrue(d.queueEvent(EventKind.ARRIVAL, muted = false))
        assertFalse(d.advance().muted)
        val d2 = SceneDirector(realPack())
        d2.setTarget(Weather.CALM); d2.begin()
        assertTrue(d2.queueEvent(EventKind.ARRIVAL, muted = true)) // fleet-style request stays muted
        assertTrue(d2.advance().muted)
        // A pack that marks roar audio false mutes the debug roar too.
        val d3 = SceneDirector(realPack().copy(events = mapOf(EventKind.ARRIVAL to false)))
        d3.setTarget(Weather.CALM); d3.begin()
        assertTrue(d3.queueEvent(EventKind.ARRIVAL, muted = false))
        assertTrue(d3.advance().muted)
    }

    // --- selection ---

    @Test
    fun `no active file means no scene`() {
        assertEquals(SceneSource.None, SceneLocator.decide(null, emptySet()))
        assertEquals(SceneSource.None, SceneLocator.decide(null, setOf("harbor")))
    }

    @Test
    fun `a wrong active is an error not a fallback`() {
        assertEquals(SceneSource.Pack("harbor"), SceneLocator.decide("harbor\n", setOf("harbor")))
        assertEquals(SceneSource.Pack("p-1"), SceneLocator.decide("  p-1  \nignored", setOf("p-1")))
        assertTrue(SceneLocator.decide("", setOf("harbor")) is SceneSource.Bad)
        assertTrue(SceneLocator.decide("\n", setOf("harbor")) is SceneSource.Bad)
        assertTrue(SceneLocator.decide("nope", setOf("harbor")) is SceneSource.Bad)
        assertTrue(SceneLocator.decide("../etc", setOf("etc")) is SceneSource.Bad)
        assertTrue(SceneLocator.decide("a/b", setOf("a")) is SceneSource.Bad)
    }

    @Test
    fun `load reads the installed pack from a files dir`() {
        val files = tmp.newFolder("files")
        assertTrue(SceneLocator.load(files) is SceneState.None)
        // a bare pack dir outside files/scenes is never a scene source
        File(files, "harbor").mkdirs()
        assertTrue(SceneLocator.load(files) is SceneState.None)

        File(files, "scenes/harbor").mkdirs()
        File(files, "scenes/active").writeText("harbor\n")
        assertEquals("scenes/harbor/pack.json is missing", (SceneLocator.load(files) as SceneState.Bad).reason)

        File(files, "scenes/harbor/pack.json").writeText(realPackText())
        val ready = SceneLocator.load(files) as SceneState.Ready
        assertEquals(realPack(), ready.pack)
        assertEquals(File(files, "scenes/harbor"), ready.dir)

        File(files, "scenes/harbor/pack.json").writeText("{\"schema\":\"x/9\"}")
        val bad = SceneLocator.load(files) as SceneState.Bad
        assertTrue(bad.reason, bad.reason.contains("unknown schema"))
    }

    // --- pack v2 (inferscreen-scene-pack/2) ---

    private fun v2(edit: (org.json.JSONObject) -> Unit = {}): String {
        val o = org.json.JSONObject("""
            {"schema":"inferscreen-scene-pack/2","id":"yard","frame":{"w":960,"h":480},
             "tods":["day","dusk","night"],"weathers":["calm","choppy","storm"],
             "clips":{"loop":"loop_{tod}_{weather}.mp4","transition":"tr_{tod}_{from}_to_{to}.mp4",
                      "event":"ev_{kind}_{tod}_{weather}.mp4","fps":24,"frames":97},
             "events":{"arrival":{"audio":true},"seat_up":{"audio":false},"job_done":{"audio":false},"bogus":{"audio":true}},
             "anchors":{"horizon_y":300,
               "slots":[
                 {"slot":1,"box":[10,100,100,200],"sign":[60,100],"base_y":300,"lean_deg":-2.5},
                 {"slot":2,"box":[150,100,100,200],"sign":[200,100],"base_y":301,"lean_deg":0},
                 {"slot":3,"box":[300,100,100,200],"sign":[350,100],"base_y":302,"lean_deg":1.5},
                 {"slot":4,"box":[450,100,100,200],"sign":[500,100],"base_y":303,"lean_deg":3},
                 {"slot":5,"box":[600,100,100,200],"sign":[650,100],"base_y":304,"lean_deg":-4}],
               "dial":{"cx":800,"cy":60,"r":40},
               "flock":{"box":[100,20,700,80]}}}
        """.trimIndent())
        edit(o)
        return o.toString()
    }

    @Test
    fun `v2 pack maps anchors onto the same placement`() {
        val p = (ScenePack.parse(v2()) as PackParse.Ok).pack
        assertEquals(2, p.schemaVersion)
        val pl = p.placement!!
        assertEquals(300, pl.horizonY)
        assertEquals(Moon(800, 60, 40), pl.moon)
        assertNull(pl.creatureBox)
        assertEquals(listOf(100, 20, 700, 80), pl.flockBox)
        assertEquals(5, pl.towers.size)
        assertEquals(Tower(1, listOf(10, 100, 100, 200), 300, -2.5, listOf(60, 100)), pl.towers[0])
        assertEquals(Tower(5, listOf(600, 100, 100, 200), 304, -4.0, listOf(650, 100)), pl.towers[4])
        assertEquals(0.0, pl.towers[1].leanDeg!!, 0.0)
        // generic keys read, unknown key skipped
        assertEquals(mapOf(EventKind.ARRIVAL to true, EventKind.SEAT_UP to false, EventKind.JOB_DONE to false), p.events)
    }

    @Test
    fun `v1 pack has no flock box and keeps its creature box`() {
        val pl = realPack().placement!!
        assertNull(pl.flockBox)
        assertEquals(1, realPack().schemaVersion)
    }

    @Test
    fun `v2 missing any anchor is refused`() {
        fun anchors(o: org.json.JSONObject) = o.getJSONObject("anchors")
        fun slot0(o: org.json.JSONObject) = anchors(o).getJSONArray("slots").getJSONObject(0)
        val cases: List<Pair<String, (org.json.JSONObject) -> Unit>> = listOf(
            "anchors" to { o -> o.remove("anchors") },
            "anchors.horizon_y" to { o -> anchors(o).remove("horizon_y") },
            "anchors.slots" to { o -> anchors(o).remove("slots") },
            "anchors.dial" to { o -> anchors(o).remove("dial") },
            "anchors.dial.cx" to { o -> anchors(o).getJSONObject("dial").remove("cx") },
            "anchors.dial.cy" to { o -> anchors(o).getJSONObject("dial").remove("cy") },
            "anchors.dial.r" to { o -> anchors(o).getJSONObject("dial").remove("r") },
            "anchors.flock" to { o -> anchors(o).remove("flock") },
            "anchors.flock.box" to { o -> anchors(o).getJSONObject("flock").remove("box") },
            "anchors.slots[0].slot" to { o -> slot0(o).remove("slot") },
            "anchors.slots[0].box" to { o -> slot0(o).remove("box") },
            "anchors.slots[0].sign" to { o -> slot0(o).remove("sign") },
            "anchors.slots[0].base_y" to { o -> slot0(o).remove("base_y") },
            "anchors.slots[0].lean_deg" to { o -> slot0(o).remove("lean_deg") },
        )
        for ((path, edit) in cases) {
            val e = err(v2(edit))
            assertEquals(path, ScenePackError.MissingField(path), e)
        }
    }

    @Test
    fun `v2 wrong typed anchors and too few slots are refused`() {
        assertTrue(err(v2 { it.getJSONObject("anchors").getJSONArray("slots").remove(4) }) is ScenePackError.WrongType)
        assertTrue(err(v2 { it.getJSONObject("anchors").put("horizon_y", "x") }) is ScenePackError.WrongType)
        assertTrue(err(v2 { it.getJSONObject("anchors").getJSONObject("flock").put("box", org.json.JSONArray("[1,2,3]")) }) is ScenePackError.WrongType)
        assertTrue(err(v2 { it.getJSONObject("anchors").getJSONArray("slots").getJSONObject(2).put("sign", org.json.JSONArray("[1]")) }) is ScenePackError.WrongType)
        assertTrue(err(v2 { it.getJSONObject("anchors").getJSONArray("slots").getJSONObject(2).put("lean_deg", "tilt") }) is ScenePackError.WrongType)
        // v1 placement is not accepted in place of anchors
        assertEquals(ScenePackError.MissingField("anchors"), err(v2 { it.remove("anchors"); it.put("placement", org.json.JSONObject()) }))
    }

    @Test
    fun `event tokens differ between v1 and v2`() {
        val v1 = realPack()
        val p2 = (ScenePack.parse(v2()) as PackParse.Ok).pack
        assertEquals("roar", v1.eventToken(EventKind.ARRIVAL))
        assertEquals("charge", v1.eventToken(EventKind.SEAT_UP))
        assertEquals("breath", v1.eventToken(EventKind.JOB_DONE))
        assertEquals("ev_roar_day_calm.mp4", v1.eventName(EventKind.ARRIVAL, Tod.DAY, Weather.CALM))
        assertEquals("ev_arrival_day_calm.mp4", p2.eventName(EventKind.ARRIVAL, Tod.DAY, Weather.CALM))
        assertEquals("ev_seat_up_night_storm.mp4", p2.eventName(EventKind.SEAT_UP, Tod.NIGHT, Weather.STORM))
        assertEquals("ev_job_done_dusk_choppy.mp4", p2.eventName(EventKind.JOB_DONE, Tod.DUSK, Weather.CHOPPY))
        // v1 keys are the creature words; a v2 key in a v1 pack is skipped
        val skipped = (ScenePack.parse(mutated {
            it.getJSONObject("events").put("arrival", org.json.JSONObject("{\"audio\":true}"))
        }) as PackParse.Ok).pack
        assertEquals(realPack().events, skipped.events)
    }

    @Test
    fun `v2 tod-only event template ignores weather`() {
        val p = (ScenePack.parse(v2 { it.getJSONObject("clips").put("event", "ev_{kind}_{tod}.mp4") }) as PackParse.Ok).pack
        for (w in Weather.values()) assertEquals("ev_arrival_dusk.mp4", p.eventName(EventKind.ARRIVAL, Tod.DUSK, w))
        // and a template that still names a weather is accepted too (the default v2() above)
        assertTrue(ScenePack.parse(v2()) is PackParse.Ok)
    }

    // --- strain (slice M) ---

    @Test
    fun `strain has the token strain in both schema versions and a debug alias`() {
        assertEquals("strain", ScenePack.eventToken(1, EventKind.STRAIN))
        assertEquals("strain", ScenePack.eventToken(2, EventKind.STRAIN))
        assertEquals(EventKind.STRAIN, SceneRules.parseEventKind("STRAIN"))
        assertEquals("ev_strain_night_storm.mp4", realPack().eventName(EventKind.STRAIN, Tod.NIGHT, Weather.STORM))
    }

    @Test
    fun `strain is never requested from a pack that does not declare it`() {
        val d = SceneDirector(realPack().copy(events = mapOf(EventKind.ARRIVAL to true))) // no strain declared
        d.setTarget(Weather.CALM)
        d.begin()
        assertFalse(d.queueEvent(EventKind.STRAIN, true))
        assertFalse(d.hasPendingEvent())
        val d2 = SceneDirector(realPack().copy(events = mapOf(EventKind.STRAIN to false)))
        d2.setTarget(Weather.CALM)
        d2.begin()
        assertTrue(d2.queueEvent(EventKind.STRAIN, muted = false))
        assertTrue(d2.advance().muted) // audio false: silent whatever is asked
    }

    @Test
    fun `a pack declaring strain parses it as a kind`() {
        val text = mutated { it.getJSONObject("events").put("strain", org.json.JSONObject().put("audio", false)) }
        val p = (ScenePack.parse(text) as PackParse.Ok).pack
        assertEquals(false, p.events[EventKind.STRAIN])
    }
}
