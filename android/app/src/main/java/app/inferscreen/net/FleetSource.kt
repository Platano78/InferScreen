package app.inferscreen.net

/** Anything that feeds the panel a stream of [FetchResult]s: the fleet-state relay ([FleetClient]),
 *  the bundled demo ([DemoFleetSource]) or a direct llama.cpp server. MainActivity holds exactly one.
 *  Results are delivered on the main thread; after [stop] no callback fires. */
interface FleetSource {
    fun start()
    fun stop()
}
