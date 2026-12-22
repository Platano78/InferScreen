package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceKindConfigTest {
    @Test fun `absent key is FLEET_STATE so existing devices behave as today`() {
        assertEquals(SourceKind.FLEET_STATE, ConfigStore(FakeSharedPreferences()).getSourceKind())
    }

    @Test fun `unknown stored value falls back to FLEET_STATE`() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putString("source_kind", "SOMETHING_FROM_THE_FUTURE").apply()
        assertEquals(SourceKind.FLEET_STATE, ConfigStore(prefs).getSourceKind())
    }

    @Test fun `kind and endpoints round-trip`() {
        val s = ConfigStore(FakeSharedPreferences())
        for (k in SourceKind.values()) { s.setSourceKind(k); assertEquals(k, s.getSourceKind()) }
        assertNull(s.getLlamaEndpoints())
        s.setLlamaEndpoints("http://h:1=a"); assertEquals("http://h:1=a", s.getLlamaEndpoints())
        s.setLlamaEndpoints(null); assertNull(s.getLlamaEndpoints())
    }
}
