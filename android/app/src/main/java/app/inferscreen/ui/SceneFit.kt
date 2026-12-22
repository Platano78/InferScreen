package app.inferscreen.ui

/** Cover-fit of a frameW x frameH scene into a viewW x viewH view: one uniform [scale], the scaled
 *  frame centred, overflow cropped equally. Pure (no Android types) so it is unit-tested. */
data class SceneFit(val scale: Float, val offX: Float, val offY: Float) {
    companion object {
        fun cover(viewW: Int, viewH: Int, frameW: Int, frameH: Int): SceneFit {
            if (viewW <= 0 || viewH <= 0 || frameW <= 0 || frameH <= 0) return SceneFit(1f, 0f, 0f)
            val s = maxOf(viewW / frameW.toFloat(), viewH / frameH.toFloat())
            return SceneFit(s, (viewW - frameW * s) / 2f, (viewH - frameH * s) / 2f)
        }
    }
}