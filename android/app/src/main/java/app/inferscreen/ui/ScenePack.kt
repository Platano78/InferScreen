package app.inferscreen.ui

import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Why a pack.json was refused. [reason] is what the panel veil shows after "BAD SCENE PACK:". */
sealed class ScenePackError(val reason: String) {
    data class NotJson(val detail: String) : ScenePackError("pack.json is not valid JSON: $detail")
    data class UnknownSchema(val found: String) : ScenePackError("unknown schema '$found'")
    data class MissingField(val path: String) : ScenePackError("missing field $path")
    data class WrongType(val path: String, val expected: String) : ScenePackError("$path must be $expected")
    data class UnknownName(val path: String, val value: String) : ScenePackError("$path has unknown value '$value'")
    data class UnknownPlaceholder(val path: String, val name: String) :
        ScenePackError("$path uses unknown placeholder {$name}")
    data class BadTemplate(val path: String, val why: String) : ScenePackError("$path is not a usable template: $why")
}

sealed class PackParse {
    data class Ok(val pack: ScenePack) : PackParse()
    data class Err(val error: ScenePackError) : PackParse()
}

data class Moon(val cx: Int, val cy: Int, val r: Int)
/** [leanDeg] and [roof] are optional (older packs lack them): the tower's lean in degrees (negative =
 *  top to the left of the base, as `Canvas.rotate` reads it: positive is clockwise) and the point
 *  `[x, y]` its rooftop sign stands on. Both measured by a placement-measuring script (not published). */
data class Tower(
    val slot: Int,
    val box: List<Int>,
    val waterlineY: Int,
    val leanDeg: Double? = null,
    val roof: List<Int>? = null,
)

/** Measured placement in panel pixels; [SceneOverlayView] draws the scene overlays from it.
 *  [creatureBox] is read from v1 packs only (null for v2); [flockBox] (`[x, y, w, h]`, the open sky
 *  the request marks cross) from v2 packs only (null for v1: the fixed band). */
data class Placement(
    val horizonY: Int,
    val moon: Moon,
    val creatureBox: List<Int>?,
    val towers: List<Tower>,
    val flockBox: List<Int>? = null,
)

data class ClipTemplates(val loop: String, val transition: String, val event: String, val fps: Int, val frames: Int)

/** A parsed `inferscreen-scene-pack/1` or `/2` manifest. Clip file names exist only as the [clips] templates
 *  expanded by [loopName], [transitionName] and [eventName]. */
