package app.inferscreen.owner

import app.inferscreen.owner.OwnerPresenceTracker.State
import org.junit.Assert.assertEquals
import org.junit.Test

class DetailLevelTest {
    private fun d(s: State?, f: DetailLevel? = null) = detailFor(s, f)

    @Test fun `no tracker is FULL unknown`() = assertEquals(DetailLevel.FULL to DetailReason.UNKNOWN, d(null))
    @Test fun `UNKNOWN is FULL unknown`() = assertEquals(DetailLevel.FULL to DetailReason.UNKNOWN, d(State.UNKNOWN))
    @Test fun `NEAR is FULL near`() = assertEquals(DetailLevel.FULL to DetailReason.NEAR, d(State.NEAR))
    @Test fun `AWAY is AMBIENT away`() = assertEquals(DetailLevel.AMBIENT to DetailReason.AWAY, d(State.AWAY))

    @Test fun `forced wins over every state`() {
        for (s in listOf<State?>(null, State.UNKNOWN, State.NEAR, State.AWAY)) {
            assertEquals(DetailLevel.AMBIENT to DetailReason.FORCED, d(s, DetailLevel.AMBIENT))
            assertEquals(DetailLevel.FULL to DetailReason.FORCED, d(s, DetailLevel.FULL))
        }
    }

    @Test fun `log line format`() {
        assertEquals("detail=AMBIENT reason=away", detailLogLine(DetailLevel.AMBIENT, DetailReason.AWAY))
        assertEquals("detail=FULL reason=unknown", detailLogLine(DetailLevel.FULL, DetailReason.UNKNOWN))
        assertEquals("detail=FULL reason=forced", detailLogLine(DetailLevel.FULL, DetailReason.FORCED))
    }
}
