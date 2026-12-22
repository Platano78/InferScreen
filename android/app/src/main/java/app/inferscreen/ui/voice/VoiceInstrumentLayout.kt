package app.inferscreen.ui.voice

/** A rectangle in device pixels. Deliberately not [android.graphics.Rect]: this module is
 *  gated by a pure-JVM test (no Robolectric in this project), and the android.jar stubs a unit
 *  test links against have no real constructor to build one with. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** Every element of the faceplate, placed. */
data class VoiceInstrumentFrames(
    /** The header nomenclature strip: brand at the left, state tag at the right. */
    val header: Box,
    val inputLabel: Box,
    val talkKey: Box,
    val talkCaption: Box,
    val armSwitch: Box,
    val levelLabel: Box,
    val meterHousing: Box,
    val meterReadout: Box,
    val lampBank: Box,
    val outputLabel: Box,
    val lcdWindow: Box,
    /** The engraved footer plate. */
    val baseplate: Box,
    /** Four corner screws, clockwise from top-left. */
    val screws: List<Box>,
) {
    /** Everything placed, in the order this file lays it out -- what the 421px gate iterates. */
    fun all(): List<Box> = listOf(
        header, inputLabel, talkKey, talkCaption, armSwitch,
        levelLabel, meterHousing, meterReadout, lampBank,
        outputLabel, lcdWindow, baseplate,
    ) + screws
}

/** Where every part of the voice instrument sits, as pure arithmetic.
 *
 *  🔴 **The usable window on this panel is 421px tall, not 480.** 59px of the 960x480 display is
 *  system chrome. A previous slice in this repo laid a form out against 480 and its last child
 *  silently collapsed to one pixel; the defect was invisible to every gate because nothing was
 *  measuring. This module exists so that this surface's placement is a function that can be
 *  called with `(960, 421)` from a JVM test and checked -- see `VoiceInstrumentLayoutTest`,
 *  which asserts every box is inside the window, none is degenerate, and the columns do not
 *  overlap. The layout is proportional, so it survives the other sizes the same APK runs at;
 *  421 is only the size it is PROVEN at.
 *
 *  Shape: the reference's desktop hero, which is a three-zone signal flow across the faceplate
 *  -- INPUT (the machined TALK key and the ARM throw switch), LEVEL (the VU meter, its readout
 *  and the state lamps), OUTPUT (the backlit LCD window carrying the exchange) -- under a header
 *  nomenclature strip and over an engraved baseplate. Zone widths are weights, not constants, so
 *  the centrepiece stays the centrepiece at any width.
 *
 *  Every dp constant below is a reference CSS px read as dp -- see [InstrumentTokens]'s unit
 *  note for why, once, rather than on each one. */
object VoiceInstrumentLayout {

    /** `.chassis-screw { width: 9px }` at `top: 9px; left: 9px`. */
    private const val SCREW_DP = 9f
    private const val SCREW_INSET_DP = 9f

    /** Wide enough that the header and baseplate nomenclature clears the CORNER SCREWS. The
     *  screws occupy `SCREW_INSET_DP + SCREW_DP` = 18dp from each edge, and at 16dp of padding
     *  the right-aligned header text ended 2.4px INSIDE the top-right screw -- a screw sitting on
     *  the last letter of the model name. Caught by dumping the computed boxes at the device's
     *  real 960x421 rather than by looking at the panel. */
    private const val PAD_H_DP = 24f
    private const val PAD_TOP_DP = 10f
    private const val PAD_BOTTOM_DP = 8f

    private const val HEADER_H_DP = 20f
    private const val HEADER_GAP_DP = 4f
    private const val BASEPLATE_H_DP = 18f
    private const val BASEPLATE_GAP_DP = 6f

    private const val ZONE_GAP_DP = 12f
    private const val ZONE_LABEL_H_DP = 14f
    private const val ZONE_LABEL_GAP_DP = 6f

    /** Zone weights. LEVEL is the widest because the meter is the instrument's centrepiece and
     *  the design language treats it as such; INPUT is sized to exactly what the two physical
     *  controls need, and OUTPUT takes the rest. */
    private const val INPUT_WEIGHT = 0.255f
    private const val LEVEL_WEIGHT = 0.465f
    private const val OUTPUT_WEIGHT = 0.280f

    /** `--ptt-size: 78px`. As dp this is a 95px key on this panel -- above the 48dp touch-target
     *  floor, which 78 raw pixels (40dp) would not have been. */
    const val TALK_KEY_DP = 78f

    /** The hard drop-shadow "step" under the key, `0 5px 0 rgba(20,17,12,.65)`. Reserved in the
     *  layout because the key SINKS into it on press -- if the step were not allocated, the
     *  press state would either clip or shove the caption. */
    const val TALK_STEP_DP = 5f

    private const val TALK_CAPTION_H_DP = 12f
    private const val TALK_CAPTION_GAP_DP = 4f

    /** The throw switch's own box: a `22x58` track with its lamp above it and its nomenclature
     *  around it (`#armSwitch`'s column), plus the ARM/OFF position labels. */
    const val ARM_W_DP = 60f
    const val ARM_H_DP = 92f
    private const val CLUSTER_GAP_DP = 16f

    /** `.meter-housing { padding: 14px 16px 10px }`. */
    private const val METER_PAD_TOP_DP = 14f
    private const val METER_PAD_H_DP = 16f
    private const val METER_PAD_BOTTOM_DP = 10f

    /** `.meter-face { aspect-ratio: 2.35 / 1 }`. */
    const val METER_ASPECT = 2.35f

    private const val READOUT_H_DP = 16f
    private const val READOUT_GAP_DP = 8f
    private const val LAMP_H_DP = 26f
    private const val LAMP_GAP_DP = 10f

