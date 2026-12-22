package app.inferscreen.ui.cockpit

import app.inferscreen.voice.PttState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner ruling 2026-08-30: refuse GPU-host actions while voice is live -- see
 *  [MbFlipGuard]'s own KDoc for the hazard. */
class MbFlipGuardTest {

    @Test
    fun `isVoiceLive -- armed is live regardless of PttState`() {
        for (state in PttState.values()) {
            assertTrue(state.name, MbFlipGuard.isVoiceLive(state, armed = true))
        }
    }

    @Test
    fun `isVoiceLive -- unarmed is live only for LISTENING SENDING_EOT WAITING SPEAKING`() {
        assertTrue(MbFlipGuard.isVoiceLive(PttState.LISTENING, armed = false))
        assertTrue(MbFlipGuard.isVoiceLive(PttState.SENDING_EOT, armed = false))
        assertTrue(MbFlipGuard.isVoiceLive(PttState.WAITING, armed = false))
        assertTrue(MbFlipGuard.isVoiceLive(PttState.SPEAKING, armed = false))
        assertFalse(MbFlipGuard.isVoiceLive(PttState.UNCONFIGURED, armed = false))
        assertFalse(MbFlipGuard.isVoiceLive(PttState.IDLE, armed = false))
        assertFalse(MbFlipGuard.isVoiceLive(PttState.ERROR, armed = false))
    }

    @Test
    fun `churnsSharedGpu -- true for each of the four mb prefixes`() {
        assertTrue(MbFlipGuard.churnsSharedGpu("mb.profile.chat"))
        assertTrue(MbFlipGuard.churnsSharedGpu("mb.herald.summon"))
        assertTrue(MbFlipGuard.churnsSharedGpu("mb.pcreate.start"))
        assertTrue(MbFlipGuard.churnsSharedGpu("mb.compose.launch"))
    }

    @Test
    fun `churnsSharedGpu -- false for router ids and unknown ids`() {
        assertFalse(MbFlipGuard.churnsSharedGpu("router.start"))
        assertFalse(MbFlipGuard.churnsSharedGpu("router.stop"))
        assertFalse(MbFlipGuard.churnsSharedGpu("foo.bar"))
    }

    @Test
    fun `blocks -- true only when the id churns the GPU host AND voice is live`() {
        assertTrue(MbFlipGuard.blocks("mb.profile.chat", voiceLive = true))
        assertFalse(MbFlipGuard.blocks("mb.profile.chat", voiceLive = false))
        assertFalse(MbFlipGuard.blocks("router.start", voiceLive = true))
    }
}
