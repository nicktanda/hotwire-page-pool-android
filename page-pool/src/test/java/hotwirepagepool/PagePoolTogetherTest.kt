package hotwirepagepool

import android.content.ComponentCallbacks2
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The pool with everything on, as it runs in the app: the spare and the
 * wait for the page on screen to finish loading. Nothing is listed to load
 * ahead, which PagePoolPreloadTest covers. The other tests switch these off
 * to test one thing at a time; these test what happens when they meet, such
 * as back, a second tap, a memory warning, the renderer going or a sign out
 * while a page is still loading behind.
 *
 * Each test ends by checking the pool has come to rest cleanly: one page on
 * screen, and back going where the user expects.
 */
@RunWith(RobolectricTestRunner::class)
class PagePoolTogetherTest : PagePoolAppTest() {
    private val allHostIds = listOf(
        R.id.hotwire_page_pool_main,
        R.id.hotwire_page_pool_slot_1,
        R.id.hotwire_page_pool_slot_2,
        R.id.hotwire_page_pool_slot_3,
        R.id.hotwire_page_pool_slot_4,
        R.id.hotwire_page_pool_slot_5
    )

    @Before
    fun everythingOn() {
        options = PagePoolOptions()
    }

    /** Lets the app go quiet. */
    private fun settleDown() = waitFor(1_500)

