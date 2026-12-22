package app.inferscreen.ui.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import app.inferscreen.voice.AudioLevel
import app.inferscreen.voice.PttState
import app.inferscreen.voice.PttUi
import app.inferscreen.voice.RemoteTurn
import app.inferscreen.voice.WakeState
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** The VOICE surface: the owner's Patchbay voice instrument, ported to the panel as its own
 *  surface in the swipe cycle.
 *
 *  This REPLACES the push-to-talk footer strip that every presenter used to host (owner ruling:
 *  "voice replaces it all"). Voice is no longer a band at the bottom of somebody else's screen;
 *  it is a faceplate -- INPUT (the machined TALK key, the ARM throw switch), LEVEL (the VU
 *  meter, its readout, the state lamps), OUTPUT (the backlit LCD carrying the exchange) -- under
 *  header nomenclature and over an engraved baseplate. The design language it is built from is
 *  `voice-agent-cockpit/webclient/revamp-mockups/instrument/DESIGN-LANGUAGE.md`, owner-approved,
 *  and every primitive here names the rule it came from.
 *
 *  ## What this class does and does not own
 *  It is the [PttUi] of the EXISTING [app.inferscreen.voice.PushToTalkController]:
 *  every lamp, tag and readout is a projection of that one state machine ([VoiceLamps]), and
 *  there is no second machine here. It owns no voice state of its own -- not even the ARM
 *  position, which the host sets back onto the switch once it knows whether the latch actually
 *  engaged, so a refused arm springs visibly back to OFF instead of latching a lie.
 *
 *  ## Placement
 *  [VoiceInstrumentLayout] does the arithmetic, and does it as a pure function so it can be
 *  gated at this panel's real 421px usable height rather than the 480px the display advertises.
 *  This view only reads the boxes it is handed.
 *
 *  ## Threading
 *  [PttUi] callbacks arrive on whatever thread the transport is on (OkHttp's reader thread), and
 *  mic levels arrive on the capture thread. Every one of them is marshalled onto the view's own
 *  looper here, at the boundary, rather than trusted to be main -- the strip this replaces set
 *  TextView text straight off the websocket thread. */
class VoiceSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs), PttUi {

    /** ACTION_DOWN on the TALK key. */
    var onTalkPress: (() -> Unit)? = null

    /** ACTION_UP or ACTION_CANCEL on the TALK key. */
    var onTalkRelease: (() -> Unit)? = null

    /** The ARM switch was thrown. The host answers by setting [setArmed]. */
    var onArmToggle: ((wantArmed: Boolean) -> Unit)? = null

    /** Every controller state change, already on the main thread. */
    var onStateChanged: ((PttState, String?) -> Unit)? = null

    /** Where the SERVER says its wake-word gate stands, already on the main thread. The host
     *  reads it to spring the ARM switch back when the gate goes off from under it. */
    var onWakeChanged: ((WakeState, String?) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val chassis = ChassisDrawable(density)

    val talkKey = TalkKeyView(context)
    private val armSwitch = ThrowSwitchView(context)
    private val meter = VuMeterView(context)
    private val lamps = LampBankView(context)
    private val lcd = LcdWindowView(context)

    private var frames = VoiceInstrumentLayout.compute(0f, 0f, density)

    private var state: PttState = PttState.UNCONFIGURED
    private var stateReason: String? = null
    private var wake: WakeState = WakeState.OFF
    private var wakePhrase: String? = null
    private var remote: RemoteTurn = RemoteTurn.NONE
    private var smoothedLevel = 0f
    private var peakLevel = 0f
    private var peakText = ZERO_READOUT
    private var rmsText = ZERO_READOUT

    private val brandPaint = Engraver.nomPaint(density, BRAND_SIZE_DP, bold = true)
    private val modelPaint = Engraver.nomPaint(density, BASE_SIZE_DP).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = BASE_TRACKING_EM
    }
    private val zonePaint = Engraver.nomPaint(density, ZONE_SIZE_DP)
    private val readoutPaint = Engraver.nomPaint(density, READOUT_SIZE_DP).apply {
        letterSpacing = READOUT_TRACKING_EM
    }
    private val readoutValuePaint = Engraver.nomPaint(density, READOUT_SIZE_DP).apply {
        letterSpacing = READOUT_TRACKING_EM
        color = InstrumentTokens.AMBER
    }
    private val tagPaint = Engraver.nomPaint(density, TAG_SIZE_DP).apply {
        textAlign = Paint.Align.CENTER
        letterSpacing = TAG_TRACKING_EM
    }
    private val captionPaint = Engraver.nomPaint(density, CAPTION_SIZE_DP).apply {
        textAlign = Paint.Align.CENTER
        letterSpacing = READOUT_TRACKING_EM
    }
    private val basePaint = Engraver.nomPaint(density, BASE_SIZE_DP).apply {
        letterSpacing = BASE_TRACKING_EM
    }
    private val baseRightPaint = Engraver.nomPaint(density, BASE_SIZE_DP).apply {
        textAlign = Paint.Align.RIGHT
        letterSpacing = BASE_TRACKING_EM
    }

