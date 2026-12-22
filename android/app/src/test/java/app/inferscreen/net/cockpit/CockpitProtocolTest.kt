package app.inferscreen.net.cockpit

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures are the doc's own captured envelope examples (`../car-thing/docs/claude-protocol.md`
 *  lines 16-21) and the reference client's field lists (`protocol.ts`'s `SessionSummary`/`Ask`,
 *  `daemon.ts`'s request/hello/answer calls) -- never invented shapes. */
class CockpitProtocolTest {

    @Test
    fun `buildRequestFrame carries type request, per hub-js's silent-drop trap`() {
        val frame = JSONObject(CockpitProtocol.buildRequestFrame("claude.ping"))
        assertEquals("request", frame.getString("type"))
        assertEquals("claude.ping", frame.getString("method"))
        assertTrue(frame.has("id"))
        assertTrue(frame.has("params"))
    }

    @Test
    fun `buildHelloFrame is a bridge-hello request carrying the inferscreen role`() {
        val frame = JSONObject(CockpitProtocol.buildHelloFrame())
        assertEquals("request", frame.getString("type"))
        assertEquals("bridge.hello", frame.getString("method"))
        assertEquals("inferscreen", frame.getJSONObject("params").getString("role"))
    }

    @Test
    fun `buildPermissionAnswerFrame calls claude-permission-answer with requestId and decision`() {
        val frame = JSONObject(CockpitProtocol.buildPermissionAnswerFrame("req-1", "allow"))
        assertEquals("request", frame.getString("type"))
        assertEquals("claude.permission.answer", frame.getString("method"))
        val params = frame.getJSONObject("params")
        assertEquals("req-1", params.getString("requestId"))
        assertEquals("allow", params.getString("decision"))
    }

    @Test
    fun `parseEnvelope round-trips the doc's captured response, error and event shapes`() {
        val response = CockpitProtocol.parseEnvelope("""{"type":"response","id":"abc","result":{"ok":true}}""")
        assertTrue(response is CockpitEnvelope.Response)
        response as CockpitEnvelope.Response
        assertEquals("abc", response.id)
        assertEquals(true, response.result?.optBoolean("ok"))

        val error = CockpitProtocol.parseEnvelope("""{"type":"error","id":"abc","error":"Unknown method"}""")
        assertTrue(error is CockpitEnvelope.ErrorEnvelope)
        error as CockpitEnvelope.ErrorEnvelope
        assertEquals("Unknown method", error.error)

        val event = CockpitProtocol.parseEnvelope(
            """{"type":"event","topic":"claude.sessions.update","data":{"sessions":[]},"server_timestamp_ms":123}""",
        )
        assertTrue(event is CockpitEnvelope.Event)
        event as CockpitEnvelope.Event
        assertEquals("claude.sessions.update", event.topic)
        assertEquals(123L, event.serverTimestampMs)
    }

    @Test
    fun `parseEnvelope never throws on malformed or bare JSON-RPC-shaped input`() {
        assertEquals(CockpitEnvelope.Unknown, CockpitProtocol.parseEnvelope("not json"))
        // The obvious-but-wrong shape hub.js:42 drops silently -- a client parsing this MUST
        // treat it as Unknown, not crash and not mistake it for a response.
        assertEquals(CockpitEnvelope.Unknown, CockpitProtocol.parseEnvelope("""{"id":1,"method":"claude.ping"}"""))
    }

    @Test
    fun `CockpitHelloGate fires exactly once, first`() {
        val gate = CockpitHelloGate()
        assertTrue(gate.shouldSendHelloFirst())
        assertFalse(gate.shouldSendHelloFirst())
        assertFalse(gate.shouldSendHelloFirst())
    }

