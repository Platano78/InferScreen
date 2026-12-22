package app.inferscreen.ui.arbiter

/** "2/3  DECK": the transient "where am I" label the panel flashes after a swipe.
 *
 *  The panel is a horizontal swipe pager of full-screen surfaces and nothing else on screen says
 *  which one you are looking at; after two swipes on a 960x480 wall you genuinely cannot tell the
 *  session grid from the seat map. This is the whole fix, kept deliberately small: a short
 *  uppercase name plus a position in the cycle, shown for a moment and gone again so it never
 *  becomes permanent chrome someone has to look past.
 *
 *  Pure on purpose (house style, same reasoning as [shouldRescanArtCache]): zero Android imports,
 *  the cycle handed in rather than read from a global, so the whole thing is JVM-testable and the
 *  text cannot drift from the list the swipe actually walks: the caller passes
 *  [SurfaceArbiter.SWIPE_SURFACE_ORDER]. */
fun surfaceWayfindingText(surface: Surface, order: List<Surface>): String? {
    // A cycle of one (no cockpit URL, so HOME alone) has nothing to say "where am I" about.
    if (order.size < 2) return null
    val index = order.indexOf(surface)
    // Not in the cycle (ART, ASK, VOICE): no indicator, rather than a wrong one.
    if (index < 0) return null
    val label = when (surface) {
        Surface.OVERVIEW -> "HOME"
        Surface.DECK -> "DECK"
        Surface.COCKPIT -> "AGENTS"
        // Unreachable while `order` is [SurfaceArbiter.SWIPE_SURFACE_ORDER]: indexOf above
        // already rejected them, but a caller passing a wider list must never crash the panel.
        Surface.ART, Surface.ASK, Surface.VOICE -> null
    }
    // 1-based, the way the panel's other "n/N  NAME" chips read: the first stop is "1/3", never "0/3".
    return "${index + 1}/${order.size}  ${label ?: return null}" // two spaces, per those chips
}