package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetRelay
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.FleetStaleInfo
import app.inferscreen.model.SeatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun gSeat(id: String, state: SeatState = SeatState.EMPTY) = FleetSeat(
    id = id, label = id, port = null, state = state, httpOk = false, ready = null,
    readyGate = null, reason = null, occupant = null, busy = null, busySlots = null, slots = null,
    decodesPerS = null, windowS = null, requestsProcessing = null, requestsDeferred = null,
    tasksDelta = null, checkedAtEpoch = null, ageS = null,
)

private fun gHost(id: String, seats: List<FleetSeat>) = FleetHost(
    id = id, label = id, addr = null, role = null, reachable = true, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = seats, aux = emptyList(),
)

private fun gRelay(fetchOk: Boolean?) = FleetRelay(
    fetchOk = fetchOk, fetchError = null, fetchedAtEpoch = null, fetchAgeS = null,
    consecutiveFailures = null, neverSucceeded = null, servedAtEpoch = null,
    pollIntervalS = null, producerUrl = null,
)

private fun gDoc(
    hosts: List<FleetHost>? = emptyList(),
    intensity: Double? = 0.1,
    epoch: Long? = 1L,
    relay: FleetRelay? = null,
    stale: FleetStaleInfo? = null,
) = FleetDoc(
    schema = null, generatedAtEpoch = epoch, pollIntervalS = 8.0, intensity = intensity,
    tier = null, hosts = hosts, warnings = emptyList(), relay = relay, stale = stale,
)

class SceneRulesTest {

    // --- time of day ---

    @Test
    fun `time of day boundaries`() {
        assertEquals(Tod.NIGHT, SceneRules.timeOfDay(5, 59))
        assertEquals(Tod.DUSK, SceneRules.timeOfDay(6, 0))
        assertEquals(Tod.DUSK, SceneRules.timeOfDay(7, 29))
        assertEquals(Tod.DAY, SceneRules.timeOfDay(7, 30))
        assertEquals(Tod.DAY, SceneRules.timeOfDay(17, 59))
        assertEquals(Tod.DUSK, SceneRules.timeOfDay(18, 0))
        assertEquals(Tod.DUSK, SceneRules.timeOfDay(20, 59))
        assertEquals(Tod.NIGHT, SceneRules.timeOfDay(21, 0))
        assertEquals(Tod.NIGHT, SceneRules.timeOfDay(0, 0))
        assertEquals(Tod.NIGHT, SceneRules.timeOfDay(23, 59))
    }

    // --- hysteresis ---

    @Test
    fun `tier thresholds from nothing`() {
        assertEquals(Weather.CALM, SceneRules.tierFor(0.39, null))
        assertEquals(Weather.CHOPPY, SceneRules.tierFor(0.40, null))
        assertEquals(Weather.CHOPPY, SceneRules.tierFor(0.69, null))
        assertEquals(Weather.STORM, SceneRules.tierFor(0.70, null))
    }

    @Test
    fun `hysteresis holds choppy down to 0_30 then drops`() {
        assertEquals(Weather.CHOPPY, SceneRules.tierFor(0.35, Weather.CHOPPY))
        assertEquals(Weather.CHOPPY, SceneRules.tierFor(0.30, Weather.CHOPPY))
        assertEquals(Weather.CALM, SceneRules.tierFor(0.29, Weather.CHOPPY))
        // calm does not enter choppy below 0.40
        assertEquals(Weather.CALM, SceneRules.tierFor(0.35, Weather.CALM))
    }

    @Test
    fun `hysteresis holds storm down to 0_60 then drops`() {
        assertEquals(Weather.STORM, SceneRules.tierFor(0.65, Weather.STORM))
        assertEquals(Weather.STORM, SceneRules.tierFor(0.60, Weather.STORM))
        assertEquals(Weather.CHOPPY, SceneRules.tierFor(0.59, Weather.STORM))
        assertEquals(Weather.CALM, SceneRules.tierFor(0.10, Weather.STORM))
        // choppy does not enter storm below 0.70
        assertEquals(Weather.CHOPPY, SceneRules.tierFor(0.65, Weather.CHOPPY))
    }

