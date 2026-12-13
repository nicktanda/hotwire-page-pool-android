package hotwirepagepool.loading

import android.os.SystemClock
import hotwirepagepool.PagePoolRules

/**
 * The pages refreshing themselves in place. If a refresh fails soon after it
 * starts, say with no signal, the page keeps what it showed rather than an error.
 */
internal class RefreshesInPlace {
    private val startedAt = mutableMapOf<Int, Long>()

    fun start(hostId: Int) {
        startedAt[hostId] = SystemClock.elapsedRealtime()
    }

    fun end(hostId: Int) {
        startedAt -= hostId
    }

    fun takeFailure(hostId: Int): Boolean {
        val started = startedAt.remove(hostId) ?: return false
        return SystemClock.elapsedRealtime() - started <= PagePoolRules.REFRESH_FAILURE_WINDOW_MS
    }
}
