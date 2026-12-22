package app.inferscreen.net.cockpit

import app.inferscreen.model.SeatState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures are `../car-thing/docs/deviceinfo-protocol.md`'s own literal examples (the
 *  `POST /action` confirm_token flow, the `mb` block shape) and `ControlSlot.tsx`'s
 *  `ButtonConfig`/`deviceInfo.ts`'s `RouterInfo`/`MbState` field lists -- never invented shapes. */
class DeviceInfoProtocolTest {

    @Test
    fun `parseButtonsConfig parses ControlSlot-tsx's ButtonConfig fields`() {
        val json = JSONObject(
            """
            {"buttons":[
              {"id":"router:qwen38","displayName":"QWEN38","subLabel":"27B","kind":"model",
               "expectedModel":"qwen38","requiresRouter":true,"requiresLoadedModel":false,
               "confirm":true,"icons":{"active":"a.png","inactive":"i.png"}}
            ]}
            """.trimIndent(),
        )
        val buttons = DeviceInfoProtocol.parseButtonsConfig(json)
        assertEquals(1, buttons.size)
        val b = buttons[0]
        assertEquals("router:qwen38", b.id)
        assertEquals("QWEN38", b.displayName)
        assertEquals("27B", b.subLabel)
        assertEquals("model", b.kind)
        assertEquals("qwen38", b.expectedModel)
        assertTrue(b.requiresRouter)
        assertFalse(b.requiresLoadedModel)
        assertTrue(b.confirm)
        assertEquals("a.png", b.icons?.active)
        assertEquals("i.png", b.icons?.inactive)
    }

    @Test
    fun `parseButtonsConfig icons is null when the config sends no icons object`() {
        val json = JSONObject("""{"buttons":[{"id":"router:kill","kind":"action"}]}""")
        assertNull(DeviceInfoProtocol.parseButtonsConfig(json)[0].icons)
    }

    @Test
    fun `parseButtonsConfig degrades a missing buttons array to empty`() {
        assertTrue(DeviceInfoProtocol.parseButtonsConfig(JSONObject("{}")).isEmpty())
    }

    @Test
    fun `parseButtonsConfig skips a button object with no id`() {
        val json = JSONObject("""{"buttons":[{"displayName":"no id"}]}""")
        assertTrue(DeviceInfoProtocol.parseButtonsConfig(json).isEmpty())
    }

    @Test
    fun `parseButtonsConfig booleans default false when absent`() {
        val json = JSONObject("""{"buttons":[{"id":"router:kill","kind":"action"}]}""")
        val b = DeviceInfoProtocol.parseButtonsConfig(json)[0]
        assertFalse(b.requiresRouter)
        assertFalse(b.requiresLoadedModel)
        assertFalse(b.confirm)
    }

    // `GET /state`'s fleet.router / mb / fleet_state slice (deviceInfo.ts's RouterInfo/MbState).

    @Test
    fun `parseState parses fleet-router into RouterState`() {
        val json = JSONObject(
            """{"fleet":{"router":{"available":true,"loaded":"qwen38","loading":null,
                "count":3,"ids":["qwen38","q38h"]}}}""",
        )
        val router = DeviceInfoProtocol.parseState(json).router!!
        assertTrue(router.available)
        assertEquals("qwen38", router.loaded)
        assertNull(router.loading)
        assertEquals(3, router.count)
        assertEquals(listOf("qwen38", "q38h"), router.ids)
    }

    @Test
    fun `parseState degrades a missing fleet-router to null, never a guessed default`() {
        assertNull(DeviceInfoProtocol.parseState(JSONObject("{}")).router)
    }

    @Test
    fun `parseState parses the mb block's switching+lastResult+pcreate, per deviceInfo-ts's MbState`() {
        val json = JSONObject(
            """
            {"mb":{
              "switching":{"id":"mb.profile.q38h","target":"q38h","phase":"health",
                           "elapsedMs":4200,"startedAtMs":1000,"budgetMs":90000},
              "lastResult":{"id":"mb.profile.chat","ok":false,"ms":1200,"error":"timeout"},
              "pcreate":{"up":true,"port":8188,"probedAtMs":9999}
            }}
            """.trimIndent(),
        )
        val mb = DeviceInfoProtocol.parseState(json).mb!!
        assertEquals("mb.profile.q38h", mb.switching?.id)
        assertEquals("q38h", mb.switching?.target)
        assertEquals("health", mb.switching?.phase)
        assertEquals(4200L, mb.switching?.elapsedMs)
        assertEquals("mb.profile.chat", mb.lastResult?.id)
        assertFalse(mb.lastResult!!.ok)
        assertEquals("timeout", mb.lastResult?.error)
        assertEquals(true, mb.pcreateUp)
    }

