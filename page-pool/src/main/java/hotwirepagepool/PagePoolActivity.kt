package hotwirepagepool

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.webkit.WebViewFeature
import dev.hotwire.core.config.Hotwire
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.config.defaultFragmentDestination
import dev.hotwire.navigation.config.registerFragmentDestinations
import dev.hotwire.navigation.fragments.HotwireWebBottomSheetFragment
import dev.hotwire.navigation.fragments.HotwireWebFragment
import dev.hotwire.navigation.navigator.NavigatorConfiguration
import hotwirepagepool.containers.PageHosts

/**
 * A Hotwire Native activity with the page pool. Extend it in place of HotwireActivity and give it a start location;
 * the site's page-pool-config does the rest.
 */
abstract class PagePoolActivity : HotwireActivity(), PagePoolHost {
    abstract val startLocation: String

    val pagePool: PagePool by lazy { PagePool(this, this, ::mainConfiguration) }

    private val poolBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            pagePool.back()
        }
    }

    private var spinner: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        PagePoolSettings.trustOriginOf(startLocation)
        PagePoolSettings.debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        identifyWebViews()
        useThePoolsWebFragment()
        pagePool.restore(savedInstanceState)
        super.onCreate(savedInstanceState)
        setContentView()
        onBackPressedDispatcher.addCallback(poolBack)
        pagePool.applyRestoredState()
    }

    /** Lays out the pages. An app with its own chrome, such as a native tab bar, includes @layout/hotwire_page_pool_pages in its own layout. */
    protected open fun setContentView() {
        setContentView(R.layout.hotwire_page_pool_pages)
    }

    override fun navigatorConfigurations(): List<NavigatorConfiguration> = pagePool.configurations()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pagePool.save(outState)
    }

    override fun onStart() {
        super.onStart()
        pagePool.onStart()
    }

    override fun onStop() {
        pagePool.onStop()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        pagePool.onTrimMemory(level)
    }

    override fun onDestroy() {
        pagePool.onDestroy()
        super.onDestroy()
    }

    /** Opens [url] from outside the app, such as a notification, so back returns to the page the person was on. */
    fun openFromOutside(url: String) {
        pagePool.onOpenedFromOutside()
        if (pagePool.switchedOn && PagePoolSettings.isAppUrl(url)) {
            pagePool.navigateFresh(url)
        } else {
            delegate.currentNavigator?.route(url)
        }
    }

    override fun initialUrl(): String = startLocation

    override fun signInUrl(): String? = null

    override fun onBackChanged(canGoBack: Boolean) {
        poolBack.isEnabled = canGoBack
    }

    override fun onPageShown(navigatorName: String, url: String?) = Unit

    override fun onPageDropped(navigatorName: String) = Unit

    override fun onPagesReset() = Unit

    override fun onVisitError(navigatorName: String) = Unit

    override fun showLoading(over: FrameLayout) {
        hideLoading()
        spinner = ProgressBar(this).also { bar ->
            over.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
    }

    override fun hideLoading() {
        spinner?.let { (it.parent as? FrameLayout)?.removeView(it) }
        spinner = null
    }

    override fun keepShowingWhileReloading(webView: WebView, url: String) = Unit

    private fun mainConfiguration() = NavigatorConfiguration(
        name = PageHosts.MAIN_NAVIGATOR,
        startLocation = startLocation,
        navigatorHostId = PageHosts.MAIN_HOST_ID
    )

    private fun identifyWebViews() {
        if (!runsPagePool()) return
        val prefix = Hotwire.config.applicationUserAgentPrefix.orEmpty().trim()
        if (PagePoolRules.USER_AGENT_TOKEN in prefix) return
        Hotwire.config.applicationUserAgentPrefix = listOf(prefix, PagePoolRules.USER_AGENT_TOKEN).filter(String::isNotEmpty).joinToString(" ")
    }

    private fun useThePoolsWebFragment() {
        if (Hotwire.defaultFragmentDestination != HotwireWebFragment::class) return
        Hotwire.defaultFragmentDestination = PagePoolWebFragment::class
        Hotwire.registerFragmentDestinations(PagePoolWebFragment::class, HotwireWebBottomSheetFragment::class)
    }

    companion object {
        /** Only a WebView that can run scripts before the page's own gets the pool. Asking can throw while the WebView updates. */
        fun runsPagePool(): Boolean = try {
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        } catch (e: Exception) {
            false
        }
    }
}
