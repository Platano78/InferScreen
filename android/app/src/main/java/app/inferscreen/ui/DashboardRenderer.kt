package app.inferscreen.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.AgeReading
import app.inferscreen.model.FleetDoc
import app.inferscreen.net.FetchResult

/** Renders one FetchResult into the dashboard view tree. Stateless per call (D4). Colour comes
 *  from the injected [PanelTheme], never a per-context colour-resource lookup -- [applyTheme]
 *  swaps it and recolours in place, without touching hostContainer's child views. */
class DashboardRenderer(private val root: View, initialTheme: PanelTheme) {
    private val inflater = LayoutInflater.from(root.context)
    private val connectionState = root.findViewById<TextView>(R.id.connectionState)
    private val docAge = root.findViewById<TextView>(R.id.docAge)
    private val warningsLine = root.findViewById<TextView>(R.id.warningsLine)
    private val hostContainer = root.findViewById<LinearLayout>(R.id.hostContainer)
    private val gauge = root.findViewById<IntensityGaugeView>(R.id.intensityGauge)

    private var theme = initialTheme
    // "have we ever rendered a real document" -- true for HostsView.Hosts and FleetEmpty alike.
    private var hasRenderedDocument = false
    // Remembered so applyTheme can recolour connectionState without a fresh render() call.
    private var connectionAlarm = false
    // Same reason, for the warnings line -- its colour is PER WARNING now, so a theme switch has
    // to rebuild the spans and cannot just repaint the TextView.
    private var lastWarnings: List<WarningSegment> = emptyList()

    init {
        root.setBackgroundColor(theme.ground)
        gauge.applyTheme(theme)
    }

    fun render(result: FetchResult, anchor: AgeAnchor, forcedIntensity: Double?) {
        when (result) {
            is FetchResult.Failure -> renderFailure(result.message)
            is FetchResult.Success -> renderDoc(result.doc, anchor, forcedIntensity)
        }
    }

    /** Recolours everything currently shown from [newTheme]. By construction this never calls
     *  addView/removeView on hostContainer -- [HostColumnBinder.recolor] only mutates already-
     *  bound children in place -- but that property is unverified by an instantiated-View test:
     *  this module has no Robolectric dependency, so it's checked by inspection, not a test. */
    fun applyTheme(newTheme: PanelTheme) {
        theme = newTheme
        root.setBackgroundColor(theme.ground)
        setConnectionColor()
        // Spans rebuilt, not blanket-repainted -- see FooterWarnings.setWarningText.
        warningsLine.setWarningText(lastWarnings, theme.silkDim, theme.oxideLit)
        (hostContainer.getChildAt(0) as? TextView)?.takeIf { it.tag == MESSAGE_TAG }
            ?.setTextColor(theme.silkDim)
        HostColumnBinder.recolor(hostContainer, theme)
        gauge.applyTheme(theme)
    }

    private fun setConnectionState(text: String, alarm: Boolean) {
        connectionState.text = text
        connectionAlarm = alarm
        setConnectionColor()
    }

    private fun setConnectionColor() {
        connectionState.setTextColor(if (connectionAlarm) theme.oxideLit else theme.silk)
    }

    private fun renderFailure(message: String) {
        setConnectionState(root.context.getString(R.string.relay_unreachable), alarm = true)
        docAge.text = message
        if (FailurePresenter.shouldShowNoDataYet(hasRenderedDocument)) showMessage(R.string.no_data_yet)
    }

    private fun renderDoc(doc: FleetDoc, anchor: AgeAnchor, forcedIntensity: Double?) {
        setConnectionState("CONNECTED", alarm = false)
        docAge.text = doc.relay?.let { relay ->
            when (val age = anchor.currentAgeS(relay.fetchAgeS)) {
                is AgeReading.Known -> "doc ${age.ageS.toInt()}s"
                AgeReading.Unknown -> "doc --"
                AgeReading.ClockUnsynced -> root.context.getString(R.string.clock_unsynced)
            }
        } ?: "doc --"

        // Two distinct failures, never collapsed (rule 4).
        if (doc.relay?.fetchOk == false) {
            setConnectionState(root.context.getString(R.string.relay_unreachable), alarm = true)
        } else if (doc.stale != null) {
            setConnectionState(root.context.getString(R.string.producer_stale), alarm = true)
        }

        gauge.update(forcedIntensity ?: doc.intensity, doc.tier)

        if (doc.warnings.isNotEmpty()) {
            warningsLine.visibility = View.VISIBLE
            lastWarnings = FooterWarnings.segments(doc.warnings, doc.hosts)
            warningsLine.setWarningText(lastWarnings, theme.silkDim, theme.oxideLit)
        } else {
            lastWarnings = emptyList()
            warningsLine.visibility = View.GONE
        }

        when (val view = HostsPresenter.of(doc.hosts)) {
            is HostsView.NoDataYet -> showMessage(R.string.no_data_yet)
            is HostsView.FleetEmpty -> {
                showMessage(R.string.fleet_empty)
                hasRenderedDocument = true
            }
            is HostsView.Hosts -> {
                hostContainer.removeAllViews()
                val staleThresholdS = staleThresholdS(doc.pollIntervalS)
                view.hosts.forEach { host -> hostContainer.addView(HostColumnBinder.bind(inflater, hostContainer, host, anchor, staleThresholdS, theme)) }
                hasRenderedDocument = true
            }
        }
    }

    private fun showMessage(textRes: Int) {
        hostContainer.removeAllViews()
        val tv = TextView(root.context).apply {
            text = root.context.getString(textRes)
            setTextColor(theme.silkDim)
            tag = MESSAGE_TAG
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        hostContainer.addView(tv)
    }

    private companion object {
        // Marks the "NO DATA YET"/"FLEET EMPTY" placeholder so applyTheme can recolour it.
        const val MESSAGE_TAG = "panel_message"
    }
}