data class ScenePack(
    val id: String,
    val title: String?,
    val frameW: Int,
    val frameH: Int,
    val tods: Set<Tod>,
    val weathers: Set<Weather>,
    /** Event kinds the pack ships, each with whether its clip carries audio. */
    val events: Map<EventKind, Boolean>,
    val clips: ClipTemplates,
    val placement: Placement?,
    /** 1 or 2: selects the event file tokens (see [eventToken]). */
    val schemaVersion: Int = 1,
    /** pack.json `private: true`: shown with a PRIVATE tag in the switcher. Absent or not exactly true = false. */
    val `private`: Boolean = false,
) {
    fun loopName(tod: Tod, w: Weather): String =
        expand(clips.loop, mapOf("tod" to tag(tod), "weather" to tag(w)))

    /** Null unless [from] and [to] are adjacent weathers (only adjacent steps have clips). */
    fun transitionName(tod: Tod, from: Weather, to: Weather): String? =
        if (kotlin.math.abs(from.ordinal - to.ordinal) == 1)
            expand(clips.transition, mapOf("tod" to tag(tod), "from" to tag(from), "to" to tag(to)))
        else null

    /** The word this pack's file names and `events` keys use for [kind]. A template without
     *  {weather} (tod-only clips) simply ignores [w]. */
    fun eventToken(kind: EventKind): String = eventToken(schemaVersion, kind)

    fun eventName(kind: EventKind, tod: Tod, w: Weather): String =
        expand(clips.event, mapOf("kind" to eventToken(kind), "tod" to tag(tod), "weather" to tag(w)))

    companion object {
        const val SCHEMA = "inferscreen-scene-pack/1"
        const val SCHEMA_V2 = "inferscreen-scene-pack/2"
        private const val MIN_SLOTS = 5

        /** v1 packs keep the creature words (roar, charge, breath); v2 packs use the generic ones. */
        fun eventToken(schemaVersion: Int, kind: EventKind): String =
            if (schemaVersion == 1) when (kind) {
                EventKind.ARRIVAL -> "roar"
                EventKind.SEAT_UP -> "charge"
                EventKind.JOB_DONE -> "breath"
                EventKind.STRAIN -> "strain"
                EventKind.QUIET_END -> "quiet_end"
                EventKind.MODEL_SWAP -> "model_swap"
            } else when (kind) {
                EventKind.ARRIVAL -> "arrival"
                EventKind.SEAT_UP -> "seat_up"
                EventKind.JOB_DONE -> "job_done"
                EventKind.STRAIN -> "strain"
                EventKind.QUIET_END -> "quiet_end"
                EventKind.MODEL_SWAP -> "model_swap"
            }

        private val PLACEHOLDER = Regex("\\{([^{}]*)\\}")
        private val LOOP_VARS = setOf("tod", "weather")
        private val TRANSITION_VARS = setOf("tod", "from", "to")
        private val EVENT_VARS = setOf("kind", "tod", "weather")

        private fun tag(t: Tod) = t.name.lowercase()
        private fun tag(w: Weather) = w.name.lowercase()

        private fun expand(template: String, vars: Map<String, String>): String =
            PLACEHOLDER.replace(template) { vars.getValue(it.groupValues[1]) }

        private class Fail(val error: ScenePackError) : Exception(null, null, false, false)

        /** Pure: never throws; every refusal is a [ScenePackError]. */
        fun parse(text: String): PackParse = try {
            PackParse.Ok(read(JSONObject(text)))
        } catch (f: Fail) {
            PackParse.Err(f.error)
        } catch (e: JSONException) {
            PackParse.Err(ScenePackError.NotJson((e.message ?: "").take(60)))
        }

        private fun read(root: JSONObject): ScenePack {
            val schema = root.opt("schema")
            if (schema == null || schema == JSONObject.NULL) throw Fail(ScenePackError.MissingField("schema"))
            if (schema !is String) throw Fail(ScenePackError.WrongType("schema", "a string"))
            val version = when (schema) {
                SCHEMA -> 1
                SCHEMA_V2 -> 2
                else -> throw Fail(ScenePackError.UnknownSchema(schema.take(40)))
            }

            val id = str(root, "", "id")
            val title = root.opt("title").let { if (it is String) it else null }
            val frame = obj(root, "", "frame")
            val clips = obj(root, "", "clips")
            val tpl = ClipTemplates(
                loop = template(str(clips, "clips", "loop"), "clips.loop", LOOP_VARS),
                transition = template(str(clips, "clips", "transition"), "clips.transition", TRANSITION_VARS),
                event = template(str(clips, "clips", "event"), "clips.event", EVENT_VARS),
                fps = posInt(clips, "clips", "fps"),
                frames = posInt(clips, "clips", "frames"),
            )
            val events = LinkedHashMap<EventKind, Boolean>()
            val ev = obj(root, "", "events")
            for (name in ev.keys()) {
                // A kind the presenter has no behaviour for can never be requested: skip it.
                val kind = EventKind.values().firstOrNull { eventToken(version, it) == name } ?: continue
                val entry = obj(ev, "events", name)
                val audio = entry.opt("audio")
                if (audio == null || audio == JSONObject.NULL) throw Fail(ScenePackError.MissingField("events.$name.audio"))
                if (audio !is Boolean) throw Fail(ScenePackError.WrongType("events.$name.audio", "true or false"))
                events[kind] = audio
            }
            val placement = if (version == 2) anchors(obj(root, "", "anchors"))
                else if (root.has("placement")) placement(obj(root, "", "placement")) else null
            return ScenePack(
                id = id,
                title = title,
                frameW = posInt(frame, "frame", "w"),
                frameH = posInt(frame, "frame", "h"),
                tods = names(root, "tods", Tod.values()) { it.name },
                weathers = names(root, "weathers", Weather.values()) { it.name },
                events = events,
                clips = tpl,
                placement = placement,
                schemaVersion = version,
                `private` = root.opt("private") == true,
            )
        }

        /** v2: every anchor is required; mapped onto the same [Placement] the overlay already draws. */
        private fun anchors(a: JSONObject): Placement {
            val slots = arr(a, "anchors", "slots")
            val dial = obj(a, "anchors", "dial")
            val flock = obj(a, "anchors", "flock")
            if (slots.length() < MIN_SLOTS) throw Fail(ScenePackError.WrongType("anchors.slots", "at least $MIN_SLOTS slots"))
            val list = ArrayList<Tower>(slots.length())
            for (i in 0 until slots.length()) {
                val path = "anchors.slots[$i]"
                val t = slots.opt(i) as? JSONObject ?: throw Fail(ScenePackError.WrongType(path, "an object"))
                val sign = arr(t, path, "sign")
                if (sign.length() != 2) throw Fail(ScenePackError.WrongType("$path.sign", "two integers"))
                val signXy = List(2) { sign.opt(it) as? Int ?: throw Fail(ScenePackError.WrongType("$path.sign", "two integers")) }
                present(t, path, "lean_deg")
                val lean = optLean(t, path)
                list.add(Tower(int(t, path, "slot"), box(t, path), int(t, path, "base_y"), lean, signXy))
            }
            return Placement(
                horizonY = int(a, "anchors", "horizon_y"),
                moon = Moon(int(dial, "anchors.dial", "cx"), int(dial, "anchors.dial", "cy"), int(dial, "anchors.dial", "r")),
                creatureBox = null,
                towers = list,
                flockBox = box(flock, "anchors.flock"),
            )
        }

        private fun placement(p: JSONObject): Placement {
            val moon = obj(p, "placement", "moon")
            val creature = obj(p, "placement", "creature")
            val towers = arr(p, "placement", "towers")
            val list = ArrayList<Tower>(towers.length())
            for (i in 0 until towers.length()) {
                val path = "placement.towers[$i]"
                val t = towers.opt(i) as? JSONObject ?: throw Fail(ScenePackError.WrongType(path, "an object"))
                list.add(Tower(int(t, path, "slot"), box(t, path), int(t, path, "waterline_y"), optLean(t, path), optRoof(t, path)))
            }
            return Placement(
                horizonY = int(p, "placement", "horizon_y"),
                moon = Moon(int(moon, "placement.moon", "cx"), int(moon, "placement.moon", "cy"), int(moon, "placement.moon", "r")),
                creatureBox = box(creature, "placement.creature"),
                towers = list,
            )
        }

        private fun join(path: String, key: String) = if (path.isEmpty()) key else "$path.$key"

        private fun present(o: JSONObject, path: String, key: String): Any {
            val v = o.opt(key)
            if (v == null || v == JSONObject.NULL) throw Fail(ScenePackError.MissingField(join(path, key)))
            return v
        }

        private fun obj(o: JSONObject, path: String, key: String): JSONObject =
            present(o, path, key) as? JSONObject ?: throw Fail(ScenePackError.WrongType(join(path, key), "an object"))

        private fun arr(o: JSONObject, path: String, key: String): JSONArray =
            present(o, path, key) as? JSONArray ?: throw Fail(ScenePackError.WrongType(join(path, key), "an array"))

        private fun str(o: JSONObject, path: String, key: String): String =
            present(o, path, key) as? String ?: throw Fail(ScenePackError.WrongType(join(path, key), "a string"))

        private fun int(o: JSONObject, path: String, key: String): Int =
            present(o, path, key) as? Int ?: throw Fail(ScenePackError.WrongType(join(path, key), "an integer"))

        private fun posInt(o: JSONObject, path: String, key: String): Int {
            val v = int(o, path, key)
            if (v <= 0) throw Fail(ScenePackError.WrongType(join(path, key), "a positive integer"))
            return v
        }

        private fun box(o: JSONObject, path: String): List<Int> {
            val a = arr(o, path, "box")
            if (a.length() != 4) throw Fail(ScenePackError.WrongType("$path.box", "four integers"))
            return List(4) { a.opt(it) as? Int ?: throw Fail(ScenePackError.WrongType("$path.box", "four integers")) }
        }

        /** Absent or null = no lean (draw upright); present but not a number is an error. */
        private fun optLean(t: JSONObject, path: String): Double? {
            val v = t.opt("lean_deg")
            if (v == null || v == JSONObject.NULL) return null
            val d = (v as? Number)?.toDouble() ?: throw Fail(ScenePackError.WrongType("$path.lean_deg", "a number"))
            if (d.isNaN() || d < -90.0 || d > 90.0) throw Fail(ScenePackError.WrongType("$path.lean_deg", "a number from -90 to 90"))
            return d
        }

        /** Absent or null = the sign stands at the box top centre; present but not two integers is an error. */
        private fun optRoof(t: JSONObject, path: String): List<Int>? {
            val v = t.opt("roof")
            if (v == null || v == JSONObject.NULL) return null
            val a = v as? JSONArray
            if (a == null || a.length() != 2) throw Fail(ScenePackError.WrongType("$path.roof", "two integers"))
            return List(2) { a.opt(it) as? Int ?: throw Fail(ScenePackError.WrongType("$path.roof", "two integers")) }
        }

        private fun <E> names(root: JSONObject, key: String, all: Array<E>, nameOf: (E) -> String): Set<E> {
            val a = arr(root, "", key)
            if (a.length() == 0) throw Fail(ScenePackError.WrongType(key, "a non-empty array"))
            val out = LinkedHashSet<E>()
            for (i in 0 until a.length()) {
                val s = a.opt(i) as? String ?: throw Fail(ScenePackError.WrongType(key, "an array of strings"))
                out.add(all.firstOrNull { nameOf(it).lowercase() == s } ?: throw Fail(ScenePackError.UnknownName(key, s.take(40))))
            }
            return out
        }

        private fun template(t: String, path: String, allowed: Set<String>): String {
            if (t.isEmpty()) throw Fail(ScenePackError.BadTemplate(path, "empty"))
            // A clip name is a file in the pack directory, never a path.
            if (t.contains('/') || t.contains('\\') || t.startsWith(".")) throw Fail(ScenePackError.BadTemplate(path, "must be a plain file name"))
            for (m in PLACEHOLDER.findAll(t)) {
                if (m.groupValues[1] !in allowed) throw Fail(ScenePackError.UnknownPlaceholder(path, m.groupValues[1].take(30)))
            }
            val rest = PLACEHOLDER.replace(t, "")
            if (rest.contains('{') || rest.contains('}')) throw Fail(ScenePackError.BadTemplate(path, "unbalanced braces"))
            return t
        }
    }
}

