package hotwirepagepool

import android.os.Bundle
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import hotwirepagepool.loading.FrameWaiter
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A bug in the pool switches the pool off for the rest of the run, leaving the
 * user on the page they were on, rather than crash the app. Each test makes
 * the pool hit one, as a bug would, by having its wait for a frame throw.
 */
@RunWith(RobolectricTestRunner::class)
class PagePoolFaultsTest : PagePoolAppTest() {
    private fun PagePool.breaks() {
        frames = FrameWaiter { _, _ -> throw IllegalStateException("a bug in the pool") }
    }

    private fun expectOneFault() {
        assertEquals(1, faults.size, faults.toString())
        assertTrue(faults.single().contains("a bug in the pool"), faults.toString())
        faults.clear()
    }

    @Test
    fun `a fault switches the pool off, and the user stays on the page they were on, with only main kept besides it`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        val onScreen = pool.state.currentHostId
        pool.breaks()

        pool.navigate(settings)
        idle()
        pool.onPageChanged(pool.navigatorName(checkNotNull(pool.state.loadingHostId)), settings)
        idle()

        expectOneFault()
        assertFalse(pool.switchedOn)
        assertEquals(onScreen, pool.state.currentHostId, "still on Calendar")
        assertEquals(calendar, pool.state.urlOf(onScreen))
        assertFalse(pool.canGoBackFromAnyThread(), "back is the page's own again")
        assertEquals(listOf(onScreen, R.id.hotwire_page_pool_main).sorted(), pool.state.livePages.map { it.hostId }.sorted())
        assertTrue(activity.container(onScreen).isShown)
    }

    @Test
    fun `after a fault, no page switches the pool back on until the app starts afresh`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        pool.breaks()
        pool.navigate(settings)
        idle()
        pool.onPageChanged(pool.navigatorName(checkNotNull(pool.state.loadingHostId)), settings)
        idle()
        expectOneFault()

        pool.onPageLoaded(pool.navigatorName(pool.state.currentHostId), "owner-a", keep = true, enabled = true)
        idle()

        assertFalse(pool.switchedOn)
    }

    @Test
    fun `after a fault, the pool stays off through the activity being recreated, as for dark mode or a font size change`() {
        val controller = launched()
        val pool = poolOnWithRoom(controller).pagePool
        pool.navigate(inbox)
        idle()
        pool.breaks()
        pool.settle("page-0")
        idle()
        expectOneFault()
        val saved = Bundle()
        controller.saveInstanceState(saved)
        controller.pause().stop().destroy()

        val restored = restoredFrom(saved).get().pagePool
        restored.mainReportsIn()
        idle()

        assertFalse(restored.switchedOn)
    }

    @Test
    fun `after a fault, back is the page's own, and the pool refuses one that reaches it`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        pool.breaks()
        pool.navigate(settings)
        idle()
        pool.onPageChanged(pool.navigatorName(checkNotNull(pool.state.loadingHostId)), settings)
        idle()
        expectOneFault()

        assertFalse(pool.canGoBackFromAnyThread(), "the system back button goes to the page")
        val recorded = mutableListOf<String>()
        PagePoolEvents.sink = { recorded += it }
        assertFalse(pool.back())
        assertTrue(recorded.any { it.startsWith("pool is off, back refused") }, "$recorded")
    }

    @Test
    fun `a fault in a timer is caught too`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.breaks()

        // The page never reports, so it comes forward when the wait for it times out, which is where the pool breaks.
        waitFor(PagePoolRules.LOAD_TIMEOUT_MS + 1_000)

        expectOneFault()
        assertFalse(pool.switchedOn)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
    }

    @Test
    fun `what pages read from their own thread follows each change the pool makes`() {
        val activity = launched().get()
        val pool = activity.pagePool
        assertFalse(pool.switchedOn)

        pool.mainReportsIn()
        assertTrue(pool.switchedOn)
        assertTrue(pool.isCurrent(MAIN_NAVIGATOR))

        pool.navigate(inbox)
        idle()
        assertTrue(pool.hasPendingLoad())
        assertTrue(pool.isCurrent(MAIN_NAVIGATOR), "main stays on screen while Inbox loads behind")

        pool.settle("page-0")
        idle()
        assertFalse(pool.hasPendingLoad())
        assertTrue(pool.isCurrent("page-0"))
        assertTrue(pool.canGoBackFromAnyThread())

        pool.back()
        idle()
        assertTrue(pool.isCurrent(MAIN_NAVIGATOR))
        assertFalse(pool.canGoBackFromAnyThread())
    }

    @Test
    fun `a visit the page asked for just before the site switched the pool off isn't carried out`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            pool.onPageLoaded(pool.navigatorName(pool.state.currentHostId), "owner-a", keep = true, enabled = false)
            idle()

            pool.navigate(settings)
            idle()

            assertFalse(pool.switchedOn)
            assertEquals(null, pool.state.loadingHostId, "nothing loads for a pool that's off")
            assertTrue(recorded.any { it.startsWith("pool is off, navigate refused") }, recorded.toString())
            assertFalse(pool.back())
        } finally {
            PagePoolEvents.sink = previous
        }
    }
}
