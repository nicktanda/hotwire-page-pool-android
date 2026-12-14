package hotwirepagepool

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import androidx.activity.OnBackPressedCallback
import androidx.webkit.WebViewCompat
import dev.hotwire.core.turbo.errors.VisitError
import dev.hotwire.core.turbo.session.Session
import dev.hotwire.core.turbo.webview.HotwireWebChromeClient
import dev.hotwire.navigation.destinations.HotwireDestinationDeepLink
import dev.hotwire.navigation.fragments.HotwireWebFragment
import hotwirepagepool.page.PageCallToken
import hotwirepagepool.page.PagePoolInterface
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Hotwire's web fragment, hooked up to the page pool. Apps with their own web fragment extend this one instead of
 * HotwireWebFragment.
 */
@HotwireDestinationDeepLink(uri = "hotwire://fragment/web")
open class PagePoolWebFragment : HotwireWebFragment() {
    companion object {
        private const val SCRIPTS = "hotwire-page-pool"
        internal val PAGE_SCRIPTS = listOf("page-pool.js", "page-pool-navigation.js")
        internal const val VISITS_SCRIPT = "page-pool-visits.js"

        private val registeredActivities = WeakHashMap<WebView, WeakReference<android.app.Activity>>()
        private val pageTokens = WeakHashMap<WebView, PageCallToken>()

        internal fun claimJavascriptInterface(webView: WebView, activity: android.app.Activity): Boolean {
            if (registeredActivities[webView]?.get() === activity) return false
            registeredActivities[webView] = WeakReference(activity)
            return true
        }
    }

    private val poolActivity: PagePoolActivity? get() = activity as? PagePoolActivity

    private val pagePool: PagePool? get() = poolActivity?.takeUnless { it.isDestroyed }?.pagePool

    private val pageName: String get() = navigator.configuration.name

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? =
        inflater.inflate(R.layout.hotwire_page_pool_web_fragment, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (navigator.session.isRenderProcessGone) pagePool?.onRendererLost()
        registerPagePoolInterface()
        setUpInPageBack()
    }

    override fun onVisitRendered(location: String) {
        super.onVisitRendered(location)
        pagePool?.onRendered(pageName, navigator.session.webView.url ?: location)
    }

    override fun onVisitCompleted(location: String, completedOffline: Boolean) {
        super.onVisitCompleted(location, completedOffline)
        inPageBack?.sync()
        readAsset(VISITS_SCRIPT)?.let { navigator.session.webView.evaluateJavascript(it, null) }
        pagePool?.onPageChanged(pageName, navigator.session.webView.url ?: location)
    }

    override fun onVisitErrorReceived(location: String, error: VisitError) {
        if (pagePool?.takeFailedRefresh(pageName) == true) return

        val currentHost = Uri.parse(navigator.session.webView.url ?: "").host
        val visitHost = Uri.parse(location).host
        if (currentHost != null && visitHost != null && currentHost != visitHost) {
            navigator.session.reset()
            navigator.route(location)
            return
        }

        pagePool?.onLoadFailed(pageName, navigator.session.webView.url ?: location)
        super.onVisitErrorReceived(location, error)
    }

    override fun createWebChromeClient(): HotwireWebChromeClient = OutOfSightChromeClient(this, navigator.session)

    /** On screen means the page the person is looking at. Pages kept out of sight are still running. */
    fun isOnScreen(): Boolean = isAdded && pagePool?.isCurrent(pageName) == true

    /** In use means on screen or loading behind it, since some pages ask for location while still loading. */
    fun isInUse(): Boolean = isAdded && pagePool?.isInUse(pageName) == true

    /**
     * Registered once per WebView, not once per fragment: Android only binds interfaces at page load, so registering
     * again under a live page leaves its calls doing nothing. The scripts run as each page starts, on the app's own
     * origin only, so they see its first requests and frames.
     */
    @SuppressLint("JavascriptInterface")
    private fun registerPagePoolInterface() {
        val activity = poolActivity ?: return
        if (!PagePoolActivity.runsPagePool()) return
        val webView = navigator.session.webView
        if (!claimJavascriptInterface(webView, activity)) return
        val firstTime = !pageTokens.containsKey(webView)
        val token = pageTokens.getOrPut(webView) { PageCallToken() }

        val bridge = PagePoolInterface(pageName, token) { activity.takeUnless { it.isDestroyed }?.pagePool }
        webView.addJavascriptInterface(bridge, PagePoolInterface.NAME)
        if (!firstTime) return
        val origins = PagePoolSettings.originRules
        if (origins.isEmpty()) return
        WebViewCompat.addDocumentStartJavaScript(webView, bridge.pageScript(), origins)
        PAGE_SCRIPTS.mapNotNull(::readAsset).forEach { WebViewCompat.addDocumentStartJavaScript(webView, it, origins) }
    }

    /** Steps back within the page's own history, as through a calendar's weeks, before the pool takes back to the page behind. */
    private inner class InPageBack : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val webView = navigator.session.webView
            if (webView.hasHistoryBehind()) webView.evaluateJavascript("history.back()", null)
            webView.post { sync() }
        }

        fun sync() {
            if (view == null) return
            isEnabled = isResumed && pagePool?.switchedOn == true && navigator.session.webView.hasHistoryBehind()
        }
    }

    private var inPageBack: InPageBack? = null

    private fun setUpInPageBack() {
        val callback = InPageBack()
        inPageBack = callback
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, callback)
    }

    override fun onResume() {
        super.onResume()
        inPageBack?.sync()
    }

    override fun onPause() {
        super.onPause()
        inPageBack?.sync()
    }

    /** Hotwire's bridge only releases this screen when its WebView moves, so a screen destroyed still holding it would leak the activity. */
    override fun onDestroy() {
        onWebViewDetached(navigator.session.webView)
        super.onDestroy()
    }

    private fun WebView.hasHistoryBehind(): Boolean = copyBackForwardList().currentIndex > 0

    private fun readAsset(name: String): String? = try {
        requireContext().assets.open("$SCRIPTS/$name").bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        PagePoolEvents.fallback("page script missing", "script" to name)
        null
    }

    /** Dialogs, permission prompts and pickers only come from the page the person is using. */
    open class OutOfSightChromeClient(private val fragment: PagePoolWebFragment, session: Session) : HotwireWebChromeClient(session) {
        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean =
            dismissedOutOfSight(result) || super.onJsAlert(view, url, message, result)

        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean =
            dismissedOutOfSight(result) || super.onJsConfirm(view, url, message, result)

        override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult?): Boolean =
            dismissedOutOfSight(result) || super.onJsPrompt(view, url, message, defaultValue, result)

        override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
            if (fragment.isOnScreen() || fragment.pagePool?.switchedOn != true) return super.onJsBeforeUnload(view, url, message, result)
            result?.confirm()
            return true
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
            if (fragment.pagePool?.switchedOn == true && !fragment.isInUse()) return callback?.invoke(origin, false, false) ?: Unit
            super.onGeolocationPermissionsShowPrompt(origin, callback)
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            if (fragment.pagePool?.switchedOn == true && !fragment.isInUse()) return request.deny()
            super.onPermissionRequest(request)
        }

        override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams): Boolean {
            if (fragment.pagePool?.switchedOn == true && !fragment.isOnScreen()) {
                filePathCallback.onReceiveValue(null)
                return true
            }
            return super.onShowFileChooser(webView, filePathCallback, fileChooserParams)
        }

        private fun dismissedOutOfSight(result: JsResult?): Boolean {
            if (fragment.pagePool?.switchedOn != true || fragment.isOnScreen()) return false
            result?.cancel()
            return true
        }
    }
}
