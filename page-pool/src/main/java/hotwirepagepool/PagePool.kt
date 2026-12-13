package hotwirepagepool

import android.os.Bundle
import android.webkit.WebView
import hotwirepagepool.containers.PageHosts
import hotwirepagepool.decisions.PageMarkers
import hotwirepagepool.decisions.PagePoolMemory
import hotwirepagepool.decisions.PagePoolState
import hotwirepagepool.decisions.isAppUrl
import hotwirepagepool.loading.FrameWaiter
import hotwirepagepool.loading.LoadBehind
import hotwirepagepool.loading.MainRestarts
import hotwirepagepool.loading.OutOfSight
import hotwirepagepool.page.PagePoolControls
import hotwirepagepool.page.PageScripts
import hotwirepagepool.restore.PagePoolRestorer
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.navigator.NavigatorConfiguration

/**
 * Keeps recently visited pages alive, each in its own WebView, so going back to one shows it straight away. It stays off
 * until a page says the site has it on, so an older web deploy keeps the single-WebView navigation.
 */
class PagePool(
    activity: HotwireActivity,
    private val host: PagePoolHost,
    mainConfiguration: () -> NavigatorConfiguration
) : PagePoolControls {
    private val hosts = PageHosts(activity, mainConfiguration)
    private val pages: PoolPages = PoolPages(activity, host, hosts)
    private val guard: PoolGuard = PoolGuard(onFault = { resets.afterFault(it) }, afterEach = ::afterEachWayIn)

    internal var options: PagePoolOptions
        get() = pages.options
        set(value) {
            pages.options = value
        }

    /** Tests replace this, as their WebViews never start. */
    internal var webViewReady: (Int) -> Boolean
        get() = pages.webViewReady
        set(value) {
            pages.webViewReady = value
        }

    private val loadBehind: LoadBehind = LoadBehind(
        pages.state,
        hosts,
        pages.startedWork,
        show = { hostId, landed -> navigation.show(hostId, landedBehind = landed) },
        showLoading = { hosts.hotwireViewIn(pages.state.currentHostId)?.let(host::showLoading) },
        hideLoading = host::hideLoading,
        guard = guard
    )
    private val outOfSight: OutOfSight =
        OutOfSight(pages, guard, visitAhead = { hostId, url -> navigation.visitInPlace(hostId, url, ahead = true) })
    private val navigation: PoolNavigation =
        PoolNavigation(pages, loadBehind, outOfSight, guard)
    internal val mainRestarts: MainRestarts = MainRestarts(pages.state, hosts, pages.containers, pages.startedWork)
    private val resets: PoolResets = PoolResets(pages, loadBehind, mainRestarts, guard)
    private val sessions: PoolSessions = PoolSessions(pages, resets, show = { navigation.show(it) })
    private val lifecycle: PoolLifecycle = PoolLifecycle(
        pages,
        loadBehind,
        outOfSight,
        navigations = { navigation.navigations },
        guard = guard,
        PagePoolRestorer(
            pages.state,
            hosts,
            pages.containers,
            mainRestarts,
            signInUrl = host::signInUrl,
            switchedOn = { pages.markers.enabled }
        ),
        resets
    )

    internal val state: PagePoolState get() = pages.state
    internal val memory: PagePoolMemory get() = pages.memory

    /** How a page loading behind waits until its WebView has drawn a frame. Tests replace it with one that doesn't wait. */
    internal var frames: FrameWaiter
        get() = loadBehind.frames
        set(value) {
            loadBehind.frames = value
        }

    fun configurations(): List<NavigatorConfiguration> = hosts.configurations()

    fun navigatorName(hostId: Int): String = hosts.navigatorName(hostId)

    fun hostIdFor(navigatorName: String): Int? = hosts.hostIdFor(navigatorName)

    // --- What the pages read from their own thread ---

    override val switchedOn: Boolean get() = pages.published.switchedOn

    override fun isCurrent(navigatorName: String): Boolean = pages.published.current == navigatorName

    fun isInUse(navigatorName: String): Boolean = pages.published.isInUse(navigatorName)

    override fun leftScreenForALoad(navigatorName: String): Boolean = navigation.leftScreenForALoad(navigatorName)

    override fun canGoBackFromAnyThread(): Boolean = pages.published.canGoBack

    override fun hasPendingLoad(): Boolean = pages.published.hasPendingLoad

    // --- What pages report ---

    override fun onPageLoaded(navigatorName: String, owner: String, keep: Boolean, enabled: Boolean) = guard.run {
        val state = pages.state
        val hostId = hostIdFor(navigatorName)?.takeIf(state::isLive) ?: return@run
        lifecycle.onPageReported()
        val decides = state.isInUse(hostId)
        val wasEnabled = pages.markers.enabled
        val outcome = pages.markers.onPageLoaded(hostId, owner, keep, enabled, decides)
        if (!wasEnabled && pages.markers.enabled) {
            PagePoolEvents.record("switched on")
            outOfSight.whenQuiet()
        }
        when (outcome) {
            PageMarkers.Outcome.NONE -> Unit
            PageMarkers.Outcome.SWITCH_OFF -> {
                // A page the user tapped switched the pool off: it comes forward and is the only page left.
                if (hostId == state.loadingHostId) navigation.show(hostId)
                resets.switchOff()
            }
            PageMarkers.Outcome.LET_GO -> pages.discard(hostId)
            PageMarkers.Outcome.SESSION_CHANGED -> if (sessions.takesSessionChangeFrom(navigatorName)) sessions.dropOtherSessions(navigatorName)
        }
    }

    override fun backFrom(navigatorName: String) = guard.run {
        if (refused("back")) return@run
        navigation.backFrom(navigatorName)
    }

    override fun onRefreshingInPlace(navigatorName: String) = guard.run {
        hostIdFor(navigatorName)?.let(pages.refreshes::start)
    }

    override fun onRefreshEnded(navigatorName: String) = guard.run {
        hostIdFor(navigatorName)?.let(pages::refreshOver)
    }

    override fun onTyping(navigatorName: String, typing: Boolean) = guard.run { hostIdFor(navigatorName)?.let { pages.unsent.set(it, typing) } }

    override fun onPageSettled(navigatorName: String, settled: Boolean) = guard.run {
        hostIdFor(navigatorName)?.let { outOfSight.onPageSettled(it, settled) }
    }

    override fun onPreloadsListed(navigatorName: String, paths: String) = guard.run {
        hostIdFor(navigatorName)?.let { outOfSight.onPreloadsListed(it, paths) }
    }

    /** The page on screen changed something, such as sending a form, so the next page is loaded fresh to show it. */
    override fun onDataChanged(navigatorName: String) = guard.run {
        val hostId = hostIdFor(navigatorName) ?: return@run
        if (pages.state.isInUse(hostId)) navigation.nextVisitFresh = true
    }

    /**
     * The page in use, on screen or loading behind, changed how every page looks, such as dark mode. Pages out of sight can't follow while their WebView
     * holds them still, so they'd show the old look for a moment. They go and load ahead again, and main starts again where it
     * was, unless it holds typing.
     */
    override fun onLookChanged(navigatorName: String) = guard.run {
        val hostId = hostIdFor(navigatorName) ?: return@run
        if (!pages.markers.enabled || !pages.state.isInUse(hostId)) return@run
        pages.dropOldLook()
        resets.restartMainForNewLook()
        outOfSight.whenQuiet()
    }

    fun takeFailedRefresh(navigatorName: String): Boolean = guard.run(false) {
        val hostId = hostIdFor(navigatorName) ?: return@run false
        val kept = pages.refreshes.takeFailure(hostId)
        if (kept) PagePoolEvents.record("refresh failed, page kept", "page" to navigatorName)
        kept
    }

    /**
     * For a page that hasn't said it's safe to refresh in place. The page was told yes off the main thread, so one that
     * has left the screen, or that a tap has started a load behind since, is told the reload was turned down.
     */
    override fun reloadPage(navigatorName: String) = guard.run {
        val hostId = hostIdFor(navigatorName) ?: return@run
        val webView = hosts.webViewFor(hostId)
        if (hostId != pages.state.currentHostId) return@run turnDownReload(webView)
        // With the pool off, as after a fault, the site may still have rested this page's live updates, so it catches up
        // through Hotwire, as pull to refresh does.
        if (!pages.markers.enabled) {
            PagePoolEvents.record("reload with the pool off", "page" to navigatorName)
            return@run pages.startedWork.run { hosts.reloadFromScratch(hostId) }
        }
        if (pages.state.loadingHostId != null) {
            PagePoolEvents.record("reload skipped, loading behind", "page" to navigatorName)
            return@run turnDownReload(webView)
        }
        val shownAt = webView?.url
        if (webView == null || shownAt == null) return@run turnDownReload(webView)
        PagePoolEvents.record("reload", "page" to navigatorName, "url" to shownAt)
        pages.loadingFromScratch(hostId)
        // A screenshot covers the page until the new one has drawn.
        host.keepShowingWhileReloading(webView, shownAt)
        pages.startedWork.run { hosts.reloadFromScratch(hostId) }
    }

    override fun onPageInvalidated(navigatorName: String, url: String) = guard.run {
        hostIdFor(navigatorName)?.let { navigation.onPageInvalidated(it, url) }
    }

    // --- Navigating ---

    override fun navigate(url: String) = guard.run {
        if (refused("navigate") || !isAppUrl(url)) return@run
        navigation.navigate(url)
    }

    /** A notification or link is about something that has happened since, so a kept copy of the page is loaded fresh. */
    fun navigateFresh(url: String) = guard.run {
        if (refused("navigate") || !isAppUrl(url)) return@run
        navigation.nextVisitFresh = true
        navigation.navigate(url)
    }

    fun onOpenedFromOutside() = guard.run { lifecycle.onOpenedFromOutside() }

    override fun back(): Boolean = guard.run(false) { !refused("back") && navigation.back() }

    override fun cancelLoad() = guard.run {
        if (refused("cancel a load")) return@run
        navigation.cancelLoad()
    }

    // --- What Hotwire reports ---

    fun onRendered(navigatorName: String, url: String) = guard.run { navigation.onRendered(navigatorName, url) }

    fun onPageChanged(navigatorName: String, url: String) = guard.run { navigation.onPageChanged(navigatorName, url) }

    override fun onLoadFailed(navigatorName: String, url: String) = guard.run { navigation.onLoadFailed(navigatorName, url) }

    fun onRendererLost() = guard.run { resets.onRendererLost() }

    // --- Sessions ---

    fun onSessionChanged(from: String? = null) = guard.run { sessions.onSessionChanged(from) }

    fun signIn(url: String) = guard.run { resets.signIn(url) }

    // --- The activity's lifecycle ---

    fun onTrimMemory(level: Int) = guard.run { lifecycle.onTrimMemory(level) }

    fun onStop() = guard.run { lifecycle.onStop() }

    fun onStart() = guard.run { lifecycle.onStart() }

    fun onDestroy() = guard.run { lifecycle.onDestroy() }

    fun save(outState: Bundle) = guard.run { lifecycle.save(outState) }

    /** Restores the pool after the activity was recreated. Runs before super.onCreate, which looks up each restored page's configuration. */
    fun restore(savedInstanceState: Bundle?) = guard.run { lifecycle.restore(savedInstanceState) }

    /** Puts the restored page on screen. Runs after setContentView, once the containers exist again. */
    fun applyRestoredState() = guard.run { lifecycle.applyRestoredState() }

    private fun turnDownReload(webView: WebView?) {
        webView?.evaluateJavascript(PageScripts.RELOAD_TURNED_DOWN, null)
    }

    /** A visit or back the page asked for just before the pool went off is posted here after, so it isn't carried out. */
    private fun refused(what: String): Boolean {
        if (!pages.markers.switchedOffSinceOn) return false
        PagePoolEvents.fallback("pool is off, $what refused")
        return true
    }

    private fun afterEachWayIn() {
        pages.publish()
        if (PagePoolSettings.debug && pages.markers.enabled) pages.checkRecords()
    }
}
