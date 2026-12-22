package app.inferscreen.ui

import app.inferscreen.owner.DetailLevel

/** What a rooftop sign says about its host. Mirrors [TowerOverlay]: down beats stale beats unknown. */
enum class SignStatus { NORMAL, UNKNOWN, STALE, DOWN }

/** How one sign looks. Pure data (ARGB ints, no Android types) so the mapping is unit-testable.
 *  [dead] = the neon is out: the board is dark, [text] is the dim name colour and the word DOWN is
 *  drawn in [SignStyles.DOWN_WORD] after it. [glow] = a soft halo behind the text (night only). */
data class SignStyle(
    val board: Int,
    val outline: Int,
    val text: Int,
    val glow: Boolean,
    val dead: Boolean,
)

object SignStyles {
    const val STRUT = 0xFF1E1A16.toInt()
    const val DOWN_WORD = 0xFFC8281E.toInt() // rgb(200,40,30)

    private val DAY = SignStyle(
        board = 0xF05C4A3A.toInt(),    // rgb(92,74,58) at ~94%
        outline = 0xFF322820.toInt(),  // rgb(50,40,32)
        text = 0xFFE8DCC4.toInt(),     // rgb(232,220,196)
        glow = false, dead = false,
    )
    private val NIGHT = SignStyle(
        board = 0xE6141210.toInt(),    // rgb(20,18,16) at ~90%
        outline = 0xFF3C3228.toInt(),  // rgb(60,50,40)
        text = 0xFFFFAA3C.toInt(),     // warm neon rgb(255,170,60)
        glow = true, dead = false,
    )
    private val DEAD = NIGHT.copy(text = 0xFF7A6C5C.toInt(), glow = false, dead = true)

    /** Stale text is drawn at about 55%. */
    const val STALE_TEXT_ALPHA = 140

    /** Dusk is day: the neon comes on only when the night clips play. */
    fun isNight(tod: Tod): Boolean = tod == Tod.NIGHT

    fun of(status: SignStatus, night: Boolean): SignStyle = when (status) {
        SignStatus.DOWN -> DEAD
        SignStatus.STALE -> (if (night) NIGHT else DAY).copy(glow = false, text = withAlpha((if (night) NIGHT else DAY).text, STALE_TEXT_ALPHA))
        SignStatus.NORMAL, SignStatus.UNKNOWN -> if (night) NIGHT else DAY
    }

    fun statusOf(o: TowerOverlay): SignStatus = when {
        o.down -> SignStatus.DOWN
        o.stale -> SignStatus.STALE
        o.lit == null -> SignStatus.UNKNOWN
        else -> SignStatus.NORMAL
    }

    /** The words on the board. A down sign shows the name here and the red DOWN word separately. */
    fun label(name: String, status: SignStatus): String = when (status) {
        SignStatus.UNKNOWN -> "$name ?"
        SignStatus.STALE -> "$name STALE"
        SignStatus.NORMAL, SignStatus.DOWN -> name
    }

    /** Is the board drawn in its quiet AMBIENT look (dimmer plate and ink, no glow)? The name is on the board at
     *  EVERY level, so this changes only how it looks, never whether it reads (owner ruling 2026-10-06: an empty
     *  plate hides nothing about the sign being there). A DOWN sign keeps its full look: the one alarm is never muted. */
    fun quiet(detail: DetailLevel, status: SignStatus): Boolean =
        detail == DetailLevel.AMBIENT && status != SignStatus.DOWN

    /** AMBIENT ink: the colour the status text would have had, at [AMBIENT_INTENSITY] so the name reads as
     *  ambient, not as a new reading. Stale keeps its dimmer text alpha. */
    fun ambientTint(status: SignStatus, night: Boolean): Int {
        val t = of(status, night).text
        return withAlpha(t, Math.round(((t ushr 24) and 0xFF) * AMBIENT_INTENSITY))
    }

    /** AMBIENT plate fill: at night the board as is; by day the board tinted
     *  toward the status colour (muted). */
    fun ambientBoard(status: SignStatus, night: Boolean): Int {
        val st = of(status, night)
        if (night) return st.board
        val k = AMBIENT_DAY_TINT * ((st.text ushr 24) and 0xFF) / 255f
        fun ch(shift: Int): Int {
            val b = (st.board ushr shift) and 0xFF
            val t = (st.text ushr shift) and 0xFF
            return Math.round(b + (t - b) * k)
        }
        return (st.board and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    const val AMBIENT_INTENSITY = 0.65f
    const val AMBIENT_DAY_TINT = 0.35f

    private fun withAlpha(argb: Int, a: Int) = (argb and 0x00FFFFFF) or (a shl 24)
}

/** Everything a rendered sign bitmap depends on. The view re-renders a tower's sign only when this
 *  differs from the key it rendered last ([of] is pure). [scaleMilli] is the panel scale x 1000,
 *  [maxW] the widest board allowed in device px. */
data class SignKey(
    val name: String,
    val status: SignStatus,
    val night: Boolean,
    val scaleMilli: Int,
    val maxW: Int,
    /** The level the sprite is drawn for: part of the key so a FULL and an AMBIENT sprite never collide. */
    val detail: DetailLevel = DetailLevel.FULL,
) {
    companion object {
        fun of(o: TowerOverlay, tod: Tod, scale: Float, maxW: Float, detail: DetailLevel = DetailLevel.FULL) =
            SignKey(o.name, SignStyles.statusOf(o), SignStyles.isNight(tod), (scale * 1000f).toInt(), maxW.toInt(), detail)
    }
}