/** Which scene source the files on the device select. */
sealed class SceneSource {
    data class Pack(val id: String) : SceneSource()
    object None : SceneSource()
    data class Bad(val reason: String) : SceneSource()
}

/** What the presenter acts on after reading the device files. */
sealed class SceneState {
    data class Ready(val pack: ScenePack, val dir: File) : SceneState()
    data class None(val detail: String) : SceneState()
    data class Bad(val reason: String) : SceneState()
}

object SceneLocator {
    const val SCENES_DIR = "scenes"
    const val ACTIVE_FILE = "active"
    const val PACK_FILE = "pack.json"
    private val ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")

    /** The whole selection rule, as a pure function of what is on disk. [activeText] is the
     *  content of filesDir/scenes/active, or null when that file does not exist; [packDirs] the
     *  directory names under filesDir/scenes.
     *  An `active` that exists but is wrong is an error, never a silent fallback. */
    fun decide(activeText: String?, packDirs: Set<String>): SceneSource {
        if (activeText == null) return SceneSource.None
        val id = activeText.lineSequence().firstOrNull()?.trim().orEmpty()
        if (id.isEmpty()) return SceneSource.Bad("scenes/active is empty")
        if (!ID.matches(id)) return SceneSource.Bad("scenes/active names an invalid id")
        if (id !in packDirs) return SceneSource.Bad("scenes/$id is missing")
        return SceneSource.Pack(id)
    }

