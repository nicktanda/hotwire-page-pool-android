package hotwirepagepool

import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.page.PageCallToken
import hotwirepagepool.R
import hotwirepagepool.page.PagePoolInterface
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

private const val PAGE_TOKEN = "page-token"
private val PAGE_CALL_TOKEN = PageCallToken(PAGE_TOKEN)

/** Back: the system back and the page's own back arrow going through the pool. */
@RunWith(RobolectricTestRunner::class)
class PagePoolBackTest : PagePoolAppTest() {
    @Test
    fun `pressing back on a page in a slot goes back to the page before it`() {
        val controller = onLeaveInASlot()
        val activity = controller.get()
        assertTrue(activity.onBackPressedDispatcher.hasEnabledCallbacks())

        activity.onBackPressedDispatcher.onBackPressed()
        idle()

        assertEquals(R.id.hotwire_page_pool_main, activity.pagePool.state.currentHostId)
    }

    @Test
    fun `the page's own back arrow goes back through the pool when there is a page behind`() {
        val controller = onLeaveInASlot()
        val activity = controller.get()
        activity.pagePool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)

        val handled = PagePoolInterface("page-0", PAGE_CALL_TOKEN) { activity.pagePool }.back(PAGE_TOKEN)
        idle()

        assertTrue(handled)
        assertEquals(R.id.hotwire_page_pool_main, activity.pagePool.state.currentHostId)
    }

    @Test
    fun `the page's own back arrow is left to the page when there is nothing behind it`() {
        val activity = launched().get()

        assertFalse(PagePoolInterface(MAIN_NAVIGATOR, PAGE_CALL_TOKEN) { activity.pagePool }.back(PAGE_TOKEN))
    }

    @Test
    fun `the page's own back arrow is told there is a page behind a page in a slot`() {
        val activity = onLeaveInASlot().get()
        activity.pagePool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)

        assertEquals(PagePoolInterface.BACK_TO_PAGE, PagePoolInterface("page-0", PAGE_CALL_TOKEN) { activity.pagePool }.canGoBack(PAGE_TOKEN))
        assertEquals(
            PagePoolInterface.BACK_LEFT_TO_PAGE,
            PagePoolInterface(MAIN_NAVIGATOR, PAGE_CALL_TOKEN) { activity.pagePool }.canGoBack(PAGE_TOKEN),
            "main is out of sight"
        )

        activity.onBackPressedDispatcher.onBackPressed()
        idle()

        assertEquals(
            PagePoolInterface.NOTHING_BEHIND,
            PagePoolInterface(MAIN_NAVIGATOR, PAGE_CALL_TOKEN) { activity.pagePool }.canGoBack(PAGE_TOKEN),
            "back at main, there is nothing behind it"
        )
    }

    @Test
    fun `the page's own back arrow counts a page loading behind as somewhere to go back to`() {
        val pool = launched().get().pagePool
        pool.onPageLoaded(MAIN_NAVIGATOR, "owner-a", keep = true, enabled = true)
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.navigate(leave)
        idle()

        assertEquals(PagePoolInterface.BACK_TO_PAGE, PagePoolInterface(MAIN_NAVIGATOR, PAGE_CALL_TOKEN) { pool }.canGoBack(PAGE_TOKEN))
    }

    @Test
    fun `going to the page on screen while another loads behind leaves nothing to go back to`() {
        val pool = launched().get().pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.navigate(leave)
        idle()
        assertTrue(pool.canGoBackFromAnyThread(), "back would abandon the load")

        pool.navigate(overview)
        idle()

        assertNull(pool.state.loadingHostId)
        assertFalse(pool.canGoBackFromAnyThread(), "back leaves the app again")
    }

    @Test
    fun `after the app comes back from the background, back still steps through the page's own history first`() {
        val controller = onLeaveInASlot()
        val activity = controller.get()
        activity.pagePool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        shadowOf(webView).pushEntryToHistory("$leave?week=1")
        shadowOf(webView).pushEntryToHistory("$leave?week=2")

        controller.pause().stop()
        controller.start().resume()
        idle()
        activity.onBackPressedDispatcher.onBackPressed()
        idle()

        assertEquals("history.back()", shadowOf(webView).lastEvaluatedJavascript, "the page steps back a week")
        assertEquals(R.id.hotwire_page_pool_slot_1, activity.pagePool.state.currentHostId, "rather than the pool leaving the page")
    }

    @Test
    fun `back from the page with a page loading behind abandons the load and stays`() {
        val pool = launched().get().pagePool
        pool.navigate(leave)
        idle()

        pool.backFrom(MAIN_NAVIGATOR)
        idle()

        assertNull(pool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
    }

    @Test
    fun `back from the page with a page behind goes back to it`() {
        val pool = onLeaveInASlot().get().pagePool

        pool.backFrom("page-0")
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
    }

    @Test
    fun `back from the page with nothing behind hands back to the page's own history`() {
        val activity = launched().get()
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))

        activity.pagePool.backFrom(MAIN_NAVIGATOR)
        idle()

        assertEquals("window.__pagePoolHistoryBack && window.__pagePoolHistoryBack()", shadowOf(webView).lastEvaluatedJavascript)
    }
}
