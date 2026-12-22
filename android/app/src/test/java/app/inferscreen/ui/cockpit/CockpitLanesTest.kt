package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitPermissionElsewhere
import app.inferscreen.net.cockpit.CockpitSessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

private fun s(
    id: String,
    state: String? = "idle",
    last: Long? = null,
    started: Long? = null,
) = CockpitSessionSummary(
    id = id, name = id, state = state, lastActivityTs = last, tokensIn = null, tokensOut = null,
    context = null, pendingPermission = false, permissionMode = null, ended = false, startedTs = started,
)

private const val NOW = 1_000_000_000L
private const val H3 = 3 * 60 * 60 * 1000L

class CockpitLanesTest {

    private fun ids(l: List<CockpitSessionSummary>) = l.map { it.id }

    @Test
    fun `split puts each state in its lane`() {
        val sp = splitIntoLanes(
            listOf(
                s("a", "attention", NOW - 1), s("b", "busy", NOW - 2, started = 5),
                s("c", "celebrate", NOW - 3), s("d", "idle", NOW - 4), s("e", "idle", NOW - H3),
                s("f", null, NOW - 5),
            ),
            NOW,
        )
        assertEquals(listOf("a"), ids(sp.needs))
        assertEquals(listOf("b"), ids(sp.working))
        assertEquals(listOf("c"), ids(sp.done))
        assertEquals(listOf("d", "f"), ids(sp.idle))
        assertEquals(listOf("e"), ids(sp.dormant))
    }

    @Test
    fun `needs lane is most recent activity first, null timestamp last`() {
        val sp = splitIntoLanes(
            listOf(s("old", "attention", 10), s("none", "attention", null), s("new", "attention", 99)),
            NOW,
        )
        assertEquals(listOf("new", "old", "none"), ids(sp.needs))
    }

    @Test
    fun `working lane is startedTs ascending, null falls back to lastActivityTs`() {
        val sp = splitIntoLanes(
            listOf(
                s("late", "busy", last = 900, started = 300),
                s("early", "busy", last = 999, started = 100),
                s("nostart", "busy", last = 200, started = null),
                s("nothing", "busy", last = null, started = null),
            ),
            NOW,
        )
        assertEquals(listOf("early", "nostart", "late", "nothing"), ids(sp.working))
    }

    @Test
    fun `rest lane is done first then idle by activity descending`() {
        val sp = splitIntoLanes(
            listOf(
                s("i-old", "idle", NOW - 100), s("d1", "celebrate", NOW - 500),
                s("i-new", "idle", NOW - 10), s("d2", "celebrate", NOW - 20), s("i-null", "idle", null),
            ),
            NOW,
        )
        assertEquals(listOf("d2", "d1"), ids(sp.done))
        assertEquals(listOf("i-new", "i-old", "i-null"), ids(sp.idle))
        val items = restItems(sp, expanded = false)
        assertEquals(listOf("d2", "d1", "i-new", "i-old", "i-null"), items.map { it.session!!.id })
    }

    @Test
    fun `celebrate is never dormant however old`() {
        val sp = splitIntoLanes(listOf(s("c", "celebrate", NOW - H3)), NOW)
        assertEquals(listOf("c"), ids(sp.done))
        assertEquals(0, sp.dormant.size)
    }

    @Test
    fun `collapsed dormant is one row with the count, expanded lists them after it`() {
        val sp = splitIntoLanes(
            listOf(s("i", "idle", NOW - 1), s("x1", "idle", NOW - H3), s("x2", "idle", NOW - H3 - 50)),
            NOW,
        )
        val closed = restItems(sp, expanded = false)
        assertEquals(2, closed.size)
        assertEquals("i", closed[0].session!!.id)
        assertNull(closed[1].session)
        assertEquals(2, closed[1].dormantCount)
        assertEquals("N dormant row key is stable", closed[1].key, restItems(sp, true)[1].key)
        val open = restItems(sp, expanded = true)
        assertEquals(listOf("i", null, "x1", "x2"), open.map { it.session?.id })
        assertEquals(true, open[1].expanded)
    }