    @Test
    fun `parseSnapshot parses sessions, stats and clock fields from protocol-ts's Snapshot shape`() {
        val json = JSONObject(
            """
            {
              "sessions": [
                {
                  "id": "s1", "name": "poisoned-lesson", "state": "attention",
                  "lastActivityTs": 1000, "tokens": {"in": 10, "out": 20},
                  "context": 0.42, "pendingPermission": true,
                  "permissionMode": "default", "ended": false
                }
              ],
              "stats": {"active": 1, "attention": 1},
              "serverNowMs": 5000, "tzOffsetMin": -420
            }
            """.trimIndent(),
        )
        val snapshot = CockpitProtocol.parseSnapshot(json)
        assertEquals(1, snapshot.sessions.size)
        val s = snapshot.sessions[0]
        assertEquals("s1", s.id)
        assertEquals("attention", s.state)
        assertEquals(10L, s.tokensIn)
        assertEquals(20L, s.tokensOut)
        assertEquals(0.42, s.context!!, 1e-9)
        assertTrue(s.pendingPermission)
        assertEquals("default", s.permissionMode)
        assertFalse(s.ended)
        assertEquals(1, snapshot.activeCount)
        assertEquals(1, snapshot.attentionCount)
        assertEquals(5000L, snapshot.serverNowMs)
        assertEquals(-420, snapshot.tzOffsetMin)
    }

    @Test
    fun `parseSnapshot degrades a missing sessions array to empty rather than throwing`() {
        val snapshot = CockpitProtocol.parseSnapshot(JSONObject("{}"))
        assertTrue(snapshot.sessions.isEmpty())
        assertNull(snapshot.activeCount)
    }

    @Test
    fun `parseSessionSummary returns null without an id`() {
        assertNull(CockpitProtocol.parseSessionSummary(JSONObject("""{"name":"no-id"}""")))
    }

