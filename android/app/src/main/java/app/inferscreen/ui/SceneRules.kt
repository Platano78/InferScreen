package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.SeatState

/** Pure decisions for the scene presenter (slice 1). No Android types: the presenter and
 *  view only execute what is decided here. Clip naming, time of day, weather hysteresis, the
 *  unknown-is-never-calm rule, the charge-event diff and the clip sequencing all live in this
 *  file so they are testable on the JVM. */
enum class Tod { DAY, DUSK, NIGHT }

enum class Weather { CALM, CHOPPY, STORM }

/** Generic scene events (the contract's F7). The file words a pack uses for them are
 *  [ScenePack.eventToken]: a v1 pack calls them roar, charge and breath. */
enum class EventKind { ARRIVAL, SEAT_UP, JOB_DONE, STRAIN, QUIET_END, MODEL_SWAP }

enum class ClipKind { LOOP, TRANSITION, EVENT }

/** One file on the panel. [endWeather] is the weather shown once the clip finishes. */
data class Clip(
    val name: String,
    val kind: ClipKind,
    val tod: Tod,
    val endWeather: Weather,
    val muted: Boolean,
)

sealed class Signal {
    data class Known(val intensity: Double) : Signal()
    data class Unknown(val reason: String) : Signal()
}

object SceneRules {

    // Time-of-day boundaries, minutes since midnight. The owner may move these; nothing else
    // in the code knows the numbers.
    const val NIGHT_START_MIN = 21 * 60       // 21:00
    const val MORNING_DUSK_START_MIN = 6 * 60 // 06:00 (night ends)
    const val DAY_START_MIN = 7 * 60 + 30     // 07:30
    const val EVENING_DUSK_START_MIN = 18 * 60 // 18:00 (day ends)

    // Sun-position bands (used when the panel has a location file; the clock bands above are the
    // fallback). Geometric sun altitude in degrees.
    const val SUN_DAY_MIN_DEG = 6.0
    const val SUN_NIGHT_BELOW_DEG = -12.0

    // Weather thresholds with hysteresis.
    const val CHOPPY_ENTER = 0.40
    const val CHOPPY_LEAVE = 0.30
    const val STORM_ENTER = 0.70
    const val STORM_LEAVE = 0.60
    const val DWELL_MS = 15_000L

    const val REASON_NO_DOC = "NO DOCUMENT FROM RELAY"
    const val REASON_NO_HOSTS = "NO HOST DATA YET"
    const val REASON_RELAY = "RELAY FETCH FAILED"
    const val REASON_STALE = "PRODUCER STALE"
    const val REASON_NO_INTENSITY = "NO INTENSITY READING"

    fun timeOfDay(hour: Int, minute: Int): Tod {
        val m = hour * 60 + minute
        return when {
            m >= NIGHT_START_MIN || m < MORNING_DUSK_START_MIN -> Tod.NIGHT
            m < DAY_START_MIN || m >= EVENING_DUSK_START_MIN -> Tod.DUSK
            else -> Tod.DAY
        }
    }

    /** Retry only when nothing is playing AND nothing is preparing, and at least [retryMs] after the
     *  last begin, advance, retry or failure ([lastSwitchMs]; stamped on every switch). */
    fun shouldRetry(idle: Boolean, preparing: Boolean, nowMs: Long, lastSwitchMs: Long, retryMs: Long): Boolean =
        idle && !preparing && nowMs - lastSwitchMs >= retryMs

