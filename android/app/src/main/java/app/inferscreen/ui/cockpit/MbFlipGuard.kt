package app.inferscreen.ui.cockpit

import app.inferscreen.voice.PttState

/**
 * Owner ruling 2026-08-30: **refuse GPU-host actions while voice is live on this panel.**
 *
 * The hazard: `mb:8096` (`qwen-tts.service`) is the voice pipeline's TTS backend, and it shares
 * the SAME GPU that `mb.profile.*`/`mb.herald.*`/`mb.pcreate.*`/`mb.compose.*` load and unload
 * multi-GB models onto. The owner observed it directly -- flipping a leaf via InferScreen reset the
 * voice connection mid-conversation. There is no "safe leaf" to discriminate on: `~/profile.sh`
 * on the GPU host (lines 15-16, 36-38) explicitly does not manage `qwen-tts`, and its `stop_all`
 * sweep only covers ports 8080-8082 -- no leaf this surface can flip to or away from serves
 * :8096, so nothing here can tell "safe" from "unsafe" GPU state ahead of time. The only usable
 * discriminator left is whether voice is live on THIS panel right now.
 *
 * Router actions (`router.*`) are exempt -- they target the 5080, a different box entirely, and
 * must stay reachable while voice runs on the GPU host.
 */
object MbFlipGuard {

    /** ARM counts as live, not just an active turn. ARM is the server's wake gate, and while
     *  armed the mic stays open and streaming -- "asleep" keeps the mic open, it does not close
     *  it -- so a turn can begin at any instant with no further tap from the operator. Treating
     *  only [PttState.LISTENING]/etc as live would leave the gap between "armed and about to
     *  speak" and "the server noticed" wide open, which is exactly when a GPU-churning action
     *  could land. */
    fun isVoiceLive(state: PttState, armed: Boolean): Boolean {
        if (armed) return true
        return state == PttState.LISTENING ||
            state == PttState.SENDING_EOT ||
            state == PttState.WAITING ||
            state == PttState.SPEAKING
    }

    /** True for every action id that loads/unloads a model on the GPU host's shared GPU. Router
     *  ids (the 5080) are deliberately excluded -- see class doc. */
    fun churnsSharedGpu(actionId: String): Boolean =
        actionId.startsWith("mb.profile.") ||
            actionId.startsWith("mb.herald.") ||
            actionId.startsWith("mb.pcreate.") ||
            actionId.startsWith("mb.compose.")

    fun blocks(actionId: String, voiceLive: Boolean): Boolean =
        voiceLive && churnsSharedGpu(actionId)

    /** The word rendered on a blocked tile and the LEAVES banner. Short, ALL-CAPS, matching this
     *  surface's existing nomenclature register (RUNNING/STOPPED/CONFIRM?/SENT). */
    const val REFUSAL_REASON = "VOICE LIVE"
}
