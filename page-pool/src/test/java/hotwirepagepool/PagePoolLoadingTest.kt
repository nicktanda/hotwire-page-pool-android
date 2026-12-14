package hotwirepagepool

import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import hotwirepagepool.loading.FrameWaiter
import hotwirepagepool.page.PageScripts
import dev.hotwire.core.turbo.errors.WebError
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The page loading behind: when it comes forward, late signals from the page its container held, failures, retries and timeouts. */
@RunWith(RobolectricTestRunner::class)
class PagePoolLoadingTest : PagePoolAppTest() {
    @Test
    fun `a page that fails to load behind comes forward straight away`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.navigate(inbox)
        idle()

        pool.onLoadFailed("page-0", inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertNull(pool.state.loadingHostId)
    }

    @Test
    fun `a late render of an abandoned page in a reused slot does not bring that slot forward`() {
        val pool = abandonCalendarInInboxSlotForSettings()

        pool.onRendered("page-0", calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
    }

    @Test
    fun `a late render of an abandoned page in a reused slot leaves the new load in place`() {
        val pool = abandonCalendarInInboxSlotForSettings()

        pool.onRendered("page-0", calendar)
        pool.onPageChanged("page-0", calendar)
        idle()

        assertEquals(settings, pool.state.urlOf(R.id.hotwire_page_pool_slot_1))
        assertEquals(settings, pool.state.stackEntries.last().url)
    }

    @Test
    fun `an abandoned load in a new WebView lets it go, so the container is free for the next page`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.state.capacity = 2
        pool.navigate(inbox)
        idle()
        val abandoned = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_slot_1))

        pool.back()
        idle()

        assertFalse(pool.state.isLive(R.id.hotwire_page_pool_slot_1), "nothing could find it again")
        assertNull(controller.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        assertTrue(shadowOf(abandoned).wasDestroyCalled())
    }

    /** Calendar loads into the slot Inbox was seen in, then is abandoned there for Settings, which loads into the same slot. */
    private fun abandonCalendarInInboxSlotForSettings(): PagePool {
        val pool = inboxLeftInASlot().pagePool
        pool.navigate(calendar)
        idle()
        pool.navigate(settings)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: settings reuses the slot")
        return pool
    }

    @Test
    fun `a failure of the page a reused slot held before leaves the new load behind`() {
        val pool = inboxLeftInASlot().pagePool
        pool.navigate(calendar)
        idle()

        pool.onLoadFailed("page-0", inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)

        pool.onLoadFailed("page-0", calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a failure of the page a reused slot held, after the new load began, asks for the new load again instead of showing an error`() {
        val (activity, _) = reuseInboxSlotForCalendar()
        val pool = activity.pagePool

        pool.onLoadFailed("page-0", inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertEquals(calendar, activity.delegate.findNavigatorHost(R.id.hotwire_page_pool_slot_1)?.navigator?.location)
    }

    @Test
    fun `the new load is asked for again only once, after which a failure shows`() {
        val (activity, _) = reuseInboxSlotForCalendar()
        val pool = activity.pagePool
        pool.onLoadFailed("page-0", inbox)
        idle()

        pool.onLoadFailed("page-0", inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a reused slot reporting it has drawn waits for Turbo to confirm no visit is still under way`() {
        val (activity, slot) = reuseInboxSlotForCalendar()
        val pool = activity.pagePool

        pool.onRendered("page-0", calendar)
        idle()
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)

        shadowOf(slot).lastEvaluatedJavascriptCallback.onReceiveValue("false")
        idle()
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)

        pool.onRendered("page-0", calendar)
        shadowOf(slot).lastEvaluatedJavascriptCallback.onReceiveValue("true")
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a reused slot comes forward once its visit completes, whatever its draw reports said`() {
        val (activity, _) = reuseInboxSlotForCalendar()
        val pool = activity.pagePool

        pool.onPageChanged("page-0", calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a load into a reused main that redirects back to main's page comes forward there`() {
        val controller = launched()
        val activity = controller.get()
        val pool = activity.pagePool
        pool.state.capacity = 2
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        pool.navigate(calendar)
        idle()
        val main = shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main)))
        main.lastEvaluatedJavascriptCallback.onReceiveValue("true")
        pool.onRendered(MAIN_NAVIGATOR, overview)
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        idle()

        assertEquals(overview, pool.state.urlOf(R.id.hotwire_page_pool_main))
        assertEquals(overview, pool.state.stackEntries.last().url)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
    }

    @Test
    fun `a page loading behind comes forward once its fragment reports it has drawn`() {
        val activity = launched().get()
        activity.pagePool.navigate(inbox)
        idle()

        activity.webFragmentAt(R.id.hotwire_page_pool_slot_1).onVisitRendered(inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, activity.pagePool.state.currentHostId)
    }

    @Test
    fun `a page loading behind comes forward to show its error once its fragment reports the failure`() {
        val activity = launched().get()
        activity.pagePool.navigate(inbox)
        idle()

        runCatching { activity.webFragmentAt(R.id.hotwire_page_pool_slot_1).onVisitErrorReceived(inbox, WebError.HostLookup) }
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, activity.pagePool.state.currentHostId)
    }

    @Test
    fun `a page that fails to load comes forward and the host is told, so it can drop chrome showing another page's state`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()

        pool.onLoadFailed("page-0", inbox)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertEquals(listOf("page-0"), activity.visitErrors)
    }

    @Test
    fun `a page loading into a container that held another page waits for it to draw, rather than show the old page`() {
        val activity = onInboxInASlot()
        val pool = activity.get().pagePool
        pool.state.capacity = 2

        pool.navigate(calendar)
        idle()
        assertTrue(pool.state.loadReusesContainer, "precondition: the pool is full, so main's container is reused")
        waitFor(PagePoolRules.LOAD_TIMEOUT_MS + 1_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId, "the page the user is on stays until the new one draws")
        assertEquals(R.id.hotwire_page_pool_main, pool.state.loadingHostId)
    }

    @Test
    fun `a load into a reused container that never draws is asked for natively, so the old page goes and its loading or error shows`() {
        val activity = onInboxInASlot()
        val pool = activity.get().pagePool
        pool.state.capacity = 2
        pool.navigate(calendar)
        idle()
        val loading = checkNotNull(pool.state.loadingHostId)

        waitFor(PagePoolRules.LOAD_TIMEOUT_MS + PagePoolRules.STALLED_LOAD_GIVE_UP_MS + 1_000)

        assertEquals(loading, pool.state.currentHostId)
        assertEquals(calendar, activity.get().navigatorAt(loading).location)
    }

    @Test
    fun `a load started just before the app comes back times out once, not twice`() {
        val activity = onInboxInASlot()
        val pool = activity.get().pagePool
        pool.state.capacity = 2
        pool.navigate(calendar)
        idle()
        assertTrue(pool.state.loadReusesContainer, "precondition: a load that waits longer once it times out")
        val timedOut = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { if (it.startsWith("load timed out")) timedOut += it }
        try {
            // The app coming back gives the load its full time again.
            pool.onStart()
            waitFor(PagePoolRules.LOAD_TIMEOUT_MS + 1_000)
        } finally {
            PagePoolEvents.sink = previous
        }

        assertEquals(1, timedOut.size, "$timedOut")
    }

    @Test
    fun `a load into a reused container that has stalled can be asked for again`() {
        val activity = onInboxInASlot()
        val pool = activity.get().pagePool
        pool.state.capacity = 2
        pool.navigate(calendar)
        idle()
        val stalledToken = pool.state.loadToken
        waitFor(PagePoolRules.LOAD_TIMEOUT_MS + 1_000)

        pool.navigate(calendar)
        idle()

        assertNotNull(pool.state.loadToken)
        assertNotEquals(stalledToken, pool.state.loadToken, "the load starts again")
    }

    @Test
    fun `a page that never reports in comes forward after a while rather than leaving the tap unanswered`() {
        val activity = launched().get()
        activity.pagePool.navigate(inbox)
        idle()

        waitFor(PagePoolRules.LOAD_TIMEOUT_MS)

        assertEquals(R.id.hotwire_page_pool_slot_1, activity.pagePool.state.currentHostId)
    }

    @Test
    fun `a page that has drawn comes forward only once its WebView has a frame of it ready, so no empty frame shows`() {
        val waiting = mutableListOf<() -> Unit>()
        val pool = launched().get().pagePool
        pool.frames = FrameWaiter { _, ready -> waiting += ready }
        pool.navigate(inbox)
        idle()

        pool.settle("page-0")
        idle()
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "drawn, but no frame ready yet")

        waiting.forEach { it() }
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a page that failed to load comes forward with its error straight away`() {
        val pool = launched().get().pagePool
        pool.frames = FrameWaiter { _, _ -> }
        pool.navigate(inbox)
        idle()

        pool.onLoadFailed("page-0", inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `a load behind tells the page on screen it is being left, and tells it it stays when the load is called off`() {
        val activity = launched().get()
        val pool = activity.pagePool
        val main = shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main)))

        pool.navigate(inbox)
        idle()
        assertEquals(PageScripts.leaving(true), main.lastEvaluatedJavascript)

        pool.backFrom(MAIN_NAVIGATOR)
        idle()
        assertEquals(PageScripts.leaving(false), main.lastEvaluatedJavascript)
    }

    @Test
    fun `the page a load behind replaces on screen isn't told it stays`() {
        val activity = launched().get()
        val pool = activity.pagePool
        val main = shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main)))

        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId, "precondition: inbox came forward")
        assertNotEquals(PageScripts.leaving(false), main.lastEvaluatedJavascript)
    }

    @Test
    fun `back in the app with a page still loading behind, the page on screen is told again that it is being left`() {
        val controller = launched()
        val pool = controller.get().pagePool
        val main = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_main))
        pool.navigate(inbox)
        idle()
        controller.pause().stop()
        // Going away clears what the page was told, as it can't be seen.
        main.evaluateJavascript("document.hidden", null)

        controller.start()
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: inbox still loads")
        assertEquals(PageScripts.leaving(true), shadowOf(main).lastEvaluatedJavascript)
    }

    private fun spinnerShowing(activity: TestPagePoolActivity): Boolean = listOf(R.id.hotwire_page_pool_main, R.id.hotwire_page_pool_slot_1).any { hostId ->
        val hotwireView = activity.findViewById<View>(hostId)?.findViewById<ViewGroup>(dev.hotwire.navigation.R.id.hotwire_view)
        hotwireView != null && (0 until hotwireView.childCount).any { hotwireView.getChildAt(it) is ProgressBar }
    }
}