    /** Time of day at the instant [epochMs] as seen in [zone]. The presenter passes the panel's
     *  default zone; taking the zone as a parameter is what lets a test pin the same instant in
     *  two zones. */
    fun todAt(epochMs: Long, zone: java.util.TimeZone): Tod {
        val cal = java.util.Calendar.getInstance(zone)
        cal.timeInMillis = epochMs
        return timeOfDay(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
    }

    /** DAY at or above [SUN_DAY_MIN_DEG], NIGHT below [SUN_NIGHT_BELOW_DEG], DUSK between. No
     *  hysteresis: the sun crosses a threshold monotonically within minutes. */
    fun todFromAltitude(alt: Double): Tod = when {
        alt >= SUN_DAY_MIN_DEG -> Tod.DAY
        alt < SUN_NIGHT_BELOW_DEG -> Tod.NIGHT
        else -> Tod.DUSK
    }

    /** Geometric altitude of the sun in degrees (NOAA simplified solar position: fractional-year
     *  angle, declination, equation of time, true solar time, hour angle). No refraction. */
    fun sunAltitudeDeg(epochMs: Long, latDeg: Double, lonDeg: Double): Double {
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = epochMs
        val doy = cal.get(java.util.Calendar.DAY_OF_YEAR)
        val days = if (cal.getActualMaximum(java.util.Calendar.DAY_OF_YEAR) > 365) 366.0 else 365.0
        val utcH = cal.get(java.util.Calendar.HOUR_OF_DAY) + cal.get(java.util.Calendar.MINUTE) / 60.0 +
            (cal.get(java.util.Calendar.SECOND) + cal.get(java.util.Calendar.MILLISECOND) / 1000.0) / 3600.0
        val g = 2.0 * Math.PI / days * (doy - 1 + (utcH - 12.0) / 24.0)
        val eqTimeMin = 229.18 * (0.000075 + 0.001868 * Math.cos(g) - 0.032077 * Math.sin(g) -
            0.014615 * Math.cos(2 * g) - 0.040849 * Math.sin(2 * g))
        val decl = 0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g) -
            0.006758 * Math.cos(2 * g) + 0.000907 * Math.sin(2 * g) -
            0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g)
        val trueSolarMin = utcH * 60.0 + eqTimeMin + 4.0 * lonDeg
        val ha = Math.toRadians(trueSolarMin / 4.0 - 180.0)
        val lat = Math.toRadians(latDeg)
        val sinAlt = Math.sin(lat) * Math.sin(decl) + Math.cos(lat) * Math.cos(decl) * Math.cos(ha)
        return Math.toDegrees(Math.asin(sinAlt.coerceIn(-1.0, 1.0)))
    }

    /** Sun altitude at [epochMs] for [loc], or null with no location. */
    fun sunAltAt(epochMs: Long, loc: GeoPoint?): Double? = loc?.let { sunAltitudeDeg(epochMs, it.lat, it.lon) }

    /** The tod the panel wants: the sun's position when there is a location, else the clock bands. */
    fun wantedTod(epochMs: Long, zone: java.util.TimeZone, loc: GeoPoint?): Tod =
        sunAltAt(epochMs, loc)?.let { todFromAltitude(it) } ?: todAt(epochMs, zone)

    /** The one INFO line (tag `Scene`) written at each clip switch, so a verifier can read which
     *  clip plays and the clock/zone the tod was judged by. */
    fun playLine(clip: Clip, reason: String, epochMs: Long, zone: java.util.TimeZone, sunAlt: Double?): String {
        val cal = java.util.Calendar.getInstance(zone)
        cal.timeInMillis = epochMs
        val hhmm = "%02d:%02d".format(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
        return "play ${clip.name} kind=${clip.kind.name.lowercase()} tod=${clip.tod.name.lowercase()} " +
            "weather=${clip.endWeather.name.lowercase()} reason=$reason clock=$hhmm tz=${zone.id}" +
            (if (sunAlt != null) " todsrc=sun alt=${"%.1f".format(java.util.Locale.ROOT, sunAlt)}" else " todsrc=clock")
    }

    /** Unknown is never calm: each cause below yields [Signal.Unknown]. A null or NaN intensity
     *  is unknown, not 0. [forced] (the debug override) wins over the document's intensity. */
    fun signal(doc: FleetDoc?, forced: Double?): Signal {
        if (doc == null) return Signal.Unknown(REASON_NO_DOC)
        if (doc.hosts == null) return Signal.Unknown(REASON_NO_HOSTS)
        if (doc.relay?.fetchOk == false) return Signal.Unknown(REASON_RELAY)
        if (doc.stale != null) return Signal.Unknown(REASON_STALE)
        val raw = forced ?: doc.intensity
        if (raw == null || raw.isNaN()) return Signal.Unknown(REASON_NO_INTENSITY)
        return Signal.Known(raw.coerceIn(0.0, 1.0))
    }

    /** The tier [intensity] maps to given the weather currently applied (null = none yet). */
    fun tierFor(intensity: Double, applied: Weather?): Weather = when (applied) {
        Weather.STORM -> when {
            intensity >= STORM_LEAVE -> Weather.STORM
            intensity >= CHOPPY_LEAVE -> Weather.CHOPPY
            else -> Weather.CALM
        }
        Weather.CHOPPY -> when {
            intensity >= STORM_ENTER -> Weather.STORM
            intensity >= CHOPPY_LEAVE -> Weather.CHOPPY
            else -> Weather.CALM
        }
        else -> when {
            intensity >= STORM_ENTER -> Weather.STORM
            intensity >= CHOPPY_ENTER -> Weather.CHOPPY
            else -> Weather.CALM
        }
    }

    /** Adjacent single steps from [from] to [to]; empty if equal. calm->storm is two steps. */
    fun transitionPlan(from: Weather, to: Weather): List<Pair<Weather, Weather>> {
        val out = ArrayList<Pair<Weather, Weather>>(2)
        var w = from
        while (w != to) {
            val next = if (to.ordinal > w.ordinal) Weather.values()[w.ordinal + 1] else Weather.values()[w.ordinal - 1]
            out.add(w to next)
            w = next
        }
        return out
    }

    /** Clip names come only from the pack's templates. */
    fun loopName(tod: Tod, w: Weather, pack: ScenePack) = pack.loopName(tod, w)

    /** Null unless [from] and [to] are adjacent (only adjacent steps have clips). */
    fun transitionName(tod: Tod, from: Weather, to: Weather, pack: ScenePack): String? =
        pack.transitionName(tod, from, to)

    fun eventName(kind: EventKind, tod: Tod, w: Weather, pack: ScenePack) =
        pack.eventName(kind, tod, w)

    /** Debug words: the v1 creature words and the generic ones are aliases of the same kinds. */
    fun parseEventKind(raw: String?): EventKind? = when (raw?.lowercase()) {
        "roar" -> EventKind.ARRIVAL
        "charge", "seat_up" -> EventKind.SEAT_UP
        "breath", "job_done" -> EventKind.JOB_DONE
        "strain" -> EventKind.STRAIN
        "quiet_end" -> EventKind.QUIET_END
        "model_swap" -> EventKind.MODEL_SWAP
        else -> null
    }

    /** Keys of every seat (not aux) currently SERVING, as "hostId/seatId". */
    fun servingKeys(hosts: List<FleetHost>): Set<String> {
        val out = HashSet<String>()
        for (h in hosts) for (s in h.seats) if (s.state == SeatState.SERVING) out.add("${h.id}/${s.id}")
        return out
    }
}

