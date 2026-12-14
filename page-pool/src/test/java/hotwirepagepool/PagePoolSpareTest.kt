package hotwirepagepool

import android.content.ComponentCallbacks2
import androidx.core.view.isVisible
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.R
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The spare WebView the pool keeps started out of sight, so a new page is a quick visit within it. */
@RunWith(RobolectricTestRunner::class)
class PagePoolSpareTest : PagePoolAppTest() {
    private val spare get() = TestPagePoolActivity.spareUrl()

    /** Waits until the app has been quiet long enough for work out of sight to start. */
    private fun later() = waitFor(PagePoolRules.QUIET_AFTER_MS)

    /** Every test here keeps a spare, as the app does. */
    @Before
    fun keepSpare() {
        options = options.copy(keepsSpare = true)
    }

    /** Launches the app with the pool switched on, and waits for the spare WebView to start after its pause. */
    private fun withSpare(capacity: Int = 4): TestPagePoolActivity = poolOnWithRoom(capacity = capacity, onScreen = null).also { later() }

    /** Goes to [url] through the spare and waits for the next spare to start. */
    private fun TestPagePoolActivity.openThroughSpare(url: String, name: String) {
        pagePool.navigate(url)
        idle()
        pagePool.onPageChanged(name, url)
        idle()
        later()
    }

    @Test
    fun `a slow page loading into the spare comes forward at the timeout, as the spare only showed an empty page`() {
        val pool = withSpare().pagePool
        pool.navigate(inbox)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: inbox loads into the spare")

        waitFor(PagePoolRules.LOAD_TIMEOUT_MS + 1_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
    }

    @Test
    fun `the spare is paused once it lands, so its page knows it's hidden`() = withTrackedWebViews {
        val activity = withSpare()
        val spareView = webViewOf(activity, R.id.hotwire_page_pool_slot_1) as TrackedWebView
        val pausesBefore = spareView.pauses

        activity.pagePool.onPageChanged("page-0", spare)
        idle()

        assertTrue(spareView.pauses > pausesBefore)
        assertFalse(spareView.running)
    }

    @Test
    fun `a page loading behind keeps running as it lands, and is paused once it's out of sight again`() = withTrackedWebViews {
        val activity = withSpare()
        val pool = activity.pagePool
        val inboxView = webViewOf(activity, R.id.hotwire_page_pool_slot_1) as TrackedWebView

        pool.navigate(inbox)
        idle()
        pool.onPageChanged("page-0", inbox)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId, "precondition: inbox came forward")
        assertTrue(inboxView.running)

        assertTrue(pool.back())
        idle()
        assertFalse(inboxView.running)
    }

    @Test
    fun `back that abandons a load into a page already seen starts a spare again`() {
        val activity = withSpare()
        val pool = activity.pagePool
        activity.openThroughSpare(inbox, "page-0")
        assertTrue(pool.back())
        idle()
        val failed = checkNotNull(pool.state.warmHostId)
        pool.onLoadFailed(pool.navigatorName(failed), spare)
        idle()
        assertNull(pool.state.warmHostId, "precondition: the spare failed and is held back")

        pool.navigate(calendar)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: calendar reuses hidden Inbox")
        assertTrue(pool.back())
        later()

        assertNotNull(pool.state.warmHostId)
    }

    @Test
    fun `the next spare starts as soon as the spare's page comes forward, so a quick tap has the most time to find it`() {
        val pool = withSpare().pagePool
        pool.navigate(inbox)
        idle()

        pool.onPageChanged("page-0", inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.warmHostId)
    }

