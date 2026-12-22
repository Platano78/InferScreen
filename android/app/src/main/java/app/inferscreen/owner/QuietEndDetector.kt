package app.inferscreen.owner

import java.time.LocalDate
import java.time.LocalDateTime

/** Fires once on the tick where the weekday quiet window ends (OwnerArrivalPolicy.isQuietWindow goes
 *  true -> false on a weekday, i.e. 17:30). The first tick only records state, so starting the app after
 *  17:30 never fires; at most once per calendar date. Pure: the caller supplies the clock. */
class QuietEndDetector {
    private var prevQuiet: Boolean? = null
    private var firedOn: LocalDate? = null

    fun onTick(local: LocalDateTime): Boolean {
        val quiet = OwnerArrivalPolicy.isQuietWindow(local)
        val was = prevQuiet
        prevQuiet = quiet
        if (was != true || quiet) return false
        val date = local.toLocalDate()
        if (firedOn == date) return false
        firedOn = date
        return true
    }
}
