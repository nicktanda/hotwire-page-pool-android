package hotwirepagepool

/** A pool host for tests, recording what the pool tells it. */
class TestPagePoolActivity : PagePoolActivity() {
    override val startLocation = START_LOCATION

    val shown = mutableListOf<Pair<String, String?>>()
    val dropped = mutableListOf<String>()
    var resets = 0
    val visitErrors = mutableListOf<String>()
    val keptWhileReloading = mutableListOf<String>()
    var canGoBack = false

    override fun signInUrl(): String? = storedSignIn

    override fun onBackChanged(canGoBack: Boolean) {
        this.canGoBack = canGoBack
        super.onBackChanged(canGoBack)
    }

    override fun onPageShown(navigatorName: String, url: String?) {
        shown += navigatorName to url
    }

    override fun onPageDropped(navigatorName: String) {
        dropped += navigatorName
    }

    override fun onPagesReset() {
        resets++
    }

    override fun onVisitError(navigatorName: String) {
        visitErrors += navigatorName
    }

    override fun keepShowingWhileReloading(webView: android.webkit.WebView, url: String) {
        keptWhileReloading += url
    }

    companion object {
        /** The sign-in an app keeps outside the activity, as with a stored token, so a recreated activity still has it. */
        var storedSignIn: String? = null

        const val ORIGIN = "https://app.example.com"
        const val START_LOCATION = "$ORIGIN/app/home"
        const val SPARE_PATH = "/app/page_pool/spare"
        const val SIGN_IN_WITH_TOKEN = "/login/auth_from_access_token/"
        const val SIGN_IN_WITH_MAGIC_LINK = "/login/auth_from_dynamic_magic_link/"

        val CONFIG = """
            {
              "scope": "/app/",
              "sparePath": "$SPARE_PATH",
              "signInPaths": ["$SIGN_IN_WITH_TOKEN", "$SIGN_IN_WITH_MAGIC_LINK"],
              "ignoredQueryParams": ["locale", "time_format"]
            }
        """.trimIndent()

        /** The site as the tests' pages describe it, which every pool test runs against. */
        fun configureSite() {
            PagePoolSettings.trustOriginOf(START_LOCATION)
            PagePoolSettings.read(CONFIG)
        }

        fun signInWithTokenUrl(token: String) = "$ORIGIN/app$SIGN_IN_WITH_TOKEN$token"

        fun signInWithMagicLinkUrl(token: String) = "$ORIGIN/app$SIGN_IN_WITH_MAGIC_LINK" + android.net.Uri.encode(token)

        fun spareUrl() = ORIGIN + SPARE_PATH
    }
}
