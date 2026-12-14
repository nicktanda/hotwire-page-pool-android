package hotwirepagepool

import android.content.ComponentCallbacks2
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A page holding typing the user hasn't sent is kept, and not reused, dropped or reloaded under them. */
@RunWith(RobolectricTestRunner::class)
class PagePoolTypingTest : PagePoolAppTest() {

    @Test
    fun `a page loaded again from scratch no longer holds the typing its old page did`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)
        pool.onTyping("page-0", true)

        pool.reloadPage("page-0")
        idle()
        pool.back()
        idle()

        assertFalse(pool.state.isLive(R.id.hotwire_page_pool_slot_1), "dropped once left, as a page not to be kept is")
    }

    @Test
    fun `a page loaded again from scratch after a deploy no longer holds the typing its old page did`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)
        pool.onTyping("page-0", true)

        pool.onPageInvalidated("page-0", inbox)
        idle()
        pool.back()
        idle()

        assertFalse(pool.state.isLive(R.id.hotwire_page_pool_slot_1), "dropped once left, as a page not to be kept is")
    }

    @Test
    fun `a page not to be kept that holds typing stays once the user leaves it`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)
        pool.onTyping("page-0", true)

        pool.back()
        idle()

        assertNotNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `a full pool reuses a container without typing before the one seen longest ago`() {
        val pool = threePagesAsOwnerA().pagePool
        pool.onTyping(MAIN_NAVIGATOR, true)

        pool.navigate(settings)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "main holds typing, so inbox's container is reused instead")
    }

    @Test
    fun `short on memory, a hidden page holding typing stays`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.state.capacity = 4
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.navigate(calendar)
        idle()
        pool.settle("page-1")
        idle()
        pool.onTyping("page-0", true)

        pool.memory.read = { memory(lowMemory = true) }
        pool.navigate(settings)
        idle()

        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
        assertNotNull(controller.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `a hidden page holding typing is only shed when the system is about to kill the app`() {
        val pool = threePagesAsOwnerA().pagePool
        pool.onTyping("page-0", true)

        pool.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        idle()
        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1))

        pool.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        idle()
        assertFalse(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `the page on screen landing where a kept page holding typing is keeps that copy`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        pool.onTyping("page-0", true)

        pool.onPageChanged("page-1", inbox)
        idle()

        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `going to the page on screen while it holds typing leaves it as it is`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.onTyping(MAIN_NAVIGATOR, true)
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
        val before = shadowOf(webView).lastEvaluatedJavascript

        pool.navigateFresh(overview)
        idle()

        assertEquals(before, shadowOf(webView).lastEvaluatedJavascript, "no visit in place, which would lose the typing")
    }
}
