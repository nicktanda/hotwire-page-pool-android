package hotwirepagepool.loading

import android.os.Handler
import android.os.Looper
import hotwirepagepool.PagePoolEvents
import hotwirepagepool.PagePoolRules
import hotwirepagepool.PoolGuard
import hotwirepagepool.StartedWork
import hotwirepagepool.containers.PageHosts
import hotwirepagepool.decisions.PagePoolState
import hotwirepagepool.page.PageScripts

/**
 * Sees a page loading behind the one on screen through to the screen, with the
 * spinner up meanwhile. If the page never reports that it has drawn, it comes
 * forward anyway after [PagePoolRules.LOAD_TIMEOUT_MS]. A page loading into a
 * container that still shows another page waits
 * [PagePoolRules.STALLED_LOAD_GIVE_UP_MS] longer, then is loaded again through
 * Hotwire.
 */
internal class LoadBehind(
    private val state: PagePoolState,
    private val hosts: PageHosts,
    private val startedWork: StartedWork,
    private val show: (hostId: Int, landed: Boolean) -> Unit,
    private val showLoading: () -> Unit,
    private val hideLoading: () -> Unit,
    private val guard: PoolGuard
) {
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = guard.runnable { onTimedOut() }
    private val giveUp = guard.runnable { onGaveUp() }
    private val retried = mutableSetOf<Int>()

    /** How the page waits until its WebView has drawn a frame. Tests replace it with one that doesn't wait. */
    var frames: FrameWaiter = VisualStateFrames

    /** Whether a load into a reused container has waited past the timeout, so tapping the link again should load it again. */
    private var stalled = false

    private var leaving: Int? = null

    fun start() {
        stopTimers()
        stalled = false
        showLoading()
        handler.postDelayed(timeout, PagePoolRules.LOAD_TIMEOUT_MS)
        if (leaving != state.currentHostId) {
            leaving = state.currentHostId
            hosts.webViewFor(state.currentHostId)?.evaluateJavascript(PageScripts.leaving(true), null)
        }
    }

    /** Whether [url] is already loading behind, so a second tap on it leaves that load to finish. A stalled load doesn't count. */
    fun isLoading(url: String): Boolean {
        val loading = state.loadingHostId ?: return false
        return !stalled && state.holds(loading, url)
    }

    /**
     * The app is back: the page loading behind gets its full time again. A load started just before has only the one timeout.
     * Going to the background told the page on screen it can be seen again, so it is told again that it is being left.
     */
    fun resume() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, PagePoolRules.LOAD_TIMEOUT_MS)
        leaving?.let { hosts.webViewFor(it)?.evaluateJavascript(PageScripts.leaving(true), null) }
    }

    fun stopTimers() {
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(giveUp)
    }

    /** [cameForward] is true when the page that loaded is coming on screen, so the page it leaves isn't told it stays. */
    fun finish(cameForward: Boolean = false) {
        stopTimers()
        stalled = false
        retried.clear()
        hideLoading()
        val stays = leaving.takeUnless { cameForward }
        leaving = null
        stays?.let { hosts.webViewFor(it)?.evaluateJavascript(PageScripts.leaving(false), null) }
    }

    /**
     * The page loading in [hostId] has drawn. Hotwire doesn't check that a
     * newer visit hasn't started, so a reused container can report its old page
     * drawn just after the new visit begins. For a reused container, the page's
     * Turbo is asked whether a visit is still under way first.
     */
    fun onRendered(hostId: Int) {
        if (!state.loadReusesContainer) {
            comeForward(hostId)
            return
        }
        val token = state.loadToken ?: return
        hosts.webViewFor(hostId)?.evaluateJavascript(PageScripts.VISIT_SETTLED) { settled ->
            guard.run { if (settled == "true" && hostId == state.loadingHostId && token == state.loadToken) comeForward(hostId) }
        }
    }

    fun onVisitCompleted(hostId: Int) = comeForward(hostId)

    /** [landed] is false when the page comes forward at a timeout, before its page has arrived. */
    private fun comeForward(hostId: Int, landed: Boolean = true) {
        val token = state.loadToken
        val webView = hosts.webViewFor(hostId) ?: return show(hostId, landed)
        frames.whenReady(webView) {
            guard.run { if (state.loadingHostId == hostId && state.loadToken == token) show(hostId, landed) }
        }
    }

    /**
     * A visit in [hostId] failed at [url]. Returns true when it was this load's
     * own failure, which the pool then shows. A failure from the page the
     * container held before means the load is asked for again instead, once.
     */
    fun onFailed(hostId: Int, url: String): Boolean {
        if (state.isStaleRender(hostId, url)) return false
        if (hostId != state.loadingHostId) return false
        return !(state.isPreviousPageFailure(hostId, url) && retry(hostId))
    }

    /** Asks for the load again. Hotwire resets the session on such a failure, dropping the visit that was waiting. */
    private fun retry(hostId: Int): Boolean {
        val token = state.loadToken ?: return false
        val url = state.loadingUrl ?: return false
        if (!retried.add(token)) return false
        PagePoolEvents.record("load retried", "page" to hosts.navigatorName(hostId), "url" to url)
        startedWork.run {
            if (hostId != state.loadingHostId || token != state.loadToken) return@run
            hosts.routeReplace(hostId, url)
        }
        return true
    }

    /**
     * The page hasn't reported in time. A new container, or the spare, comes
     * forward anyway, but a reused one still shows another page until the new
     * one draws, so it waits longer instead.
     */
    private fun onTimedOut() {
        val loading = state.loadingHostId ?: return
        PagePoolEvents.fallback("load timed out", "page" to hosts.navigatorName(loading), "showsAnotherPage" to state.loadShowsAnotherPage)
        if (!state.loadShowsAnotherPage) {
            comeForward(loading, landed = false)
            return
        }
        stalled = true
        handler.postDelayed(giveUp, PagePoolRules.STALLED_LOAD_GIVE_UP_MS)
    }

    /**
     * A load into a reused container has stalled, so it is loaded again through
     * Hotwire. That takes the old page away and shows Hotwire's loading view,
     * then the page or its error.
     */
    private fun onGaveUp() {
        val loading = state.loadingHostId?.takeIf { stalled } ?: return
        val url = state.loadingUrl ?: return
        PagePoolEvents.fallback("stalled load asked for natively", "page" to hosts.navigatorName(loading), "url" to url)
        startedWork.run {
            hosts.routeReplace(loading, url, reset = true)
            handler.post { guard.run { if (state.loadingHostId == loading) comeForward(loading, landed = false) } }
        }
    }
}
