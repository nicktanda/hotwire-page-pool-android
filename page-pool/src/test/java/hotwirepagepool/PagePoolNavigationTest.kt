package hotwirepagepool

import android.content.DialogInterface
import android.net.Uri
import android.view.View
import android.webkit.JsResult
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

/** Going to pages: which page comes forward, what shows on top, and when a kept page is shown or loaded fresh. */
@RunWith(RobolectricTestRunner::class)
class PagePoolNavigationTest : PagePoolAppTest() {
    @Test
    fun `a second tap on a page still loading leaves it to finish`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.navigate(inbox)
        idle()

        pool.navigate(inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
    }

    @Test
    fun `a new tap while a page loads abandons it for the new one`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.navigate(inbox)
        idle()

        pool.navigate(calendar)
        idle()

        val loading = pool.state.loadingHostId
        assertNotNull(loading)
        assertEquals(calendar, pool.state.urlOf(loading))
        assertEquals(listOf(calendar), pool.state.stackEntries.drop(1).map { it.url })
    }

    @Test
    fun `a new page comes forward as soon as it has drawn, showing its own loading placeholders`() {
        val controller = launched()
        val activity = controller.get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()

        pool.onRendered("page-0", inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertNull(pool.state.loadingHostId)
    }

    @Test
    fun `a link opened before the web supports the pool is left to the page on screen`() {
        val controller = launched()
        val pool = controller.get().pagePool
        idle()

        controller.get().openFromOutside(inbox)
        idle()

        assertNull(pool.state.loadingHostId)
        assertNull(controller.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `a link opened once the web supports the pool loads behind the page on screen`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        idle()

        controller.get().openFromOutside(inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
    }

    @Test
    fun `a link to another origin opened from outside never reaches the pool, even once the web supports it`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        idle()

        controller.get().openFromOutside("https://other.example.com/app/inbox")
        pool.navigateFresh("https://other.example.com/app/inbox")
        idle()

        assertNull(pool.state.loadingHostId)
        assertNull(controller.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `the page on screen is drawn on top, active, and the one the app navigates with`() {
        val activity = onInboxInASlot().get()
        val slot = activity.delegate.findNavigatorHost(R.id.hotwire_page_pool_slot_1)
        val main = activity.delegate.findNavigatorHost(R.id.hotwire_page_pool_main)

        assertEquals(1f, activity.container(R.id.hotwire_page_pool_slot_1).translationZ)
        assertEquals(0f, activity.container(R.id.hotwire_page_pool_main).translationZ)
        assertTrue(activity.container(R.id.hotwire_page_pool_slot_1).isVisible)
        assertFalse(activity.container(R.id.hotwire_page_pool_main).isVisible)
        assertEquals(Lifecycle.State.RESUMED, slot?.lifecycle?.currentState)
        assertEquals(Lifecycle.State.STARTED, main?.lifecycle?.currentState)
        assertEquals("page-0", activity.delegate.currentNavigator?.configuration?.name)
    }

    @Test
    fun `a page loading behind stays visible underneath, so it reports when it has drawn`() {
        val activity = launched().get()

        activity.pagePool.navigate(inbox)
        idle()

        assertTrue(activity.container(R.id.hotwire_page_pool_slot_1).isVisible)
        assertEquals(0f, activity.container(R.id.hotwire_page_pool_slot_1).translationZ)
        assertEquals(1f, activity.container(R.id.hotwire_page_pool_main).translationZ)
        assertEquals(MAIN_NAVIGATOR, activity.delegate.currentNavigator?.configuration?.name)
    }

    @Test
    fun `a live page brought back asks itself whether it needs refreshing`() {
        val activity = onInboxInASlot().get()
        val mainWebView = checkNotNull(activity.navigatorAt(R.id.hotwire_page_pool_main).session.webView)

        activity.pagePool.back()
        idle()

        assertTrue(shadowOf(mainWebView).lastEvaluatedJavascript.contains("__pagePoolShown"))
    }

    @Test
    fun `after a change, the next page visited loads fresh rather than shown as kept, and the rest stay`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool

        pool.onDataChanged("page-1")
        idle()
        pool.navigate(inbox)
        idle()

        assertNotNull(pool.state.loadingHostId, "the kept page went, so it loads again")
        assertNotNull(pool.state.urlOf(R.id.hotwire_page_pool_main), "pages the user is not going to stay kept")
    }

    @Test
    fun `a notification or link opening a kept page loads it fresh, keeping the rest`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool

        pool.navigateFresh(inbox)
        idle()

        assertNotNull(pool.state.loadingHostId, "the kept page went, so it loads again")
        assertNotNull(pool.state.urlOf(R.id.hotwire_page_pool_main))
    }

    @Test
    fun `the page on screen landing where a kept page is lets the older copy go, so the newer one is found`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool

        pool.onPageChanged("page-1", inbox)
        idle()

        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.currentHostId)
    }

    @Test
    fun `going back uses up a change, so a later visit shows its kept page`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        pool.onDataChanged("page-1")
        idle()

        pool.back()
        idle()
        pool.navigate(calendar)
        idle()

        assertNull(pool.state.loadingHostId, "the kept page is just shown")
    }

    @Test
    fun `only the visit straight after a change loads fresh`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        pool.onDataChanged("page-1")
        idle()
        pool.navigate(calendar)
        idle()

        pool.navigate(inbox)
        idle()

        assertNull(pool.state.loadingHostId, "the kept page is just shown")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a change reported by a page out of sight leaves the next visit to show a kept page`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool

        pool.onDataChanged("page-0")
        idle()
        pool.navigate(inbox)
        idle()

        assertNull(pool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `going to the page on screen abandons a page loading behind, so it does not come forward over it`() {
        val pool = onInboxInASlot().get().pagePool
        pool.navigate(calendar)
        idle()

        pool.navigate(inbox)
        idle()

        assertNull(pool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a page loading behind that lands where a kept page is lets the older copy go once shown`() {
        val activity = threePagesAsOwnerA()
        val pool = activity.pagePool
        pool.state.capacity = 4
        pool.navigate("https://app.example.com/app/settings")
        idle()
        val loading = checkNotNull(pool.state.loadingHostId)

        pool.onRendered(pool.navigatorName(loading), inbox)
        idle()

        assertEquals(loading, pool.state.currentHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `the page loading behind only counts as on screen once it comes forward, and the page it replaced stops counting`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()

        assertTrue(activity.webFragmentAt(R.id.hotwire_page_pool_main).isOnScreen())
        assertFalse(activity.webFragmentAt(R.id.hotwire_page_pool_slot_1).isOnScreen(), "inbox is still loading behind")

        pool.settle("page-0")
        idle()

        assertFalse(activity.webFragmentAt(R.id.hotwire_page_pool_main).isOnScreen(), "main is out of sight now")
        assertTrue(activity.webFragmentAt(R.id.hotwire_page_pool_slot_1).isOnScreen())
    }

    @Test
    fun `the page on screen shows its alerts and confirms, answered by the user`() {
        val activity = launched().get()
        val webView = activity.navigatorAt(R.id.hotwire_page_pool_main).session.webView
        val client = checkNotNull(shadowOf(webView).webChromeClient)
        val alert = mockk<JsResult>(relaxUnitFun = true)
        val confirm = mockk<JsResult>(relaxUnitFun = true)

        assertTrue(client.onJsAlert(webView, overview, "Saved", alert))
        val shownAlert = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(shownAlert.isShowing)
        shownAlert.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        verify { alert.confirm() }

        assertTrue(client.onJsConfirm(webView, overview, "Sure?", confirm))
        val shownConfirm = ShadowDialog.getLatestDialog() as AlertDialog
        shownConfirm.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        idle()
        verify { confirm.cancel() }
    }

    @Test
    fun `a tap to another origin never reaches the pool, as only the trusted origin is the app's`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.state.capacity = 1
        pool.mainReportsIn()
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
        val mainAt = activity.navigatorAt(R.id.hotwire_page_pool_main).location

        pool.navigate("https://other.example.com/app/inbox")
        idle()

        assertFalse(shadowOf(webView).lastEvaluatedJavascript.orEmpty().contains("visitLocationWithOptionsAndRestorationIdentifier"))
        assertEquals(mainAt, activity.navigatorAt(R.id.hotwire_page_pool_main).location)
        assertNull(pool.state.loadingHostId)
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `a visit on the same site is still visited with Turbo`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.state.capacity = 1
        pool.mainReportsIn()
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
        val sameSite = Uri.parse(checkNotNull(webView.url)).buildUpon().path("/app/inbox").clearQuery().build().toString()

        pool.navigate(sameSite)
        idle()

        assertTrue(shadowOf(webView).lastEvaluatedJavascript.orEmpty().contains("visitLocationWithOptionsAndRestorationIdentifier"))
    }

    @Test
    fun `TalkBack only reaches the page on screen, not the one loading behind it`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        val loading = checkNotNull(pool.state.loadingHostId)

        assertTrue(activity.container(loading).isVisible, "precondition: visible underneath so it draws")
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, activity.container(loading).importantForAccessibility)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, activity.container(R.id.hotwire_page_pool_main).importantForAccessibility)
    }

    @Test
    fun `a page coming on screen is named to TalkBack as a new screen, and only that page`() {
        val activity = launched().get()
        val pool = activity.pagePool
        assertNull(activity.container(R.id.hotwire_page_pool_main).accessibilityPaneTitle, "the first page is announced with the app")

        pool.navigate(inbox)
        idle()
        assertNull(activity.container(R.id.hotwire_page_pool_slot_1).accessibilityPaneTitle, "not while it loads behind")

        pool.settle("page-0")
        idle()
        assertNotNull(activity.container(R.id.hotwire_page_pool_slot_1).accessibilityPaneTitle)
        assertNull(activity.container(R.id.hotwire_page_pool_main).accessibilityPaneTitle)

        pool.back()
        idle()
        assertNotNull(activity.container(R.id.hotwire_page_pool_main).accessibilityPaneTitle)
        assertNull(activity.container(R.id.hotwire_page_pool_slot_1).accessibilityPaneTitle)
    }
}