    @Test
    fun `no dormant means no toggle row`() {
        val sp = splitIntoLanes(listOf(s("i", "idle", NOW - 1)), NOW)
        assertEquals(1, restItems(sp, false).size)
        assertEquals(1, restItems(sp, true).size)
    }

    @Test
    fun `session rows have distinct keys from the toggle`() {
        val sp = splitIntoLanes(listOf(s("i", "idle", NOW - 1), s("x", "idle", NOW - H3)), NOW)
        val keys = restItems(sp, false).map { it.key }
        assertEquals("i", keys[0])
        assertEquals(2, keys.toSet().size)
    }

    @Test
    fun `dormant toggle text`() {
        assertEquals("3 dormant", dormantToggleText(3, false))
        assertEquals("3 dormant · hide", dormantToggleText(3, true))
    }

    @Test
    fun `rest sub-line counts dormant as idle`() {
        val sp = splitIntoLanes(
            listOf(
                s("d", "celebrate", NOW - 1), s("i1", "idle", NOW - 1), s("i2", "idle", NOW - 2),
                s("x", "idle", NOW - H3), s("a", "attention", NOW - 1),
            ),
            NOW,
        )
        assertEquals("1 done · 3 idle", restSubLine(sp))
        assertEquals(4, sp.restCount)
        assertEquals("0 done · 0 idle", restSubLine(splitIntoLanes(emptyList(), NOW)))
    }

    @Test
    fun `page count text`() {
        assertEquals("22 sessions", sessionCountText(22))
        assertEquals("1 session", sessionCountText(1))
        assertEquals("0 sessions", sessionCountText(0))
        assertEquals("3 need you", needYouText(3))
        assertNull(needYouText(0))
    }

    @Test
    fun `modelWord maps the four families and degrades honestly`() {
        assertEquals("FABLE", modelWord("claude-fable-5-2"))
        assertEquals("OPUS", modelWord("claude-opus-5-5"))
        assertEquals("SONNET", modelWord("claude-sonnet-5-5"))
        assertEquals("HAIKU", modelWord("claude-haiku-5-5"))
        assertEquals("QWEN4-35B", modelWord("local/qwen4-35b"))
        assertEquals("NEMOCHONK", modelWord("mistralai/NemoChonk-Nano-95B-A7B-Preview"))
        assertEquals("AB", modelWord("ab_"))
        assertEquals("ABCDEFGHIJ", modelWord("abcdefghij_klm"))
        assertEquals("GPT-5", modelWord("gpt-5"))
        assertNull(modelWord(null))
        assertNull(modelWord(""))
        assertNull(modelWord("   "))
        assertNull(modelWord("org/"))
    }

    @Test
    fun `fmtTokens bands`() {
        assertEquals("0", fmtTokens(0))
        assertEquals("950", fmtTokens(950))
        assertEquals("999", fmtTokens(999))
        assertEquals("1k", fmtTokens(1_000))
        assertEquals("401k", fmtTokens(401_400))
        assertEquals("999k", fmtTokens(999_400))
        assertEquals("1M", fmtTokens(999_600))
        assertEquals("1M", fmtTokens(1_000_000))
        assertEquals("1.4M", fmtTokens(1_400_000))
        assertEquals("1.8M", fmtTokens(1_840_213))
        assertEquals("--", fmtTokens(null))
    }

    @Test
    fun `tokensText never prints zero for unknown`() {
        assertEquals("401k in · 108k out", tokensText(401_000, 108_000))
        assertEquals("-- in · 6k out", tokensText(null, 6_000))
        assertEquals("512k in · -- out", tokensText(512_000, null))
        assertEquals("-- in · -- out", tokensText(null, null))
    }

