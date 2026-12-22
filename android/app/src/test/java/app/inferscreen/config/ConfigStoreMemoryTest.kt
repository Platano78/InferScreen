package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Test

/** D-d6b85d19 regression: the client persists NOTHING beyond the relay and voice endpoints --
 *  no transcript, no history, no scrollback. A real SharedPreferences needs a live Android
 *  Context this JVM unit test doesn't have, so this locks the source of truth instead: the
 *  full set of keys [ConfigStore] is ever allowed to write. */
class ConfigStoreMemoryTest {

    @Test
    fun `ConfigStore writes only the relay URL, voice URL, presenter, theme, walk-up-presence, identity, cockpit, shelf, source and model-control keys (shelf_url is an endpoint, not memory)`() {
        assertEquals(
            setOf(
                "base_url", "voice_url", "voice_token", "presenter_kind", "theme_kind", "walk_up_presence_enabled",
                "identity_url", "identity_api_key", "identity_threshold", "identity_map",
                "cockpit_url", "cockpit_token", "shelf_url", "source_kind", "llama_endpoints", "allow_model_control",
            ),
            ConfigStore.PERSISTED_KEYS,
        )
    }
}
