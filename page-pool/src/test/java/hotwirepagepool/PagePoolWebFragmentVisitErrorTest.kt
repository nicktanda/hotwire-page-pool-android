package hotwirepagepool

import dev.hotwire.core.turbo.errors.WebError
import dev.hotwire.core.turbo.session.Session
import dev.hotwire.core.turbo.webview.HotwireWebView
import dev.hotwire.navigation.navigator.Navigator
import dev.hotwire.navigation.navigator.NavigatorConfiguration
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a failed visit tells the pool, and when it forces a cold boot on another domain instead. */
@RunWith(RobolectricTestRunner::class)
class PagePoolWebFragmentVisitErrorTest {

    private val currentUrl = "https://app.example.com/app/overview"
    private val otherDomainUrl = "https://other.example.com/app/overview"

    // A page other than main, so the test fails if the error is reported for the wrong one.
    private val pageName = "page-0"

    private lateinit var pagePool: PagePool
    private lateinit var navigator: Navigator
    private lateinit var session: Session

    private fun fragmentAt(webViewUrl: String?, refreshFailed: Boolean = false): PagePoolWebFragment {
        pagePool = mockk(relaxUnitFun = true)
        every { pagePool.takeFailedRefresh(any()) } returns refreshFailed
        val activity = mockk<TestPagePoolActivity>()
        every { activity.pagePool } returns pagePool
        every { activity.isDestroyed } returns false

        val webView = mockk<HotwireWebView>()
        every { webView.url } returns webViewUrl
        session = mockk(relaxed = true)
        every { session.webView } returns webView
        navigator = mockk(relaxed = true)
        every { navigator.session } returns session
        every { navigator.configuration } returns NavigatorConfiguration(pageName, currentUrl, 0)

        val fragment = mockk<PagePoolWebFragment>()
        every { fragment.navigator } returns navigator
        every { fragment.activity } returns activity
        every { fragment getProperty "poolActivity" } answers { callOriginal() }
        every { fragment getProperty "pagePool" } answers { callOriginal() }
        every { fragment getProperty "pageName" } answers { callOriginal() }
        every { fragment.onVisitErrorReceived(any(), any()) } answers { callOriginal() }
        return fragment
    }

    @Test
    fun `a cross-origin failure forces a cold boot on the other domain, without telling the pool the page failed`() {
        val fragment = fragmentAt(currentUrl)

        fragment.onVisitErrorReceived(otherDomainUrl, WebError.HostLookup)

        verify { session.reset() }
        verify { navigator.route(otherDomainUrl) }
        verify(exactly = 0) { pagePool.onLoadFailed(any(), any()) }
    }

    @Test
    fun `a same-origin failure is reported to the pool for its page`() {
        val fragment = fragmentAt(currentUrl)

        // This path falls through to super.onVisitErrorReceived, which needs a fully attached fragment
        // this test deliberately does not build. Super runs after the pool is told, so letting it fail here still proves the order.
        runCatching { fragment.onVisitErrorReceived("$currentUrl/missing", WebError.HostLookup) }

        verify { pagePool.onLoadFailed(pageName, currentUrl) }
        verify(exactly = 0) { navigator.route(any()) }
    }

    @Test
    fun `a kept page that fails to refresh itself keeps what it was showing`() {
        val fragment = fragmentAt(currentUrl, refreshFailed = true)

        fragment.onVisitErrorReceived(otherDomainUrl, WebError.HostLookup)

        verify(exactly = 0) { pagePool.onLoadFailed(any(), any()) }
        verify(exactly = 0) { navigator.route(any()) }
        verify(exactly = 0) { session.reset() }
    }
}
