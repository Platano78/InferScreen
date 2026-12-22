package app.inferscreen.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Idea 27, slice F: the extracted pure logic behind [DeckSurfaceView]'s tile styling --
 *  ported verbatim from `ControlSlot.tsx`'s `resolveModelTile`/`TONE_STYLE`. No Android runtime
 *  needed.
 *
 *  🔴 Slice H5: the `isActiveHerald`/`isActivePcreate`/`isMbTileActive`/`isActiveProfile` and
 *  `mbIconFile` cases that used to live here are DELETED, not patched. They passed while the
 *  surface was wrong because they asserted the same wrong semantic the code held (a verb tile
 *  lights when it NAMES the state -- so `herald:false` on a live-serving senior seat lit
 *  "HERALD OFF"). Those functions are gone; what is left below is `ControlSlot.tsx`'s own logic. */
class ControlTileLogicTest {

    @Test
    fun `resolveTone -- disabled wins over every other flag`() {
        val r = ControlTileLogic.resolveTone(pending = true, error = true, loading = true, loaded = true, disabled = true)
        assertEquals(TileTone.IDLE, r.tone)
        assertFalse(r.tappable)
    }

    @Test
    fun `resolveTone -- pending beats error beats loading beats loaded`() {
        assertEquals(TileTone.CONFIRM, ControlTileLogic.resolveTone(true, true, true, true, false).tone)
        assertEquals(TileTone.ERROR, ControlTileLogic.resolveTone(false, true, true, true, false).tone)
        assertEquals(TileTone.LOADING, ControlTileLogic.resolveTone(false, false, true, true, false).tone)
        assertEquals(TileTone.LOADED, ControlTileLogic.resolveTone(false, false, false, true, false).tone)
    }

    @Test
    fun `resolveTone -- idle is tappable, loading and loaded are not`() {
        assertTrue(ControlTileLogic.resolveTone(false, false, false, false, false).tappable)
        assertFalse(ControlTileLogic.resolveTone(false, false, true, false, false).tappable)
        assertFalse(ControlTileLogic.resolveTone(false, false, false, true, false).tappable)
    }

    @Test
    fun `iconFileFor -- active art for loading and loaded, inactive otherwise`() {
        assertEquals("a.png", ControlTileLogic.iconFileFor(TileTone.LOADING, "a.png", "i.png"))
        assertEquals("a.png", ControlTileLogic.iconFileFor(TileTone.LOADED, "a.png", "i.png"))
        assertEquals("i.png", ControlTileLogic.iconFileFor(TileTone.IDLE, "a.png", "i.png"))
        assertEquals("i.png", ControlTileLogic.iconFileFor(TileTone.CONFIRM, "a.png", "i.png"))
        assertEquals("i.png", ControlTileLogic.iconFileFor(TileTone.ERROR, "a.png", "i.png"))
    }

    @Test
    fun `iconFileFor -- null when the config sent no file for that slot`() {
        assertNull(ControlTileLogic.iconFileFor(TileTone.LOADING, null, "i.png"))
        assertNull(ControlTileLogic.iconFileFor(TileTone.IDLE, "a.png", null))
    }

    @Test
    fun `styleFor -- every tone has a distinct border colour`() {
        val colors = TileTone.values().map { ControlTileLogic.styleFor(it).borderColor }
        assertEquals(colors.size, colors.toSet().size)
    }

    @Test
    fun `actionSubLabel -- tappable gets a red pill, inert gets a dim pill, confirm-error stay plain`() {
        assertEquals(ControlTileLogic.PillTone.STOP, ControlTileLogic.actionSubLabel(TileTone.IDLE, tappable = true, subLabel = "kill").pill)
        assertEquals(ControlTileLogic.PillTone.DIM, ControlTileLogic.actionSubLabel(TileTone.IDLE, tappable = false, subLabel = "kill").pill)
        assertNull(ControlTileLogic.actionSubLabel(TileTone.CONFIRM, tappable = true, subLabel = "kill").pill)
        assertEquals("CONFIRM?", ControlTileLogic.actionSubLabel(TileTone.CONFIRM, tappable = true, subLabel = "kill").text)
    }

    @Test
    fun `toggleSubLabel -- available is a red stop pill, otherwise a green start pill`() {
        assertEquals(ControlTileLogic.PillTone.STOP, ControlTileLogic.toggleSubLabel(isPending = false, available = true).pill)
        assertEquals(ControlTileLogic.PillTone.GO, ControlTileLogic.toggleSubLabel(isPending = false, available = false).pill)
        assertNull(ControlTileLogic.toggleSubLabel(isPending = true, available = true).pill)
    }

