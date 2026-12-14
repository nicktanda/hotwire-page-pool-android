package hotwirepagepool

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import hotwirepagepool.decisions.PoolAction
import hotwirepagepool.decisions.sameSite
import hotwirepagepool.loading.LoadBehind
import hotwirepagepool.loading.OutOfSight
import hotwirepagepool.page.PageScripts

/** Carries out what PagePoolState decides for taps and back, and brings a page loading behind the screen forward once it lands. */
internal class PoolNavigation(
    private val pages: PoolPages,
    private val loadBehind: LoadBehind,
    private val outOfSight: OutOfSight,
    private val guard: PoolGuard
) {
    private val state get() = pages.state
    private val hosts get() = pages.hosts
    private val host get() = pages.host

    /** Set when the page on screen changed something, so the next page is loaded fresh rather than shown as kept. */
    var nextVisitFresh = false

    private data class TakenOver(val hostId: Int, val url: String, val landed: Boolean = false)

    /** Kept with its tab, so that tab can load ahead again if the user changes their mind. */
    private var takenOver: TakenOver? = null

    /** How many visits and backs the pool has been asked for, so the app coming back can tell whether the person has moved on. */
    var navigations = 0
        private set

    /** Containers whose history is cleared once their page lands, so back within them doesn't reach the page they held before. */
    private val clearHistoryOnLanding = mutableSetOf<Int>()

    init {
        pages.onForget {
            clearHistoryOnLanding -= it
            if (it == takenOver?.hostId) takenOver = null
        }
    }

    /** Whether [navigatorName]'s page has just left the screen for a page loading behind, so its late taps still count. Read from the pages' own thread. */
    fun leftScreenForALoad(navigatorName: String): Boolean = pages.published.replacedByLoad?.let { (page, at) ->
        page == navigatorName && SystemClock.elapsedRealtime() - at <= PagePoolRules.LATE_TAP_WINDOW_MS
    } ?: false

    fun navigate(url: String) {
        navigations++
        outOfSight.personMovedOn()
        pages.replacedByLoad = null
        val fresh = nextVisitFresh
        nextVisitFresh = false
        if (loadBehind.isLoading(url)) return
        if (state.holds(state.currentHostId, url)) {
            // Cancelling the load can leave nothing to go back to, so back is updated too.
            cancelLoad()
            if (pages.unsent.has(state.currentHostId)) {
                PagePoolEvents.record("not reloaded, holds typing", "page" to pages.navigatorName(state.currentHostId))
            } else {
                visitInPlace(state.currentHostId, url)
            }
            return
        }

        // A WebView the abandoned load had started in is kept for this tap, which can visit within it rather than start another.
        val abandoned = abandonLoad(keepForTheNextPage = true)
        var forgotten: Int? = null
        try {
            pages.startStack()
            val ahead = outOfSight.loadingAheadAt(url)
            if (!fresh && ahead != null) return takeOverLoadAhead(ahead, url)
            if (fresh && ahead != null) {
                // The tab loading ahead may not show what the form changed, but its WebView is kept for this tap to load in.
                forgotten = ahead
                outOfSight.handOver(ahead)
                state.forgetAddressOf(ahead)
            } else if (fresh) {
                state.hiddenHostAt(url)?.takeUnless(pages.unsent::has)?.let(pages::discard)
            }
            val short = pages.memory.isShort()
            state.navigate(url, canGrow = !short, replaceCurrent = givesUpItsContainer(), holdsTyping = pages.unsent::has)?.let(::perform)
            if (short) shedHiddenPages()
        } finally {
            abandoned?.let(::letGoIfUnused)
            forgotten?.let(::letGoIfUnused)
        }
    }

    /** The page asked for keeps loading behind the one on screen, with the spinner, and only comes forward once it has landed. */
    private fun takeOverLoadAhead(hostId: Int, url: String, goingBack: Boolean = false) {
        val why = if (goingBack) "back while loading ahead" else "tapped while loading ahead"
        PagePoolEvents.record(why, "page" to pages.navigatorName(hostId), "url" to url)
        outOfSight.handOver(hostId)
        takenOver = TakenOver(hostId, state.pageIn(hostId)?.openedFor ?: url)
        state.takeOverLoadAhead(hostId, url, goingBack)
        loadBehind.start()
        // The person is waiting for it now, so what it asks for from here on isn't marked as loaded ahead.
        hosts.webViewFor(hostId)?.evaluateJavascript(PageScripts.NOT_LOADING_AHEAD, null)
        showLoadingBehind(hostId)
        pages.syncBack()
    }

    /** Hotwire doesn't know where the pool sent a WebView, so the pool makes a deploy's reload itself. */
    fun onPageInvalidated(hostId: Int, url: String) {
        when {
            hostId == state.warmHostId -> {
                PagePoolEvents.fallback("spare's scripts changed, let go", "page" to pages.navigatorName(hostId))
                pages.dropSpare()
                outOfSight.whenQuiet()
            }
            state.isUnseen(hostId) -> outOfSight.aheadFailed(hostId, "page loaded ahead's scripts changed, let go")
            else -> {
                pages.loadingFromScratch(hostId)
                val address = state.loadingUrl?.takeIf { hostId == state.loadingHostId } ?: url
                PagePoolEvents.fallback("page's scripts changed, loaded again", "page" to pages.navigatorName(hostId), "url" to address)
                pages.startedWork.run { hosts.routeReplace(hostId, address, reset = true) }
            }
        }
    }

    fun back(): Boolean {
        navigations++
        outOfSight.personMovedOn()
        nextVisitFresh = false
        pages.replacedByLoad = null
        // A tab still loading ahead hasn't landed, so going back to it waits behind the page on screen, as a tap on it does.
        val previous = state.backTo
        val ahead = previous?.let(outOfSight::loadingAheadAt)
        if (previous != null && ahead != null) {
            takeOverLoadAhead(ahead, previous, goingBack = true)
            return true
        }
        val short = pages.memory.isShort()
        val action = state.back(canGrow = !short, replaceCurrent = givesUpItsContainer(), holdsTyping = pages.unsent::has) ?: return false
        perform(action)
        if (short) shedHiddenPages()
        return true
    }

    /** If the pool has nothing to go back to, as when the page behind went after the page asked, the page's own history handles it. */
    fun backFrom(navigatorName: String) {
        when {
            state.loadingHostId != null -> cancelLoad()
            !back() -> fallBackToPageHistory(navigatorName)
        }
    }

    fun cancelLoad() {
        abandonLoad()
        pages.syncBack()
    }

    fun onRendered(navigatorName: String, url: String) {
        val hostId = landed(navigatorName, url) ?: return
        pages.syncBack()

        if (hostId == state.loadingHostId) loadBehind.onRendered(hostId)
    }

    /** Hotwire only reports completion for the visit under way, so this can safely bring a page loading behind forward. */
    fun onPageChanged(navigatorName: String, url: String) {
        val hostId = landed(navigatorName, url) ?: return
        if (clearHistoryOnLanding.remove(hostId)) hosts.webViewFor(hostId)?.clearHistory()
        pages.syncBack()
        if (hostId == state.loadingHostId) loadBehind.onVisitCompleted(hostId)
    }

    fun onLoadFailed(navigatorName: String, url: String) {
        val hostId = pages.hostIdFor(navigatorName) ?: return
        // A spare that failed to load can't take a page, so it goes and another is tried later.
        if (hostId == state.warmHostId) return outOfSight.spareFailed(hostId)
        if (state.isSpareReport(hostId, url)) return
        outOfSight.onLanded(hostId)
        if (state.isUnseen(hostId)) return outOfSight.aheadFailed(hostId, "page loaded out of sight failed")
        if (!loadBehind.onFailed(hostId, url)) return
        show(hostId)
        host.onVisitError(navigatorName)
    }

    fun load(action: PoolAction.Load) {
        if (action.hostId == state.currentHostId) {
            visitInPlace(action.hostId, action.url)
            return
        }

        loadBehind.start()
        pages.forgetPage(action.hostId)
        host.onPageDropped(pages.navigatorName(action.hostId))

        if (action.create) {
            hosts.open(action.hostId, action.url)
            pages.containers.replaceHost(action.hostId, Lifecycle.State.STARTED)
        } else {
            visitInPlace(action.hostId, action.url)
        }
        showLoadingBehind(action.hostId)
    }

    /** The page loading behind runs underneath the one on screen, so it draws and reports in. */
    private fun showLoadingBehind(hostId: Int) {
        pages.showContainers()
        hosts.webViewFor(hostId)?.onResume()
    }

    /**
     * [refresh] is for a page that was already alive and should check whether it's out of date; a page that just loaded is fresh.
     * [landedBehind] is for a page that loaded behind, which is told too, so it lists the pages to load ahead now it's on screen.
     */
    fun show(hostId: Int, refresh: Boolean = false, landedBehind: Boolean = false) {
        // A page tapped while still loading ahead asked for itself as loaded ahead, so the site held back what only the page on screen gets.
        val shownForTheFirstTime = hostId == takenOver?.hostId
        val firstShow = state.isUnseen(hostId) || shownForTheFirstTime
        outOfSight.comingForward(hostId)
        loadBehind.finish(cameForward = true)

        val leaving = state.currentHostId
        val now = SystemClock.elapsedRealtime()
        pages.replacedByLoad = pages.navigatorName(leaving).takeIf { hostId == state.loadingHostId && leaving != hostId }?.let { it to now }
        state.onShown(hostId, now)
        state.urlOf(hostId)?.let { dropOlderCopyOf(hostId, it) }
        pages.putOnScreen(hostId)
        pages.containers.resumeOnly(hostId)

        val webView = hosts.webViewFor(hostId)
        host.onPageShown(pages.navigatorName(hostId), webView?.url)
        // A tab that came forward at the timeout, before its page arrived, is told once it lands, as its WebView still holds the spare.
        val landed = takenOver?.landed != false
        if (shownForTheFirstTime && landed) takenOver = null
        if (refresh || (shownForTheFirstTime && landed)) {
            tellShown(hostId, firstShow)
        } else if (landedBehind && !shownForTheFirstTime) {
            // It has only just loaded, so it isn't counted as loading again.
            webView?.evaluateJavascript(PageScripts.shown(), null)
        }
        if (leaving != hostId && !pages.markers.isKept(leaving)) pages.letGoUnlessTyping(leaving)
        pages.syncBack()
        outOfSight.whenQuiet()
    }

    fun shedHiddenPages() = pages.freeMemory("short of memory", toGo = pages.sheddable())

    private fun fallBackToPageHistory(navigatorName: String) {
        val hostId = pages.hostIdFor(navigatorName) ?: return
        PagePoolEvents.record("back handed to the page", "page" to navigatorName)
        hosts.webViewFor(hostId)?.evaluateJavascript(PageScripts.HISTORY_BACK, null)
    }

    /** A page marked skip gives its container to the next page, unless it holds typing. */
    private fun givesUpItsContainer(): Boolean = !pages.markers.isKept(state.currentHostId) && !pages.unsent.has(state.currentHostId)

    private fun perform(action: PoolAction) {
        when (action) {
            is PoolAction.Show -> PagePoolEvents.record(
                "kept page shown",
                "page" to pages.navigatorName(action.hostId),
                "url" to state.urlOf(action.hostId)
            )
            is PoolAction.Load -> PagePoolEvents.record(
                "page loaded",
                "page" to pages.navigatorName(action.hostId),
                "url" to action.url,
                "new" to action.create,
                "warm" to action.warm
            )
            is PoolAction.Cancel -> PagePoolEvents.record("load abandoned", "page" to pages.navigatorName(action.hostId))
        }
        when (action) {
            is PoolAction.Show -> show(action.hostId, refresh = true)
            is PoolAction.Load -> load(action)
            is PoolAction.Cancel -> hideAbandoned(action.hostId)
        }
        pages.syncBack()
    }

    private fun abandonLoad(keepForTheNextPage: Boolean = false): Int? {
        val abandoned = state.cancelPending() ?: return null
        hideAbandoned(abandoned, keepForTheNextPage)
        return abandoned
    }

    /**
     * A page nobody has seen no longer knows its address once its load is abandoned, so it goes rather than hold a WebView,
     * unless [keepForTheNextPage], when the tap that gave it up may load its page there. A tab taken over may load ahead again.
     */
    private fun hideAbandoned(hostId: Int, keepForTheNextPage: Boolean = false) {
        loadBehind.finish()
        takenOver?.takeIf { it.hostId == hostId }?.let {
            takenOver = null
            pages.preloads.loadAgain(it.url)
        }
        if (state.isUnseen(hostId) && !keepForTheNextPage) return letGo(hostId)
        hosts.webViewFor(hostId)?.onPause()
        pages.showContainers()
        outOfSight.whenQuiet()
    }

    /** A WebView kept from an abandoned load that the next page didn't take holds nothing anyone can find, so it goes. */
    private fun letGoIfUnused(hostId: Int) {
        if (state.holdsNothing(hostId)) letGo(hostId)
    }

    private fun letGo(hostId: Int) {
        pages.discard(hostId)
        pages.showContainers()
        outOfSight.whenQuiet()
    }

    /**
     * Uses the page's own Turbo with a replace, so the WebView's history doesn't grow as the pool reuses it. A page without Turbo
     * ready, such as an error page, or on the app's other site, which Turbo can't visit, goes through Hotwire instead.
     */
    fun visitInPlace(hostId: Int, url: String, ahead: Boolean = false) {
        val webView = hosts.webViewFor(hostId) ?: return
        // A refresh the page was making is overtaken by this visit, so a failure from now on is the visit's.
        pages.refreshOver(hostId)
        val token = state.loadToken.takeIf { hostId == state.loadingHostId }
        if (hostId != state.currentHostId) clearHistoryOnLanding += hostId
        if (!sameSite(webView.url, url)) {
            PagePoolEvents.record("visit to another site loaded from scratch", "page" to pages.navigatorName(hostId), "url" to url)
            return notVisitedInPlace(hostId, url, ahead, token, reset = true)
        }
        webView.evaluateJavascript(PageScripts.visitInPlace(url, outOfSight = hostId != state.currentHostId, ahead = ahead)) { visited ->
            guard.run {
                if (visited == "true") {
                    token?.let { state.onLoadStarted(hostId, it) }
                    return@run
                }
                notVisitedInPlace(hostId, url, ahead, token, reset = false)
            }
        }
    }

    /** Loads [url] through Hotwire. A page loaded [ahead] goes instead, as a load from scratch can't say so, unless a tap has taken it over. */
    private fun notVisitedInPlace(hostId: Int, url: String, ahead: Boolean, token: Int?, reset: Boolean) {
        if (ahead) {
            if (state.isUnseen(hostId)) return outOfSight.aheadFailed(hostId, "page loaded ahead couldn't be visited, let go")
            if (hostId != state.loadingHostId) return
            return notVisitedInPlace(hostId, state.loadingUrl ?: url, ahead = false, state.loadToken, reset)
        }
        pages.startedWork.run {
            if (hosts.navigatorFor(hostId) == null) return@run
            if (hostId == state.currentHostId) pages.loadingFromScratch(hostId)
            hosts.routeReplace(hostId, url, reset)
            token?.let { state.onLoadStarted(hostId, it) }
        }
    }

    /** Returns null for a late report from the page its container held before, which is ignored. */
    private fun landed(navigatorName: String, url: String): Int? {
        val hostId = pages.hostIdFor(navigatorName) ?: return null
        if (state.isSpareReport(hostId, url)) return null
        outOfSight.onLanded(hostId)
        pages.refreshOver(hostId)
        if (state.isStaleRender(hostId, url)) return null
        state.onPageChanged(hostId, url)
        dropOlderCopyOf(hostId, url)
        takenOver?.takeIf { it.hostId == hostId }?.let {
            if (hostId == state.currentHostId) {
                takenOver = null
                tellShown(hostId, firstShow = true)
            } else {
                takenOver = it.copy(landed = true)
            }
        }
        return hostId
    }

    /** It may refresh itself now, so nothing starts out of sight until it says it has finished again. */
    private fun tellShown(hostId: Int, firstShow: Boolean) {
        outOfSight.onPageSettled(hostId, settled = false)
        hosts.webViewFor(hostId)?.evaluateJavascript(PageScripts.shown(firstShow), null)
    }

    /**
     * The page on screen has gone to an address another kept page is already at, as a form does when it sends the user
     * back to the list it came from. That older copy would be found first next time, so it goes.
     */
    private fun dropOlderCopyOf(hostId: Int, url: String) {
        if (hostId != state.currentHostId) return
        val older = state.hiddenHostAt(url)?.takeIf { it != state.loadingHostId } ?: return
        pages.letGoUnlessTyping(older)
    }
}
