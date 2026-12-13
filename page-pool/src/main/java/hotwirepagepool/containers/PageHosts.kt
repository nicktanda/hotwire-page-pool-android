package hotwirepagepool.containers

import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import hotwirepagepool.R
import dev.hotwire.core.turbo.visit.VisitAction
import dev.hotwire.core.turbo.visit.VisitOptions
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.navigator.Navigator
import dev.hotwire.navigation.navigator.NavigatorConfiguration

/**
 * Finds each live page's container, navigator and WebView, and keeps the
 * address each slot's page was opened at.
 */
internal class PageHosts(
    private val activity: HotwireActivity,
    private val main: () -> NavigatorConfiguration
) {
    companion object {
        const val MAIN_NAVIGATOR = "main"
        private const val NAVIGATOR_PREFIX = "page-"

        val MAIN_HOST_ID = R.id.hotwire_page_pool_main

        val SLOT_HOST_IDS = listOf(
            R.id.hotwire_page_pool_slot_1,
            R.id.hotwire_page_pool_slot_2,
            R.id.hotwire_page_pool_slot_3,
            R.id.hotwire_page_pool_slot_4,
            R.id.hotwire_page_pool_slot_5
        )
    }

    val mainHostId = MAIN_HOST_ID

    val slotHostIds = SLOT_HOST_IDS
    val allHostIds = listOf(mainHostId) + slotHostIds

    private val startLocations = mutableMapOf<Int, String>()

    var mainStartOverride: String? = null

    val openHostIds: List<Int> get() = startLocations.keys.toList()

    /**
     * The navigator configuration for every container, whether or not it holds
     * a page. A fragment restored for a container the pool no longer tracks
     * would otherwise crash looking up its configuration.
     */
    fun configurations(): List<NavigatorConfiguration> {
        val main = mainConfiguration().let { config -> mainStartOverride?.let { config.copy(startLocation = it) } ?: config }
        val slots = slotHostIds.map { hostId -> configurationFor(hostId, startLocations[hostId] ?: main.startLocation) }
        return listOf(main) + slots
    }

    fun mainConfiguration(): NavigatorConfiguration = main()

    fun configurationFor(hostId: Int): NavigatorConfiguration? = when (hostId) {
        mainHostId -> mainConfiguration()
        else -> startLocations[hostId]?.let { configurationFor(hostId, it) }
    }

    fun open(hostId: Int, url: String) {
        startLocations[hostId] = url
    }

    /** Records that the page in [hostId] has gone. Returns false if the container held no page. */
    fun close(hostId: Int): Boolean = startLocations.remove(hostId) != null

    fun navigatorName(hostId: Int): String = if (hostId == mainHostId) MAIN_NAVIGATOR else NAVIGATOR_PREFIX + slotHostIds.indexOf(hostId)

    fun hostIdFor(navigatorName: String): Int? = allHostIds.firstOrNull { navigatorName(it) == navigatorName }

    fun navigatorFor(hostId: Int): Navigator? = activity.delegate.findNavigatorHost(hostId)?.navigator

    fun webViewFor(hostId: Int): WebView? = navigatorFor(hostId)?.session?.webView

    /** Loads [url] in [hostId] through Hotwire, replacing what it shows. With [reset], the WebView starts afresh rather than taking a Turbo visit. */
    fun routeReplace(hostId: Int, url: String, reset: Boolean = false) {
        val navigator = navigatorFor(hostId) ?: return
        if (reset) navigator.session.reset()
        navigator.route(url, VisitOptions(action = VisitAction.REPLACE))
    }

    fun isReady(hostId: Int): Boolean = navigatorFor(hostId)?.session?.isReady == true

    /** Loads the page in [hostId] again from scratch in the same WebView and fragment, as pull to refresh does. */
    fun reloadFromScratch(hostId: Int) {
        val navigator = navigatorFor(hostId) ?: return
        val destination = navigator.currentDestination
        if (destination != null) {
            destination.refresh(displayProgress = false)
            return
        }
        // The #fragment is dropped: loading the same address with one would only scroll, and the load would never finish.
        val url = navigator.session.webView.url?.substringBefore('#') ?: return
        routeReplace(hostId, url, reset = true)
    }

    fun hotwireViewIn(hostId: Int): FrameLayout? = activity.findViewById<View>(hostId)?.findViewById(dev.hotwire.navigation.R.id.hotwire_view)

    private fun configurationFor(hostId: Int, url: String) = NavigatorConfiguration(navigatorName(hostId), url, hostId)
}
