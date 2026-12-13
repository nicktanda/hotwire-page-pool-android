package hotwirepagepool

import android.net.Uri
import org.json.JSONObject

/** The app's own origin, and what the site said about itself in its page-pool-config. */
object PagePoolSettings {
    data class Site(
        val scope: String = "",
        val sparePath: String? = null,
        val signInPaths: List<String> = emptyList(),
        val ignoredQueryParams: Set<String> = emptySet()
    )

    @Volatile
    var origin: Uri? = null
        private set

    @Volatile
    var site: Site = Site()
        private set

    @Volatile
    var debug: Boolean = false
        internal set

    fun trustOriginOf(startUrl: String) {
        val uri = Uri.parse(startUrl)
        origin = Uri.Builder().scheme(uri.scheme).encodedAuthority(uri.encodedAuthority).build()
    }

    fun isAppUrl(url: String): Boolean {
        val trusted = origin ?: return false
        val uri = Uri.parse(url)
        return uri.scheme == trusted.scheme && uri.encodedAuthority.equals(trusted.encodedAuthority, ignoreCase = true)
    }

    val originRules: Set<String> get() = setOfNotNull(origin?.toString())

    fun spareUrl(): String? {
        val path = site.sparePath ?: return null
        return origin?.buildUpon()?.encodedPath(path)?.build()?.toString()
    }

    fun isInScope(path: String): Boolean = site.scope.isNotEmpty() && path.startsWith(site.scope)

    internal fun read(json: String) {
        val config = try {
            JSONObject(json)
        } catch (e: Exception) {
            return
        }
        site = Site(
            scope = config.optString("scope", ""),
            sparePath = config.optString("sparePath", "").takeIf { it.startsWith("/") },
            signInPaths = config.optJSONArray("signInPaths").strings(),
            ignoredQueryParams = config.optJSONArray("ignoredQueryParams").strings().toSet()
        )
    }

    internal fun reset() {
        origin = null
        site = Site()
    }

    private fun org.json.JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotEmpty) }
}
