package hotwirepagepool.page

/** What a page's JavaScript interface may ask of the pool. An interface, so tests can use a fake. */
interface PagePoolControls {
    /** Whether the site has the pool switched on. Read off the main thread by the JavaScript interface. */
    val switchedOn: Boolean
    fun isCurrent(navigatorName: String): Boolean
    fun leftScreenForALoad(navigatorName: String): Boolean
    fun canGoBackFromAnyThread(): Boolean
    fun navigate(url: String)
    fun back(): Boolean
    fun onPageLoaded(navigatorName: String, owner: String, keep: Boolean, enabled: Boolean)
    fun onPreloadsListed(navigatorName: String, paths: String)
    fun backFrom(navigatorName: String)
    fun onRefreshingInPlace(navigatorName: String)
    fun onRefreshEnded(navigatorName: String)
    fun onTyping(navigatorName: String, typing: Boolean)
    fun onPageSettled(navigatorName: String, settled: Boolean)
    fun onDataChanged(navigatorName: String)
    fun onLookChanged(navigatorName: String)
    fun onLoadFailed(navigatorName: String, url: String)
    fun reloadPage(navigatorName: String)
    fun onPageInvalidated(navigatorName: String, url: String)
    fun hasPendingLoad(): Boolean
    fun cancelLoad()
}
