package app.inferscreen.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import app.inferscreen.R
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.AgeReading
import app.inferscreen.model.FleetAux
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat

/** Binds one FleetHost into an inflated item_host_column -- and one FleetSeat/FleetAux into an
 *  inflated item_seat_tile. Kept out of MainActivity so the activity itself stays orchestration
 *  (lifecycle, polling, config) rather than a monolith. */
object HostColumnBinder {

    // Seat tone -> (border, body) on the injected PanelTheme -- replaces the old R.color.tone_*
    // resource lookups so a theme switch recolours these without touching resources.xml. Every
    // pair below reproduces its shipped tone_*_border/tone_*_body resource exactly on
    // ThemeKind.ORIGINAL (see OriginalThemeTest) -- STALE and UNREACHABLE/UNKNOWN previously
    // shared NEUTRAL's (edge, silkDim) pair, which lost the shipped app's three genuinely
    // distinct grey pairs; that gap is why mutedBody/inert/inertBody exist as their own
    // PanelTheme tokens now (see the class doc there) rather than reusing well/wellLip, which
    // are near-black by design on Bantam/Blueprint and would make this text illegible there.
    //   NORMAL      (brass, silk)
    //   LOADING     (warm, signal)
    //   STALE       (edge, mutedBody)
    //   NEUTRAL     (edge, silkDim)
    //   UNREACHABLE (inert, inertBody)
    //   UNKNOWN     (inert, inertBody)      -- identical to UNREACHABLE, as it was in colors.xml
    // Per-seat UNREACHABLE/UNKNOWN were never themed as an alarm colour in the shipped app --
    // only the doc-level relay/producer faults in DashboardRenderer use oxide/oxideLit -- and
    // that split is preserved here.
    // internal, not private: SeatPresenterTest-style pure test coverage for the mapping that
    // makes recolor() a no-rebuild operation -- see HostColumnBinderToneColorsTest.
    internal fun toneColors(theme: PanelTheme, tone: SeatTone): Pair<Int, Int> = when (tone) {
        SeatTone.NORMAL -> theme.brass to theme.silk
        SeatTone.STALE -> theme.edge to theme.mutedBody
        SeatTone.LOADING -> theme.warm to theme.signal
        SeatTone.NEUTRAL -> theme.edge to theme.silkDim
        SeatTone.UNREACHABLE -> theme.inert to theme.inertBody
        SeatTone.UNKNOWN -> theme.inert to theme.inertBody
    }

