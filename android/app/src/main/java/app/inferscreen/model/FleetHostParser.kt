package app.inferscreen.model

import org.json.JSONObject

/** Parses one `hosts[]` entry plus its `leaf` / `activity` / `thermals` sub-objects. */
internal object FleetHostParser {

    private fun leaf(obj: JSONObject?): FleetLeaf? {
        if (obj == null) return null
        val known = mutableListOf<String>()
        obj.optJSONArray("known_leaves")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i, null)?.let(known::add)
        }
        return FleetLeaf(
            name = obj.optString("name", "unknown"),
            inferredFrom = obj.optStringOrNull("inferred_from"),
            knownLeaves = known,
        )
    }

    private fun activity(obj: JSONObject?): FleetActivity? {
        if (obj == null) return null
        return FleetActivity(
            busySlots = obj.optIntOrNull("busy_slots"),
            slots = obj.optIntOrNull("slots"),
            decodesPerS = obj.optDoubleOrNull("decodes_per_s"),
            queueDepth = obj.optIntOrNull("queue_depth"),
            intensity = obj.optDoubleOrNull("intensity"),
        )
    }

    private fun thermals(obj: JSONObject?): FleetThermals? {
        if (obj == null) return null
        return FleetThermals(
            available = obj.optBoolean("available", false),
            status = parseThermalStatus(obj.optStringOrNull("status")),
            cpuTctlC = obj.optDoubleOrNull("cpu_tctl_c"),
            gpuEdgeC = obj.optDoubleOrNull("gpu_edge_c"),
            gpuPptW = obj.optDoubleOrNull("gpu_ppt_w"),
            gpuBusyPct = obj.optDoubleOrNull("gpu_busy_pct"),
            fanControl = obj.optStringOrNull("fan_control"),
            checkedAtEpoch = obj.optLongOrNull("checked_at_epoch"),
            ageS = obj.optDoubleOrNull("age_s"),
        )
    }

    private fun strings(obj: JSONObject?, key: String): List<String> {
        val arr = obj?.optJSONArray(key) ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) arr.optString(i, null)?.let(out::add)
        return out
    }

    /** A host with no `commands` object at all degrades to the empty roster -- monitoring-only,
     *  the same rendering a lifeline/bench host gets from an explicitly empty one (law 7). */
    private fun commands(obj: JSONObject?): FleetCommands = FleetCommands(
        flip = strings(obj, "flip"),
        summon = strings(obj, "summon"),
        dismiss = obj?.optBoolean("dismiss", false) ?: false,
    )

    /** A JSON number or null. A string or bool is not a number: `optLong("abc")` would read 0 and a pool
     *  would look empty, so the type is checked first. */
    private fun number(obj: JSONObject, key: String): Double? =
        (obj.opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }

    /** One pool, or null when it cannot be trusted (no id, no usable used/total): dropped, never zeroed. */
    private fun memoryPool(obj: JSONObject): FleetMemoryPool? {
        val id = obj.optStringOrNull("id")?.takeIf { it.isNotBlank() } ?: return null
        val used = number(obj, "used_bytes") ?: return null
        val total = number(obj, "total_bytes") ?: return null
        if (used < 0.0 || total <= 0.0) return null
        return FleetMemoryPool(
            id = id,
            label = obj.optStringOrNull("label")?.takeIf { it.isNotBlank() } ?: id,
            kind = obj.optStringOrNull("kind"),
            usedBytes = used.toLong(),
            totalBytes = total.toLong(),
            warnPct = number(obj, "warn_pct"),
            critPct = number(obj, "crit_pct"),
        )
    }

    /** Absent, null or not an array = null (unknown). An array keeps its good pools, even if that is none. */
    private fun memory(obj: JSONObject): List<FleetMemoryPool>? {
        val arr = obj.optJSONArray("memory") ?: return null
        val out = mutableListOf<FleetMemoryPool>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(::memoryPool)?.let(out::add)
        return out
    }

    fun host(obj: JSONObject): FleetHost {
        val seats = mutableListOf<FleetSeat>()
        obj.optJSONArray("seats")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { seats.add(FleetSeatParser.seat(it)) }
        }
        val aux = mutableListOf<FleetAux>()
        obj.optJSONArray("aux")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { aux.add(FleetSeatParser.aux(it)) }
        }
        return FleetHost(
            id = obj.optString("id", "?"),
            label = obj.optString("label", obj.optString("id", "?")),
            addr = obj.optStringOrNull("addr"),
            role = obj.optStringOrNull("role"),
            reachable = obj.optBoolean("reachable", false),
            error = obj.optStringOrNull("error"),
            checkedAtEpoch = obj.optLongOrNull("checked_at_epoch"),
            ageS = obj.optDoubleOrNull("age_s"),
            leaf = leaf(obj.optJSONObject("leaf")),
            activity = activity(obj.optJSONObject("activity")),
            thermals = thermals(obj.optJSONObject("thermals")),
            seats = seats,
            aux = aux,
            commands = commands(obj.optJSONObject("commands")),
            memory = memory(obj),
            memoryReason = obj.optStringOrNull("memory_reason"),
        )
    }
}
