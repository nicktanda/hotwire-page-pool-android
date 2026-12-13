package hotwirepagepool

import androidx.lifecycle.Lifecycle

/**
 * Holds work that uses Hotwire's navigation until the activity is started.
 * Hotwire commits fragments in ways that crash once the activity has stopped.
 */
internal class StartedWork(private val lifecycle: Lifecycle) {
    private val waiting = mutableListOf<() -> Unit>()

    val isStarted: Boolean get() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    fun run(work: () -> Unit) {
        if (isStarted) work() else waiting += work
    }

    fun runWaiting() {
        val deferred = waiting.toList()
        waiting.clear()
        deferred.forEach { it() }
    }
}
