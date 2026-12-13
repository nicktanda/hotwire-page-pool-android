package hotwirepagepool.loading

import hotwirepagepool.PagePoolEvents
import hotwirepagepool.StartedWork
import hotwirepagepool.containers.PageContainers
import hotwirepagepool.containers.PageHosts
import hotwirepagepool.decisions.PagePoolState

/**
 * Starts main's page again at a given address, as after signing in or out.
 * Main's usual start can be the magic link the app was opened with, which
 * must not be used again for a new session. Main's container is Hotwire's
 * own, so main is restarted in place rather than replaced like a page in a slot.
 */
internal class MainRestarts(
    private val state: PagePoolState,
    private val hosts: PageHosts,
    private val containers: PageContainers,
    private val startedWork: StartedWork
) {
    private var waiting: String? = null

    var waitingIsSignIn = false
        private set

    /** The restart still waiting, for saving across a recreate. A sign-in address carries the user's token, so it is never saved. */
    val waitingToSave: String? get() = waiting.takeUnless { waitingIsSignIn }

    val isWaiting: Boolean get() = waiting != null

    /** Restarts main at [url], once the app is started. Asked for twice while the app is stopped, it restarts once, at the later address. */
    fun restartAt(url: String, signIn: Boolean = false) {
        waiting = url
        waitingIsSignIn = signIn
        startedWork.run {
            val target = waiting ?: return@run
            val wasSignIn = waitingIsSignIn
            waiting = null
            waitingIsSignIn = false
            val main = hosts.navigatorFor(state.mainHostId) ?: return@run
            PagePoolEvents.record("main restarted", "url" to if (wasSignIn) "sign-in" else target)
            hosts.mainStartOverride = target
            main.reset { hosts.mainStartOverride = null }
        }
    }

    fun cancel() {
        waiting = null
        waitingIsSignIn = false
    }

    fun rebuildAt(url: String) {
        try {
            hosts.mainStartOverride = url
            containers.replaceHost(state.mainHostId)
            containers.capLifecycles(state.mainHostId)
        } finally {
            hosts.mainStartOverride = null
        }
    }
}
