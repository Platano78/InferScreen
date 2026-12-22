package app.inferscreen.ui

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup

/** Wraps children left-to-right, top-to-bottom, like the mockup's `.jacks{flex-wrap:wrap}` --
 *  Android's stock LinearLayout has no wrap mode, and pulling in a flexbox dependency for one
 *  container is the wrong trade for a 1GB always-on device. Rows are stacked top-down (not
 *  vertically centred as a group -- the mockup's `align-content:center` is a refinement this
 *  skips; ponytail: acceptable on a device where jack fields rarely fill more than two rows,
 *  revisit with a two-pass centring layout if a host ever needs three). Measure/layout only --
 *  no onDraw, so the zero-allocation rule (which governs draw-path allocation) doesn't apply
 *  here; allocation happens once per bind(), same as every other ViewGroup in this app. */
class JackFieldLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec)
        var x = 0
        var rowHeight = 0
        var totalHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            measureChild(child, widthMeasureSpec, heightMeasureSpec)
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x + cw > maxWidth && x > 0) {
                totalHeight += rowHeight
                x = 0
                rowHeight = 0
            }
            x += cw
            rowHeight = maxOf(rowHeight, ch)
        }
        totalHeight += rowHeight
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val resolvedHeight = if (heightMode == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec) else totalHeight
        setMeasuredDimension(maxWidth, resolvedHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxWidth = r - l
        var x = 0
        var y = 0
        var rowHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x + cw > maxWidth && x > 0) {
                x = 0
                y += rowHeight
                rowHeight = 0
            }
            child.layout(x, y, x + cw, y + ch)
            x += cw
            rowHeight = maxOf(rowHeight, ch)
        }
    }
}