    private fun bindSeat(inflater: LayoutInflater, parent: ViewGroup, seat: FleetSeat, anchor: AgeAnchor, staleThresholdS: Double, theme: PanelTheme): View {
        val v = inflater.inflate(R.layout.item_seat_tile, parent, false)
        val tone = SeatPresenter.tone(seat, anchor, staleThresholdS)
        val (borderColor, bodyColor) = toneColors(theme, tone)
        v.tag = tone // read back by recolor() on a theme switch, without rebinding the tile
        val border = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(3, borderColor)
            cornerRadius = 6f
        }
        v.background = border
        v.findViewById<TextView>(R.id.seatLabel).text = "${seat.label.uppercase()} · ${seat.port ?: "?"}"
        val body = v.findViewById<TextView>(R.id.seatBody)
        body.text = if (SeatPresenter.busyUnknown(seat)) "${SeatPresenter.bodyText(seat)} ?" else SeatPresenter.bodyText(seat)
        body.setTextColor(bodyColor)
        // Shrink-to-fit rather than clip (R3b) -- the tile is only ~185dp wide at 4 columns, and
        // a 12-char occupant name (the producer's own short_display bound) must fit without
        // losing the ellipsis a too-narrow hard-clip would eat.
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            body, 9, 13, 1, TypedValue.COMPLEX_UNIT_SP
        )
        val channeling = v.findViewById<TextView>(R.id.seatChanneling)
        val channelText = SeatPresenter.channelingText(seat, anchor, staleThresholdS)
        if (channelText != null) {
            channeling.visibility = View.VISIBLE
            channeling.text = channelText
        } else {
            channeling.visibility = View.GONE
        }
        return v
    }

    private fun bindAux(inflater: LayoutInflater, parent: ViewGroup, aux: FleetAux, anchor: AgeAnchor, staleThresholdS: Double, theme: PanelTheme): View {
        val v = inflater.inflate(R.layout.item_aux_tile, parent, false)
        val tone = SeatPresenter.auxTone(aux, anchor, staleThresholdS)
        val (borderColor, bodyColor) = toneColors(theme, tone)
        v.tag = tone
        v.background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(3, borderColor)
            cornerRadius = 6f
        }
        v.findViewById<TextView>(R.id.auxLabel).text = aux.label.uppercase()
        val body = v.findViewById<TextView>(R.id.auxBody)
        body.text = aux.kind?.uppercase() ?: "--"
        body.setTextColor(bodyColor)
        return v
    }

    private fun thermalsLine(host: FleetHost, anchor: AgeAnchor, staleThresholdS: Double): String {
        val t = host.thermals ?: return "THERMALS --"
        if (!t.available) return "THERMALS N/A"
        val stale = (anchor.currentAgeS(t.ageS) as? AgeReading.Known)?.ageS?.let { it > staleThresholdS } ?: false
        val cpu = t.cpuTctlC?.let { "CPU ${it.toInt()}C" } ?: "CPU --"
        val gpu = t.gpuEdgeC?.let { "GPU ${it.toInt()}C" } ?: "GPU --"
        val suffix = if (stale) " (STALE)" else ""
        return "$cpu · $gpu · ${t.status}$suffix"
    }

    /** Populates one host column. `row1`/`row2` split seats across two rows so a host with
     *  four or more seats (e.g. worker/senior/worker2/worker3) still fits at 960x480. */
    fun bind(inflater: LayoutInflater, parent: ViewGroup, host: FleetHost, anchor: AgeAnchor, staleThresholdS: Double, theme: PanelTheme): View {
        val v = inflater.inflate(R.layout.item_host_column, parent, false)
        v.findViewById<TextView>(R.id.hostLabel).text = host.label.uppercase()
        val ageBadge = v.findViewById<TextView>(R.id.hostAgeBadge)
        ageBadge.text = when (val age = anchor.currentAgeS(host.ageS)) {
            is AgeReading.Known -> "${age.ageS.toInt()}s"
            AgeReading.Unknown -> "--"
            AgeReading.ClockUnsynced -> "CLOCK UNSYNCED"
        }
        val leafName = v.findViewById<TextView>(R.id.hostLeafName)
        val leafBasis = v.findViewById<TextView>(R.id.hostLeafBasis)
        if (!host.reachable) {
            leafName.visibility = View.VISIBLE
            leafName.text = host.error ?: "UNREACHABLE"
            leafBasis.visibility = View.GONE
        } else if (host.leaf == null) {
            // No leaf object at all -- not the same as an inference that failed (R2). Claim
            // nothing: both lines GONE rather than a dangling "UNKNOWN •".
            leafName.visibility = View.GONE
            leafBasis.visibility = View.GONE
        } else {
            leafName.visibility = View.VISIBLE
            leafName.text = host.leaf.name.uppercase()
            val basis = host.leaf.inferredFrom
            if (basis.isNullOrBlank()) {
                leafBasis.visibility = View.GONE
            } else {
                leafBasis.visibility = View.VISIBLE
                leafBasis.text = basis
            }
        }
        val row1 = v.findViewById<LinearLayout>(R.id.hostSeatRow1)
        val row2 = v.findViewById<LinearLayout>(R.id.hostSeatRow2)
        host.seats.forEachIndexed { i, seat ->
            val target = if (i % 2 == 0) row1 else row2
            target.addView(bindSeat(inflater, target, seat, anchor, staleThresholdS, theme))
        }
        val auxRow1 = v.findViewById<LinearLayout>(R.id.hostAuxRow)
        val auxRow2 = v.findViewById<LinearLayout>(R.id.hostAuxRow2)
        if (host.aux.isEmpty()) {
            auxRow1.visibility = View.GONE
            auxRow2.visibility = View.GONE
        } else {
            auxRow1.visibility = View.VISIBLE
            host.aux.forEachIndexed { i, aux ->
                val target = if (i < 3) auxRow1 else auxRow2
                target.addView(bindAux(inflater, target, aux, anchor, staleThresholdS, theme))
            }
            auxRow2.visibility = if (host.aux.size > 3) View.VISIBLE else View.GONE
        }
        v.findViewById<TextView>(R.id.hostThermals).text = thermalsLine(host, anchor, staleThresholdS)
        return v
    }

    /** Recolours every already-bound seat/aux tile under [hostContainer] from [theme]. By
     *  construction this never calls addView/removeView/inflate -- it only reads back the
     *  SeatTone each tile was tagged with at bind() time and mutates that tile's existing
     *  GradientDrawable/TextView -- but see DashboardRenderer.applyTheme's note: unverified by
     *  an instantiated-View test, checked by inspection only. */
    fun recolor(hostContainer: LinearLayout, theme: PanelTheme) {
        for (i in 0 until hostContainer.childCount) {
            val hostRoot = hostContainer.getChildAt(i) as? ViewGroup ?: continue
            recolorRow(hostRoot.findViewById(R.id.hostSeatRow1), theme)
            recolorRow(hostRoot.findViewById(R.id.hostSeatRow2), theme)
            recolorRow(hostRoot.findViewById(R.id.hostAuxRow), theme)
            recolorRow(hostRoot.findViewById(R.id.hostAuxRow2), theme)
        }
    }

    private fun recolorRow(row: LinearLayout?, theme: PanelTheme) {
        row ?: return
        for (i in 0 until row.childCount) {
            val tile = row.getChildAt(i)
            val tone = tile.tag as? SeatTone ?: continue
            val (borderColor, bodyColor) = toneColors(theme, tone)
            (tile.background as? GradientDrawable)?.setStroke(3, borderColor)
            tile.findViewById<TextView>(R.id.seatBody)?.setTextColor(bodyColor)
            tile.findViewById<TextView>(R.id.auxBody)?.setTextColor(bodyColor)
        }
    }
}