/** Weather with hysteresis and dwell. Time is whatever monotonic millisecond clock the caller
 *  passes in. */
class WeatherTracker {
    var applied: Weather? = null
        private set
    private var candidate: Weather? = null
    private var candidateSinceMs = 0L
    private var wasUnknown = false

    /** [intensity] null means unknown. Returns the applied weather (unchanged while unknown). */
    fun update(intensity: Double?, nowMs: Long): Weather? {
        if (intensity == null) {
            wasUnknown = true
            candidate = null
            return applied
        }
        val tier = SceneRules.tierFor(intensity, applied)
        if (applied == null || wasUnknown) {
            // Entering from unknown (or the very first reading) applies at once.
            applied = tier
            candidate = null
            wasUnknown = false
            return applied
        }
        if (tier == applied) {
            candidate = null
        } else if (candidate != tier) {
            candidate = tier
            candidateSinceMs = nowMs
        } else if (nowMs - candidateSinceMs >= SceneRules.DWELL_MS) {
            applied = tier
            candidate = null
        }
        return applied
    }
}

/** Fires when a seat newly reaches SERVING between two distinct documents. */
class ChargeDetector {
    private var lastEpoch: Long? = null
    private var lastServing: Set<String>? = null

    fun onDoc(doc: FleetDoc): Boolean {
        val hosts = doc.hosts ?: return false
        val epoch = doc.generatedAtEpoch
        if (epoch != null && epoch == lastEpoch) return false
        lastEpoch = epoch
        val now = SceneRules.servingKeys(hosts)
        val prev = lastServing
        lastServing = now
        if (prev == null) return false
        for (k in now) if (k !in prev) return true
        return false
    }
}