    @Test
    fun `parseState -- mb block with null switching+lastResult (the doc's idle example)`() {
        val json = JSONObject("""{"mb":{"switching":null,"lastResult":null}}""")
        val mb = DeviceInfoProtocol.parseState(json).mb!!
        assertNull(mb.switching)
        assertNull(mb.lastResult)
        assertNull(mb.pcreateUp)
    }

    // The fixture below is the LIVE `fleet_state` captured off `GET /deviceinfo/state` at
    // 2026-08-30 04:34Z, verbatim except that `commands.actions`/`services`/`est_seconds`, the
    // `thermals`/`silicon`/`topology` blocks and the two hosts this file has nothing to assert
    // about (router-5080, the laptop) are trimmed -- no field is renamed, re-typed or invented.
    //
    // 🔴 It is the counter-example to the KDoc note that used to stand in DeviceInfoProtocol.kt:
    // `leaf` DOES exist on the wire, carrying name/inferred_from/known_leaves, and the senior
    // seat is `state:"serving"` with a real occupant while `herald` is FALSE. Reading that flag
    // as occupancy is what rendered the herald spot OFF on the wall (owner verdict 2026-08-29).
    private val capturedFleetState = """
        {"fleet_state":{
          "schema": "fleet-state/1",
          "generated_at_epoch": 1788064486,
          "poll_interval_s": 8,
          "hosts": [
            {
              "id": "gpu-host", "label": "gpu-host", "addr": "10.0.0.11",
              "role": "primary", "reachable": true, "age_s": 10,
              "seats": [
                {"id": "worker", "label": "worker", "port": 8081, "state": "empty",
                 "http_ok": false, "ready": null, "ready_gate": "none", "occupant": null,
                 "busy": null, "busy_slots": null, "slots": null, "decodes_per_s": null,
                 "window_s": null, "age_s": 10},
                {"id": "senior", "label": "senior", "port": 8080, "state": "serving",
                 "http_ok": true, "ready": null, "ready_gate": "none",
                 "occupant": {"id": "flashnext-uncapped", "short": "flashnext-uncapped",
                              "short_display": "FLASHNEXT-UN", "plate": null},
                 "busy": true, "busy_slots": 1, "slots": 1,
                 "decodes_per_s": 12.598400459369243, "window_s": 14.128777742385864,
                 "age_s": 10, "herald": false},
                {"id": "worker2", "label": "worker2", "port": 8082, "state": "empty",
                 "http_ok": false, "occupant": null, "age_s": 10},
                {"id": "worker3", "label": "worker3", "port": 8083, "state": "empty",
                 "http_ok": false, "occupant": null, "age_s": 10}
              ],
              "aux": [
                {"id": "tts-pocket", "label": "tts-pocket", "port": 8093, "state": "empty",
                 "occupant": null, "age_s": 10, "kind": "tts"},
                {"id": "npu-e4b", "label": "npu-e4b", "port": 8092, "state": "empty",
                 "occupant": null, "age_s": 10, "kind": "llm"},
                {"id": "pcreate", "label": "pcreate", "port": 8188, "state": "empty",
                 "occupant": null, "age_s": 10, "kind": "image"}
              ],
              "leaf": {"name": "unknown",
                       "inferred_from": ":8081=- :8082=- :8083=- :8080=flashnext-uncapped",
                       "known_leaves": ["chat", "prod", "swarm", "pair", "dsv4f", "q38", "q38h"],
                       "transition": null},
              "commands": {"flip": ["chat", "prod", "swarm", "pair", "dsv4f", "q38", "q38h"],
                           "summon": ["herald"], "dismiss": true}
            },
            {
              "id": "server", "label": "server", "addr": "10.0.0.12",
              "role": "lifeline", "reachable": true, "age_s": 10,
              "seats": [
                {"id": "coder", "label": "coder", "port": 8084, "state": "serving",
                 "http_ok": true, "ready": null, "ready_gate": "none",
                 "occupant": {"id": "gemma4-12b", "short": "gemma4-12b",
                              "short_display": "GEMMA12B", "plate": "nova"},
                 "busy": false, "busy_slots": 0, "slots": 1, "decodes_per_s": 0,
                 "window_s": 14.127799034118652, "age_s": 10}
              ],
              "aux": [],
              "commands": {"flip": [], "summon": [], "dismiss": false}
            }
          ]
        }}
    """.trimIndent()

