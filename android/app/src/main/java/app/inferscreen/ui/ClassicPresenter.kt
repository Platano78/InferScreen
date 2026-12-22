package app.inferscreen.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import app.inferscreen.R
import app.inferscreen.model.AgeAnchor
import app.inferscreen.net.FetchResult

/** The original four-column dashboard, carried forward as the first [Presenter] -- design doc:
 *  "Classic exists by request... a faithful reproduction of the surface this redesign
 *  replaced, equal columns and all, because that IS its identity." A thin adapter: inflates the
 *  unchanged `layout_dashboard` and hands it to [DashboardRenderer], which does the real work.
 *  This is the refactor that cuts DashboardRenderer's old per-context colour-resource reads
 *  in favour of the injected [PanelTheme]. */
class ClassicPresenter : Presenter {
    private var renderer: DashboardRenderer? = null
    private var mountedRoot: View? = null

    override fun mount(container: ViewGroup, theme: PanelTheme) {
        val root = LayoutInflater.from(container.context)
            .inflate(R.layout.layout_dashboard, container, false)
        container.addView(root)
        mountedRoot = root
        renderer = DashboardRenderer(root, theme)
    }

    override fun render(result: FetchResult, anchor: AgeAnchor, forcedIntensity: Double?) {
        renderer?.render(result, anchor, forcedIntensity)
    }

    override fun applyTheme(theme: PanelTheme) {
        renderer?.applyTheme(theme)
    }

    override fun unmount() {
        mountedRoot?.let { (it.parent as? ViewGroup)?.removeView(it) }
        mountedRoot = null
        renderer = null
    }
}
