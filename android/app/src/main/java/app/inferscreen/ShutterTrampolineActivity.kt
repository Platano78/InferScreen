package app.inferscreen

import android.app.Activity
import android.os.Bundle
import android.util.Log
import app.inferscreen.model.RealElapsedClock
import app.inferscreen.owner.ShutterState

/** Claims the still-image camera intents the system fires every time the lens shutter is opened, so the stock camera app
 *  never takes the screen from the dashboard. No UI: records "opened" and finishes before it is ever shown. It never
 *  starts MainActivity. */
class ShutterTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShutterState.recordIntentOpen(RealElapsedClock.elapsedRealtimeMs())
        Log.i("Shutter", "opened source=intent")
        finish()
    }
}