    @Test
    fun `parseState reads the primary host's label and its INFERRED leaf, never a seat occupant`() {
        val profile = DeviceInfoProtocol.parseState(JSONObject(capturedFleetState)).profile!!
        assertEquals("gpu-host", profile.hostLabel)
        // `leaf.name` verbatim -- "unknown" is a legitimate reading the surface must render, not
        // a blank to be filled in from whoever happens to occupy the worker seat.
        assertEquals("unknown", profile.leafName)
        assertEquals(":8081=- :8082=- :8083=- :8080=flashnext-uncapped", profile.leafInferredFrom)
    }

    @Test
    fun `parseState -- picks the role=primary host, not hosts-0, when a lifeline host sorts first`() {
        val json = JSONObject(
            """
            {"fleet_state":{"hosts":[
              {"role":"lifeline","label":"server","leaf":null,"seats":[]},
              {"role":"primary","label":"gpu-host","leaf":{"name":"prod"},"seats":[]}
            ]}}
            """.trimIndent(),
        )
        val profile = DeviceInfoProtocol.parseState(json).profile!!
        assertEquals("gpu-host", profile.hostLabel)
        assertEquals("prod", profile.leafName)
    }

    @Test
    fun `parseState -- no host marked role=primary -- falls back to hosts-0`() {
        val json = JSONObject(
            """{"fleet_state":{"hosts":[{"label":"only-host","leaf":{"name":"chat"},"seats":[]}]}}""",
        )
        assertEquals("only-host", DeviceInfoProtocol.parseState(json).profile!!.hostLabel)
    }

    @Test
    fun `parseState -- host with no leaf object -- leafName null, never inferred from a seat`() {
        val json = JSONObject(
            """
            {"fleet_state":{"hosts":[
              {"role":"primary","label":"h","seats":[{"id":"worker","occupant":{"id":"ornith-9b"}}]}
            ]}}
            """.trimIndent(),
        )
        val profile = DeviceInfoProtocol.parseState(json).profile!!
        assertEquals("h", profile.hostLabel)
        assertNull(profile.leafName)
        assertNull(profile.leafInferredFrom)
    }

    @Test
    fun `parseState -- fleet_state null -- profile AND fleet null, distinct from an empty document`() {
        assertNull(DeviceInfoProtocol.parseState(JSONObject("""{"fleet_state":null}""")).profile)
        assertNull(DeviceInfoProtocol.parseState(JSONObject("""{"fleet_state":null}""")).fleet)
        assertNull(DeviceInfoProtocol.parseState(JSONObject("{}")).profile)
        assertNull(DeviceInfoProtocol.parseState(JSONObject("{}")).fleet)
    }

    // The embedded `fleet_state` is handed WHOLE to the app's own FleetDocParser (H1) rather than
    // collapsed into a pair of booleans -- so the MB surface renders seats through the same
    // already-tested model path the OVERVIEW presenters use.

    @Test
    fun `parseState populates fleet with every host and seat, not just a derived badge`() {
        val fleet = DeviceInfoProtocol.parseState(JSONObject(capturedFleetState)).fleet!!
        assertEquals("fleet-state/1", fleet.schema)
        val hosts = fleet.hosts!!
        assertEquals(2, hosts.size)
        val mb = hosts.first { it.id == "gpu-host" }
        assertEquals(listOf("worker", "senior", "worker2", "worker3"), mb.seats.map { it.id })
        assertEquals(listOf("tts-pocket", "npu-e4b", "pcreate"), mb.aux.map { it.id })
    }

    @Test
    fun `parseState -- the senior seat reads OCCUPIED and SERVING while herald is false`() {
        // The exact wall condition from the owner's 2026-08-29 screenshot. Occupancy is `state`;
        // `herald` is a qualifier on the seat's verb and must not be able to say "OFF" here.
        val fleet = DeviceInfoProtocol.parseState(JSONObject(capturedFleetState)).fleet!!
        val senior = fleet.hosts!!.first { it.id == "gpu-host" }.seats.first { it.id == "senior" }
        assertEquals(SeatState.SERVING, senior.state)
        assertEquals("FLASHNEXT-UN", senior.occupant!!.shortDisplay)
        assertEquals(false, senior.herald)
        assertTrue(senior.busy!!)
    }

    @Test
    fun `parseState -- the worker seat is EMPTY with no occupant, not a missing reading`() {
        val fleet = DeviceInfoProtocol.parseState(JSONObject(capturedFleetState)).fleet!!
        val worker = fleet.hosts!!.first { it.id == "gpu-host" }.seats.first { it.id == "worker" }
        assertEquals(SeatState.EMPTY, worker.state)
        assertNull(worker.occupant)
    }

