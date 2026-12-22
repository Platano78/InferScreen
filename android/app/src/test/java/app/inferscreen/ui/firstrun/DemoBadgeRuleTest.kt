package app.inferscreen.ui.firstrun

import app.inferscreen.config.SourceKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoBadgeRuleTest {
    @Test fun `demo source shows the badge`() = assertTrue(DemoBadgeRule.visible(SourceKind.DEMO, false))
    @Test fun `real sources do not`() {
        assertFalse(DemoBadgeRule.visible(SourceKind.LLAMA_CPP, false))
        assertFalse(DemoBadgeRule.visible(SourceKind.FLEET_STATE, false))
    }
    @Test fun `the demo flag forces it whatever the source`() {
        assertTrue(DemoBadgeRule.visible(SourceKind.LLAMA_CPP, true))
        assertTrue(DemoBadgeRule.visible(SourceKind.FLEET_STATE, true))
    }
}