    /** Cached once each: see [Engraver.baselineOffset]'s note on why these must not be
     *  recomputed per draw. Nothing here changes a text size after construction. */
    private val brandDy = Engraver.baselineOffset(brandPaint)
    private val modelDy = Engraver.baselineOffset(modelPaint)
    private val zoneDy = Engraver.baselineOffset(zonePaint)
    private val readoutDy = Engraver.baselineOffset(readoutPaint)
    private val captionDy = Engraver.baselineOffset(captionPaint)
    private val tagDy = Engraver.baselineOffset(tagPaint)
    private val baseDy = Engraver.baselineOffset(basePaint)

    /** Coalesces mic frames onto the looper: one posted Runnable in flight at a time, so a burst
     *  of frames costs one traversal rather than one each, and no lambda is allocated per frame
     *  on the capture thread. */
    private val levelPosted = AtomicBoolean(false)
    @Volatile private var pendingLevel = 0f
    private val drainLevel = Runnable {
        levelPosted.set(false)
        applyLevel(pendingLevel)
    }

    init {
        setWillNotDraw(false)
        background = chassis
        talkKey.onPress = { onTalkPress?.invoke() }
        talkKey.onRelease = { onTalkRelease?.invoke() }
        armSwitch.onToggle = { want -> onArmToggle?.invoke(want) }
        addView(meter)
        addView(talkKey)
        addView(armSwitch)
        addView(lamps)
        addView(lcd)
        applyState()
    }

    // ---- host surface -------------------------------------------------------------------

    /** The ARM switch's position, as the HOST determined it -- see this class's doc. */
    fun setArmed(armed: Boolean) {
        armSwitch.isArmed = armed
    }

    /** A mic frame's measured level, from any thread. */
    fun submitLevel(level: Float) {
        pendingLevel = level
        if (levelPosted.compareAndSet(false, true)) post(drainLevel)
    }

    // ---- PttUi --------------------------------------------------------------------------

    override fun onState(state: PttState, reason: String?) = onUi {
        this.state = state
        this.stateReason = reason
        // The host is told BEFORE the repaint so that whatever it does in response (the ARM
        // latch re-opening the mic, for one) is already reflected in `this.state` by the time
        // applyState reads it -- the re-entrant onState that a re-press causes lands first and
        // the outer repaint below then draws the settled state, not the one it was called with.
        onStateChanged?.invoke(state, reason)
        applyState()
    }

    /** Armed-but-asleep is a state of its own on this faceplate, not a flavour of STANDBY: the
     *  panel is listening for a PHRASE, not for speech, and the tag prints which phrase. Ordered
     *  like [onState] -- the host hears it before the repaint. */
    override fun onWake(state: WakeState, phrase: String?) = onUi {
        this.wake = state
        this.wakePhrase = phrase
        onWakeChanged?.invoke(state, phrase)
        applyState()
    }

    override fun onTranscript(text: String) = onUi { lcd.showTranscript(text) }

    override fun onAssistantText(text: String) = onUi { lcd.showReply(text) }

    override fun clearExchange() = onUi { lcd.clear() }

    /** Purely a lamp/tag projection -- see [RemoteTurn]'s own doc -- so this never touches the
     *  LCD or [onStateChanged]/[onWakeChanged]; those are this panel's own state, and a remote
     *  turn is not it. */
    override fun onRemoteTurn(remote: RemoteTurn) = onUi {
        this.remote = remote
        applyState()
    }

    /** "So technically I can pick up where I left off" -- applied only when the LCD is showing
     *  nothing already, matching the reference's own guard (`index.html:6430`): a WS reconnect
     *  that already has live state on screen must not be clobbered by a catch-up snapshot. */
    override fun onHistoryReplay(user: String, assistant: String) = onUi {
        if (!lcd.hasContent()) {
            lcd.showTranscript(user)
            lcd.showReply(assistant)
        }
    }