    /** Home on screen and finished loading, with the spare started behind it. */
    private fun onHomeWithSpare(): TestPagePoolActivity {
        val activity = poolOnWithRoom()
        val pool = activity.pagePool
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        waitFor(1_000)
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "the spare has started")
        return activity
    }

    /** Taps [url], whose page starts loading behind Home, which stays on screen. */
    private fun TestPagePoolActivity.tapAndLeaveLoading(url: String): Int {
        pagePool.navigate(url)
        idle()
        val loading = checkNotNull(pagePool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_main, pagePool.state.currentHostId, "Home stays on screen")
        assertTrue(container(R.id.hotwire_page_pool_main).isShown)
        return loading
    }

    /** The pool has come to rest: one page on screen, and its records agree with what's shown. */
    private fun TestPagePoolActivity.assertAtRest(onScreen: String) {
        val pool = pagePool
        val current = pool.state.currentHostId
        val shown = allHostIds.filter { container(it).isShown }
        assertEquals(listOf(current), shown, "only the page on screen is showing")
        assertNull(pool.state.loadingHostId, "nothing is loading behind")
        assertEquals(onScreen, pool.state.urlOf(current))
        assertEquals(current, pool.state.stackEntries.last().hostId, "back's record ends at the page on screen")
        assertEquals(pool.state.stackEntries.size > 1, pool.state.canGoBack)
        assertNotEquals(current, pool.state.warmHostId, "the spare is never the page on screen")
    }

    @Test
    fun `a page through the spare comes forward once it's ready, and the next spare waits until it has finished loading`() {
        val activity = onHomeWithSpare()
        val pool = activity.pagePool
        val inboxHost = activity.tapAndLeaveLoading(inbox)

        pool.onPageChanged(pool.navigatorName(inboxHost), inbox)
        idle()
        settleDown()

        activity.assertAtRest(inbox)
        assertNull(pool.state.warmHostId, "Inbox is still loading, so the next spare waits")

        pool.onPageSettled(pool.navigatorName(pool.state.currentHostId), true)
        waitFor(1_000)

        assertNotNull(pool.state.warmHostId, "Inbox has finished loading, so the next spare starts")
    }

    @Test
    fun `back while a page is loading behind cancels it, leaving the page on screen alone`() {
        val activity = onHomeWithSpare()
        val inboxHost = activity.tapAndLeaveLoading(inbox)

        assertTrue(activity.pagePool.back())
        idle()
        settleDown()

        activity.assertAtRest(overview)
        assertFalse(activity.pagePool.state.canGoBack)
        assertFalse(activity.container(inboxHost).isShown)
    }

    @Test
    fun `a second tap while a page is loading behind wins, and back then returns to the page on screen before`() {
        val activity = onHomeWithSpare()
        val pool = activity.pagePool
        activity.tapAndLeaveLoading(inbox)

        pool.navigate(calendar)
        idle()
        val calendarHost = checkNotNull(pool.state.loadingHostId)
        pool.onPageChanged(pool.navigatorName(calendarHost), calendar)
        idle()
        settleDown()

        activity.assertAtRest(calendar)
        assertEquals(listOf(overview, calendar), pool.state.stackEntries.map { it.url }, "Inbox never came forward")

        pool.back()
        idle()
        settleDown()

        activity.assertAtRest(overview)
    }

    @Test
    fun `a memory warning while a page is loading behind lets what it can go, and the page still comes forward`() {
        val activity = onHomeWithSpare()
        val pool = activity.pagePool
        val inboxHost = activity.tapAndLeaveLoading(inbox)

        pool.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        idle()
        pool.onPageChanged(pool.navigatorName(inboxHost), inbox)
        idle()
        settleDown()

        activity.assertAtRest(inbox)
        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_main), "Home, still behind, is kept")
    }

    @Test
    fun `the renderer going while a page is loading behind leaves just main, at the page on screen`() {
        val activity = onHomeWithSpare()
        val pool = activity.pagePool
        activity.tapAndLeaveLoading(inbox)

        pool.onRendererLost()
        idle()
        settleDown()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertEquals(listOf(overview), pool.state.stackEntries.map { it.url }, "Inbox never came forward, so back doesn't reach it")
        assertNull(pool.state.loadingHostId)
        assertEquals(listOf(R.id.hotwire_page_pool_main), allHostIds.filter { activity.container(it).isShown })
    }

    @Test
    fun `signing out on the page loading behind brings it forward and lets every other page go`() {
        val activity = onHomeWithSpare()
        val pool = activity.pagePool
        val inboxHost = activity.tapAndLeaveLoading(inbox)

        pool.onSessionChanged(pool.navigatorName(inboxHost))
        idle()
        settleDown()

        assertNull(pool.state.warmHostId)
        assertEquals(inboxHost, pool.state.currentHostId)
        assertEquals(listOf(inboxHost), allHostIds.filter { activity.container(it).isShown })
        assertFalse(pool.state.canGoBack, "nothing from the old session to go back to")
    }

    // --- With no spare ready, as just after launch, after a spare failed, or while memory is short ---

    /** Home on screen, still loading its frames, so no spare has started. */
    private fun onHomeWithNoSpare(): TestPagePoolActivity {
        val activity = poolOnWithRoom()
        waitFor(1_000)
        assertNull(activity.pagePool.state.warmHostId, "Home hasn't finished loading, so no spare yet")
        return activity
    }

    @Test
    fun `with no spare ready, a tap visits within the page on screen, and back visits the page before there`() {
        val activity = onHomeWithNoSpare()
        val pool = activity.pagePool

        pool.navigate(inbox)
        idle()
        assertNull(pool.state.loadingHostId, "no WebView starts from scratch")
        pool.onPageChanged(MAIN_NAVIGATOR, inbox)
        idle()
        activity.assertAtRest(inbox)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertTrue(pool.state.canGoBack)

        assertTrue(pool.back())
        idle()
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        idle()
        settleDown()

        activity.assertAtRest(overview)
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `with no spare ready, tapping the page already on screen again visits it again, and back still goes to the page before`() {
        val activity = onHomeWithNoSpare()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.onPageChanged(MAIN_NAVIGATOR, inbox)
        idle()

        pool.navigate(inbox)
        idle()
        pool.onPageChanged(MAIN_NAVIGATOR, inbox)
        idle()
        settleDown()

        activity.assertAtRest(inbox)
        assertEquals(listOf(overview, inbox), pool.state.stackEntries.map { it.url })
    }

    @Test
    fun `with no spare ready, a tap on a page holding typing loads elsewhere, so the typing is kept for back`() {
        val activity = onHomeWithNoSpare()
        val pool = activity.pagePool
        pool.onTyping(MAIN_NAVIGATOR, true)

        val inboxHost = activity.tapAndLeaveLoading(inbox)
        assertNotEquals(R.id.hotwire_page_pool_main, inboxHost)
        pool.onPageChanged(pool.navigatorName(inboxHost), inbox)
        idle()
        settleDown()
        activity.assertAtRest(inbox)

        assertTrue(pool.back())
        idle()
        settleDown()

        activity.assertAtRest(overview)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home, with its typing, is shown again")
    }
}