    @Test
    fun `parseState -- the leaf object survives into the model, the KDoc claim it does not was false`() {
        val fleet = DeviceInfoProtocol.parseState(JSONObject(capturedFleetState)).fleet!!
        val leaf = fleet.hosts!!.first { it.id == "gpu-host" }.leaf!!
        assertEquals("unknown", leaf.name)
        assertEquals(":8081=- :8082=- :8083=- :8080=flashnext-uncapped", leaf.inferredFrom)
        assertEquals(listOf("chat", "prod", "swarm", "pair", "dsv4f", "q38", "q38h"), leaf.knownLeaves)
    }

    @Test
    fun `parseState -- the flip roster comes off commands, never a hardcoded profile array`() {
        val fleet = DeviceInfoProtocol.parseState(JSONObject(capturedFleetState)).fleet!!
        val mb = fleet.hosts!!.first { it.id == "gpu-host" }.commands
        assertEquals(listOf("chat", "prod", "swarm", "pair", "dsv4f", "q38", "q38h"), mb.flip)
        assertEquals(listOf("herald"), mb.summon)
        assertTrue(mb.dismiss)
        // A lifeline host offers no verbs at all -- an EMPTY roster, which renders
        // monitoring-only, never a fallback to the primary's list.
        val lifeline = fleet.hosts!!.first { it.id == "server" }.commands
        assertTrue(lifeline.flip.isEmpty())
        assertFalse(lifeline.dismiss)
    }

    // `POST /action` request body + response fixtures, from the doc's "Two-step confirm" section.

    @Test
    fun `buildActionRequestBody -- step 1, no confirm_token, no dry_run`() {
        val body = DeviceInfoProtocol.buildActionRequestBody("mb.profile.q38h")
        assertEquals("mb.profile.q38h", body.getString("id"))
        assertFalse(body.has("confirm_token"))
        assertFalse(body.has("dry_run"))
    }

    @Test
    fun `buildActionRequestBody -- step 2 carries confirm_token verbatim`() {
        val body = DeviceInfoProtocol.buildActionRequestBody("mb.profile.q38h", confirmToken = "abc123")
        assertEquals("abc123", body.getString("confirm_token"))
    }

    @Test
    fun `buildActionRequestBody -- dry_run true only appears when set`() {
        assertTrue(DeviceInfoProtocol.buildActionRequestBody("mb.profile.q38h", dryRun = true).getBoolean("dry_run"))
        assertFalse(DeviceInfoProtocol.buildActionRequestBody("mb.profile.q38h").has("dry_run"))
    }

    @Test
    fun `parseActionResponse -- the doc's literal step-1 confirm_token example`() {
        val body = JSONObject(
            """
            {
              "id": "mb.profile.q38h",
              "target": "q38h",
              "confirm_token": "0123456789abcdef0123456789abcdef",
              "expires_in_s": 30,
              "would": { "id": "mb.profile.q38h", "target": "q38h", "cmd": "cd ~ && ./profile.sh q38h", "ports": [8081], "verifyType": "completion" }
            }
            """.trimIndent(),
        )
        val result = DeviceInfoProtocol.parseActionResponse(200, body) as DeviceInfoProtocol.ActionResult.ConfirmRequired
        assertEquals("mb.profile.q38h", result.id)
        assertEquals("q38h", result.target)
        assertEquals("0123456789abcdef0123456789abcdef", result.confirmToken)
        assertEquals(30, result.expiresInS)
        assertEquals("cd ~ && ./profile.sh q38h", result.wouldCmd)
    }

    @Test
    fun `parseActionResponse -- 202 executed, no body -- Accepted`() {
        assertEquals(DeviceInfoProtocol.ActionResult.Accepted, DeviceInfoProtocol.parseActionResponse(202, null))
    }

    @Test
    fun `parseActionResponse -- the doc's confirm_token mismatch rejection`() {
        val body = JSONObject("""{"error":"confirm_token rejected: confirm_token mismatch"}""")
        val result = DeviceInfoProtocol.parseActionResponse(400, body) as DeviceInfoProtocol.ActionResult.Rejected
        assertEquals("confirm_token rejected: confirm_token mismatch", result.error)
    }

    @Test
    fun `parseActionResponse -- every doc-enumerated confirm_token rejection reason parses`() {
        for (reason in listOf(
            "no pending confirmation",
            "confirm_token already used",
            "confirm_token expired",
            "confirm_token bound to a different action id",
            "confirm_token mismatch",
        )) {
            val body = JSONObject().put("error", "confirm_token rejected: $reason")
            val result = DeviceInfoProtocol.parseActionResponse(400, body) as DeviceInfoProtocol.ActionResult.Rejected
            assertEquals("confirm_token rejected: $reason", result.error)
        }
    }