    @Test
    fun `paceFraction is elapsed over window, clamped, null on missing input`() {
        val week = 7L * 24 * 3600 * 1000
        assertEquals(0.5, paceFraction(NOW + week / 2, week, NOW)!!, 1e-9)
        assertEquals(0.0, paceFraction(NOW + week, week, NOW)!!, 1e-9)
        assertEquals(1.0, paceFraction(NOW - 5, week, NOW)!!, 1e-9)
        assertEquals(1.0, paceFraction(NOW, week, NOW)!!, 1e-9)
        assertEquals(0.0, paceFraction(NOW + 2 * week, week, NOW)!!, 1e-9)
        assertNull(paceFraction(null, week, NOW))
        assertNull(paceFraction(NOW + 5, null, NOW))
        assertNull(paceFraction(NOW + 5, 0L, NOW))
        assertNull(paceFraction(NOW + 5, -3L, NOW))
        assertNotNull(paceFraction(NOW + 5, 10L, NOW))
    }

    @Test
    fun `usage detail line composes pace and the stale prefix`() {
        assertEquals("resets Dec 20, 2am", usageDetailLine("resets Dec 20, 2am", null, false))
        assertEquals("resets Dec 20, 2am · pace 81%", usageDetailLine("resets Dec 20, 2am", 81, false))
        assertEquals("pace 81%", usageDetailLine(null, 81, false))
        assertEquals("", usageDetailLine(null, null, false))
        assertEquals("STALE · resets Dec 20, 2am · pace 81%", usageDetailLine("resets Dec 20, 2am", 81, true))
        assertEquals("STALE · resets Dec 20, 2am", usageDetailLine("resets Dec 20, 2am", null, true))
        assertEquals("STALE · ", usageDetailLine(null, null, true))
    }

    @Test
    fun `row state word uses the existing label, celebrate reads DONE`() {
        assertEquals("DONE", rowStateWord(s("c", "celebrate")))
        assertEquals("WORKING", rowStateWord(s("b", "busy")))
        assertEquals("IDLE", rowStateWord(s("i", "idle")))
        assertEquals("WAITING", rowStateWord(s("a", "attention")))
        assertEquals(
            "AT TERMINAL",
            rowStateWord(s("a", "attention").copy(permissionElsewhere = CockpitPermissionElsewhere("t", null, null))),
        )
    }

    @Test
    fun `modelLine appends the pi provider, never loses it`() {
        assertEquals("QWEN4 · RIG", modelLine("local/qwen4", "rig", true))
        assertEquals("RIG", modelLine(null, "rig", true))
        assertEquals("RIG", modelLine("  ", "rig", true))
        assertEquals("QWEN4", modelLine("local/qwen4", null, true))
        assertEquals("QWEN4", modelLine("local/qwen4", "  ", true))
        assertNull(modelLine(null, null, true))
        assertEquals("OPUS", modelLine("claude-opus-5-5", "rig", false))
        assertNull(modelLine(null, "rig", false))
    }

    @Test
    fun `cockpitAgeShort drops the ago suffix and matches cockpitAgeLabel's rounding`() {
        assertEquals("--", cockpitAgeShort(null, NOW))
        assertEquals("0s", cockpitAgeShort(NOW + 5_000, NOW))
        assertEquals("7s", cockpitAgeShort(NOW - 7_000, NOW))
        assertEquals("59s", cockpitAgeShort(NOW - 59_000, NOW))
        assertEquals("1m", cockpitAgeShort(NOW - 60_000, NOW))
        assertEquals("7m", cockpitAgeShort(NOW - 7 * 60_000L, NOW))
        assertEquals("13h", cockpitAgeShort(NOW - 13 * 3_600_000L, NOW))
        for (ago in listOf(0L, 7_000L, 59_000L, 60_000L, 3_599_000L, 3_600_000L, 50_000_000L)) {
            assertEquals(cockpitAgeLabel(NOW - ago, NOW).removeSuffix(" ago"), cockpitAgeShort(NOW - ago, NOW))
        }
    }
}
