package app.inferscreen.ui

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import app.inferscreen.R

/** The overview screen's two typefaces, per the approved design
 *  (the unpublished panel mockup):
 *
 *  * `display` -- Barlow Condensed SemiBold. The mockup's `font-family:"Barlow Condensed"` on
 *    the host names and the big numbers. A condensed face specifically because the panel is read
 *    from a doorway across a room: it fits a host name into the plate column without wrapping.
 *  * `mono` -- IBM Plex Mono Regular. The mockup's `font-family:"IBM Plex Mono"` on every small
 *    label (jack names, addresses and ages, LIVE/POLL, TIER, the footer warning line). Monospaced
 *    so the LIVE/POLL and TIER readouts do not shift horizontally as their digits change, which
 *    is the whole point of the mockup's `.mono{font-variant-numeric:tabular-nums}`.
 *
 *  Loading uses [ResourcesCompat.getFont]: androidx.core is already a dependency
 *  (android/app/build.gradle.kts, `implementation(libs.androidx.core.ktx)`), and it is the
 *  forward-compatible spelling of the same call -- it does not require a minSdk gate, whereas
 *  `context.resources.getFont` is a framework API that would need one (minSdk here is 30, so
 *  either compiles today; ResourcesCompat is the one that keeps compiling if minSdk ever drops).
 *
 *  A missing or corrupt font resource must never take the panel down with it: this is the one
 *  surface that is supposed to always be drawing. Both loaders therefore fall back to a
 *  system face -- bold sans for display, the platform monospace for mono -- so a degraded
 *  typeface is visible as slightly wrong type rather than as a black screen. */
object PanelFonts {
    private var displayCache: Typeface? = null
    private var monoCache: Typeface? = null

    fun display(context: Context): Typeface {
        displayCache?.let { return it }
        val loaded = load(context, R.font.barlow_condensed_semibold, Typeface.DEFAULT_BOLD)
        displayCache = loaded
        return loaded
    }

    fun mono(context: Context): Typeface {
        monoCache?.let { return it }
        val loaded = load(context, R.font.ibm_plex_mono_regular, Typeface.MONOSPACE)
        monoCache = loaded
        return loaded
    }

    private fun load(context: Context, resId: Int, fallback: Typeface): Typeface =
        try {
            ResourcesCompat.getFont(context, resId) ?: fallback
        } catch (t: Throwable) {
            // ResourcesCompat throws NotFoundException on a missing resource, and an OutOfMemory
            // is possible on this class's low-RAM device profile -- neither is worth killing the
            // overview for. Catch Throwable, not just Exception, for exactly that reason.
            fallback
        }
}