    // --- dwell ---

    @Test
    fun `first reading applies at once`() {
        val t = WeatherTracker()
        assertEquals(Weather.STORM, t.update(0.9, 0L))
    }

    @Test
    fun `change needs the dwell to hold`() {
        val t = WeatherTracker()
        t.update(0.1, 0L)
        assertEquals(Weather.CALM, t.update(0.5, 1_000L))
        assertEquals(Weather.CALM, t.update(0.5, 15_999L))
        assertEquals(Weather.CHOPPY, t.update(0.5, 16_000L))
    }

    @Test
    fun `flapping resets the dwell`() {
        val t = WeatherTracker()
        t.update(0.1, 0L)
        t.update(0.5, 1_000L)
        t.update(0.1, 10_000L) // back to calm: candidate dropped
        assertEquals(Weather.CALM, t.update(0.5, 12_000L)) // dwell restarts at 12 s
        assertEquals(Weather.CALM, t.update(0.5, 26_999L))
        assertEquals(Weather.CHOPPY, t.update(0.5, 27_000L))
    }

    @Test
    fun `entering from unknown applies at once and unknown keeps the weather`() {
        val t = WeatherTracker()
        t.update(0.1, 0L)
        assertEquals(Weather.CALM, t.update(null, 1_000L))
        assertEquals(Weather.STORM, t.update(0.9, 2_000L)) // no dwell after unknown
    }

    // --- unknown, five causes ---

    private fun reason(s: Signal) = (s as Signal.Unknown).reason

    @Test
    fun `unknown cause no document`() {
        assertEquals(SceneRules.REASON_NO_DOC, reason(SceneRules.signal(null, null)))
    }

    @Test
    fun `unknown cause hosts null`() {
        assertEquals(SceneRules.REASON_NO_HOSTS, reason(SceneRules.signal(gDoc(hosts = null), null)))
    }

    @Test
    fun `unknown cause relay fetch failure`() {
        val s = SceneRules.signal(gDoc(relay = gRelay(false)), null)
        assertEquals(SceneRules.REASON_RELAY, reason(s))
    }

    @Test
    fun `unknown cause stale producer`() {
        val s = SceneRules.signal(gDoc(stale = FleetStaleInfo(true, null, null)), null)
        assertEquals(SceneRules.REASON_STALE, reason(s))
    }

    @Test
    fun `unknown cause null intensity is not zero`() {
        assertEquals(SceneRules.REASON_NO_INTENSITY, reason(SceneRules.signal(gDoc(intensity = null), null)))
    }

    @Test
    fun `unknown cause NaN intensity`() {
        assertEquals(SceneRules.REASON_NO_INTENSITY, reason(SceneRules.signal(gDoc(intensity = Double.NaN), null)))
        assertEquals(SceneRules.REASON_NO_INTENSITY, reason(SceneRules.signal(gDoc(), Double.NaN)))
    }

    @Test
    fun `known signal clamps and forced wins`() {
        assertEquals(Signal.Known(1.0), SceneRules.signal(gDoc(intensity = 3.0), null))
        assertEquals(Signal.Known(0.0), SceneRules.signal(gDoc(intensity = -1.0), null))
        assertEquals(Signal.Known(0.8), SceneRules.signal(gDoc(intensity = 0.1), 0.8))
        // a healthy relay with fetchOk true or null is not a failure
        assertEquals(Signal.Known(0.1), SceneRules.signal(gDoc(relay = gRelay(true)), null))
        assertEquals(Signal.Known(0.1), SceneRules.signal(gDoc(relay = gRelay(null)), null))
    }

    // --- transition plan ---

