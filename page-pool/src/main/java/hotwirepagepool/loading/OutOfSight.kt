package hotwirepagepool.loading

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import hotwirepagepool.PagePoolEvents
import hotwirepagepool.PagePoolRules
import hotwirepagepool.PagePoolSettings
import hotwirepagepool.PoolGuard
import hotwirepagepool.PoolPages
import hotwirepagepool.decisions.isAppUrl
import hotwirepagepool.decisions.sameSite
import java.net.URI

/**
 * Starts WebViews out of sight while the app is quiet: the spare first, then
 * the pages the site listed. Only one starts at a time, and none until the
 * page on screen has finished loading, so the page the user sees comes first.
 */
internal class OutOfSight(
    private val pages: PoolPages,
    guard: PoolGuard,
    private val visitAhead: (hostId: Int, url: String) -> Unit
) {
    private val state get() = pages.state
    private val options get() = pages.options
    private val handler = Handler(Looper.getMainLooper())
    private val quietWork = guard.runnable { doQuietWork() }
    private val giveUp = guard.runnable {
        val hostId = starting ?: return@runnable
        if (hostId == state.warmHostId) return@runnable spareFailed(hostId, "gave up on a spare starting out of sight")
        // Let go, so a tap on its tab loads it behind with the spinner rather than show a page that hasn't loaded.
        stopStarting()
        aheadFailed(hostId, "gave up on a page loading ahead")
    }

    private val settledPages = mutableSetOf<Int>()

    private var waitingForSettleSince = 0L

    private var starting: Int? = null

    /** Set when a spare fails, is given up on or keeps starting on another site, so no new one starts until the person moves on. */
    private var sparesOnHold = false

    private var letSpareGoForAnotherSite = false

    private val stoppedWaitingFor = mutableSetOf<Int>()

    private var lookAgainAt = 0L

    /** Set after a long time away until the return check has run, so nothing starts as the page on screen may refresh. */
    private var held = false

    init {
        pages.onForget { hostId ->
            if (hostId == starting) stopStarting()
            settledPages -= hostId
            stoppedWaitingFor -= hostId
        }
        pages.onLoadingFromScratch { hostId -> onPageSettled(hostId, settled = false) }
    }

    private fun stopStarting() {
        handler.removeCallbacks(giveUp)
        starting = null
    }

    private fun cancelQuietWork() {
        handler.removeCallbacks(quietWork)
        lookAgainAt = 0L
    }

    /**
     * Runs straight away while there's no spare, so the next tap is likely to
     * find one. Otherwise it waits until the app is quiet, so loading out of
     * sight never slows the page that has just come forward.
     */
    fun whenQuiet() {
        cancelQuietWork()
        val delay = if (options.keepsSpare && state.warmHostId == null) 0L else PagePoolRules.QUIET_AFTER_MS
        handler.postDelayed(quietWork, delay)
    }

    /** The give-up timer and the wait for the page on screen stop too, because a WebView can't load while the app is away. */
    fun pause() {
        held = false
        cancelQuietWork()
        handler.removeCallbacks(giveUp)
        waitingForSettleSince = 0L
    }

    /** A page still starting gets its full time again. With [hold], nothing new starts until [release]. */
    fun resume(hold: Boolean) {
        if (starting != null) {
            handler.removeCallbacks(giveUp)
            handler.postDelayed(giveUp, PagePoolRules.OUT_OF_SIGHT_GIVE_UP_MS)
        }
        held = hold
        if (!held) whenQuiet()
    }

    fun release() {
        if (!held) return
        held = false
        whenQuiet()
    }

    fun stop() {
        cancelQuietWork()
        stopStarting()
    }

    fun comingForward(hostId: Int) {
        if (hostId != state.currentHostId) waitingForSettleSince = 0L
    }

    fun onPageSettled(hostId: Int, settled: Boolean) {
        stoppedWaitingFor -= hostId
        if (settled) settledPages += hostId else settledPages -= hostId
        if (settled && hostId == state.currentHostId) whenQuiet()
    }

    /**
     * Nothing is retried on a timer, or as the page on screen refreshes itself for live updates, so a spare that always
     * fails, as offline, only starts again as the person moves around.
     */
    fun personMovedOn() {
        sparesOnHold = false
        letSpareGoForAnotherSite = false
        pages.preloads.tryFailedAgain()
    }

    fun loadingAheadAt(url: String): Int? = starting?.takeIf { state.isUnseen(it) && state.holds(it, url) }

    fun handOver(hostId: Int) {
        if (hostId == starting) stopStarting()
    }

    /** A failed page loaded ahead is discarded so the person never lands on its error page. */
    fun aheadFailed(hostId: Int, reason: String) {
        PagePoolEvents.fallback(reason, "page" to pages.navigatorName(hostId), "url" to state.urlOf(hostId))
        if (state.isUnseen(hostId)) {
            val tab = state.pageIn(hostId)?.openedFor ?: state.urlOf(hostId)
            tab?.let(pages.preloads::failed)
            pages.discard(hostId)
        }
        whenQuiet()
    }

    fun spareFailed(hostId: Int, reason: String = "spare failed to load") {
        PagePoolEvents.fallback(reason, "page" to pages.navigatorName(hostId))
        letSpareGo(hostId)
        sparesOnHold = true
    }

    private fun letSpareGo(hostId: Int) {
        if (hostId == starting) stopStarting()
        pages.dropSpare()
        cancelQuietWork()
    }

    /** A page out of sight is paused once it lands, so it knows it's hidden and rests its live updates until shown. */
    fun onLanded(hostId: Int) {
        if (state.isOutOfSight(hostId)) pages.hosts.webViewFor(hostId)?.onPause()
        if (hostId == starting) landed()
    }

    /** [paths] is the page's whitespace-separated list of addresses to load ahead. */
    fun onPreloadsListed(hostId: Int, paths: String) {
        if (hostId != state.currentHostId) return
        val address = state.urlOf(hostId) ?: pages.hosts.webViewFor(hostId)?.url ?: return
        val base = runCatching { URI(address) }.getOrElse {
            PagePoolEvents.fallback("listed pages ignored, the page's address couldn't be read", "page" to pages.navigatorName(hostId))
            return
        }
        val urls = paths.split(Regex("\\s+"))
            .filter(PagePoolSettings::isInScope)
            .mapNotNull { path -> runCatching { base.resolve(path).toString() }.getOrNull() }
            .filter(::isAppUrl)
        pages.preloads.set(urls)
        whenQuiet()
    }

    private fun doQuietWork() {
        lookAgainAt = 0L
        if (starting != null || held) return
        if (!pages.markers.enabled || state.loadingHostId != null || pages.memory.isShort()) return
        if (!pages.startedWork.isStarted) return
        if (!pageOnScreenSettled()) return
        starting = warmSpare() ?: preloadNext() ?: return
        handler.postDelayed(giveUp, PagePoolRules.OUT_OF_SIGHT_GIVE_UP_MS)
    }

    /** A page without page-pool.js never says it has finished, so it is only waited on so long. */
    private fun pageOnScreenSettled(): Boolean {
        if (!options.waitsForSettledPage || state.currentHostId in settledPages) {
            waitingForSettleSince = 0L
            return true
        }
        val now = SystemClock.elapsedRealtime()
        if (waitingForSettleSince == 0L) waitingForSettleSince = now
        val waited = now - waitingForSettleSince
        if (waited >= PagePoolRules.SETTLE_WAIT_LIMIT_MS) {
            if (stoppedWaitingFor.add(state.currentHostId)) {
                PagePoolEvents.fallback("page on screen never said it finished loading", "page" to pages.navigatorName(state.currentHostId))
            }
            return true
        }
        lookAgainIn(PagePoolRules.SETTLE_WAIT_LIMIT_MS - waited)
        return false
    }

    private fun lookAgainIn(delay: Long) {
        val at = SystemClock.elapsedRealtime() + delay
        if (lookAgainAt in 1..at) return
        handler.removeCallbacks(quietWork)
        lookAgainAt = at
        handler.postDelayed(quietWork, delay)
    }

    private fun landed() {
        stopStarting()
        whenQuiet()
    }

    private fun warmSpare(): Int? {
        if (!options.keepsSpare || sparesOnHold) return null
        val url = spareUrl() ?: return null
        val hostId = state.warmSpare(url) ?: return null
        PagePoolEvents.record("spare started", "page" to pages.navigatorName(hostId))
        startAt(hostId, url)
        return hostId
    }

    private fun preloadNext(): Int? {
        val url = pages.preloads.next { state.holds(state.currentHostId, it) || state.hiddenHostAt(it) != null } ?: return null
        if (!spareOnTheSameSiteAs(url)) return null
        val hostId = state.preload(url) ?: return null
        pages.preloads.loading(url)
        PagePoolEvents.record("page preloaded", "page" to pages.navigatorName(hostId), "url" to url)
        visitAhead(hostId, url)
        return hostId.takeIf(state::isLive)
    }

    /**
     * The spare starts on the same site as the page on screen, because a page
     * can only visit within its own site.
     */
    private fun spareUrl(): String? {
        val spare = PagePoolSettings.spareUrl() ?: return null
        val onScreen = state.urlOf(state.currentHostId) ?: pages.hosts.webViewFor(state.currentHostId)?.url
        val site = onScreen?.takeIf(::isAppUrl)?.let { runCatching { URI(it) }.getOrNull() } ?: return spare
        return runCatching { site.resolve(URI(spare).rawPath).toString() }.getOrDefault(spare)
    }

    private fun spareOnTheSameSiteAs(url: String): Boolean {
        val spare = state.warmHostId ?: return true
        val spareAt = pages.hosts.webViewFor(spare)?.url ?: return true
        if (sameSite(spareAt, url)) return true
        PagePoolEvents.fallback("spare on another site, let go", "spare" to spareAt, "url" to url)
        letSpareGo(spare)
        // Only replace it once until the person moves on, so a spare that keeps landing elsewhere isn't restarted forever.
        if (letSpareGoForAnotherSite) sparesOnHold = true else whenQuiet()
        letSpareGoForAnotherSite = true
        return false
    }

    private fun startAt(hostId: Int, url: String) {
        pages.hosts.open(hostId, url)
        pages.containers.replaceHost(hostId, Lifecycle.State.STARTED)
        pages.showContainers()
    }
}