    fun isValidId(id: String): Boolean = ID.matches(id)

    /** The first line of files/scenes/active, or null when it is missing or unreadable. */
    fun activeId(filesDir: File): String? {
        val f = File(File(filesDir, SCENES_DIR), ACTIVE_FILE)
        if (!f.isFile) return null
        return try { f.readText().lineSequence().firstOrNull()?.trim() } catch (e: IOException) { null }
    }

    /** Mtime of the active pack's pack.json (0 when there is none): a re-push of the same id changes it. */
    fun activeMtime(filesDir: File, activeId: String?): Long =
        if (activeId == null || !ID.matches(activeId)) 0L
        else File(File(File(filesDir, SCENES_DIR), activeId), PACK_FILE).lastModified()

    /** The presenter's reload test: the active id or the active pack.json mtime moved since it last resolved. */
    fun shouldReload(prevActive: String?, prevMtime: Long, nowActive: String?, nowMtime: Long): Boolean =
        prevActive != nowActive || prevMtime != nowMtime

    /** Every directory under files/scenes/ that has a pack.json and a plain-id name, sorted by id. A directory
     *  without a pack.json is not a pack and is not listed; one whose pack.json fails to parse is listed not ok. */
    fun list(filesDir: File): List<PackEntry> {
        val dirs = File(filesDir, SCENES_DIR).listFiles()?.filter { it.isDirectory && ID.matches(it.name) }.orEmpty()
        return dirs.sortedBy { it.name }.mapNotNull { d ->
            val manifest = File(d, PACK_FILE)
            if (!manifest.isFile) return@mapNotNull null
            val text = try { manifest.readText() } catch (e: IOException) {
                return@mapNotNull PackEntry(d.name, d.name, false, false, "pack.json is unreadable")
            }
            when (val r = ScenePack.parse(text)) {
                is PackParse.Ok -> PackEntry(d.name, r.pack.title?.takeIf { it.isNotBlank() } ?: d.name, r.pack.`private`, true, null)
                is PackParse.Err -> PackEntry(d.name, d.name, false, false, r.error.reason)
            }
        }
    }