    @Test
    fun `parseActionResponse -- switch-in-progress rejection`() {
        val body = JSONObject("""{"error":"switch in progress: mb.profile.chat"}""")
        val result = DeviceInfoProtocol.parseActionResponse(400, body) as DeviceInfoProtocol.ActionResult.Rejected
        assertEquals("switch in progress: mb.profile.chat", result.error)
    }

    @Test
    fun `parseActionResponse -- a 400 with no parseable error body -- Unknown, never a fabricated reason`() {
        assertEquals(DeviceInfoProtocol.ActionResult.Unknown, DeviceInfoProtocol.parseActionResponse(400, null))
    }

    @Test
    fun `parseActionResponse -- 200 body missing confirm_token -- Accepted (dry_run echo shape)`() {
        val body = JSONObject("""{"id":"mb.profile.chat","dry_run":true,"would":{"cmd":"cd ~ && ./profile.sh chat"}}""")
        assertEquals(DeviceInfoProtocol.ActionResult.Accepted, DeviceInfoProtocol.parseActionResponse(200, body))
    }

    // ws(s)://host:port/ws -> http(s)://host:port -- no new ConfigStore key.

    @Test
    fun `deriveDeviceInfoHttpBase -- ws to http`() {
        assertEquals("http://192.0.2.1:8793", DeviceInfoProtocol.deriveDeviceInfoHttpBase("ws://192.0.2.1:8793/ws"))
    }

    @Test
    fun `deriveDeviceInfoHttpBase -- wss to https`() {
        assertEquals("https://example.invalid:443", DeviceInfoProtocol.deriveDeviceInfoHttpBase("wss://example.invalid:443/ws"))
    }

    @Test
    fun `deriveDeviceInfoHttpBase -- a bare host with no path still parses`() {
        assertEquals("http://host:8793", DeviceInfoProtocol.deriveDeviceInfoHttpBase("ws://host:8793"))
    }

    @Test
    fun `deriveDeviceInfoHttpBase -- not ws(s) -- null, never a guessed endpoint`() {
        assertNull(DeviceInfoProtocol.deriveDeviceInfoHttpBase("http://host:8793"))
        assertNull(DeviceInfoProtocol.deriveDeviceInfoHttpBase(""))
        assertNull(DeviceInfoProtocol.deriveDeviceInfoHttpBase("not a url"))
    }

    // Idea 27 slice G5: `compose` block parsing + buildActionRequestBody's `extra` payload.

    @Test
    fun `parseState -- compose block, configured with a roster`() {
        val json = JSONObject(
            """
            {"compose":{"configured":true,"roster":[
              {"key":"chat","class":"instruct","present":true,"default_ctx":32768}
            ],"lastResult":{"verb":"launch","ok":true,"kind":"ok","detail":"started","recovery":null}}}
            """.trimIndent(),
        )
        val compose = DeviceInfoProtocol.parseState(json).compose
        assertEquals(true, compose?.configured)
        assertEquals(1, compose?.roster?.size)
        assertEquals("chat", compose?.roster?.get(0)?.key)
        assertEquals(32768L, compose?.roster?.get(0)?.defaultCtx)
        assertEquals("launch", compose?.lastResult?.verb)
        assertTrue(compose?.lastResult?.ok == true)
    }

    @Test
    fun `parseState -- no compose key degrades to null, never a crash`() {
        assertNull(DeviceInfoProtocol.parseState(JSONObject("{}")).compose)
    }

    @Test
    fun `parseState -- a roster entry with no key is dropped, not a null crash`() {
        val json = JSONObject("""{"compose":{"configured":true,"roster":[{"present":true}]}}""")
        assertTrue(DeviceInfoProtocol.parseState(json).compose?.roster?.isEmpty() == true)
    }

    @Test
    fun `buildActionRequestBody -- extra fields ride alongside id, confirm_token still wins`() {
        val extra = JSONObject().put("selection", "x")
        val body = DeviceInfoProtocol.buildActionRequestBody("mb.compose.launch", confirmToken = "tok", extra = extra)
        assertEquals("mb.compose.launch", body.getString("id"))
        assertEquals("x", body.getString("selection"))
        assertEquals("tok", body.getString("confirm_token"))
    }

    @Test
    fun `buildActionRequestBody -- null extra is a no-op, same shape as before G5`() {
        val body = DeviceInfoProtocol.buildActionRequestBody("router:kill")
        assertFalse(body.has("selection"))
    }
}
