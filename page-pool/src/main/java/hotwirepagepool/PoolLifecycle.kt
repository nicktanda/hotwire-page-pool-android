package hotwirepagepool

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import hotwirepagepool.loading.LoadBehind
import hotwirepagepool.loading.OutOfSight
import hotwirepagepool.page.PageScripts
import hotwirepagepool.restore.PagePoolRestorer

internal class PoolLifecycle(
    private val pages: PoolPages,
    private val loadBehind: LoadBehind,
    private val outOfSight: OutOfSight,
    private val navigations: () -> Int,
    private val guard: PoolGuard,
    private val restorer: PagePoolRestorer,
    private val resets: PoolResets
) {
    private val state get() = pages.state
    private val hosts get() = pages.hosts

    private var stoppedAt = 0L

    private var navigationsAtStop = 0

    private var openedFromOutsideSinceStop = false

    private val handler = Handler(Looper.getMainLooper())

    private val returnCheck = guard.runnable {
        checkFreshnessAfterAWhileAway()
        outOfSight.release()
    }

    /** Pages holding typing are only dropped when the system is about to kill the app anyway. */
    fun onTrimMemory(level: Int) {
        if (!pages.memory.freesAny(level)) return
        val droppable = if (pages.memory.freesEverything(level)) state.droppable() else pages.sheddable()
        pages.freeMemory("asked for memory back", toGo = pages.memory.toFreeOnTrim(level, droppable))
    }

    /** pauseTimers applies to every WebView in the process, so one call pauses every page. */
    fun onStop() {
        handler.removeCallbacks(returnCheck)
        stoppedAt = SystemClock.elapsedRealtime()
        navigationsAtStop = navigations()
        openedFromOutsideSinceStop = false
        outOfSight.pause()
        loadBehind.stopTimers()
        pages.containers.pauseAll()
        hosts.webViewFor(state.mainHostId)?.pauseTimers()
    }

    fun onStart() {
        pages.startedWork.runWaiting()
        // Work out of sight waits for the return check, so it doesn't start as the page on screen refreshes.
        outOfSight.resume(hold = backAfterAWhileAway())

        hosts.webViewFor(state.mainHostId)?.resumeTimers()
        hosts.webViewFor(state.currentHostId)?.onResume()
        handler.removeCallbacks(returnCheck)
        handler.postDelayed(returnCheck, PagePoolRules.RETURN_CHECK_DELAY_MS)
        state.loadingHostId?.let { loading ->
            hosts.webViewFor(loading)?.onResume()
            reloadIfDropped(loading)
            loadBehind.resume()
        }
    }

    /** What a notification or link opens, whether or not through the pool, is what the person came back for, so it isn't checked. */
    fun onOpenedFromOutside() {
        openedFromOutsideSinceStop = true
        handler.removeCallbacks(returnCheck)
        outOfSight.release()
    }

    private fun backAfterAWhileAway(): Boolean =
        pages.markers.enabled && stoppedAt != 0L && SystemClock.elapsedRealtime() - stoppedAt >= PagePoolRules.RETURN_CHECK_AFTER_MS

    /** Not after a short trip, such as picking a file, where a refresh could lose what the person just chose. */
    private fun checkFreshnessAfterAWhileAway() {
        if (!backAfterAWhileAway()) return
        if (openedFromOutsideSinceStop || navigations() != navigationsAtStop || state.loadingHostId != null) return
        PagePoolEvents.record("back after a while away", "page" to pages.navigatorName(state.currentHostId))
        // It may refresh itself now, so nothing starts out of sight until it says it has finished again.
        outOfSight.onPageSettled(state.currentHostId, settled = false)
        hosts.webViewFor(state.currentHostId)?.evaluateJavascript(PageScripts.shown(), null)
    }

    fun onPageReported() = restorer.onPageReported()

    fun onDestroy() {
        handler.removeCallbacks(returnCheck)
        outOfSight.stop()
        loadBehind.stopTimers()
        resets.stop()
        pages.containers.destroyAllAfterTeardown()
    }

    fun save(outState: Bundle) = restorer.save(outState)

    /** Runs before super.onCreate, which looks up each restored page's configuration. */
    fun restore(savedInstanceState: Bundle?) = restorer.restore(savedInstanceState)

    /** Runs after setContentView, once the containers exist again. */
    fun applyRestoredState() {
        // The spinner for a page that was loading behind went with the old activity.
        loadBehind.finish()
        restorer.rebuildContainers()
        pages.putOnScreen(state.currentHostId)
        pages.host.onPageShown(pages.navigatorName(state.currentHostId), null)
        pages.syncBack()
    }

    /** Hotwire ignores navigation while the activity is stopped, so a page that redirected then can come back empty. */
    private fun reloadIfDropped(hostId: Int) {
        if (hosts.isReady(hostId)) return
        val url = state.urlOf(hostId) ?: return
        hosts.routeReplace(hostId, url)
    }
}
