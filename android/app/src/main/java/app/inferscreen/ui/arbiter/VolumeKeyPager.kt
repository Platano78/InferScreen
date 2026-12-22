package app.inferscreen.ui.arbiter

/** Wall-panel volume keys as a page flip. Pure: the activity supplies the facts, this answers
 *  which page to land on, or null meaning "not ours, let Android handle it as volume". */
object VolumeKeyPager {
    const val KEYCODE_VOLUME_UP = 24   // android.view.KeyEvent.KEYCODE_VOLUME_UP
    const val KEYCODE_VOLUME_DOWN = 25 // android.view.KeyEvent.KEYCODE_VOLUME_DOWN

    fun volumeKeyTarget(
        keyCode: Int,
        current: Surface,
        order: List<Surface>,
        dashboardShowing: Boolean,
        askShowing: Boolean,
    ): Surface? {
        if (keyCode != KEYCODE_VOLUME_UP && keyCode != KEYCODE_VOLUME_DOWN) return null
        if (!dashboardShowing || askShowing) return null
        val i = order.indexOf(current)
        if (i < 0 || order.size < 2) return null
        val delta = if (keyCode == KEYCODE_VOLUME_UP) 1 else -1
        return order[(i + delta + order.size) % order.size]
    }

    /** Key repeat while held must not flip repeatedly. */
    fun actsOnDown(repeatCount: Int): Boolean = repeatCount == 0

    enum class Down { NONE, ACT, SWALLOW }

    /** Remembers which key codes this activity consumed on key-down, so each key-up is consumed
     *  exactly when its own down was. A set (not one slot) because UP and DOWN can overlap. */
    class KeyPairing {
        private val consumed = HashSet<Int>()

        /** [owns] = [volumeKeyTarget] said this key is ours right now. */
        fun onDown(keyCode: Int, repeatCount: Int, owns: Boolean): Down {
            if (repeatCount > 0 && keyCode in consumed) return Down.SWALLOW
            consumed.remove(keyCode) // a fresh press: any older entry is stale
            if (owns && actsOnDown(repeatCount)) {
                consumed.add(keyCode)
                return Down.ACT
            }
            return Down.NONE
        }

        fun onUp(keyCode: Int): Boolean = consumed.remove(keyCode)

        fun clear() = consumed.clear()
    }
}
