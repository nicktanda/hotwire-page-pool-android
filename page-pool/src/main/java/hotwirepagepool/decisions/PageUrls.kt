package hotwirepagepool.decisions

import android.net.Uri
import hotwirepagepool.PagePoolSettings

/**
 * Whether two addresses are the same page: the same host and path, ignoring a
 * trailing slash, with the same query apart from the parameters the site said to ignore, in any order.
 */
internal fun samePage(left: String?, right: String?): Boolean {
    if (left == null || right == null) return false
    return pageKey(left) == pageKey(right)
}

/** Whether [url] is [address] or a page under it on the same site, as `/timesheets/me/2026-10-28` is under `/timesheets/me`. */
internal fun isUnder(url: String, address: String?): Boolean {
    val base = Uri.parse(address ?: return false)
    val page = Uri.parse(url)
    if (!base.host.equals(page.host, ignoreCase = true)) return false
    val basePath = base.path.orEmpty().trimEnd('/')
    val path = page.path.orEmpty().trimEnd('/')
    return path == basePath || path.startsWith("$basePath/")
}

private fun pageKey(url: String): String {
    val uri = Uri.parse(url)
    val query = uri.queryParameterNames
        .filterNot { it in PagePoolSettings.site.ignoredQueryParams }
        .sorted()
        .joinToString("&") { name -> "$name=${uri.getQueryParameters(name).joinToString(",")}" }
    return "${uri.host}${uri.path?.trimEnd('/')}?$query"
}

/** Whether [url] signs the user in. These addresses carry the user's token, so they are never logged or saved. */
internal fun isSignInAddress(url: String): Boolean {
    val path = Uri.parse(url).path ?: return false
    return PagePoolSettings.site.signInPaths.any { path.contains(it) }
}

/**
 * Whether [url] is on the app's own origin. Any frame inside a
 * page can call the pool's JavaScript interface, so addresses are checked.
 */
internal fun isAppUrl(url: String): Boolean = PagePoolSettings.isAppUrl(url)

/** A WebView with no web page yet counts as the same site, leaving the page's own script to decide. */
internal fun sameSite(shownAt: String?, url: String): Boolean {
    val from = Uri.parse(shownAt ?: return true)
    if (from.scheme != "https" && from.scheme != "http") return true
    val to = Uri.parse(url)
    return from.scheme == to.scheme && from.host.equals(to.host, ignoreCase = true) && from.port == to.port
}
