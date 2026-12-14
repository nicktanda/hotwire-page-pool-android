package hotwirepagepool

import android.webkit.WebView
import android.widget.FrameLayout
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import hotwirepagepool.page.PageScripts
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Refreshing a kept page in place, and loading one again from scratch. */
@RunWith(RobolectricTestRunner::class)
class PagePoolRefreshTest : PagePoolAppTest() {
    @Test
    fun `a page that fails to refresh itself in place keeps what it had, once`() {
        val pool = onInboxInASlot().get().pagePool

        pool.onRefreshingInPlace("page-0")

        assertTrue(pool.takeFailedRefresh("page-0"))
        assertFalse(pool.takeFailedRefresh("page-0"), "a later failure is a real one")
    }

    @Test
    fun `a page that refreshed itself in place goes back to showing its failures`() {
        val pool = onInboxInASlot().get().pagePool
        pool.onRefreshingInPlace("page-0")

        pool.onPageChanged("page-0", inbox)

        assertFalse(pool.takeFailedRefresh("page-0"))
    }

    @Test
    fun `a failure long after a refresh started is a real one, as the refresh was cancelled without a word`() {
        val pool = onInboxInASlot().get().pagePool
        pool.onRefreshingInPlace("page-0")

        waitFor(PagePoolRules.REFRESH_FAILURE_WINDOW_MS + 1_000)

        assertFalse(pool.takeFailedRefresh("page-0"))
    }

    @Test
    fun `a visit the pool starts in a page ends its refresh, so the visit's failures show`() {
        val pool = onInboxInASlot().get().pagePool
        pool.onRefreshingInPlace("page-0")

        pool.navigate(inbox)
        idle()

        assertFalse(pool.takeFailedRefresh("page-0"))
    }

    @Test
    fun `a page loaded again from scratch after a deploy, mid-refresh, shows its failure, as nothing is left to keep`() {
        val pool = onInboxInASlot().get().pagePool
        pool.onRefreshingInPlace("page-0")

        pool.onPageInvalidated("page-0", inbox)
        idle()

        assertFalse(pool.takeFailedRefresh("page-0"))
    }

    @Test
    fun `a page that asks to be loaded again from scratch, mid-refresh, shows its failure, as nothing is left to keep`() {
        val pool = onInboxInASlot().get().pagePool
        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)
        pool.onRefreshingInPlace("page-0")

        pool.reloadPage("page-0")
        idle()

        assertFalse(pool.takeFailedRefresh("page-0"))
    }

    @Test
    fun `a refresh another visit overtook no longer keeps the page on a failure, which is the visit's`() {
        val pool = onInboxInASlot().get().pagePool
        pool.onRefreshingInPlace("page-0")

        pool.onRefreshEnded("page-0")

        assertFalse(pool.takeFailedRefresh("page-0"))
    }

    @Test
    fun `a refresh main started is forgotten when main is rebuilt, so the new page's failure shows`() {
        val pool = launched().get().pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.onRefreshingInPlace(MAIN_NAVIGATOR)

        pool.onRendererLost()
        idle()

        assertFalse(pool.takeFailedRefresh(MAIN_NAVIGATOR))
    }

    @Test
    fun `the page on screen isn't loaded again while the page the person tapped loads behind it`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            pool.reloadPage(MAIN_NAVIGATOR)
            idle()
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue(recorded.none { it.startsWith("reload page=") }, "$recorded")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "the tap still loads")
    }

    @Test
    fun `the page on screen is told when a tap overtakes the reload it was promised, so it keeps what it still owes`() {
        val activity = launched().get()
        val pool = activity.pagePool
        val main = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()

        pool.reloadPage(MAIN_NAVIGATOR)
        idle()

        assertEquals(PageScripts.RELOAD_TURNED_DOWN, shadowOf(main).lastEvaluatedJavascript)
    }

    @Test
    fun `only the page on screen can ask to be loaded again`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            pool.reloadPage(MAIN_NAVIGATOR)
            idle()
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue(recorded.none { it.startsWith("reload") }, "main is out of sight, so it isn't loaded again: $recorded")
    }

    @Test
    fun `the page on screen asking to be loaded again is loaded afresh in place, keeping what it shows until then`() {
        val activity = onInboxInASlot().get()
        val before = activity.webFragmentAt(R.id.hotwire_page_pool_slot_1)
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        activity.pagePool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)

        activity.pagePool.reloadPage("page-0")
        awaitReload(webView)

        // Through the page's own refresh, as pull to refresh does, so no new fragment comes in to flash.
        assertSame(before, activity.webFragmentAt(R.id.hotwire_page_pool_slot_1))
        assertEquals(1, shadowOf(webView).reloadInvocations, "the page loads again")
    }

    @Test
    fun `a page the pool moved on to another address is loaded again where it is, not where it was opened`() {
        val activity = onInboxInASlot().get()
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        // The pool moves a WebView to a new page with a visit inside it, which Hotwire never hears of.
        webView.loadUrl(calendar)
        activity.pagePool.onPageChanged("page-0", calendar)
        activity.pagePool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)

        activity.pagePool.reloadPage("page-0")
        awaitReload(webView)

        // Hotwire's refresh reloads the WebView, which reloads the address it is on.
        assertEquals(1, shadowOf(webView).reloadInvocations)
        assertEquals(calendar, shadowOf(webView).lastLoadedUrl, "nothing went back to where the page was opened")
    }

    @Test
    fun `the page on screen loaded again from scratch stays on screen until the new one draws`() {
        val activity = launched().get()
        val kept = mutableListOf<String>()
        val pool = PagePool(activity, KeepingHost(kept), mainConfiguration = { activity.pagePool.configurations().first() })
        val shownAt = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main)?.url)
        pool.mainReportsIn()

        pool.reloadPage(MAIN_NAVIGATOR)
        idle()

        assertEquals(listOf(shownAt), kept)
    }

    @Test
    fun `with the pool off, as after a fault, the page on screen asking to be loaded again is loaded again, so it catches up`() {
        val activity = onInboxInASlot().get()
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        assertFalse(activity.pagePool.switchedOn, "precondition")

        activity.pagePool.reloadPage("page-0")
        awaitReload(webView)

        assertEquals(1, shadowOf(webView).reloadInvocations)
    }

    /** Hotwire looks for a saved copy of the page off the main thread before it reloads, so this waits a moment for it. */
    private fun awaitReload(webView: WebView) {
        repeat(50) {
            idle()
            if (shadowOf(webView).reloadInvocations > 0) return
            Thread.sleep(10)
        }
    }

    private class KeepingHost(private val kept: MutableList<String>) : PagePoolHost {
        override fun initialUrl() = "https://app.example.com/app/overview"
        override fun signInUrl(): String? = null
        override fun onBackChanged(canGoBack: Boolean) = Unit
        override fun onPageShown(navigatorName: String, url: String?) = Unit
        override fun onPageDropped(navigatorName: String) = Unit
        override fun onPagesReset() = Unit
        override fun onVisitError(navigatorName: String) = Unit
        override fun showLoading(over: FrameLayout) = Unit
        override fun hideLoading() = Unit
        override fun keepShowingWhileReloading(webView: WebView, url: String) {
            kept += url
        }
    }
}
