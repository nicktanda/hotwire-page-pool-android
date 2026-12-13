package hotwirepagepool.page

import org.json.JSONObject

/** The JavaScript the pool runs in a page's WebView. */
internal object PageScripts {
    fun shown(firstShow: Boolean = false): String = "window.__pagePoolShown && window.__pagePoolShown($firstShow)"

    /** Tells the page on screen whether it is being left for a page loading behind it, so it holds its own refreshes meanwhile. */
    fun leaving(leaving: Boolean): String = "window.__pagePoolLeaving && window.__pagePoolLeaving($leaving)"

    /** Tells the page the app won't reload it after all, though it said it would, so it keeps what it still owes. */
    const val RELOAD_TURNED_DOWN = "window.__pagePoolReloadTurnedDown && window.__pagePoolReloadTurnedDown()"

    const val HISTORY_BACK = "window.__pagePoolHistoryBack && window.__pagePoolHistoryBack()"

    const val NOT_LOADING_AHEAD = "window.__pagePoolLoadingAhead = false"

    /** Answers "true" when the page has no Turbo visit still under way. */
    const val VISIT_SETTLED = "!(window.Turbo && Turbo.navigator.currentVisit && Turbo.navigator.currentVisit.state === 'started')"

    /**
     * Visits [url] with the page's own Turbo, as a replace, ignoring Turbo's
     * saved copy of it. Answers "false" when the page has no Turbo ready, such
     * as an error page. Out of sight, page-pool.js switches view transitions off until it loads.
     */
    fun visitInPlace(url: String, outOfSight: Boolean = false, ahead: Boolean = false): String {
        val quoted = JSONObject.quote(url)
        val options = JSONObject.quote("""{"action":"replace"}""")
        val noTransition = if (outOfSight) "window.__pagePoolSkipViewTransitions && window.__pagePoolSkipViewTransitions();" else ""
        return "(function() {" +
            "if (!(window.turboNative && window.Turbo)) return false;" +
            "window.__pagePoolLoadingAhead = $ahead;" +
            noTransition +
            "window.__resetInPageSteps && window.__resetInPageSteps();" +
            "var target = new URL($quoted, document.baseURI); target.hash = '';" +
            "Turbo.session.view.snapshotCache.evict(target.href);" +
            "turboNative.visitLocationWithOptionsAndRestorationIdentifier(" +
            "$quoted, $options, Turbo.navigator.restorationIdentifier);" +
            "return true;" +
            "})()"
    }
}
