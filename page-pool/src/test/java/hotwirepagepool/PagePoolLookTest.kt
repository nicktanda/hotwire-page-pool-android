package hotwirepagepool

import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** When the page on screen changes how every page looks, hidden pages can't follow, so they load again in the new look. */
@RunWith(RobolectricTestRunner::class)
class PagePoolLookTest : PagePoolAppTest() {

    private fun recording(block: () -> Unit): List<String> {
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            block()
        } finally {
            PagePoolEvents.sink = previous
        }
        return recorded
    }

    @Test
    fun `main out of sight starts again where it was`() {
        val activity = launched().get().also { it.pagePool.mainReportsIn() }
        val pool = activity.pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.navigate(leave)
        idle()
        pool.settle("page-0")
        idle()

        val recorded = recording {
            pool.onLookChanged("page-0")
            idle()
        }

        assertEquals(listOf("main restarted url=$overview"), recorded.filter { it.startsWith("main restarted") })
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId, "the page on screen stays")
    }

    @Test
    fun `main out of sight holding typing stays as it is`() {
        val activity = launched().get().also { it.pagePool.mainReportsIn() }
        val pool = activity.pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.onTyping(MAIN_NAVIGATOR, true)
        pool.navigate(leave)
        idle()
        pool.settle("page-0")
        idle()

        val recorded = recording {
            pool.onLookChanged("page-0")
            idle()
        }

        assertTrue(recorded.none { it.startsWith("main restarted") }, recorded.toString())
    }

    @Test
    fun `main on screen isn't loaded again under the user`() {
        val pool = launched().get().pagePool
        pool.mainReportsIn()
        pool.onPageChanged(MAIN_NAVIGATOR, overview)

        val recorded = recording {
            pool.onLookChanged(MAIN_NAVIGATOR)
            idle()
        }

        assertTrue(recorded.none { it.startsWith("main restarted") }, recorded.toString())
    }

    @Test
    fun `main out of sight can't say every page's look changed`() {
        val activity = launched().get().also { it.pagePool.mainReportsIn() }
        val pool = activity.pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.navigate(leave)
        idle()
        pool.settle("page-0")
        idle()

        val recorded = recording {
            pool.onLookChanged(MAIN_NAVIGATOR)
            idle()
        }

        assertTrue(recorded.none { it.startsWith("look changed") || it.startsWith("main restarted") }, recorded.toString())
    }

    @Test
    fun `the spare, loaded in the old look, goes and a new one starts`() {
        options = options.copy(keepsSpare = true)
        val pool = poolOnWithRoom().pagePool
        waitFor(1_000)
        assertNotNull(pool.state.warmHostId, "precondition: a spare has started")

        val recorded = recording {
            pool.onLookChanged(MAIN_NAVIGATOR)
            waitFor(1_000)
        }

        val letGo = recorded.indexOfFirst { it.startsWith("spare let go") }
        val started = recorded.indexOfLast { it.startsWith("spare started") }
        assertTrue(letGo >= 0 && started > letGo, recorded.toString())
    }

    @Test
    fun `main loading behind for a visit isn't started again under it`() {
        val pool = threePagesAsOwnerA().pagePool
        pool.navigate(settings)
        idle()
        assertEquals(R.id.hotwire_page_pool_main, pool.state.loadingHostId, "precondition: main, seen longest ago, is reused for the visit")

        val recorded = recording {
            pool.onLookChanged("page-1")
            idle()
        }

        assertTrue(recorded.none { it.startsWith("main restarted") }, recorded.toString())
        assertEquals(R.id.hotwire_page_pool_main, pool.state.loadingHostId, "the visit carries on")
    }

    @Test
    fun `with the pool off, nothing goes`() {
        val pool = launched().get().pagePool

        val recorded = recording {
            pool.onLookChanged(MAIN_NAVIGATOR)
            idle()
        }

        assertTrue(recorded.none { it.startsWith("look changed") }, recorded.toString())
    }

    @Test
    fun `a hidden page holding typing stays`() {
        val activity = launched().get().also { it.pagePool.mainReportsIn() }
        val pool = activity.pagePool
        pool.navigate(leave)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = false, enabled = true)
        pool.onTyping("page-0", true)
        pool.back()
        idle()
        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1), "precondition: leave stays hidden, holding typing")

        pool.onLookChanged(MAIN_NAVIGATOR)
        idle()

        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `a hidden page without typing goes`() {
        val activity = launched().get().also { it.pagePool.mainReportsIn() }
        val pool = activity.pagePool
        pool.state.capacity = 4
        pool.memory.read = { memory(lowMemory = false) }
        pool.navigate(leave)
        idle()
        pool.settle("page-0")
        idle()
        pool.back()
        idle()
        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1), "precondition: leave is kept hidden")

        pool.onLookChanged(MAIN_NAVIGATOR)
        idle()

        assertFalse(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
    }
}
