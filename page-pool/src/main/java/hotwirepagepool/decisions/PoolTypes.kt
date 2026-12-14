package hotwirepagepool.decisions

import java.time.LocalDate

/**
 * A page the pool is keeping alive, in the container [hostId].
 *
 * Some pages redirect as soon as they open: a calendar tab opens the calendar
 * and lands on this week's address. So that tapping the tab again finds this
 * page, it also counts as being at the address it was opened for, [openedFor],
 * until the user moves it somewhere other than where it landed, [landedOn].
 */
data class LivePage(
    val hostId: Int,
    var url: String?,
    var lastShownAt: Long,
    var openedFor: String? = null,
    var landedOn: String? = null,
    var openedOn: LocalDate? = null
) {
    /**
     * Whether this page is at [address]. The address it was opened for only
     * counts on the day it was opened, since tomorrow the same tab redirects
     * to a different week.
     */
    fun isAt(address: String, today: LocalDate): Boolean = samePage(url, address) || (openedOn == today && samePage(openedFor, address))

    fun openFor(address: String, today: LocalDate) {
        url = address
        openedFor = address
        landedOn = null
        openedOn = today
    }

    fun forgetAddress() {
        url = null
        openedFor = null
        landedOn = null
        openedOn = null
    }
}

/** One step in the app's back stack: the page at [url], kept in the container [hostId]. */
data class StackEntry(val url: String, var hostId: Int)

/** What the pool should do for a navigation, as decided by [PagePoolState]. */
sealed interface PoolAction {
    /** The page is already alive in [hostId]: bring it on screen. */
    data class Show(val hostId: Int) : PoolAction

    /** Load [url] into [hostId], opening a new container for it when [create] is true. [warm] when [hostId] is the spare WebView kept ready. */
    data class Load(val hostId: Int, val url: String, val create: Boolean, val warm: Boolean = false) : PoolAction

    /** Cancel the page loading behind in [hostId], and stay on the page on screen. */
    data class Cancel(val hostId: Int) : PoolAction
}