    @Test
    fun `isOptimisticallyLoading -- true only for the matching id before real state has an opinion`() {
        assertTrue(ControlTileLogic.isOptimisticallyLoading("router:q38", "router:q38", realLoading = false, realLoaded = false))
        assertFalse(ControlTileLogic.isOptimisticallyLoading("router:other", "router:q38", realLoading = false, realLoaded = false))
        assertFalse(ControlTileLogic.isOptimisticallyLoading("router:q38", null, realLoading = false, realLoaded = false))
    }

    @Test
    fun `isOptimisticallyLoading -- yields the instant real state agrees, loading or loaded`() {
        assertFalse(ControlTileLogic.isOptimisticallyLoading("router:q38", "router:q38", realLoading = true, realLoaded = false))
        assertFalse(ControlTileLogic.isOptimisticallyLoading("router:q38", "router:q38", realLoading = false, realLoaded = true))
    }

    // Adversarial pass 2026-08-30 -- the five CONTROL defects. Each of these pins a rule the
    // port had dropped, so the test fails if it is dropped again.

    @Test
    fun `toneStripDp -- IDLE gets the thin strip, every other tone the thick one`() {
        // ControlSlot.tsx:263-265's borderWidthClass: `border-l`/`border-t` (1px) on idle,
        // `border-l-2`/`border-t-2` (2px) otherwise -- "width itself is a cue, not just colour".
        // The port had flattened this to a fixed 2dp, deleting the width channel.
        assertEquals(1, ControlTileLogic.toneStripDp(TileTone.IDLE))
        for (tone in TileTone.values().filter { it != TileTone.IDLE }) {
            assertEquals(2, ControlTileLogic.toneStripDp(tone))
        }
    }

    @Test
    fun `surfaceFor -- an inert ACTION tile dims BOTH the scrim and the label`() {
        // ControlSlot.tsx:522/528 -- `tappable ? style.scrimAlpha : 0.82` and
        // `tappable ? style.label : 'text-stone-600'`. This is the KILL tile with the router down.
        val inert = ControlTileLogic.surfaceFor("action", TileTone.IDLE, tappable = false)
        assertEquals(209, inert.scrimAlpha) // 0.82 * 255
        assertEquals("#57534E", inert.labelColor) // text-stone-600
    }

    @Test
    fun `surfaceFor -- a tappable action tile keeps its tone's own scrim and label`() {
        val live = ControlTileLogic.surfaceFor("action", TileTone.IDLE, tappable = true)
        assertEquals(ControlTileLogic.styleFor(TileTone.IDLE).scrimAlpha, live.scrimAlpha)
        assertEquals(ControlTileLogic.styleFor(TileTone.IDLE).labelColor, live.labelColor)
    }

    @Test
    fun `surfaceFor -- model and toggle NEVER take the dim treatment, even when untappable`() {
        // Deliberate: ModelTile passes style.scrimAlpha unconditionally (:394) and has no
        // tappable branch on its label (:400); ToggleTile derives its own alpha from `available`
        // (:570). Dimming them would diverge from the reference in the other direction.
        val idle = ControlTileLogic.styleFor(TileTone.IDLE)
        for (kind in listOf("model", "toggle", null)) {
            val s = ControlTileLogic.surfaceFor(kind, TileTone.IDLE, tappable = false)
            assertEquals(idle.scrimAlpha, s.scrimAlpha)
            assertEquals(idle.labelColor, s.labelColor)
        }
    }

    @Test
    fun `pillLabel -- go gets the play glyph, stop gets the square, both uppercase`() {
        // ControlSlot.tsx:483's `{tone === 'go' ? '▶ ' : '■ '}` plus the `uppercase` class. The
        // glyph answers the owner's "if I am seeing router stop doesn't it mean its running?"
        // (:466-473), so it is not decoration.
        assertEquals("▶ START", ControlTileLogic.pillLabel("start", ControlTileLogic.PillTone.GO))
        assertEquals("■ STOP", ControlTileLogic.pillLabel("stop", ControlTileLogic.PillTone.STOP))
    }

    @Test
    fun `pillLabel -- the DIM badge is uppercased but takes NO glyph, it is not an ActionPill`() {
        assertEquals("KILL", ControlTileLogic.pillLabel("kill", ControlTileLogic.PillTone.DIM))
    }

    @Test
    fun `pillLabel -- plain text passes through untouched, it is already a literal`() {
        assertEquals("CONFIRM?", ControlTileLogic.pillLabel("CONFIRM?", null))
        assertEquals("LOADING", ControlTileLogic.pillLabel("LOADING", null))
    }

