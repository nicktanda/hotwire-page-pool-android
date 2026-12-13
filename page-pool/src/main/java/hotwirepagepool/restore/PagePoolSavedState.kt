package hotwirepagepool.restore

import android.os.Bundle
import hotwirepagepool.decisions.StackEntry
import hotwirepagepool.decisions.isSignInAddress
import java.time.LocalDate

/** Where and when a page was opened, saved so its tab still finds it after the app is recreated. */
internal data class Opening(val openedFor: String?, val landedOn: String?, val openedOn: LocalDate?)

/**
 * What the pool saves when the activity is recreated: the page on screen,
 * main's page and the back stack. A sign-in address carries the user's token,
 * so it is never saved.
 */
internal data class PagePoolSavedState(
    val currentHostId: Int,
    val currentUrl: String?,
    val mainUrl: String?,
    val stack: List<StackEntry>,
    val mainRestart: String?,
    val mainRestartIsSignIn: Boolean,
    val currentOpening: Opening?,
    val mainOpening: Opening?
) {
    companion object {
        private const val CURRENT_URL = "page_pool_current_url"
        private const val MAIN_URL = "page_pool_main_url"
        private const val STACK_URLS = "page_pool_stack_urls"
        private const val STACK_HOSTS = "page_pool_stack_hosts"
        private const val CURRENT = "page_pool_current"
        private const val MAIN_RESTART = "page_pool_main_restart"
        private const val MAIN_RESTART_SIGN_IN = "page_pool_main_restart_sign_in"
        private const val CURRENT_OPENING = "page_pool_current_opening"
        private const val MAIN_OPENING = "page_pool_main_opening"
        private const val OPENED_FOR = "opened_for"
        private const val LANDED_ON = "landed_on"
        private const val OPENED_ON = "opened_on"

        fun readFrom(saved: Bundle, mainHostId: Int): PagePoolSavedState {
            val stackUrls = saved.getStringArrayList(STACK_URLS).orEmpty()
            val stackHosts = saved.getIntArray(STACK_HOSTS) ?: IntArray(0)
            return PagePoolSavedState(
                currentHostId = saved.getInt(CURRENT, mainHostId),
                currentUrl = saved.getString(CURRENT_URL),
                mainUrl = saved.getString(MAIN_URL),
                stack = stackUrls.mapIndexed { index, url -> StackEntry(url, stackHosts[index]) },
                mainRestart = saved.getString(MAIN_RESTART),
                mainRestartIsSignIn = saved.getBoolean(MAIN_RESTART_SIGN_IN),
                currentOpening = saved.getBundle(CURRENT_OPENING)?.let(::readOpening),
                mainOpening = saved.getBundle(MAIN_OPENING)?.let(::readOpening)
            )
        }

        private fun readOpening(opening: Bundle): Opening {
            val openedOn = if (opening.containsKey(OPENED_ON)) LocalDate.ofEpochDay(opening.getLong(OPENED_ON)) else null
            return Opening(opening.getString(OPENED_FOR), opening.getString(LANDED_ON), openedOn)
        }

        private fun saveable(url: String?): String? = url?.takeUnless(::isSignInAddress)

        private fun writeOpening(opening: Opening?): Bundle = Bundle().apply {
            opening ?: return@apply
            saveable(opening.openedFor)?.let { putString(OPENED_FOR, it) }
            saveable(opening.landedOn)?.let { putString(LANDED_ON, it) }
            opening.openedOn?.let { putLong(OPENED_ON, it.toEpochDay()) }
        }
    }

    fun writeTo(outState: Bundle) {
        saveable(currentUrl)?.let { outState.putString(CURRENT_URL, it) }
        saveable(mainUrl)?.let { outState.putString(MAIN_URL, it) }
        val entries = stack.filterNot { isSignInAddress(it.url) }
        outState.putStringArrayList(STACK_URLS, ArrayList(entries.map { it.url }))
        outState.putIntArray(STACK_HOSTS, entries.map { it.hostId }.toIntArray())
        outState.putInt(CURRENT, currentHostId)
        mainRestart?.let { outState.putString(MAIN_RESTART, it) }
        if (mainRestartIsSignIn) outState.putBoolean(MAIN_RESTART_SIGN_IN, true)
        outState.putBundle(CURRENT_OPENING, writeOpening(currentOpening))
        outState.putBundle(MAIN_OPENING, writeOpening(mainOpening))
    }
}
