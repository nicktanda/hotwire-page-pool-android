package hotwirepagepool

import android.view.View
import androidx.core.view.isVisible
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Sessions and the switch: signing in and out, a page showing someone else's session, and the site switching the pool on and off. */
@RunWith(RobolectricTestRunner::class)
class PagePoolSessionsTest : PagePoolAppTest() {
    @Test
    fun `a session change reported by a hidden page that is not loading changes nothing`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.navigate(inbox)
        idle()

        pool.onSessionChanged("page-3")
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
    }

    @Test
    fun `a session change from the page on screen drops the page loading behind`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.navigate(inbox)
        idle()

        pool.onSessionChanged(MAIN_NAVIGATOR)
        idle()

        assertNull(pool.state.loadingHostId)
        assertNull(controller.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `signing in leaves only main, restarted at the page signed in to`() {
        val controller = launched()
        val activity = controller.get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.signIn(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertFalse(pool.state.canGoBack)
        assertEquals(calendar, activity.delegate.findNavigatorHost(R.id.hotwire_page_pool_main)?.navigator?.location)
    }

    @Test
    fun `a session change on a page in a slot keeps that page and starts main again out of sight`() {
        val controller = launched()
        val activity = controller.get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.onSessionChanged("page-0")
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertNull(pool.state.urlOf(R.id.hotwire_page_pool_main))
        assertFalse(pool.state.canGoBack)
        assertFalse(activity.findViewById<View>(R.id.hotwire_page_pool_main).isVisible)
        assertRegistered(activity, R.id.hotwire_page_pool_main)
        assertEquals(activity.initialUrl(), activity.delegate.findNavigatorHost(R.id.hotwire_page_pool_main)?.navigator?.location)
    }

    @Test
    fun `signing in through the page leaves only main, at the address the new session starts from`() {
        val controller = onInboxInASlot()
        val activity = controller.get()

        activity.pagePool.signIn(TestPagePoolActivity.signInWithTokenUrl("new-token"))
        idle()

        assertEquals(R.id.hotwire_page_pool_main, activity.pagePool.state.currentHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertFalse(activity.pagePool.state.canGoBack)
        assertEquals(TestPagePoolActivity.signInWithTokenUrl("new-token"), activity.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `signing out from a page in a slot starts main again at the app's start, leaving nothing behind`() {
        val controller = launched()
        val activity = controller.get()
        val pool = activity.pagePool
        pool.signIn(calendar)
        idle()
        pool.onPageChanged(MAIN_NAVIGATOR, calendar)
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.onSessionChanged("page-0")
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertFalse(pool.state.canGoBack)
        assertEquals(activity.initialUrl(), activity.navigatorAt(R.id.hotwire_page_pool_main).location)
        assertFalse(activity.container(R.id.hotwire_page_pool_main).isVisible)
    }

    @Test
    fun `signing out starts main again even after its address was forgotten, since it still shows the old session`() {
        val controller = launched()
        val activity = controller.get()
        val pool = activity.pagePool
        pool.signIn(calendar)
        idle()
        pool.onPageChanged(MAIN_NAVIGATOR, calendar)
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        // As when main was left on a page marked skip: its address goes, but its WebView still shows the page.
        pool.state.forgetAddressOf(R.id.hotwire_page_pool_main)

        pool.onSessionChanged("page-0")
        idle()

        assertEquals(activity.initialUrl(), activity.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `the pool stays off until a page marks whose session it shows`() {
        val activity = launched().get()
        assertFalse(activity.pagePool.switchedOn)

        activity.pagePool.mainReportsIn()

        assertTrue(activity.pagePool.switchedOn)
    }

    @Test
    fun `a page loading as someone else drops every other page, as a session change`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.onPageLoaded("page-0", "owner-b", keep = true, enabled = true)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `the same session loading another page changes nothing`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)
        idle()

        assertTrue(pool.state.canGoBack)
    }

    @Test
    fun `the site switching the pool off leaves only the page on screen, with visits back in that page`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        assertTrue(pool.switchedOn)

        pool.onPageLoaded("page-1", "owner-a", keep = true, enabled = false)
        idle()

        assertFalse(pool.switchedOn)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertFalse(pool.state.canGoBack, "nothing is left behind the page on screen")
        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.currentHostId)
    }

    @Test
    fun `a hidden page without the switch marker goes, leaving the pool on`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool

        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = false)
        idle()

        assertTrue(pool.switchedOn, "an older copy out of sight must not switch the pool off")
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.currentHostId)
        assertTrue(pool.state.canGoBack, "the rest of the pages stay")
    }

    @Test
    fun `a hidden page first to load as someone else goes, and the page on screen then changes the session`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool

        pool.onPageLoaded("page-0", "owner-b", keep = true, enabled = true)
        idle()
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))

        pool.onPageLoaded("page-1", "owner-b", keep = true, enabled = true)
        idle()

        assertFalse(pool.state.canGoBack, "the previous session's pages must not survive")
        assertNull(pool.state.urlOf(R.id.hotwire_page_pool_main))
    }

    @Test
    fun `a late load from the previous session in a hidden page drops only that page`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        pool.onPageLoaded("page-1", "owner-b", keep = true, enabled = true)
        idle()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.onPageLoaded("page-1", "owner-a", keep = true, enabled = true)
        idle()

        assertTrue(pool.state.canGoBack, "a stale report must not wipe the new session's pages")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `the first page to load after signing in sets the session without dropping anything`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.mainReportsIn()
        pool.signIn(calendar)
        idle()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.onPageLoaded("page-0", "owner-b", keep = true, enabled = true)
        idle()

        assertTrue(pool.state.canGoBack)
    }

    @Test
    fun `signing in while the app is stopped restarts main once it starts again`() {
        val controller = launched()
        val activity = controller.get()
        controller.pause().stop()

        activity.pagePool.signIn(calendar)
        idle()
        assertEquals(activity.initialUrl(), activity.navigatorAt(R.id.hotwire_page_pool_main).location)

        controller.start()
        idle()

        assertEquals(calendar, activity.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `the page the user tapped switching the pool off comes forward, as the one page left`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()

        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = false)
        idle()

        assertFalse(pool.switchedOn)
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId, "the tapped page shows rather than being dropped")
        assertFalse(pool.state.canGoBack)
    }
}
