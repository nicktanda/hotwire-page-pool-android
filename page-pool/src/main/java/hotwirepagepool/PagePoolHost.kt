package hotwirepagepool

import android.webkit.WebView
import android.widget.FrameLayout

/**
 * What the pool tells the rest of the app, which MainActivity passes on to the
 * bottom bar, the spinner and back handling. Keeps the pool from depending on
 * any of them.
 */
interface PagePoolHost {
    /** Where main starts again after the user signs out or switches account. */
    fun initialUrl(): String

    /** The address that signs in with the stored token, or null when there isn't one. */
    fun signInUrl(): String?

    /** Whether there is now a page behind the one on screen, so the pool should handle back. */
    fun onBackChanged(canGoBack: Boolean)

    /** A page came on screen. [url] is where it is, or null for a page still on its first load. */
    fun onPageShown(navigatorName: String, url: String?)

    /** A page went, so anything kept for it, such as its bar config, can go too. */
    fun onPageDropped(navigatorName: String)

    /** Only main is left, as after signing in. */
    fun onPagesReset()

    /** The page loading behind failed and came forward showing its error. */
    fun onVisitError(navigatorName: String)

    /** A page is loading behind the one on screen, whose Hotwire view is [over]; the spinner goes there. */
    fun showLoading(over: FrameLayout)

    fun hideLoading()

    /** The page in [webView] is about to load again from scratch, so a screenshot of it covers it until the new page draws. */
    fun keepShowingWhileReloading(webView: WebView, url: String)
}