    fun compute(widthPx: Float, heightPx: Float, density: Float): VoiceInstrumentFrames {
        fun dp(v: Float) = v * density

        val padH = dp(PAD_H_DP)
        val left = padH
        val right = widthPx - padH

        val headerTop = dp(PAD_TOP_DP)
        val headerBottom = headerTop + dp(HEADER_H_DP)
        val baseplateBottom = heightPx - dp(PAD_BOTTOM_DP)
        val baseplateTop = baseplateBottom - dp(BASEPLATE_H_DP)

        val bodyTop = headerBottom + dp(HEADER_GAP_DP)
        val bodyBottom = baseplateTop - dp(BASEPLATE_GAP_DP)

        val zoneGap = dp(ZONE_GAP_DP)
        val zonesWidth = (right - left) - 2f * zoneGap
        val inputLeft = left
        val inputRight = inputLeft + zonesWidth * INPUT_WEIGHT
        val levelLeft = inputRight + zoneGap
        val levelRight = levelLeft + zonesWidth * LEVEL_WEIGHT
        val outputLeft = levelRight + zoneGap
        val outputRight = right

        val labelBottom = bodyTop + dp(ZONE_LABEL_H_DP)
        val contentTop = labelBottom + dp(ZONE_LABEL_GAP_DP)
        val contentHeight = bodyBottom - contentTop

        // ---- INPUT: the TALK key and the ARM switch, centred as one cluster ----
        val keySize = dp(TALK_KEY_DP)
        val talkStackH = keySize + dp(TALK_STEP_DP) + dp(TALK_CAPTION_GAP_DP) + dp(TALK_CAPTION_H_DP)
        val armH = dp(ARM_H_DP)
        val armW = dp(ARM_W_DP)
        val clusterH = maxOf(talkStackH, armH)
        val clusterW = keySize + dp(CLUSTER_GAP_DP) + armW
        val clusterLeft = inputLeft + ((inputRight - inputLeft) - clusterW) / 2f
        val clusterTop = contentTop + (contentHeight - clusterH) / 2f
        val talkKey = Box(clusterLeft, clusterTop, clusterLeft + keySize, clusterTop + keySize)
        val captionTop = talkKey.bottom + dp(TALK_STEP_DP) + dp(TALK_CAPTION_GAP_DP)
        val talkCaption = Box(talkKey.left, captionTop, talkKey.right, captionTop + dp(TALK_CAPTION_H_DP))
        val armLeft = talkKey.right + dp(CLUSTER_GAP_DP)
        val armTop = clusterTop + (clusterH - armH) / 2f
        val armSwitch = Box(armLeft, armTop, armLeft + armW, armTop + armH)

        // ---- LEVEL: meter housing, readout row, lamp bank, centred as one column ----
        val faceWidth = (levelRight - levelLeft) - 2f * dp(METER_PAD_H_DP)
        val faceHeight = faceWidth / METER_ASPECT
        val housingH = dp(METER_PAD_TOP_DP) + faceHeight + dp(METER_PAD_BOTTOM_DP)
        val columnH = housingH + dp(READOUT_GAP_DP) + dp(READOUT_H_DP) + dp(LAMP_GAP_DP) + dp(LAMP_H_DP)
        val columnTop = contentTop + (contentHeight - columnH) / 2f
        val meterHousing = Box(levelLeft, columnTop, levelRight, columnTop + housingH)
        val readoutTop = meterHousing.bottom + dp(READOUT_GAP_DP)
        val meterReadout = Box(levelLeft, readoutTop, levelRight, readoutTop + dp(READOUT_H_DP))
        val lampTop = meterReadout.bottom + dp(LAMP_GAP_DP)
        val lampBank = Box(levelLeft, lampTop, levelRight, lampTop + dp(LAMP_H_DP))

        val screw = dp(SCREW_DP)
        val inset = dp(SCREW_INSET_DP)
        val screws = listOf(
            Box(inset, inset, inset + screw, inset + screw),
            Box(widthPx - inset - screw, inset, widthPx - inset, inset + screw),
            Box(widthPx - inset - screw, heightPx - inset - screw, widthPx - inset, heightPx - inset),
            Box(inset, heightPx - inset - screw, inset + screw, heightPx - inset),
        )

        return VoiceInstrumentFrames(
            header = Box(left, headerTop, right, headerBottom),
            inputLabel = Box(inputLeft, bodyTop, inputRight, labelBottom),
            talkKey = talkKey,
            talkCaption = talkCaption,
            armSwitch = armSwitch,
            levelLabel = Box(levelLeft, bodyTop, levelRight, labelBottom),
            meterHousing = meterHousing,
            meterReadout = meterReadout,
            lampBank = lampBank,
            outputLabel = Box(outputLeft, bodyTop, outputRight, labelBottom),
            lcdWindow = Box(outputLeft, contentTop, outputRight, bodyBottom),
            baseplate = Box(left, baseplateTop, right, baseplateBottom),
            screws = screws,
        )
    }

    /** The meter face inside its housing bay -- the housing's padding, applied. Split out
     *  because [VuMeterView] is laid out to the HOUSING (it draws the bay too) and needs to know
     *  where the ivory face sits inside itself. */
    fun meterFace(housing: Box, density: Float): Box {
        val padH = METER_PAD_H_DP * density
        val faceWidth = housing.width - 2f * padH
        return Box(
            housing.left + padH,
            housing.top + METER_PAD_TOP_DP * density,
            housing.right - padH,
            housing.top + METER_PAD_TOP_DP * density + faceWidth / METER_ASPECT,
        )
    }
}