    private fun applyState() {
        lamps.setBank(VoiceLamps.bankFor(state, wake, remote))
        talkKey.isAvailable = state != PttState.UNCONFIGURED
        armSwitch.isAvailable = VoiceLamps.armAvailable(state)
        // The needle must be at its end stop whenever the mic is shut -- not left parked
        // wherever the last frame put it. LevelTapCapture reports a 0 on stop for the same
        // reason; this is the belt to that braces, because a controller can leave LISTENING
        // without the capture having been the thing that ended the turn. While ARMED the mic is
        // open across THINK and SPEAK too (the server owns end-of-turn, so nothing closes it
        // between turns), and forcing the needle down there would fake a dead mic.
        val micOpen = state == PttState.LISTENING ||
            wake == WakeState.ASLEEP || wake == WakeState.AWAKE
        // The key is lit by the MIC, not by the finger (its own KDoc), so it lights across an
        // armed reply too -- the mic really is open there.
        talkKey.isLive = micOpen
        if (!micOpen) resetLevel()
        invalidate()
    }

    /** Drops the needle to its end stop. Only ever called for a mic that is actually shut --
     *  a zero here is the instrument reporting no signal path, not a measurement of silence. */
    private fun resetLevel() {
        smoothedLevel = 0f
        peakLevel = 0f
        meter.setLevel(0f)
        rmsText = ZERO_READOUT
        peakText = ZERO_READOUT
        invalidate()
    }

    private fun applyLevel(raw: Float) {
        smoothedLevel = AudioLevel.smooth(smoothedLevel, raw)
        peakLevel = AudioLevel.decayPeak(peakLevel, raw)
        meter.setLevel(smoothedLevel)
        val newRms = String.format(Locale.US, "%.2f", smoothedLevel)
        val newPeak = String.format(Locale.US, "%.2f", peakLevel)
        if (newRms != rmsText || newPeak != peakText) {
            rmsText = newRms
            peakText = newPeak
            invalidate()
        }
    }

    private inline fun onUi(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else post { block() }
    }

