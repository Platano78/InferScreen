package app.inferscreen.ui

import androidx.annotation.ColorInt

/** Which shipped [PanelTheme] is selected -- persisted by ConfigStore, resolved to a real
 *  [PanelTheme] via [PanelTheme.forKind]. ORIGINAL is the default: it reproduces the app's
 *  shipped `colors.xml` palette exactly, so Classic-in-ORIGINAL reads as the original app, not
 *  a recolour of it -- Bantam/Blueprint/Daylight are the recolours. */
enum class ThemeKind { ORIGINAL, BANTAM, BLUEPRINT, DAYLIGHT }

/** Resolved colour tokens for one wall-panel theme -- a plain Kotlin data class of [ColorInt]
 *  ints, not an XML theme, so a presenter can be recoloured at runtime (`applyTheme`) without
 *  recreating the Activity: switching themes on a wall panel must not blink.
 *
 *  Token names mirror the mockup's CSS custom properties on `.panel`
 *  (the unpublished panel mockup) so the two artifacts stay legible against each other;
 *  values below are copied verbatim from that CSS so the app and the mockup agree. Three tokens
 *  don't come from the mockup -- [mutedBody]/[inert]/[inertBody], added for the reason below.
 *
 *  Semantic colour is NOT themeable in the sense that a semantic ROLE must never borrow a
 *  PHYSICAL token whose per-theme values were chosen for something else -- that miscategorisation
 *  is what breaks the moment a theme moves the physical token for its own reasons:
 *   - [oxide]/[oxideLit] mean *alarm* and stay in the warm-red family in every theme (Blueprint's
 *     oxide is #A33B2C, deliberately NOT cyan) -- the mockup's first Blueprint pass themed the
 *     down-colour into the cyan accent family and a dead host stopped looking alarming.
 *   - [mutedBody] (a STALE seat's body text) and [inert]/[inertBody] (an UNREACHABLE/UNKNOWN
 *     seat's border/body) are seat-tone semantics, not the [well]/[wellLip] "inside of an unlit
 *     jack" physical tokens they were briefly implemented with -- that borrowing was caught and
 *     reverted (well/wellLip are near-black by design on Bantam/Blueprint, which made
 *     UNREACHABLE body text illegible there).
 *
 *  [mutedBody] and [inertBody] each carry TWO constraints, and enforcing only one silently breaks
 *  the other -- the same failure shape as the fidelity-vs-legibility trap above, one level down:
 *   1. Legible as text on its own theme's ground (WCAG contrast >= 3.0:1 -- ORIGINAL's own
 *      shipped floor, so no theme is held stricter than the app it recolours).
 *   2. Distinguishable from EACH OTHER (CIE76 dE >= 6.0), so a STALE tile and an UNREACHABLE
 *      tile don't converge on the same colour. A first pass gated (1) alone and both tokens
 *      landed at nearly the same ratio on three of the four themes (dE as low as 2.1 --
 *      indistinguishable to a human) -- caught by measuring perceptual distance, not by eye.
 *  Both gates live in PanelThemeContrastTest. */
