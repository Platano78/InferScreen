package app.inferscreen.config

import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** Slice 1 (presenter seam): the presenter/theme choice round-trips through ConfigStore, and
 *  defaults to CLASSIC/BANTAM when nothing has been saved yet -- Classic because it's the
 *  presenter this slice still ships by default, BANTAM because the approved design for the
 *  panel is the amber Bantam theme, not the ORIGINAL recolour it replaced. */
class PresenterThemeSelectionTest {

    @Test
    fun `defaults to CLASSIC and BANTAM when nothing is saved`() {
        val store = ConfigStore(FakeSharedPreferences())
        assertEquals(PresenterKind.CLASSIC, store.getPresenterKind())
        assertEquals(ThemeKind.BANTAM, store.getThemeKind())
    }

    @Test
    fun `presenter kind round-trips through the same store`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setPresenterKind(PresenterKind.CLASSIC)
        assertEquals(PresenterKind.CLASSIC, store.getPresenterKind())
    }

    @Test
    fun `PATCHBAY round-trips too -- slice 2 adds it alongside CLASSIC, default stays CLASSIC`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setPresenterKind(PresenterKind.PATCHBAY)
        assertEquals(PresenterKind.PATCHBAY, store.getPresenterKind())
    }

    @Test
    fun `theme kind round-trips through the same store`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setThemeKind(ThemeKind.BLUEPRINT)
        assertEquals(ThemeKind.BLUEPRINT, store.getThemeKind())

        store.setThemeKind(ThemeKind.DAYLIGHT)
        assertEquals(ThemeKind.DAYLIGHT, store.getThemeKind())
    }

    @Test
    fun `theme kind survives being read back through a fresh ConfigStore over the same prefs`() {
        val prefs = FakeSharedPreferences()
        ConfigStore(prefs).setThemeKind(ThemeKind.BLUEPRINT)
        assertEquals(ThemeKind.BLUEPRINT, ConfigStore(prefs).getThemeKind())
    }

    @Test
    fun `walk-up presence defaults to enabled -- R8, on when permitted`() {
        val store = ConfigStore(FakeSharedPreferences())
        assertEquals(true, store.getWalkUpPresenceEnabled())
    }

    @Test
    fun `walk-up presence setting round-trips and is reversible`() {
        val store = ConfigStore(FakeSharedPreferences())
        store.setWalkUpPresenceEnabled(false)
        assertEquals(false, store.getWalkUpPresenceEnabled())
        store.setWalkUpPresenceEnabled(true)
        assertEquals(true, store.getWalkUpPresenceEnabled())
    }
}
