package app.inferscreen.voice

/** Fakes for [PushToTalkControllerTest] -- driving the state machine without a device. */

class FakeCapture(private val succeeds: Boolean = true) : PttCapture {
    var startCount = 0
    var stopCount = 0
    private var onFrame: ((ByteArray) -> Unit)? = null

    override fun start(onFrame: (ByteArray) -> Unit): Boolean {
        startCount++
        this.onFrame = onFrame
        return succeeds
    }

    override fun stop() {
        stopCount++
    }

    /** Simulates a captured block arriving from the (fake) mic. */
    fun emit(frame: ByteArray) = onFrame?.invoke(frame)
}

class FakePlayback : PttPlayback {
    val played = mutableListOf<ByteArray>()
    var stopCount = 0

    /** Audio written but not yet heard, as the real [PcmAudioPlayer] reports from the track's
     *  playback head. Settable so a test can stand the controller in the middle of a reply. */
    var queued: Long = 0L

    override fun queuedMs(): Long = queued

    override fun play(bytes: ByteArray) {
        played.add(bytes)
    }

    override fun stop() {
        stopCount++
    }
}

/** [autoOpen] false holds the socket in the "connecting" state so a test can exercise the arm
 *  that lands BEFORE the socket exists -- the ordinary case on a panel that keeps no socket at
 *  rest -- and then open it with [open]. */
class FakeTransport(private val autoOpen: Boolean = true) : PttTransport {
    val sent = mutableListOf<ByteArray>()
    val sentText = mutableListOf<String>()
    var connectCount = 0
    var closeCount = 0
    var listener: PttTransportListener? = null

    override fun connect(url: String, listener: PttTransportListener) {
        connectCount++
        this.listener = listener
        if (autoOpen) listener.onOpen()
    }

    /** The upgrade completed, later. */
    fun open() = listener?.onOpen()

    override fun sendBinary(bytes: ByteArray) {
        sent.add(bytes)
    }

    override fun sendText(text: String) {
        sentText.add(text)
    }

    override fun close() {
        closeCount++
    }
}

/** Records the pending delay/action instead of running a real timer -- lets a test fire it
 *  manually and assert on cancellation. Single-slot, matching [PttScheduler]'s contract. */
class FakeScheduler : PttScheduler {
    var pendingDelayMs: Long? = null
        private set
    var pendingAction: (() -> Unit)? = null
        private set
    var cancelCount = 0

    override fun postDelayed(delayMs: Long, action: () -> Unit) {
        pendingDelayMs = delayMs
        pendingAction = action
    }

    override fun cancel() {
        cancelCount++
        pendingDelayMs = null
        pendingAction = null
    }

    /** Fires whatever is currently pending (or does nothing if there's nothing pending) --
     *  simulating the timer elapsing, without clearing [pendingAction] first, so a stale
     *  reference captured before a later postDelayed/cancel can still be fired by the test. */
    fun fire() = pendingAction?.invoke()
}

class FakeUi : PttUi {
    var state: PttState? = null
    var reason: String? = null
    var wake: WakeState? = null
    var wakePhrase: String? = null
    val wakeStates = mutableListOf<WakeState>()
    var clearCount = 0
    var transcript: String? = null
    var assistantText: String? = null
    var remote: RemoteTurn? = null
    val remoteTurns = mutableListOf<RemoteTurn>()
    var historyUser: String? = null
    var historyAssistant: String? = null

    override fun onState(state: PttState, reason: String?) {
        this.state = state
        this.reason = reason
    }

    override fun onTranscript(text: String) {
        transcript = text
    }

    override fun onAssistantText(text: String) {
        assistantText = text
    }

    override fun clearExchange() {
        clearCount++
    }

    override fun onWake(state: WakeState, phrase: String?) {
        wake = state
        wakePhrase = phrase
        wakeStates.add(state)
    }

    override fun onRemoteTurn(remote: RemoteTurn) {
        this.remote = remote
        remoteTurns.add(remote)
    }

    override fun onHistoryReplay(user: String, assistant: String) {
        historyUser = user
        historyAssistant = assistant
    }
}