    @Test
    fun `two step plan calm to storm`() {
        assertEquals(
            listOf(Weather.CALM to Weather.CHOPPY, Weather.CHOPPY to Weather.STORM),
            SceneRules.transitionPlan(Weather.CALM, Weather.STORM),
        )
        assertEquals(
            listOf(Weather.STORM to Weather.CHOPPY, Weather.CHOPPY to Weather.CALM),
            SceneRules.transitionPlan(Weather.STORM, Weather.CALM),
        )
        assertEquals(listOf(Weather.CHOPPY to Weather.STORM), SceneRules.transitionPlan(Weather.CHOPPY, Weather.STORM))
        assertTrue(SceneRules.transitionPlan(Weather.CALM, Weather.CALM).isEmpty())
    }

    @Test
    fun `director plays calm to storm as two transitions then the storm loop`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.NIGHT
        d.setTarget(Weather.CALM)
        assertEquals("loop_night_calm.mp4", d.begin().name)
        assertNull(d.nextAfterCurrent())
        d.setTarget(Weather.STORM)
        assertEquals("tr_night_calm_to_choppy.mp4", d.nextAfterCurrent()!!.name)
        assertEquals("tr_night_calm_to_choppy.mp4", d.advance().name)
        assertEquals("tr_night_choppy_to_storm.mp4", d.advance().name)
        assertEquals("loop_night_storm.mp4", d.advance().name)
        assertNull(d.nextAfterCurrent())
    }

    @Test
    fun `time of day change takes effect at the loop boundary`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.DAY
        d.setTarget(Weather.CHOPPY)
        assertEquals("loop_day_choppy.mp4", d.begin().name)
        d.wantTod = Tod.DUSK
        assertEquals("loop_dusk_choppy.mp4", d.nextAfterCurrent()!!.name)
        assertEquals("loop_dusk_choppy.mp4", d.advance().name)
        assertNull(d.nextAfterCurrent())
    }

    @Test
    fun `unknown weather starts on the calm loop of the current tod`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.DUSK
        d.setTarget(null)
        assertEquals("loop_dusk_calm.mp4", d.begin().name)
    }

    // --- event diff ---

    private fun serving(vararg ids: String) =
        gDoc(hosts = listOf(gHost("h", ids.map { gSeat(it, SeatState.SERVING) } + gSeat("idle"))))

    @Test
    fun `first document never fires`() {
        val c = ChargeDetector()
        assertFalse(c.onDoc(serving("a", "b").copy(generatedAtEpoch = 1L)))
    }

    @Test
    fun `same epoch never fires`() {
        val c = ChargeDetector()
        c.onDoc(serving("a").copy(generatedAtEpoch = 1L))
        assertFalse(c.onDoc(serving("a", "b").copy(generatedAtEpoch = 1L)))
    }

    @Test
    fun `new serving seat fires once`() {
        val c = ChargeDetector()
        c.onDoc(serving("a").copy(generatedAtEpoch = 1L))
        assertTrue(c.onDoc(serving("a", "b").copy(generatedAtEpoch = 2L)))
        assertFalse(c.onDoc(serving("a", "b").copy(generatedAtEpoch = 3L)))
    }

    @Test
    fun `seat leaving and returning fires again`() {
        val c = ChargeDetector()
        c.onDoc(serving("a", "b").copy(generatedAtEpoch = 1L))
        assertFalse(c.onDoc(serving("a").copy(generatedAtEpoch = 2L)))
        assertTrue(c.onDoc(serving("a", "b").copy(generatedAtEpoch = 3L)))
    }

    @Test
    fun `hosts null document is ignored and does not reset the baseline`() {
        val c = ChargeDetector()
        c.onDoc(serving("a").copy(generatedAtEpoch = 1L))
        assertFalse(c.onDoc(gDoc(hosts = null, epoch = 2L)))
        assertFalse(c.onDoc(serving("a").copy(generatedAtEpoch = 3L)))
    }

    @Test
    fun `serving key is host and seat so equal seat ids on two hosts differ`() {
        val c = ChargeDetector()
        val d1 = gDoc(hosts = listOf(gHost("h1", listOf(gSeat("s", SeatState.SERVING)))), epoch = 1L)
        val d2 = gDoc(
            hosts = listOf(
                gHost("h1", listOf(gSeat("s", SeatState.SERVING))),
                gHost("h2", listOf(gSeat("s", SeatState.SERVING))),
            ),
            epoch = 2L,
        )
        c.onDoc(d1)
        assertTrue(c.onDoc(d2))
    }

    // --- event queue ---

    @Test
    fun `charge event plays once then returns to the loop`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.DAY
        d.setTarget(Weather.CHOPPY)
        d.begin()
        assertTrue(d.queueEvent(EventKind.SEAT_UP, muted = true))
        val ev = d.advance()
        assertEquals("ev_charge_day_choppy.mp4", ev.name)
        assertTrue(ev.muted)
        assertEquals("loop_day_choppy.mp4", d.advance().name)
        assertNull(d.nextAfterCurrent())
    }

    @Test
    fun `at most one event queued and extras are dropped`() {
        val d = SceneDirector(TestPacks.slice1())
        d.setTarget(Weather.CALM)
        d.begin()
        assertTrue(d.queueEvent(EventKind.SEAT_UP, true))
        assertFalse(d.queueEvent(EventKind.ARRIVAL, false))
        d.advance() // the charge clip is now playing
        assertFalse(d.queueEvent(EventKind.JOB_DONE, true)) // dropped while one plays
        d.advance()
        assertTrue(d.queueEvent(EventKind.JOB_DONE, true)) // accepted again once the loop is back
    }

    @Test
    fun `weather transition goes before a queued event`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.DAY
        d.setTarget(Weather.CALM)
        d.begin()
        d.queueEvent(EventKind.SEAT_UP, true)
        d.setTarget(Weather.CHOPPY)
        assertEquals("tr_day_calm_to_choppy.mp4", d.advance().name)
        assertEquals("ev_charge_day_choppy.mp4", d.advance().name)
    }

    @Test
    fun `reduce motion skips transitions and events`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.DAY
        d.reduceMotion = true
        d.setTarget(Weather.CALM)
        d.begin()
        assertFalse(d.queueEvent(EventKind.SEAT_UP, true))
        d.setTarget(Weather.STORM)
        assertEquals("loop_day_storm.mp4", d.nextAfterCurrent()!!.name)
    }

    @Test
    fun `a failed event falls back to the loop it would have ended in`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.NIGHT
        d.setTarget(Weather.STORM)
        d.begin()
        d.queueEvent(EventKind.ARRIVAL, false)
        val ev = d.advance()
        assertEquals("loop_night_storm.mp4", d.fail(ev)!!.name)
        assertNull(d.fail(d.current!!)) // a loop has no fallback
    }

    @Test
    fun `debug event queued before begin plays first`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.DUSK
        assertTrue(d.queueEvent(EventKind.ARRIVAL, muted = false))
        val first = d.begin()
        assertEquals("ev_roar_dusk_calm.mp4", first.name)
        assertFalse(first.muted)
    }

    // --- clip names, every state ---

    @Test
    fun `clip names for every state`() {
        for (t in Tod.values()) for (w in Weather.values()) {
            val tod = t.name.lowercase(); val wx = w.name.lowercase()
            assertEquals("loop_${tod}_$wx.mp4", SceneRules.loopName(t, w, TestPacks.slice1()))
            for (k in EventKind.values()) {
                assertEquals("ev_${ScenePack.eventToken(1, k)}_${tod}_$wx.mp4", SceneRules.eventName(k, t, w, TestPacks.slice1()))
            }
        }
        for (t in Tod.values()) {
            val tod = t.name.lowercase()
            assertEquals("tr_${tod}_calm_to_choppy.mp4", SceneRules.transitionName(t, Weather.CALM, Weather.CHOPPY, TestPacks.slice1()))
            assertEquals("tr_${tod}_choppy_to_storm.mp4", SceneRules.transitionName(t, Weather.CHOPPY, Weather.STORM, TestPacks.slice1()))
            assertEquals("tr_${tod}_storm_to_choppy.mp4", SceneRules.transitionName(t, Weather.STORM, Weather.CHOPPY, TestPacks.slice1()))
            assertEquals("tr_${tod}_choppy_to_calm.mp4", SceneRules.transitionName(t, Weather.CHOPPY, Weather.CALM, TestPacks.slice1()))
            assertNull(SceneRules.transitionName(t, Weather.CALM, Weather.STORM, TestPacks.slice1()))
            assertNull(SceneRules.transitionName(t, Weather.CALM, Weather.CALM, TestPacks.slice1()))
        }
    }

    @Test
    fun `event kind parsing`() {
        assertEquals(EventKind.ARRIVAL, SceneRules.parseEventKind("roar"))
        assertEquals(EventKind.SEAT_UP, SceneRules.parseEventKind("CHARGE"))
        assertEquals(EventKind.JOB_DONE, SceneRules.parseEventKind("breath"))
        assertEquals(EventKind.SEAT_UP, SceneRules.parseEventKind("seat_up"))
        assertEquals(EventKind.JOB_DONE, SceneRules.parseEventKind("JOB_DONE"))
        assertNull(SceneRules.parseEventKind("arrival")) // the full owner path is not a raw clip name
        assertNull(SceneRules.parseEventKind("bogus"))
        assertNull(SceneRules.parseEventKind(null))
    }

    // --- time of day is judged from the instant and a zone ---

    @Test
    fun `21 22 Eastern on 2026-10-04 is night and the same instant in a zone far east is not`() {
        val t = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("America/New_York"))
            .apply { clear(); set(2026, java.util.Calendar.OCTOBER, 4, 21, 22) }.timeInMillis
        assertEquals(Tod.NIGHT, SceneRules.todAt(t, java.util.TimeZone.getTimeZone("America/New_York")))
        // 09:22 next morning in Shanghai: a panel process whose default zone is wrong plays DAY at night
        assertEquals(Tod.DAY, SceneRules.todAt(t, java.util.TimeZone.getTimeZone("Asia/Shanghai")))
        assertEquals(Tod.NIGHT, SceneRules.todAt(t, java.util.TimeZone.getTimeZone("UTC")))
    }

    @Test
    fun `a director told it is night begins on the night loop`() {
        val d = SceneDirector(TestPacks.slice1())
        d.wantTod = Tod.NIGHT
        assertEquals("loop_night_calm.mp4", d.begin().name)
    }

    @Test
    fun `the play line names the file, kind, tod, weather, reason, clock and zone`() {
        val t = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("America/New_York"))
            .apply { clear(); set(2026, java.util.Calendar.OCTOBER, 4, 21, 22) }.timeInMillis
        val clip = Clip("loop_night_calm.mp4", ClipKind.LOOP, Tod.NIGHT, Weather.CALM, true)
        assertEquals(
            "play loop_night_calm.mp4 kind=loop tod=night weather=calm reason=begin clock=21:22 tz=America/New_York todsrc=clock",
            SceneRules.playLine(clip, "begin", t, java.util.TimeZone.getTimeZone("America/New_York"), null),
        )
    }

    @Test
    fun `retry needs idle and not preparing and RETRY_MS since the last switch`() {
        val r = 5_000L
        // 23 ms after begin: idle (first clip still loading) but preparing and too soon
        assertEquals(false, SceneRules.shouldRetry(idle = true, preparing = true, nowMs = 1_023, lastSwitchMs = 1_000, retryMs = r))
        assertEquals(false, SceneRules.shouldRetry(idle = true, preparing = false, nowMs = 1_023, lastSwitchMs = 1_000, retryMs = r))
        assertEquals(false, SceneRules.shouldRetry(idle = true, preparing = true, nowMs = 9_000, lastSwitchMs = 1_000, retryMs = r))
        assertEquals(false, SceneRules.shouldRetry(idle = false, preparing = false, nowMs = 9_000, lastSwitchMs = 1_000, retryMs = r))
        assertEquals(true, SceneRules.shouldRetry(idle = true, preparing = false, nowMs = 6_000, lastSwitchMs = 1_000, retryMs = r))
    }
}
