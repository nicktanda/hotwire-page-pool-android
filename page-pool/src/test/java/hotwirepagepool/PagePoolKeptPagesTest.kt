package hotwirepagepool

import android.content.ComponentCallbacks2
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which pages are kept: pages that ask not to be, full pools, reports from pages already gone, and memory. */
@RunWith(RobolectricTestRunner::class)
class PagePoolKeptPagesTest : PagePoolAppTest() {
    @Test
    fun `a page that asks not to be kept is dropped once the user leaves it`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)

        pool.back()
        idle()

        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `a page that may be kept stays alive once the user leaves it`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)

        pool.back()
        idle()

        assertNotNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `leaving a page not to be kept on a full pool loads the next page in its place, keeping the page behind`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.state.capacity = 2
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)
        val mainBefore = pool.state.urlOf(R.id.hotwire_page_pool_main)

        pool.navigate(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertNull(pool.state.loadingHostId, "the next page loads in the page being left, not behind it")
        assertEquals(mainBefore, pool.state.urlOf(R.id.hotwire_page_pool_main))
    }

    @Test
    fun `a page reused for one that may be kept is no longer dropped when left`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)
        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)

        pool.back()
        idle()

        assertNotNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `main asking not to be kept is forgotten when left, so going back loads it again`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.onPageLoaded(MAIN_NAVIGATOR, "owner-a", keep = false, enabled = true)

        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        assertNull(pool.state.urlOf(R.id.hotwire_page_pool_main))
    }

    @Test
    fun `a report from a page already dropped is ignored`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.back()
        idle()
        pool.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        idle()

        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)
        pool.navigate(calendar)
        idle()
        pool.settle("page-0")
        idle()
        pool.back()
        idle()

        assertNotNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1), "the new page in that slot never asked to go")
    }

    @Test
    fun `short on memory, going to another page drops the hidden pages`() {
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

        pool.memory.read = { memory(lowMemory = true) }
        pool.navigate(settings)
        idle()

        assertNull(controller.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertFalse(pool.state.livePages.any { it.hostId == R.id.hotwire_page_pool_slot_1 })
        assertNotNull(pool.state.loadingHostId)
    }

    @Test
    fun `with memory to spare, going to another page keeps the hidden pages`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.state.capacity = 4
        pool.memory.read = { memory(lowMemory = false) }
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.navigate(calendar)
        idle()

        assertNotNull(controller.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main))
        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.loadingHostId)
        assertTrue(pool.state.livePages.any { it.hostId == R.id.hotwire_page_pool_slot_1 })
    }
}
