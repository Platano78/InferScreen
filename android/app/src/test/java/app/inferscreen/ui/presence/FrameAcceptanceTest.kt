package app.inferscreen.ui.presence

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SPACING = 150L

class FrameAcceptanceTest {

    @Test
    fun `first frame after warm-up is accepted`() {
        assertTrue(shouldAcceptFrame(nowMs = 1_000, lastAcceptedMs = null, spacingMs = SPACING))
    }

    @Test
    fun `a frame sooner than spacingMs after an accepted one is rejected`() {
        assertFalse(shouldAcceptFrame(nowMs = 1_100, lastAcceptedMs = 1_000, spacingMs = SPACING))
    }

    @Test
    fun `a frame at exactly the spacing, and the one after it, are accepted`() {
        assertTrue(shouldAcceptFrame(nowMs = 1_150, lastAcceptedMs = 1_000, spacingMs = SPACING))
        assertTrue(shouldAcceptFrame(nowMs = 1_300, lastAcceptedMs = 1_150, spacingMs = SPACING))
    }

    @Test
    fun `warm-up frames are dropped and do not count as accepted`() {
        // Frame index 0 and 1 are still warming up with warmupFrames=2; index 2 is the first
        // real sample -- the adapter never calls shouldAcceptFrame for the warm-up frames at
        // all, so this only needs to prove isWarmupFrame gates the right indices.
        assertTrue(isWarmupFrame(frameIndexThisProbe = 0, warmupFrames = 2))
        assertTrue(isWarmupFrame(frameIndexThisProbe = 1, warmupFrames = 2))
        assertFalse(isWarmupFrame(frameIndexThisProbe = 2, warmupFrames = 2))
    }

    @Test
    fun `zero warmupFrames never treats any frame as warming up`() {
        assertFalse(isWarmupFrame(frameIndexThisProbe = 0, warmupFrames = 0))
    }

    @Test
    fun `degenerate zero or negative spacing accepts every frame instead of dividing by zero or rejecting forever`() {
        assertTrue(shouldAcceptFrame(nowMs = 1_000, lastAcceptedMs = 1_000, spacingMs = 0))
        assertTrue(shouldAcceptFrame(nowMs = 1_000, lastAcceptedMs = 1_000, spacingMs = -50))
    }
}
