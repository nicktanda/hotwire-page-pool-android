package hotwirepagepool.page

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import hotwirepagepool.page.PageCallToken
import hotwirepagepool.PagePoolEvents
import hotwirepagepool.PagePoolSettings
import hotwirepagepool.decisions.isAppUrl

/**
 * The JavaScript interface each page uses to talk to the pool, one per WebView.
 * Only the page on screen is answered, so a page out of sight can't change what
 * is on screen. Every call must carry the WebView's [token]; see [PageCallToken].
 */
class PagePoolInterface(
    private val navigatorName: String,
    private val token: PageCallToken = PageCallToken(),
    private val pool: () -> PagePoolControls?
) {
    companion object {
        const val NAME = "__PagePoolNative"
        const val BACK_TO_PAGE = 1
        const val NOTHING_BEHIND = 0
        const val BACK_LEFT_TO_PAGE = -1
    }

    fun pageScript(): String = """
        (function() {
            ${token.scriptStart()}
            if (window.PagePool) return;
            var app = window.$NAME;
            if (!app) return;
            window.PagePool = {
                get scope() { return app.scope(token); },
                configure: function(json) { app.configure(token, String(json)); },
                navigate: function(url) { return app.navigate(token, String(url)); },
                pageLoaded: function(owner, keep, enabled) { app.pageLoaded(token, String(owner), Boolean(keep), Boolean(enabled)); },
                refreshingInPlace: function() { app.refreshingInPlace(token); },
                refreshEnded: function() { app.refreshEnded(token); },
                typing: function(typing) { app.typing(token, Boolean(typing)); },
                dataChanged: function() { app.dataChanged(token); },
                lookChanged: function() { app.lookChanged(token); },
                visitFailed: function(url) { app.visitFailed(token, String(url)); },
                reloadPage: function() { return app.reloadPage(token); },
                abandonLoad: function() { app.abandonLoad(token); },
                cancelLoad: function() { return app.cancelLoad(token); },
                back: function() { return app.back(token); },
                canGoBack: function() { var answer = app.canGoBack(token); return answer < 0 ? null : answer > 0; },
                preload: function(paths) { app.preload(token, String(paths)); },
                pageSettled: function(settled) { app.pageSettled(token, Boolean(settled)); },
                pageInvalidated: function(url) { return app.pageInvalidated(token, String(url)); }
            };
        })();
    """.trimIndent()

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun poolFor(token: String?, whileOn: Boolean = false): PagePoolControls? {
        if (!this.token.matches(token)) return null
        return pool()?.takeIf { !whileOn || it.switchedOn }
    }

    private fun forward(token: String?, whileOn: Boolean = false, call: (PagePoolControls) -> Unit) {
        val pool = poolFor(token, whileOn) ?: return
        mainHandler.post { call(pool) }
    }

    /** Hands the visit to [url] to the pool. Returns false when the pool won't take it, which leaves it to the page's own Turbo. */
    @JavascriptInterface
    fun navigate(token: String?, url: String): Boolean {
        val pool = poolFor(token, whileOn = true) ?: return false
        if (!isAppUrl(url)) return false
        if (!pool.isCurrent(navigatorName) && !pool.leftScreenForALoad(navigatorName)) return false

        mainHandler.post {
            if (pool.isCurrent(navigatorName) || pool.leftScreenForALoad(navigatorName)) {
                pool.navigate(url)
            } else {
                PagePoolEvents.fallback("visit dropped, its page left the screen", "page" to navigatorName, "url" to url)
            }
        }
        return true
    }

    /** The site's page-pool-config, which every page of the app carries. Read straight away, as the pool needs it before it switches on. */
    @JavascriptInterface
    fun configure(token: String?, json: String) {
        if (!this.token.matches(token)) return
        PagePoolSettings.read(json)
    }

    /** The app's scope, so a page without the site's markers can tell whether it should have had them. */
    @JavascriptInterface
    fun scope(token: String?): String {
        if (!this.token.matches(token)) return ""
        return PagePoolSettings.site.scope
    }

    @JavascriptInterface
    fun pageLoaded(token: String?, owner: String, keep: Boolean, enabled: Boolean) =
        forward(token) { it.onPageLoaded(navigatorName, owner, keep, enabled) }

    /** Checked on the main thread, because the first page of a launch only switches the pool on once its pageLoaded call has run there. */
    @JavascriptInterface
    fun preload(token: String?, paths: String) = forward(token) { pool ->
        if (pool.switchedOn && pool.isCurrent(navigatorName)) pool.onPreloadsListed(navigatorName, paths)
    }

    @JavascriptInterface
    fun refreshingInPlace(token: String?) = forward(token) { it.onRefreshingInPlace(navigatorName) }

    /** The page's refresh in place was overtaken by another visit, so a failure from now on is that visit's. */
    @JavascriptInterface
    fun refreshEnded(token: String?) = forward(token) { it.onRefreshEnded(navigatorName) }

    @JavascriptInterface
    fun typing(token: String?, typing: Boolean) = forward(token) { it.onTyping(navigatorName, typing) }

    @JavascriptInterface
    fun pageSettled(token: String?, settled: Boolean) = forward(token) { it.onPageSettled(navigatorName, settled) }

    @JavascriptInterface
    fun dataChanged(token: String?) = forward(token) { it.onDataChanged(navigatorName) }

    @JavascriptInterface
    fun lookChanged(token: String?) = forward(token) { it.onLookChanged(navigatorName) }

    /** A visit the page made failed at [url]. Hotwire only knows the address the page's screen was opened at, so the page reports it. */
    @JavascriptInterface
    fun visitFailed(token: String?, url: String) {
        if (isAppUrl(url)) forward(token) { it.onLoadFailed(navigatorName, url) }
    }

    /** Turbo wants a full reload, as after a deploy, which the pool makes at [url] rather than where Hotwire last visited. */
    @JavascriptInterface
    fun pageInvalidated(token: String?, url: String): Boolean {
        val pool = poolFor(token, whileOn = true) ?: return false
        if (!isAppUrl(url)) return false
        mainHandler.post { pool.onPageInvalidated(navigatorName, url) }
        return true
    }

    /** Answers whether the page will be loaded again, which only the page on screen is, and not while a page loads behind it. */
    @JavascriptInterface
    fun reloadPage(token: String?): Boolean {
        val pool = poolFor(token) ?: return false
        if (!pool.isCurrent(navigatorName) || pool.hasPendingLoad()) return false
        mainHandler.post { pool.reloadPage(navigatorName) }
        return true
    }

    /**
     * The user moved on within this page, so a page still loading behind it is
     * cancelled. A load that has already finished is left alone, since this
     * isn't a back. Checked again on the main thread, as by then the page may have left the screen.
     */
    @JavascriptInterface
    fun abandonLoad(token: String?) {
        val pool = poolFor(token, whileOn = true) ?: return
        if (!pool.isCurrent(navigatorName) || !pool.hasPendingLoad()) return

        mainHandler.post { if (pool.switchedOn && pool.isCurrent(navigatorName) && pool.hasPendingLoad()) pool.cancelLoad() }
    }

    @JavascriptInterface
    fun cancelLoad(token: String?): Boolean {
        val pool = poolFor(token, whileOn = true) ?: return false
        if (!pool.isCurrent(navigatorName) || !pool.hasPendingLoad()) return false

        mainHandler.post { pool.backFrom(navigatorName) }
        return true
    }

    // Parity deviation: iOS also answers back, and takes it, from a page that
    // has just left the screen for a page loading behind; Android only from
    // the page on screen.
    /**
     * Where the page header's back arrow goes, in one call so the answer comes
     * from one moment: [BACK_TO_PAGE] when back has a page to go to,
     * [NOTHING_BEHIND] when it hasn't, and [BACK_LEFT_TO_PAGE] when the pool
     * leaves back to the page's own history.
     */
    @JavascriptInterface
    fun canGoBack(token: String?): Int {
        val pool = poolFor(token, whileOn = true) ?: return BACK_LEFT_TO_PAGE
        if (!pool.isCurrent(navigatorName)) return BACK_LEFT_TO_PAGE
        return if (pool.canGoBackFromAnyThread()) BACK_TO_PAGE else NOTHING_BEHIND
    }

    @JavascriptInterface
    fun back(token: String?): Boolean {
        val pool = poolFor(token, whileOn = true) ?: return false
        if (!pool.isCurrent(navigatorName) || !pool.canGoBackFromAnyThread()) return false

        mainHandler.post { pool.backFrom(navigatorName) }
        return true
    }
}
