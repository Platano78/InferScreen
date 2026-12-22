package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandFitTest {
    // Mono advance is 0.6 em: 8 chars at 16 px = 76.8, 10 chars = 96, 11 chars (INFERSCREEN) = 105.6.
    @Test fun eightCharsKeepPreferred() =
        assertEquals(0.25f, fitLetterSpacing(76.8f, 8, 16f, 111f, 0.25f), 0f)

    @Test fun tenCharsTighten() {
        val sp = fitLetterSpacing(96f, 10, 16f, 111f, 0.25f)
        assertTrue(sp in 0f..0.25f)
        assertTrue(96f + sp * 10 * 16f <= 111.01f)
    }

    @Test fun neverNegative() = assertEquals(0f, fitLetterSpacing(200f, 10, 16f, 111f, 0.25f), 0f)

    // INFERSCREEN, the public name: 11 chars is the longest in use, so the room per gap is the smallest.
    @Test fun elevenCharsTightenToFit() {
        val sp = fitLetterSpacing(105.6f, 11, 16f, 111f, 0.25f)
        assertTrue(sp > 0f && sp < 0.25f)
        assertEquals(0.0307f, sp, 0.0005f)
        assertTrue(105.6f + sp * 11 * 16f <= 111.01f)
    }
}