    fun load(filesDir: File): SceneState {
        val scenes = File(filesDir, SCENES_DIR)
        val activeFile = File(scenes, ACTIVE_FILE)
        val activeText: String? = if (activeFile.isFile) {
            try { activeFile.readText() } catch (e: IOException) { return SceneState.Bad("scenes/active is unreadable") }
        } else null
        val dirs = scenes.listFiles()?.filter { it.isDirectory }?.map { it.name }?.toSet().orEmpty()
        return when (val src = decide(activeText, dirs)) {
            SceneSource.None -> SceneState.None("no files/scenes/active")
            is SceneSource.Bad -> SceneState.Bad(src.reason)
            is SceneSource.Pack -> {
                val dir = File(scenes, src.id)
                val manifest = File(dir, PACK_FILE)
                if (!manifest.isFile) return SceneState.Bad("scenes/${src.id}/pack.json is missing")
                val text = try { manifest.readText() } catch (e: IOException) {
                    return SceneState.Bad("scenes/${src.id}/pack.json is unreadable")
                }
                when (val r = ScenePack.parse(text)) {
                    is PackParse.Ok -> SceneState.Ready(r.pack, dir)
                    is PackParse.Err -> SceneState.Bad(r.error.reason)
                }
            }
        }
    }
}

/** One row of the scene switcher: a directory under files/scenes/ that holds a pack.json. [ok] false = it does
 *  not parse ([error] says why): listed greyed, never selectable. */
data class PackEntry(val id: String, val title: String, val `private`: Boolean, val ok: Boolean, val error: String?)

object SceneSwitch {
    private const val TAG = "Scene"
    private const val TMP_FILE = ".active.tmp"

    /** The id last written by [write] and not yet seen by the presenter: lets the presenter skip its own
     *  `source=file` line for a switch that already logged its source. */
    @Volatile var announced: String? = null

    /** Make [id] the active pack: refused (returns why) unless files/scenes/<id>/pack.json exists and parses. Writes
     *  the whole line to a temp file in the same directory and renames it over `active`, so a reader never sees
     *  half a line. Returns null on success. The presenter picks the change up on its next 5 s check. */
    fun write(filesDir: File, id: String, source: String): String? {
        if (!SceneLocator.isValidId(id)) return "invalid id"
        val scenes = File(filesDir, SceneLocator.SCENES_DIR)
        val manifest = File(File(scenes, id), SceneLocator.PACK_FILE)
        if (!manifest.isFile) return "scenes/$id is not installed"
        val text = try { manifest.readText() } catch (e: IOException) { return "scenes/$id/pack.json is unreadable" }
        (ScenePack.parse(text) as? PackParse.Err)?.let { return it.error.reason }
        val active = File(scenes, SceneLocator.ACTIVE_FILE)
        val from = SceneLocator.activeId(filesDir)
        val tmp = File(scenes, TMP_FILE)
        try {
            tmp.writeText(id + "\n")
            if (!tmp.renameTo(active)) { tmp.delete(); return "could not replace scenes/active" }
        } catch (e: IOException) {
            tmp.delete()
            return "could not write scenes/active"
        }
        announced = id
        Log.i(TAG, "switch from=${from ?: "-"} to=$id source=$source")
        return null
    }
}
