package hotwirepagepool

import android.os.Handler
import android.os.Looper
import hotwirepagepool.decisions.StackEntry
import hotwirepagepool.loading.LoadBehind
import hotwirepagepool.loading.MainRestarts

/**
 * The ways the pool starts over: the site switching it off, signing in or out, the renderer crashing, or a fault in the pool.
 * All of them let pages go through [letGo], so none forgets something the others clear.
 */
internal class PoolResets(
    private val pages: PoolPages,
    private val loadBehind: LoadBehind,
    private val mainRestarts: MainRestarts,
    private val guard: PoolGuard
) {
    private val state get() = pages.state
    private val handler = Handler(Looper.getMainLooper())
    private var recoveringRenderer = false

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        recoveringRenderer = false
    }

    enum class Keeping {
        /** The page on screen, and main if it isn't that page. */
        PAGE_ON_SCREEN,

        /** Main alone, back at its start. */
        MAIN_ONLY
    }

    /** [restartMainAt] starts main again at that address, out of sight when another page stays on screen. */
    fun letGo(keeping: Keeping, restartMainAt: String? = null, signIn: Boolean = false, sessionChanged: Boolean = true) {
        if (sessionChanged) pages.preloads.forgetSession()
        loadBehind.finish()
        when (keeping) {
            Keeping.PAGE_ON_SCREEN -> {
                // Main out of sight still shows what it showed, even when its address has been forgotten.
                val mainOutOfSight = state.currentHostId != state.mainHostId
                state.onSessionChanged().forEach(pages::removePage)
                if (restartMainAt != null && mainOutOfSight) {
                    pages.forgetPage(state.mainHostId)
                    pages.host.onPageDropped(pages.navigatorName(state.mainHostId))
                    mainRestarts.restartAt(restartMainAt, signIn)
                }
                pages.showContainers()
            }
            Keeping.MAIN_ONLY -> {
                mainRestarts.cancel()
                pages.markers.forgetSession()
                pages.forgetPage(state.mainHostId)
                pages.hosts.openHostIds.forEach(pages::removePage)
                state.reset()
                pages.putOnScreen(state.mainHostId)
                pages.host.onPagesReset()
                restartMainAt?.let { mainRestarts.restartAt(it, signIn) }
            }
        }
        pages.syncBack()
    }

    /** Main out of sight shows the old look, so it starts again at its page, unless it holds typing. */
    fun restartMainForNewLook() {
        val mainHostId = state.mainHostId
        val url = state.urlOf(mainHostId) ?: return
        if (state.isInUse(mainHostId) || pages.unsent.has(mainHostId)) return
        state.forgetAddressOf(mainHostId)
        pages.forgetPage(mainHostId)
        pages.host.onPageDropped(pages.navigatorName(mainHostId))
        mainRestarts.restartAt(url)
    }

    fun switchOff() {
        PagePoolEvents.record("switched off", "current" to pages.navigatorName(state.currentHostId))
        pages.markers.switchOff()
        pages.preloads.startOver()
        letGo(Keeping.PAGE_ON_SCREEN, sessionChanged = false)
    }

    /** The pool stays off until the app starts afresh. If even this fails, the app crashes rather than show something wrong. */
    fun afterFault(fault: Exception) {
        PagePoolEvents.fault("pool switched off after a fault", fault, "current" to pages.navigatorName(state.currentHostId))
        pages.markers.switchOffForThisRun()
        pages.host.hideLoading()
        letGo(Keeping.PAGE_ON_SCREEN)
    }

    /** Main starts again at [url] rather than show the old session's page while the new one loads. */
    fun signIn(url: String) {
        letGo(Keeping.MAIN_ONLY, restartMainAt = url, signIn = true)
    }

    /**
     * Every page shares the renderer, so all went blank. Main is rebuilt at the page on screen once the app is back, as Hotwire can't
     * change fragments while stopped, and only once, though each page on the dead renderer reports it.
     */
    fun onRendererLost() {
        if (recoveringRenderer) return
        recoveringRenderer = true
        PagePoolEvents.fallback("renderer lost")
        handler.post {
            guard.run {
                try {
                    recoverFromLostRenderer()
                } catch (fault: Exception) {
                    recoveringRenderer = false
                    throw fault
                }
            }
        }
    }

    private fun recoverFromLostRenderer() {
        val onScreen = state.urlOf(state.currentHostId) ?: state.urlOf(state.mainHostId) ?: pages.host.initialUrl()
        val behind = state.settledStackEntries.dropLast(1)
        pages.preloads.stopForTheSession()
        letGo(Keeping.MAIN_ONLY, sessionChanged = false)
        state.restore(
            livePages = emptyList(),
            entries = behind + StackEntry(onScreen, state.mainHostId),
            currentHostId = state.mainHostId
        )
        pages.syncBack()
        pages.startedWork.run {
            try {
                mainRestarts.rebuildAt(onScreen)
            } finally {
                recoveringRenderer = false
            }
        }
    }
}