    @Test
    fun `a spare still starting is passed over, so the tap reuses a page that has started rather than wait`() {
        val activity = withSpare()
        val pool = activity.pagePool
        activity.openThroughSpare(inbox, "page-0")
        pool.webViewReady = { it != pool.state.warmHostId }

        pool.navigate(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.loadingHostId, "main has started, the new spare hasn't")
        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.warmHostId, "the spare keeps starting for the next tap")
    }

    @Test
    fun `on a full pool, no page is let go for a spare, and the next new page reuses the one seen longest ago`() {
        val activity = withSpare(capacity = 3)
        val pool = activity.pagePool
        activity.openThroughSpare(inbox, "page-0")
        activity.openThroughSpare(calendar, "page-1")

        assertNull(pool.state.warmHostId, "the spare only takes a free container")
        assertNotNull(pool.state.hiddenHostAt(inbox), "inbox is still kept")

        pool.navigate(settings)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.loadingHostId, "main, the hidden page seen longest ago, gives its WebView")
        assertNotNull(pool.state.hiddenHostAt(inbox), "inbox is still kept")
    }

    @Test
    fun `with a spare already waiting, a page coming forward lets no other page go`() {
        val activity = withSpare(capacity = 3)
        val pool = activity.pagePool
        activity.openThroughSpare(inbox, "page-0")
        val warm = pool.state.warmHostId

        pool.back()
        idle()
        later()

        assertEquals(warm, pool.state.warmHostId)
        assertNotNull(pool.state.hiddenHostAt(inbox), "inbox is still kept")
    }

    @Test
    fun `a pool of two keeps no spare once both its pages are used, since neither can be let go`() {
        val activity = withSpare(capacity = 2)
        val pool = activity.pagePool
        activity.openThroughSpare(inbox, "page-0")

        assertNull(pool.state.warmHostId)
        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_main))
        assertTrue(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `once the site has the pool on, a spare webview starts out of sight on the spare page`() {
        val activity = withSpare()

        assertEquals(R.id.hotwire_page_pool_slot_1, activity.pagePool.state.warmHostId)
        assertEquals(spare, activity.navigatorAt(R.id.hotwire_page_pool_slot_1).configuration.startLocation)
        assertFalse(activity.container(R.id.hotwire_page_pool_slot_1).isVisible)
        assertEquals(R.id.hotwire_page_pool_main, activity.pagePool.state.currentHostId)
    }

    @Test
    fun `the spare waits until the page on screen has finished loading`() {
        options = options.copy(waitsForSettledPage = true)
        val activity = withSpare()
        val pool = activity.pagePool
        assertNull(pool.state.warmHostId, "Home is still loading its frames")

        pool.onPageSettled(MAIN_NAVIGATOR, true)
        later()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId)
    }

    @Test
    fun `the spare starts anyway once the page on screen has been waited on long enough`() {
        options = options.copy(waitsForSettledPage = true)
        val activity = withSpare()
        val pool = activity.pagePool

        waitFor(PagePoolRules.SETTLE_WAIT_LIMIT_MS + 1_000)

        assertNotNull(pool.state.warmHostId, "a page that never says it has finished is only waited on so long")
    }

    @Test
    fun `the page on screen gets its full wait again once the app is back, as it can't load while away`() {
        options = options.copy(waitsForSettledPage = true)
        val controller = launched()
        val pool = poolOnWithRoom(controller, onScreen = null).pagePool
        later()
        assertNull(pool.state.warmHostId, "precondition: Home is still loading its frames")

        controller.pause().stop()
        waitFor(PagePoolRules.SETTLE_WAIT_LIMIT_MS * 2)
        controller.start()
        later()

        assertNull(pool.state.warmHostId, "the time away doesn't count as waiting")
        waitFor(PagePoolRules.SETTLE_WAIT_LIMIT_MS)
        assertNotNull(pool.state.warmHostId)
    }

    @Test
    fun `a page brought back may refresh, so the spare waits until it says again that it has finished`() {
        options = options.copy(waitsForSettledPage = true)
        val activity = withSpare()
        val pool = activity.pagePool
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        later()
        activity.openThroughSpare(inbox, "page-0")
        pool.onPageSettled("page-0", true)
        later()
        val warm = checkNotNull(pool.state.warmHostId) { "precondition: a spare started on Inbox" }
        pool.onLoadFailed(pool.navigatorName(warm), spare)
        idle()

        assertTrue(pool.back())
        later()
        assertNull(pool.state.warmHostId, "Home may be refreshing")

        pool.onPageSettled(MAIN_NAVIGATOR, true)
        later()
        assertNotNull(pool.state.warmHostId)
    }

    @Test
    fun `no spare starts before the site has the pool on`() {
        val activity = launched().get()

        later()

        assertNull(activity.pagePool.state.warmHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `a new page is a visit within the spare, rather than a webview starting from scratch`() {
        val activity = withSpare()
        val pool = activity.pagePool
        val spareFragment = activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1)

        pool.navigate(inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertSame(spareFragment, activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
        val visit = shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))).lastEvaluatedJavascript
        assertTrue(visit.contains("visitLocationWithOptionsAndRestorationIdentifier"), visit)
        assertTrue(visit.contains("__pagePoolSkipViewTransitions()"), "view transitions are off for a visit out of sight")
        assertTrue(activity.container(R.id.hotwire_page_pool_slot_1).isVisible, "it loads behind, visible so it can draw")
    }

    @Test
    fun `once the spare's page comes forward, another spare starts`() {
        val activity = withSpare()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        pool.onPageChanged("page-0", inbox)
        idle()

        later()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.warmHostId)
        assertNotNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_2))
    }

    @Test
    fun `no spare starts while a page is loading behind`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.memory.read = { memory(lowMemory = false) }
        // With no spare yet, a tap would visit within main, so this one opens a WebView to load behind.
        pool.state.growsThroughSpare = false
        pool.navigate(inbox)
        idle()

        pool.mainReportsIn()
        later()

        assertNull(pool.state.warmHostId)
    }

    @Test
    fun `no spare starts when memory is short`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.memory.read = { memory(lowMemory = true) }

        pool.mainReportsIn()
        later()

        assertNull(pool.state.warmHostId)
    }

    @Test
    fun `the spare goes first when the system asks for memory back`() {
        val activity = withSpare()

        activity.pagePool.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        idle()

        assertNull(activity.pagePool.state.warmHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `short of memory, the spare goes as the user moves to a page still kept`() {
        val activity = withSpare()
        val pool = activity.pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, overview)
        pool.navigate(inbox)
        idle()
        pool.onPageChanged("page-0", inbox)
        idle()
        later()

        pool.memory.read = { memory(lowMemory = true) }
        pool.navigate(overview)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertNull(pool.state.warmHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_2))
    }

    @Test
    fun `short of memory, the spare still takes the next page, as it is started already, and no other starts`() {
        val activity = withSpare()
        val pool = activity.pagePool

        pool.memory.read = { memory(lowMemory = true) }
        pool.navigate(inbox)
        idle()
        pool.onPageChanged("page-0", inbox)
        idle()
        later()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertNull(pool.state.warmHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_2))
    }

    @Test
    fun `the spare goes with the session, as it was loaded under the previous one`() {
        val activity = withSpare()

        activity.pagePool.onSessionChanged(MAIN_NAVIGATOR)
        idle()

        assertNull(activity.pagePool.state.warmHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `the spare reporting its page in changes nothing`() {
        val activity = withSpare()
        val pool = activity.pagePool

        pool.onPageLoaded("page-0", "owner-b", keep = false, enabled = true)
        pool.onPageChanged("page-0", spare)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `after a recreate, the spare starts again rather than coming back`() {
        val controller = launched()
        controller.get().pagePool.memory.read = { memory(lowMemory = false) }
        controller.get().pagePool.mainReportsIn()
        later()
        assertNotNull(controller.get().pagePool.state.warmHostId, "precondition: a spare had started")
        val saved = android.os.Bundle()
        controller.saveInstanceState(saved)

        val restored = restoredFrom(saved).get()

        assertNull(restored.pagePool.state.warmHostId)
        assertNull(restored.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))

        restored.pagePool.memory.read = { memory(lowMemory = false) }
        restored.pagePool.mainReportsIn()
        later()
        assertNotNull(restored.pagePool.state.warmHostId, "a new spare starts")
    }

    /** Runs [during], returning the lines the pool recorded meanwhile. */
    private fun recorded(during: () -> Unit): List<String> {
        val lines = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { lines += it }
        try {
            during()
        } finally {
            PagePoolEvents.sink = previous
        }
        return lines
    }

    /** The person visits Inbox within the page on screen, which finishes loading. */
    private fun PagePool.movesOnWithinThePageOnScreen() {
        navigate(inbox)
        idle()
        onPageChanged(MAIN_NAVIGATOR, inbox)
        onPageSettled(MAIN_NAVIGATOR, true)
        later()
    }

    @Test
    fun `a failed spare goes, and none starts again on a timer or as the page on screen refreshes, only as the person moves on`() {
        val pool = withSpare().pagePool

        pool.onLoadFailed("page-0", spare)
        waitFor(60 * 60 * 1_000)
        assertNull(pool.state.warmHostId, "not tried again however long the app waits")

        // A live update refreshes the page on screen.
        pool.onPageSettled(MAIN_NAVIGATOR, false)
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        later()
        assertNull(pool.state.warmHostId, "not as the page on screen refreshes itself")

        pool.movesOnWithinThePageOnScreen()
        assertNotNull(pool.state.warmHostId, "tried again once the person moves on")
    }

    @Test
    fun `a spare that never lands is let go after a while, and none starts again until the person moves on`() {
        val activity = withSpare()
        val pool = activity.pagePool

        val lines = recorded { waitFor(PagePoolRules.OUT_OF_SIGHT_GIVE_UP_MS) }

        assertTrue(lines.any { it.startsWith("gave up on a spare starting out of sight") }, "$lines")
        assertNull(pool.state.warmHostId)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1), "its WebView goes")
        waitFor(60 * 60 * 1_000)
        assertNull(pool.state.warmHostId, "none started on a timer")

        pool.movesOnWithinThePageOnScreen()
        assertNotNull(pool.state.warmHostId)
    }

    @Test
    fun `a spare isn't given up on while the app is away, and gets its full time once back`() {
        val controller = launched()
        val pool = poolOnWithRoom(controller, onScreen = null).pagePool
        later()
        assertNotNull(pool.state.warmHostId, "precondition: the spare is starting")

        val lines = recorded {
            controller.pause().stop()
            waitFor(PagePoolRules.OUT_OF_SIGHT_GIVE_UP_MS * 2)
            assertNotNull(pool.state.warmHostId, "not while the app is away")

            controller.start()
            waitFor(PagePoolRules.OUT_OF_SIGHT_GIVE_UP_MS - 1_000)
            assertNotNull(pool.state.warmHostId, "it has its full time once back")
            waitFor(2_000)
        }

        assertEquals(1, lines.count { it.startsWith("gave up on a spare starting out of sight") }, "$lines")
    }

    @Test
    fun `a page on screen that never says it has finished loading is reported once, not each time work out of sight looks`() {
        options = options.copy(waitsForSettledPage = true)
        val activity = withSpare()
        val pool = activity.pagePool

        val lines = recorded {
            waitFor(PagePoolRules.SETTLE_WAIT_LIMIT_MS)
            pool.onPageChanged(pool.navigatorName(checkNotNull(pool.state.warmHostId) { "the spare started anyway" }), spare)
            later()
            pool.onStop()
            pool.onStart()
            later()
        }

        assertEquals(1, lines.count { it.startsWith("page on screen never said it finished loading") }, "$lines")
    }

    @Test
    fun `with the page on screen on another origin, the spare still starts on the trusted origin, as only it is the app's`() {
        val activity = poolOnWithRoom(onScreen = "https://other.example.com/app/overview")
        later()

        assertEquals(spare, activity.navigatorAt(checkNotNull(activity.pagePool.state.warmHostId)).configuration.startLocation)
    }

    @Test
    fun `a page on screen loaded from scratch, as when its own Turbo can't visit, has to finish loading again before a spare starts`() {
        options = options.copy(waitsForSettledPage = true)
        val activity = withSpare()
        val pool = activity.pagePool
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        later()
        pool.onLoadFailed(pool.navigatorName(checkNotNull(pool.state.warmHostId)), spare)
        idle()

        // With no spare, the tap visits within the page on screen, whose Turbo turns the visit down.
        pool.navigate(inbox)
        idle()
        shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))).lastEvaluatedJavascriptCallback.onReceiveValue("false")
        idle()
        pool.onStop()
        pool.onStart()
        later()
        assertNull(pool.state.warmHostId, "the page on screen is loading again")

        pool.onPageSettled(MAIN_NAVIGATOR, true)
        later()
        assertNotNull(pool.state.warmHostId)
    }
}