data class PanelTheme(
    @ColorInt val ground: Int,
    @ColorInt val panel: Int,
    @ColorInt val rail: Int,
    @ColorInt val edge: Int,
    @ColorInt val brass: Int,
    @ColorInt val signal: Int,
    @ColorInt val silk: Int,
    @ColorInt val silkDim: Int,
    @ColorInt val oxide: Int,
    @ColorInt val oxideLit: Int,
    /** Semantic, like oxide: the STALE seat body. Constrained not to a hue but to TWO floors --
     *  readable against its own theme's [ground] (contrast) AND perceptually distinct from
     *  [inertBody] (CIE76 dE) -- see the class doc. Do not point this at a physical token
     *  (well/wellLip mean the inside of a jack hole, and are near-black on Bantam/Blueprint). */
    @ColorInt val mutedBody: Int,
    /** Semantic: UNREACHABLE/UNKNOWN tile border -- quieter than [edge]. */
    @ColorInt val inert: Int,
    /** Semantic: UNREACHABLE/UNKNOWN body text. Same two-floor constraint as [mutedBody]. */
    @ColorInt val inertBody: Int,
    @ColorInt val cool: Int,
    @ColorInt val warm: Int,
    @ColorInt val hot: Int,
    @ColorInt val well: Int,
    @ColorInt val wellLip: Int,
    @ColorInt val plugDeep: Int,
    @ColorInt val sheen: Int,
) {
    companion object {
        /** Reproduces the app's shipped `colors.xml` palette -- the default theme, so Classic
         *  reads as the original app rather than a recolour of it. Fields with a direct
         *  `colors.xml` source are named in the comment beside them (and locked by
         *  OriginalThemeTest); fields with no original counterpart, or not currently read by
         *  Classic, are filler and say so below. With mutedBody/inert/inertBody added, all six
         *  seat-tone pairs (NORMAL, LOADING, STALE, NEUTRAL, UNREACHABLE, UNKNOWN) now
         *  byte-reproduce the shipped `tone_*` resources exactly -- see OriginalThemeTest.
         *
         *  Measured (WCAG, small-text AA floor 4.5:1): mutedBody #6B7280 on #0B0E12 is 4.00:1,
         *  inertBody #5A5F68 on #0B0E12 is 3.01:1 -- both AA-large only, NOT AA-small. This is a
         *  finding about the shipped app, not a defect introduced here: the original never met
         *  AA-small for these two tones, and byte-fidelity to it means inheriting that. Bantam,
         *  Blueprint and Daylight are held to this same >=3:1 contrast floor deliberately (see
         *  their own comments), so the recolours don't read as *more* readable than the thing
         *  they recolour. ORIGINAL also happens to be the model for the OTHER gate these three
         *  tokens carry: dE(mutedBody, inertBody) here is 8.2 (clearly two different colours) --
         *  the recolours are held to a stricter dE >= 6.0 floor, but ORIGINAL clears it on its
         *  own without having been designed for it. See PanelThemeContrastTest for both gates. */
        val ORIGINAL = PanelTheme(
            oxide = 0xFF7F2D2D.toInt(), // no colors.xml counterpart -- unused by Classic today
            oxideLit = 0xFFF87171.toInt(), // warn_hot / clock_unsynced
            mutedBody = 0xFF6B7280.toInt(), // tone_stale_body -- 4.00:1 on ground
            inert = 0xFF262A30.toInt(), // tone_unreachable_border / tone_unknown_border
            inertBody = 0xFF5A5F68.toInt(), // tone_unreachable_body / tone_unknown_body -- 3.01:1 on ground, this theme's floor
            ground = 0xFF0B0E12.toInt(), panel = 0xFF0B0E12.toInt(), rail = 0xFF0B0E12.toInt(), // bg (flat, no distinct surfaces in the original)
            edge = 0xFF3A3F47.toInt(), // tone_stale_border / tone_neutral_border (also the gauge track/pip-off -- the old gauge track was a translucent white, #33FFFFFF, which this doesn't reproduce byte-exact)
            brass = 0xFF34D399.toInt(), // tone_normal_border -- the emerald "serving" accent
            signal = 0xFFFCD34D.toInt(), // tone_loading_body (also the gauge's lit-pip colour -- old hardcoded pip colour was the very close but not identical #FFB74D)
            silk = 0xFFF5F5F5.toInt(), // fg_primary
            silkDim = 0xFF8A8F98.toInt(), // fg_dim -- NEUTRAL's body (tone_neutral_body)
            cool = 0xFF60A5FA.toInt(), // warn_info (also the gauge fill -- old hardcoded fill was the close but not identical #4FC3F7)
            warm = 0xFFFBBF24.toInt(), // tone_loading_border
            hot = 0xFFF87171.toInt(), // warn_hot -- unused by Classic today (see oxideLit)
            // No colors.xml counterpart -- pure "inside of an unlit jack" filler for a future
            // presenter, deliberately NOT reused for UNREACHABLE/UNKNOWN text any more (see the
            // class doc); restored to a plausible dark-well value independent of inert/inertBody.
            well = 0xFF0B0E12.toInt(), wellLip = 0xFF05070A.toInt(),
            plugDeep = 0xFF14532D.toInt(), sheen = 0xFF0B0E12.toInt(), // no colors.xml counterpart
        )

        /** Brass on black. Values from the mockup's `.panel` base block (ground through
         *  well/wellLip/plugDeep/sheen). mutedBody/inert/inertBody are new -- see the class doc's
         *  semantic-colour rule -- and are gated on TWO constraints, not one: readable against
         *  this theme's ground (WCAG contrast >= 3.0:1, ORIGINAL's own floor) AND distinguishable
         *  from EACH OTHER (CIE76 dE >= 6.0), so a STALE seat and an UNREACHABLE seat don't read
         *  as the same colour. An earlier pass gated contrast alone and both tokens converged to
         *  the same optimum (dE 2.1 -- indistinguishable); ORIGINAL itself avoids that because its
         *  own mutedBody sits comfortably above the floor (4.00:1) while inertBody sits AT it
         *  (3.01:1) -- the gap between them is what buys the separation, so these values copy
         *  that strategy rather than pushing both to the same ratio. Measured: mutedBody #8A8172
         *  is 5.18:1, inertBody #625C51 is 3.00:1, dE(mutedBody, inertBody) is 15.2 -- see
         *  PanelThemeContrastTest for both gates. Alarm tokens (oxide/oxideLit) listed first in
         *  every constant below so they read together across themes. */
        val BANTAM = PanelTheme(
            oxide = 0xFF8C3A2E.toInt(), oxideLit = 0xFFD9603F.toInt(),
            mutedBody = 0xFF8A8172.toInt(), inert = 0xFF2A241B.toInt(), inertBody = 0xFF625C51.toInt(), // 5.18:1 / 3.00:1 on ground, dE 15.2
            ground = 0xFF0A0908.toInt(), panel = 0xFF17140F.toInt(), rail = 0xFF241F18.toInt(),
            edge = 0xFF332C22.toInt(), brass = 0xFFC79A3F.toInt(), signal = 0xFFF2C14E.toInt(),
            silk = 0xFFD9D2C4.toInt(), silkDim = 0xFF7E766A.toInt(),
            cool = 0xFF4E7F86.toInt(), warm = 0xFFC79A3F.toInt(), hot = 0xFFD9603F.toInt(),
            well = 0xFF0C0906.toInt(), wellLip = 0xFF000000.toInt(),
            plugDeep = 0xFF4A3410.toInt(), sheen = 0xFF16120D.toInt(),
        )

        /** Cyan-on-navy accent -- oxide/oxideLit below stay in the warm-red family, NOT themed
         *  into the cyan accent, so a dead host keeps reading as alarm regardless of theme.
         *  mutedBody/inert/inertBody follow the same two-constraint (contrast floor + dE
         *  separation) reasoning as Bantam, against this theme's ground (#071018). An earlier
         *  pass gated contrast alone here too and both tokens converged (dE 2.1). Measured:
         *  mutedBody #6389A6 is 5.16:1, inertBody #446376 is 3.00:1, dE(mutedBody, inertBody) is
         *  15.9. */
        val BLUEPRINT = PanelTheme(
            oxide = 0xFFA33B2C.toInt(), oxideLit = 0xFFFF7A5C.toInt(),
            mutedBody = 0xFF6389A6.toInt(), inert = 0xFF102838.toInt(), inertBody = 0xFF446376.toInt(), // 5.16:1 / 3.00:1 on ground, dE 15.9
            ground = 0xFF071018.toInt(), panel = 0xFF0C1A26.toInt(), rail = 0xFF0F2433.toInt(),
            edge = 0xFF17384B.toInt(), brass = 0xFF4FD2E8.toInt(), signal = 0xFF9BF0FF.toInt(),
            silk = 0xFFCFE8F2.toInt(), silkDim = 0xFF5F8497.toInt(),
            cool = 0xFF3E8FA6.toInt(), warm = 0xFF4FD2E8.toInt(), hot = 0xFF9BF0FF.toInt(),
            well = 0xFF05101A.toInt(), wellLip = 0xFF01070C.toInt(),
            plugDeep = 0xFF12414F.toInt(), sheen = 0xFF0A1A26.toInt(),
        )

        /** Ink on warm paper -- exists to prove the contract survives inversion. Two corrections
         *  landed here across review, both worth keeping in the record: (1) an early pass
         *  reasoned "quieter means lighter, closer to the paper colour" by naive analogy with the
         *  dark themes fading toward their ground -- backwards on a light ground, where
         *  lightening text *reduces* contrast (measured #928B7F/#B1AA9E at 2.61:1/1.78:1,
         *  #B1AA9E effectively invisible). (2) The contrast-only fix that followed pushed both
         *  tokens to a similar high ratio (~4.6:1 each) and lost separation between them (dE
         *  2.4 -- barely distinguishable), the same one-constraint trap as Bantam/Blueprint.
         *  Corrected on both axes: mutedBody #625B4E is 5.20:1, inertBody #8A8067 is 3.03:1,
         *  dE(mutedBody, inertBody) is 16.2. Note the direction INSIDE this pair inverts versus
         *  the dark themes -- inertBody is the LIGHTER of the two here, not the darker, because
         *  "quieter" on a light ground still means closer to the paper, it just can't be pushed
         *  so close that contrast collapses (that was mistake (1)'s instinct, correct in
         *  direction, wrong in how far). */
        val DAYLIGHT = PanelTheme(
            oxide = 0xFF9B3B24.toInt(), oxideLit = 0xFFC24A2C.toInt(),
            mutedBody = 0xFF625B4E.toInt(), inert = 0xFFCFC5B2.toInt(), inertBody = 0xFF8A8067.toInt(), // 5.20:1 / 3.03:1 on ground, dE 16.2
            ground = 0xFFE7E2D6.toInt(), panel = 0xFFF3EFE6.toInt(), rail = 0xFFDAD3C4.toInt(),
            edge = 0xFFC3BAA8.toInt(), brass = 0xFF7A5A16.toInt(), signal = 0xFFA8791C.toInt(),
            silk = 0xFF221E18.toInt(), silkDim = 0xFF6E665A.toInt(),
            cool = 0xFF3D6E77.toInt(), warm = 0xFF8A6420.toInt(), hot = 0xFFB23A22.toInt(),
            well = 0xFFCFC6B3.toInt(), wellLip = 0xFFA99E88.toInt(),
            plugDeep = 0xFF6B5416.toInt(), sheen = 0xFFF1EDE3.toInt(),
        )

        fun forKind(kind: ThemeKind): PanelTheme = when (kind) {
            ThemeKind.ORIGINAL -> ORIGINAL
            ThemeKind.BANTAM -> BANTAM
            ThemeKind.BLUEPRINT -> BLUEPRINT
            ThemeKind.DAYLIGHT -> DAYLIGHT
        }
    }
}