    @Test
    fun `typeScaleFor -- the toggle reads SMALL name over BIG state, not the reverse`() {
        // ControlSlot.tsx:579-586. The port had these swapped, so ROUTER rendered big "ROUTER"
        // over small "STOPPED" -- identity dominating state on a state-reporting tile.
        val running = ControlTileLogic.typeScaleFor("toggle", TileTone.IDLE, available = true)
        assertEquals(9f, running.name.sizeSp)
        assertEquals("#A8A29E", running.name.color) // text-stone-400
        assertEquals(13f, running.state.sizeSp)
        assertEquals("#6EE7B7", running.state.color) // text-emerald-300
        assertTrue(running.state.sizeSp > running.name.sizeSp)
    }

    @Test
    fun `typeScaleFor -- the toggle's state colour tracks stopped and failed too`() {
        assertEquals("#D6D3D1", ControlTileLogic.typeScaleFor("toggle", TileTone.IDLE, available = false).state.color)
        assertEquals("#FECACA", ControlTileLogic.typeScaleFor("toggle", TileTone.ERROR, available = true).state.color)
    }

    @Test
    fun `typeScaleFor -- an ACTION tile's name is 18sp, one and a half times a model tile's`() {
        // ControlSlot.tsx:528's `text-lg` (18px) against ModelTile's `fontSize: 12` (:400). On
        // this grid the action tile is KILL -- the one button that runs something irreversible --
        // and the port had flattened it to the model tile's 12.
        val action = ControlTileLogic.typeScaleFor("action", TileTone.IDLE, available = true)
        val model = ControlTileLogic.typeScaleFor("model", TileTone.IDLE, available = true)
        assertEquals(18f, action.name.sizeSp)
        assertEquals(9f, action.state.sizeSp)
        assertEquals(1.5f, action.name.sizeSp / model.name.sizeSp)
        assertNull(action.name.color)
        assertNull(action.state.color)
    }

    @Test
    fun `typeScaleFor -- model and unknown kinds keep the shipped scale and take colour from the tone`() {
        for (kind in listOf("model", null)) {
            val scale = ControlTileLogic.typeScaleFor(kind, TileTone.IDLE, available = true)
            assertEquals(12f, scale.name.sizeSp)
            assertEquals(9f, scale.state.sizeSp)
            assertNull(scale.name.color)
            assertNull(scale.state.color)
        }
    }

    @Test
    fun `isMissingPreset -- an exact-match miss against a non-empty roster`() {
        // The observed 2026-08-16 defect (ControlSlot.tsx:363-371): the router renamed
        // reasoning-qwen36-27b-mtp to ...qwen38..., and the tile sat dark and tappable,
        // indistinguishable from a model that simply was not running.
        val roster = listOf("reasoning-qwen38-27b-mtp", "gemma4-26b")
        assertTrue(ControlTileLogic.isMissingPreset("reasoning-qwen36-27b-mtp", roster))
        assertFalse(ControlTileLogic.isMissingPreset("gemma4-26b", roster))
    }

    @Test
    fun `isMissingPreset -- matching is EXACT, a prefix is still missing`() {
        // A fuzzy match would light the wrong box, which the reference calls worse than lighting
        // none.
        assertTrue(ControlTileLogic.isMissingPreset("gemma4", listOf("gemma4-26b", "gemma4-31b")))
    }

    @Test
    fun `isMissingPreset -- an EMPTY roster is no opinion, never every-tile-dead`() {
        // Router down, or a service too old to send `ids`.
        assertFalse(ControlTileLogic.isMissingPreset("anything", emptyList()))
    }

    @Test
    fun `isMissingPreset -- a tile with no expectedModel can never be missing`() {
        // action/toggle tiles carry none, which is why the reference scopes `missing` to ModelTile.
        assertFalse(ControlTileLogic.isMissingPreset(null, listOf("gemma4-26b")))
    }

    @Test
    fun `resolveTone -- G2, error still beats loading and loaded`() {
        assertEquals(TileTone.ERROR, ControlTileLogic.resolveTone(pending = false, error = true, loading = true, loaded = false, disabled = false).tone)
        assertEquals(TileTone.ERROR, ControlTileLogic.resolveTone(pending = false, error = true, loading = false, loaded = true, disabled = false).tone)
    }

    // The 5080 runs the router OR forge, never both: the FORGE tile reads its state from the
    // forge aux lane and is blocked while the router is up; the ROUTER tile is the mirror image.
    private val forgeUp: (String, String) -> Boolean = { host, aux -> host == "router-5080" && aux == "forge-comfy" }
    private val nothingUp: (String, String) -> Boolean = { _, _ -> false }