/** Decides which clip plays now and which plays next. The view executes; it never chooses. */
class SceneDirector(private val pack: ScenePack) {
    var current: Clip? = null
        private set
    var wantTod: Tod = Tod.DAY
    var reduceMotion: Boolean = false
    private var target: Weather? = null
    private var pendingEvent: Pair<EventKind, Boolean>? = null

    /** Null (unknown) leaves the target alone. */
    fun setTarget(w: Weather?) {
        if (w != null) target = w
    }

    /** At most one event is held; extra events while one is pending or playing are dropped.
     *  Reduce-motion drops events, and so does a kind the pack does not ship (never requested).
     *  An event plays with sound only if the caller asks for it AND the pack marks it audio.
     *  Returns whether it was accepted. */
    fun queueEvent(kind: EventKind, muted: Boolean): Boolean {
        val audio = pack.events[kind] ?: return false
        if (reduceMotion) return false
        if (pendingEvent != null) return false
        if (current?.kind == ClipKind.EVENT) return false
        pendingEvent = kind to (muted || !audio)
        return true
    }

    fun hasPendingEvent(): Boolean = pendingEvent != null

    /** The kind held for the next clip boundary, or null. */
    fun pendingEventKind(): EventKind? = pendingEvent?.first

    private fun loop(tod: Tod, w: Weather) =
        Clip(pack.loopName(tod, w), ClipKind.LOOP, tod, w, true)

    /** The clip that follows a state of weather [w]. */
    private fun choose(w: Weather): Clip {
        val tgt = target ?: w
        if (reduceMotion) return loop(wantTod, tgt)
        if (tgt != w) {
            val step = SceneRules.transitionPlan(w, tgt).first()
            return Clip(
                pack.transitionName(wantTod, step.first, step.second)!!,
                ClipKind.TRANSITION, wantTod, step.second, true,
            )
        }
        pendingEvent?.let { (kind, muted) ->
            return Clip(pack.eventName(kind, wantTod, w), ClipKind.EVENT, wantTod, w, muted)
        }
        return loop(wantTod, w)
    }

    /** First clip. While weather is still unknown this is the calm loop of the current tod. */
    fun begin(): Clip {
        val c = choose(target ?: Weather.CALM)
        if (c.kind == ClipKind.EVENT) pendingEvent = null
        current = c
        return c
    }

    /** What must follow the current clip, or null when the current loop simply keeps looping. */
    fun nextAfterCurrent(): Clip? {
        val cur = current ?: return null
        val n = choose(cur.endWeather)
        return if (cur.kind == ClipKind.LOOP && n == cur) null else n
    }

    /** The current clip ended: move to the next one (or restart the same loop). */
    fun advance(): Clip {
        val cur = current ?: return begin()
        val n = nextAfterCurrent() ?: cur
        if (n.kind == ClipKind.EVENT) pendingEvent = null
        current = n
        return n
    }

    /** [clip] could not be played. A transition or event falls back to the loop it would have
     *  ended in; a loop has no fallback (null). Either way [clip] is now current. */
    fun fail(clip: Clip): Clip? {
        if (clip.kind == ClipKind.EVENT && pendingEvent != null) pendingEvent = null
        if (clip.kind == ClipKind.LOOP) {
            current = clip
            return null
        }
        val fb = loop(wantTod, clip.endWeather)
        current = fb
        return fb
    }
}
