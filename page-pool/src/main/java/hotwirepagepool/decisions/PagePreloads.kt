package hotwirepagepool.decisions

import hotwirepagepool.PagePoolRules

/**
 * The pages the site says come next, such as the tab bar's tabs. Each loads once a session, so one that memory took back
 * doesn't load again and again. One that failed, or whose WebView a tap took before anyone saw it, may load again.
 */
internal class PagePreloads {
    private var wanted: List<String> = emptyList()
    private val loaded = mutableSetOf<String>()

    private val failedSinceTheLastPage = mutableSetOf<String>()

    private val failures = mutableMapOf<String, Int>()

    /** After the renderer was lost, often to free memory, nothing loads ahead again until the session changes. */
    private var stopped = false

    fun set(urls: List<String>) {
        wanted = urls
    }

    fun next(live: (String) -> Boolean): String? = if (stopped) {
        null
    } else {
        wanted.firstOrNull { url -> loaded.none { samePage(it, url) } && !live(url) }
    }

    fun stopForTheSession() {
        stopped = true
    }

    /** A failed page may load ahead again once the person moves on, up to [PagePoolRules.PRELOAD_TRIES] times a session. */
    fun failed(url: String) {
        val listed = listedAs(url) ?: return
        failures[listed] = (failures[listed] ?: 0) + 1
        failedSinceTheLastPage += listed
    }

    fun tryFailedAgain() {
        failedSinceTheLastPage
            .filter { (failures[it] ?: 0) < PagePoolRules.PRELOAD_TRIES }
            .forEach { url -> loaded.removeAll { samePage(it, url) } }
        failedSinceTheLastPage.clear()
    }

    private fun listedAs(url: String): String? = wanted.firstOrNull { samePage(it, url) }

    /** A listed page the site redirected elsewhere still counts, as a calendar page is to today's date. */
    fun lists(page: LivePage, today: java.time.LocalDate): Boolean = wanted.any { page.isAt(it, today) }

    fun loading(url: String) {
        loaded += url
    }

    fun loadAgain(url: String) {
        val listed = listedAs(url) ?: return
        loaded.removeAll { samePage(it, listed) }
    }

    fun forgetSession() {
        stopped = false
        startOver()
    }

    /** As when the site switches the pool off. Loading ahead stopped after a renderer loss stays stopped, as the session hasn't changed. */
    fun startOver() {
        wanted = emptyList()
        loaded.clear()
        failedSinceTheLastPage.clear()
        failures.clear()
    }
}
