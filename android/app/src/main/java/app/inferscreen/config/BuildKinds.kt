package app.inferscreen.config

import app.inferscreen.ui.PresenterKind

/** What the `open` (public) build offers and how it reads stored values. Pure on purpose: the build kind is
 *  passed in, never read from BuildConfig here, so the same tests cover both kinds. The persisted enum names
 *  never change; these only choose what a build shows and uses. */

/** Source chips in display order: no fleet feed in the public build (those services are not published). */
fun offeredSources(publicBuild: Boolean): List<SourceKind> =
    if (publicBuild) listOf(SourceKind.LLAMA_CPP, SourceKind.DEMO) else SourceKind.values().toList()

/** Look chips in display order. The public build has the Board only: the Scene art is private, and Classic
 *  and Patchbay show fields a directly polled server never fills. One look means no look choice is drawn. */
fun offeredLooks(publicBuild: Boolean): List<PresenterKind> =
    if (publicBuild) listOf(PresenterKind.BOARD) else PresenterKind.values().toList()

/** The look this build uses for [stored] (null = nothing stored). Private builds: stored, else CLASSIC. Public:
 *  always BOARD, whatever is stored. */
fun lookForBuild(stored: PresenterKind?, publicBuild: Boolean): PresenterKind = when {
    !publicBuild -> stored ?: PresenterKind.CLASSIC
    stored != null && stored in offeredLooks(true) -> stored
    else -> PresenterKind.BOARD
}

/** The `forced_intensity` launcher extra is a test hook that overrides the load shown on screen. Any app can start the
 *  exported launcher with it, so the public build ignores it; the private builds keep it. */
fun forcedIntensityForBuild(publicBuild: Boolean, requested: Double?): Double? = if (publicBuild) null else requested

/** What the screen is currently showing data FROM: the source kind plus, for a source with an address, the address
 *  (or the sorted-as-given server list). Two different identities mean rows on screen belong to something else. */
fun sourceIdentity(kind: SourceKind, llamaBaseUrls: List<String>, fleetBaseUrl: String?): String = when (kind) {
    SourceKind.DEMO -> "demo"
    SourceKind.LLAMA_CPP -> "llama:" + llamaBaseUrls.joinToString(",")
    SourceKind.FLEET_STATE -> "fleet:" + (fleetBaseUrl ?: "")
}

/** True when the last document on screen came from a different source than the one now starting: the looks must be
 *  reset to their no-data state at once, so demo rows (or another server's rows) never sit unbadged under a new
 *  source. [shown] is null before anything has been started. */
fun mustResetDisplay(shown: String?, next: String): Boolean = shown != null && shown != next
