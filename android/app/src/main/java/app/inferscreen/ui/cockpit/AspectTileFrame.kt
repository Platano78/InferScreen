package app.inferscreen.ui.cockpit

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/** Slice H2, defect 2: a tile whose height is its MEASURED width divided by [aspect], clamped to
 *  whatever height the row it sits in actually has.
 *
 *  Both MB grids give each tile its width by weight or by column share, and the width that falls
 *  out depends on the panel -- so the aspect (measured off the running reference device, see
 *  [MbPageLogic.LEAF_TILE_ASPECT] and [MbPageLogic.SEAT_TILE_ASPECT]) has to be applied at measure
 *  time. Writing the height down as a dp is what produced the 2.29:1 letterbox this slice
 *  replaces.
 *
 *  The clamp matters on SEATS: its grid is a weighted child, so it receives exactly the height
 *  left after the header and the secondary-host chip row have taken theirs. If that remainder is
 *  smaller than the measured aspect wants, the tiles shrink -- they never grow past the row and
 *  push the chip row off the bottom of the page. The reference's own SEATS grid is `flex-1`, so
 *  shrink-to-fit IS its behaviour; the aspect is the ceiling, not a floor.
 *
 *  [aspect] `<= 0` disables the override entirely and the frame measures normally, which is how
 *  the AUX pcreate tile keeps its own literal [MbPageLogic.PCREATE_TILE_HEIGHT_PX]. */
class AspectTileFrame @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var aspect: Float = MbPageLogic.LEAF_TILE_ASPECT
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            -1
        } else {
            MeasureSpec.getSize(heightMeasureSpec)
        }
        val height = MbPageLogic.clampedTileHeight(width, aspect, available)
        if (height <= 0) {
            // Nothing to derive a height from yet -- LinearLayout's first pass over a `0dp` +
            // weight child, before it hands back the real share. The remeasure that follows
            // carries the width this needs.
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
    }
}
