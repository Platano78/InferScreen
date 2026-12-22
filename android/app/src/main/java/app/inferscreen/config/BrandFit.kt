package app.inferscreen.config

/**
 * Letter spacing (in em) that keeps a brand name inside [maxWidth] px, never wider than [preferred].
 * [baseWidth] is the name's measured width at spacing 0 and size [px]; [chars] its length.
 * A name that already fits at [preferred] (a short name such as 8 characters) keeps [preferred] exactly.
 */
fun fitLetterSpacing(baseWidth: Float, chars: Int, px: Float, maxWidth: Float, preferred: Float): Float {
    if (chars <= 0 || px <= 0f) return preferred
    val room = (maxWidth - baseWidth) / (chars * px)
    return minOf(preferred, maxOf(0f, room))
}
