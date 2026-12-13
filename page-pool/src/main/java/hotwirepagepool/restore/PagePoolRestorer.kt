package hotwirepagepool.restore

import android.os.Bundle
import android.os.SystemClock
import hotwirepagepool.containers.PageContainers
import hotwirepagepool.containers.PageHosts
import hotwirepagepool.decisions.LivePage
import hotwirepagepool.decisions.PagePoolState
import hotwirepagepool.decisions.samePage
import hotwirepagepool.loading.MainRestarts

/**
 * Saves and brings back the pool when the activity is recreated. Only the page
 * on screen, main's page and the back stack come back; other pages load again
 * when next visited, so a recreate doesn't load every WebView at once.
 *
 * While the pool is off only a page left on screen outside main is saved; after a restore, pages are saved until a page reports
 * in, so a second recreate keeps them.
 */
internal class PagePoolRestorer(
    private val state: PagePoolState,
    private val hosts: PageHosts,
    private val containers: PageContainers,
    private val mainRestarts: MainRestarts,
    private val signInUrl: () -> String?,
    private val switchedOn: () -> Boolean
) {
    private var restoredMainUrl: String? = null

    private var awaitingFirstReport = false

    fun onPageReported() {
        awaitingFirstReport = false
    }

    fun save(outState: Bundle) {
        val savesPages = switchedOn() || awaitingFirstReport || state.currentHostId != state.mainHostId
        PagePoolSavedState(
            currentHostId = if (savesPages) state.currentHostId else state.mainHostId,
            currentUrl = if (savesPages) state.urlOf(state.currentHostId) else null,
            mainUrl = if (savesPages) state.urlOf(state.mainHostId) else null,
            stack = if (savesPages) state.settledStackEntries else emptyList(),
            mainRestart = mainRestarts.waitingToSave,
            mainRestartIsSignIn = mainRestarts.waitingIsSignIn,
            currentOpening = if (savesPages) openingOf(state.currentHostId) else null,
            mainOpening = if (savesPages) openingOf(state.mainHostId) else null
        ).writeTo(outState)
    }

    fun restore(savedInstanceState: Bundle?) {
        val saved = PagePoolSavedState.readFrom(savedInstanceState ?: return, state.mainHostId)
        val current = saved.currentHostId
        val currentUrl = saved.currentUrl

        saved.mainRestart?.let(mainRestarts::restartAt)
        // A sign-in address carries the user's token, so it isn't saved; it is built again from the stored token.
        if (saved.mainRestartIsSignIn) signInUrl()?.let { mainRestarts.restartAt(it, signIn = true) }
        restoredMainUrl = saved.mainUrl
        awaitingFirstReport = saved.mainUrl != null || saved.currentUrl != null || saved.stack.isNotEmpty()

        val currentInSlot = current != state.mainHostId && currentUrl != null
        if (currentInSlot) hosts.open(current, currentUrl)
        state.restore(
            // Shown just now, as it was on screen, so it isn't taken for a tab nobody has seen yet.
            livePages = if (currentInSlot) listOf(LivePage(current, currentUrl, SystemClock.elapsedRealtime())) else emptyList(),
            entries = saved.stack,
            currentHostId = if (currentInSlot) current else state.mainHostId
        )
        restoreOpening(state.mainHostId, saved.mainOpening)
        if (currentInSlot) restoreOpening(current, saved.currentOpening)
    }

    /**
     * Hotwire restores each navigator at the page it was created for, not the
     * page it was showing, so the page on screen is rebuilt at the address it
     * was really on, and main is sent back to its own page.
     */
    fun rebuildContainers() {
        hosts.slotHostIds.filter { it != state.currentHostId }.forEach(containers::destroy)
        if (state.currentHostId != state.mainHostId) containers.replaceHost(state.currentHostId)
        // A restart still waiting, such as signing in, is newer than the page main was showing, so it wins.
        restoredMainUrl?.takeIf { !mainRestarts.isWaiting }?.let { url ->
            if (!samePage(url, hosts.mainConfiguration().startLocation)) mainRestarts.restartAt(url)
        }
        restoredMainUrl = null
    }

    private fun openingOf(hostId: Int): Opening? = state.pageIn(hostId)?.let { Opening(it.openedFor, it.landedOn, it.openedOn) }

    private fun restoreOpening(hostId: Int, opening: Opening?) {
        opening ?: return
        state.restoreOpening(hostId, opening.openedFor, opening.landedOn, opening.openedOn)
    }
}