    // ---- measurement, placement, nomenclature --------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        frames = VoiceInstrumentLayout.compute(w.toFloat(), h.toFloat(), density)
        chassis.screws = frames.screws
        measureExactly(meter, frames.meterHousing.width, frames.meterHousing.height)
        // The TALK key's box includes its drop-shadow step, because the key SINKS into it on
        // press -- a view sized to the key alone would clip its own press state.
        measureExactly(talkKey, frames.talkKey.width, frames.talkKey.height + VoiceInstrumentLayout.TALK_STEP_DP * density)
        measureExactly(armSwitch, frames.armSwitch.width, frames.armSwitch.height)
        measureExactly(lamps, frames.lampBank.width, frames.lampBank.height)
        measureExactly(lcd, frames.lcdWindow.width, frames.lcdWindow.height)
    }

    private fun measureExactly(child: View, width: Float, height: Float) {
        child.measure(
            MeasureSpec.makeMeasureSpec(width.toInt(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height.toInt(), MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        place(meter, frames.meterHousing)
        place(talkKey, frames.talkKey, extraHeight = VoiceInstrumentLayout.TALK_STEP_DP * density)
        place(armSwitch, frames.armSwitch)
        place(lamps, frames.lampBank)
        place(lcd, frames.lcdWindow)
    }

    private fun place(child: View, box: Box, extraHeight: Float = 0f) {
        child.layout(
            box.left.toInt(), box.top.toInt(),
            box.right.toInt(), (box.bottom + extraHeight).toInt(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val engrave = InstrumentTokens.ENGRAVE_OFFSET_DP * density

        val header = frames.header
        Engraver.drawEngraved(
            canvas, BRAND, header.left, header.top + header.height / 2f + brandDy,
            brandPaint, engrave,
        )
        Engraver.drawEngraved(
            canvas, MODEL, header.right, header.top + header.height / 2f + modelDy,
            modelPaint, engrave,
        )

        drawZoneLabel(canvas, "INPUT", frames.inputLabel, engrave)
        drawZoneLabel(canvas, "LEVEL", frames.levelLabel, engrave)
        drawZoneLabel(canvas, "OUTPUT", frames.outputLabel, engrave)

        Engraver.drawEngraved(
            canvas, TALK_CAPTION,
            frames.talkCaption.left + frames.talkCaption.width / 2f,
            frames.talkCaption.top + frames.talkCaption.height / 2f + captionDy,
            captionPaint, engrave,
        )

        drawReadout(canvas, engrave)

        val base = frames.baseplate
        val baseBaseline = base.top + base.height / 2f + baseDy
        Engraver.drawEngraved(canvas, BASE_LEFT, base.left, baseBaseline, basePaint, engrave)
        Engraver.drawEngraved(canvas, BASE_RIGHT, base.right, baseBaseline, baseRightPaint, engrave)
    }

    private fun drawZoneLabel(canvas: Canvas, text: String, box: Box, engrave: Float) {
        Engraver.drawEngraved(
            canvas, text, box.left, box.top + box.height / 2f + zoneDy,
            zonePaint, engrave,
        )
    }

    /** `PEAK <b>0.00</b>   <state tag>   RMS <b>0.00</b>` -- the reference's own readout row,
     *  with the numbers in amber (`.meter-readout b`) and the tag between them. Monospace is
     *  already tabular, which is the reference's `font-variant-numeric: tabular-nums` rule for
     *  any readout that changes live: the digits must not shuffle sideways as they change. */
    private fun drawReadout(canvas: Canvas, engrave: Float) {
        val row = frames.meterReadout
        val baseline = row.top + row.height / 2f + readoutDy
        Engraver.drawEngraved(canvas, PEAK_CAP, row.left, baseline, readoutPaint, engrave)
        readoutValuePaint.color = InstrumentTokens.AMBER
        canvas.drawText(peakText, row.left + readoutPaint.measureText(PEAK_CAP), baseline, readoutValuePaint)

        val rmsWidth = readoutPaint.measureText(RMS_CAP) + readoutValuePaint.measureText(rmsText)
        Engraver.drawEngraved(canvas, RMS_CAP, row.right - rmsWidth, baseline, readoutPaint, engrave)
        canvas.drawText(rmsText, row.right - readoutValuePaint.measureText(rmsText), baseline, readoutValuePaint)

        tagPaint.color =
            if (VoiceLamps.tagIsFault(state)) InstrumentTokens.AMBER_DEEP else InstrumentTokens.AMBER
        canvas.drawText(
            VoiceLamps.stateTag(state, stateReason, wake, wakePhrase, remote),
            row.left + row.width / 2f,
            row.top + row.height / 2f + tagDy,
            tagPaint,
        )
    }

    private companion object {
        const val BRAND = "PATCHBAY"
        const val MODEL = "VOICE INSTRUMENT"
        const val TALK_CAPTION = "HOLD TO TALK"
        const val PEAK_CAP = "PEAK "
        const val RMS_CAP = "RMS "
        const val ZERO_READOUT = "0.00"

        /** The honesty copy, engraved on the baseplate where a real unit prints what it is. ARM
         *  latches only while this surface is in the foreground; there is no background mic
         *  because there is no foreground service to hold one. The panel says so rather than
         *  leaving the switch to imply otherwise. */
        const val BASE_LEFT = "ARM LATCHES WHILE THIS SCREEN IS SHOWN"
        const val BASE_RIGHT = "FOREGROUND ONLY, NO BACKGROUND MIC"

        const val BRAND_SIZE_DP = 11f

        /** `.zone-label { font-size: 10px; letter-spacing: 0.14em }`. */
        const val ZONE_SIZE_DP = 10f

        /** `.meter-readout { font-size: 10px; letter-spacing: 0.1em }`. */
        const val READOUT_SIZE_DP = 10f
        const val READOUT_TRACKING_EM = 0.1f

        /** `.state-tag { font-size: 9px; letter-spacing: 0.2em }`. */
        const val TAG_SIZE_DP = 9f
        const val TAG_TRACKING_EM = 0.2f

        /** `.baseplate .nom { font-size: 8px; letter-spacing: 0.18em }`. */
        /** `#pttCaption { font-size: 8.5px }` -- smaller than the readout so the caption sits
         *  UNDER the key rather than competing with the TALK engraved on it. At 10dp the copy
         *  overran the key's own width. */
        const val CAPTION_SIZE_DP = 8.5f

        const val BASE_SIZE_DP = 8f
        const val BASE_TRACKING_EM = 0.18f
    }
}