    @Test
    fun `isSourceOn -- null and router read router availability`() {
        assertTrue(ControlTileLogic.isSourceOn(null, true, nothingUp))
        assertTrue(ControlTileLogic.isSourceOn("router", true, forgeUp))
        assertFalse(ControlTileLogic.isSourceOn("router", false, forgeUp))
    }

    @Test
    fun `isSourceOn -- aux spec asks the lane, and a typo is off not on`() {
        assertTrue(ControlTileLogic.isSourceOn("aux:router-5080:forge-comfy", false, forgeUp))
        assertFalse(ControlTileLogic.isSourceOn("aux:router-5080:forge-comfy", true, nothingUp))
        assertFalse(ControlTileLogic.isSourceOn("aux:router-5080", true, forgeUp))
        assertFalse(ControlTileLogic.isSourceOn("forge", true, forgeUp))
    }

    @Test
    fun `isBlocked -- only a toggle that is off while its rival is on`() {
        assertTrue(ControlTileLogic.isBlocked("toggle", blockedOn = true, selfOn = false))
        assertFalse(ControlTileLogic.isBlocked("toggle", blockedOn = true, selfOn = true))
        assertFalse(ControlTileLogic.isBlocked("toggle", blockedOn = false, selfOn = false))
        assertFalse(ControlTileLogic.isBlocked("model", blockedOn = true, selfOn = false))
    }

    @Test
    fun `isBlocked -- a swappable tile is never blocked`() {
        // The host helper stops the rival lane and starts this one, so "rival on" is the tile's
        // normal resting state, not a wall. Every previously-blocked case is now free.
        assertFalse(ControlTileLogic.isBlocked("toggle", blockedOn = true, selfOn = false, canSwap = true))
        assertFalse(ControlTileLogic.isBlocked("toggle", blockedOn = true, selfOn = true, canSwap = true))
        assertFalse(ControlTileLogic.isBlocked("toggle", blockedOn = false, selfOn = false, canSwap = true))
        // A non-tile is still never blocked, swappable or not.
        assertFalse(ControlTileLogic.isBlocked("model", blockedOn = true, selfOn = false, canSwap = true))
        // And the default is still the old behaviour for a tile with no swap command.
        assertTrue(ControlTileLogic.isBlocked("toggle", blockedOn = true, selfOn = false, canSwap = false))
    }

    @Test
    fun `isSwap -- only a toggle, off, rival on, and a swap command`() {
        assertTrue(ControlTileLogic.isSwap("toggle", blockedOn = true, selfOn = false, canSwap = true))
        // Already on: it is RUNNING, there is nothing to hand over.
        assertFalse(ControlTileLogic.isSwap("toggle", blockedOn = true, selfOn = true, canSwap = true))
        // Rival not on: an ordinary start.
        assertFalse(ControlTileLogic.isSwap("toggle", blockedOn = false, selfOn = false, canSwap = true))
        // No swap command: the old dead tile.
        assertFalse(ControlTileLogic.isSwap("toggle", blockedOn = true, selfOn = false, canSwap = false))
        // Only toggles swap.
        assertFalse(ControlTileLogic.isSwap("action", blockedOn = true, selfOn = false, canSwap = true))
    }

    @Test
    fun `isSwap -- exactly the state isBlocked just stopped reporting`() {
        val cases = listOf(
            Triple("toggle", true, false),
            Triple("toggle", true, true),
            Triple("toggle", false, false),
            Triple("action", true, false),
        )
        for ((kind, blockedOn, selfOn) in cases) {
            val wasBlocked = ControlTileLogic.isBlocked(kind, blockedOn, selfOn, canSwap = false)
            val nowBlocked = ControlTileLogic.isBlocked(kind, blockedOn, selfOn, canSwap = true)
            assertEquals(wasBlocked && !nowBlocked, ControlTileLogic.isSwap(kind, blockedOn, selfOn, canSwap = true))
        }
    }

    @Test
    fun `toggleSubLabel -- a swappable toggle offers swap on the go pill`() {
        assertEquals(ControlTileLogic.PillTone.GO, ControlTileLogic.toggleSubLabel(isPending = false, available = false, swap = true).pill)
        assertEquals("swap", ControlTileLogic.toggleSubLabel(isPending = false, available = false, swap = true).text)
        // A running lane still reads stop, and an armed tap still reads CONFIRM? above both.
        assertEquals("stop", ControlTileLogic.toggleSubLabel(isPending = false, available = true, swap = false).text)
        assertEquals("CONFIRM?", ControlTileLogic.toggleSubLabel(isPending = true, available = false, swap = true).text)
    }
}