    @Test
    fun `parseSessionSummary reads agent and via, and nulls them when absent`() {
        val pi = CockpitProtocol.parseSessionSummary(
            JSONObject("""{"id":"pi:b","name":"pi worker work","state":"busy","agent":"pi","via":"mb-worker"}"""),
        )
        assertEquals("pi", pi?.agent)
        assertEquals("mb-worker", pi?.via)

        // A Claude session from a daemon that predates both keys: still parsed,
        // both fields null, so the row renders exactly as it always did.
        val claude = CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"abc","name":"claude row"}"""))
        assertEquals("abc", claude?.id)
        assertNull(claude?.agent)
        assertNull(claude?.via)
    }

    @Test
    fun `parsePermissionAsk parses the claude-permission-request event fields`() {
        val json = JSONObject(
            """
            {"requestId":"req-1","sessionId":"s1","tool":"Bash","summary":"rm -rf tmp",
             "createdTs":1000,"timeoutMs":595000}
            """.trimIndent(),
        )
        val ask = CockpitProtocol.parsePermissionAsk(json)
        assertEquals("req-1", ask?.requestId)
        assertEquals("s1", ask?.sessionId)
        assertEquals("Bash", ask?.tool)
        assertEquals("rm -rf tmp", ask?.summary)
        assertEquals(1000L, ask?.createdTs)
        // The 595s hold, not the stale 55s upstream doc value -- config.js's PERMISSION_HOLD_MS.
        assertEquals(595000L, ask?.timeoutMs)
    }

    @Test
    fun `parsePermissionAsk reads cwd when present`() {
        val ask = CockpitProtocol.parsePermissionAsk(
            JSONObject("""{"requestId":"r","tool":"Bash","summary":"ls","cwd":"/srv/u/proj"}"""),
        )
        assertEquals("/srv/u/proj", ask?.cwd)
    }

    @Test
    fun `parsePermissionAsk cwd absent, null or blank is null`() {
        assertNull(CockpitProtocol.parsePermissionAsk(JSONObject("""{"requestId":"r"}"""))?.cwd)
        assertNull(CockpitProtocol.parsePermissionAsk(JSONObject("""{"requestId":"r","cwd":null}"""))?.cwd)
        assertNull(CockpitProtocol.parsePermissionAsk(JSONObject("""{"requestId":"r","cwd":""}"""))?.cwd)
        assertNull(CockpitProtocol.parsePermissionAsk(JSONObject("""{"requestId":"r","cwd":"   "}"""))?.cwd)
    }

    @Test
    fun `parsePermissionAsk returns null without a requestId`() {
        assertNull(CockpitProtocol.parsePermissionAsk(JSONObject("""{"sessionId":"s1"}""")))
    }

    // Idea 27, slice D: `claude.usage.get`/`claude.usage.update`'s `Usage` shape (protocol.ts),
    // fixtures from `UsageRail.tsx`'s own `Usage`/`UsageLimit` field list.

    @Test
    fun `parseUsage parses limits, stale and error from protocol-ts's Usage shape`() {
        val json = JSONObject(
            """
            {
              "limits": [
                {"key": "session", "label": "SESSION", "used": 0.42, "detail": "resets Aug 2, 3:29am"}
              ],
              "stale": false
            }
            """.trimIndent(),
        )
        val usage = CockpitProtocol.parseUsage(json)
        assertEquals(1, usage.limits.size)
        val l = usage.limits[0]
        assertEquals("session", l.key)
        assertEquals("SESSION", l.label)
        assertEquals(0.42, l.used!!, 1e-9)
        assertEquals("resets Aug 2, 3:29am", l.detail)
        assertFalse(usage.stale)
        assertNull(usage.error)
    }

    @Test
    fun `parseUsage degrades a missing limits array to empty, and a missing stale to false`() {
        val usage = CockpitProtocol.parseUsage(JSONObject("{}"))
        assertTrue(usage.limits.isEmpty())
        assertFalse(usage.stale)
    }

    @Test
    fun `parseUsage carries the doc's own stale-parse-failure shape`() {
        val json = JSONObject("""{"stale": true, "error": "could not parse /usage output"}""")
        val usage = CockpitProtocol.parseUsage(json)
        assertTrue(usage.stale)
        assertEquals("could not parse /usage output", usage.error)
        assertTrue(usage.limits.isEmpty())
    }

    @Test
    fun `parseUsage's UsageLimit fields degrade to null rather than throw when missing`() {
        val usage = CockpitProtocol.parseUsage(JSONObject("""{"limits": [{}]}"""))
        val l = usage.limits[0]
        assertNull(l.key)
        assertNull(l.label)
        assertNull(l.used)
        assertNull(l.detail)
    }

    @Test
    fun `parseSessionSummary startedTs is null when absent and parsed when present`() {
        assertNull(CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"a"}"""))!!.startedTs)
        assertEquals(
            1760000000000L,
            CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"a","startedTs":1760000000000}"""))!!.startedTs,
        )
    }

    @Test
    fun `parseSessionSummary reads permissionElsewhere when present`() {
        val s = CockpitProtocol.parseSessionSummary(JSONObject(
            """{"id":"a","permissionElsewhere":{"tool":"Bash","summary":"rm -rf build","sinceTs":123}}""",
        ))!!
        assertEquals(CockpitPermissionElsewhere("Bash", "rm -rf build", 123L), s.permissionElsewhere)
    }

    @Test
    fun `parseSessionSummary gives null permissionElsewhere when absent or null`() {
        assertNull(CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"a"}"""))!!.permissionElsewhere)
        assertNull(CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"a","permissionElsewhere":null}"""))!!.permissionElsewhere)
    }

    @Test
    fun `parseSessionSummary degrades a malformed permissionElsewhere to null without throwing`() {
        for (bad in listOf("\"x\"", "7", "true", "[1,2]")) {
            val s = CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"a","permissionElsewhere":$bad}"""))!!
            assertNull(bad, s.permissionElsewhere)
        }
    }

    @Test
    fun `parseSessionSummary reads model and effort when present`() {
        val s = CockpitProtocol.parseSessionSummary(JSONObject(
            """{"id":"a","model":"claude-opus-5-5","effort":"high"}""",
        ))!!
        assertEquals("claude-opus-5-5", s.model)
        assertEquals("high", s.effort)
    }

    @Test
    fun `parseSessionSummary model and effort are null when absent or JSON null`() {
        val a = CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"a"}"""))!!
        assertNull(a.model)
        assertNull(a.effort)
        val b = CockpitProtocol.parseSessionSummary(JSONObject("""{"id":"a","model":null,"effort":null}"""))!!
        assertNull(b.model)
        assertNull(b.effort)
    }

    @Test
    fun `parseUsage reads resetsAtMs and windowMs when present`() {
        val l = CockpitProtocol.parseUsage(JSONObject(
            """{"limits":[{"key":"w","used":0.5,"resetsAtMs":1797600000000,"windowMs":604800000}]}""",
        )).limits[0]
        assertEquals(1797600000000L, l.resetsAtMs)
        assertEquals(604800000L, l.windowMs)
    }

    @Test
    fun `parseUsage resetsAtMs and windowMs are null when absent`() {
        val l = CockpitProtocol.parseUsage(JSONObject("""{"limits":[{"key":"w","used":0.5}]}""")).limits[0]
        assertNull(l.resetsAtMs)
        assertNull(l.windowMs)
    }
}
