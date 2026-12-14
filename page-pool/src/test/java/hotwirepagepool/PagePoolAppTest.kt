package hotwirepagepool

import android.app.ActivityManager
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.webkit.WebView
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.decisions.PageMarkers
import hotwirepagepool.loading.FrameWaiter
import dev.hotwire.core.config.Hotwire
import dev.hotwire.navigation.navigator.Navigator
import java.time.Duration
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/** Runs the pool in a launched TestPagePoolActivity under Robolectric. Each subclass tests one part of what the pool does. */
abstract class PagePoolAppTest {
    protected val overview = "https://app.example.com/app/overview"
    protected val inbox = "https://app.example.com/app/inbox"
    protected val calendar = "https://app.example.com/app/schedules/me"
    protected val settings = "https://app.example.com/app/settings"

    /** Where PagePoolEvents sent its lines before the test, put back after it so no test's catcher outlives it. */
    private val problemsBefore = PagePoolEvents.problems
    private val sinkBefore = PagePoolEvents.sink

    @Before
    fun setUp() {
        TestPagePoolActivity.configureSite()
        TestPagePoolActivity.storedSignIn = null
        faults.clear()
        PageMarkers.faultedThisRun = false
        PagePoolEvents.problems = { kind, line, error -> if (kind == PagePoolEvents.Kind.FAULT) faults += "$line: $error" }
    }

    @After
    fun tearDown() {
        PagePoolEvents.problems = problemsBefore
        PagePoolEvents.sink = sinkBefore
        PagePoolSettings.reset()
        TestPagePoolActivity.storedSignIn = null
        assertTrue(faults.isEmpty(), "the pool reported a fault: $faults")
    }

    /**
     * What each launched pool runs with. Without a spare, a tap opens a new
     * WebView, where the app with no spare ready reuses a page; and without the
     * wait, work out of sight doesn't wait for pages that never say they've
     * finished. Tests of those parts, and PagePoolTogetherTest, switch them on.
     */
    protected var options = PagePoolOptions(waitsForSettledPage = false, keepsSpare = false)

    /** Faults the pool reported. Any fails the test, unless the test expects one and clears them. */
    protected val faults = mutableListOf<String>()

    /** Records whether its page is running, as a paused WebView's page sees itself hidden. */
    protected class TrackedWebView(context: android.content.Context) : dev.hotwire.core.turbo.webview.HotwireWebView(context, null) {
        var running = false
        var pauses = 0

        override fun onResume() {
            running = true
            super.onResume()
        }

        override fun onPause() {
            running = false
            pauses++
            super.onPause()
        }
    }

    /** Runs [test] with every WebView the app makes tracked. */
    protected fun withTrackedWebViews(test: () -> Unit) {
        val previous = Hotwire.config.makeCustomWebView
        Hotwire.config.makeCustomWebView = { context -> TrackedWebView(context) }
        try {
            test()
        } finally {
            Hotwire.config.makeCustomWebView = previous
        }
    }

    protected fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Lets [ms] pass on the main thread, running whatever comes due meanwhile. */
    protected fun waitFor(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** The library's spinner shows as soon as a page loads behind, so this only lets what is due run. */
    protected fun spinnerRevealed() = idle()

    /** The library's spinner has no minimum time up, so this only lets what is due run. */
    protected fun spinnerShownLongEnough() = idle()

    /** Main reports in from owner-a's session, with the site having the pool on and main to be kept. */
    protected fun PagePool.mainReportsIn() = onPageLoaded(MAIN_NAVIGATOR, "owner-a", keep = true, enabled = true)

    /**
     * The app as it is once the site has switched the pool on, with memory to
     * spare and room for [capacity] pages, and every WebView counting as
     * started, as Robolectric's never start Turbo. Main is at [onScreen],
     * unless null, and lists [listed] to load ahead, unless null. Nothing out
     * of sight has started yet: the test waits for that.
     */
    protected fun poolOnWithRoom(
        controller: ActivityController<TestPagePoolActivity> = launched(),
        capacity: Int = 4,
        onScreen: String? = overview,
        listed: String? = null
    ): TestPagePoolActivity {
        val pool = controller.get().pagePool
        pool.webViewReady = { true }
        pool.memory.read = { memory(lowMemory = false) }
        pool.state.capacity = capacity
        onScreen?.let { pool.onPageChanged(MAIN_NAVIGATOR, it) }
        pool.mainReportsIn()
        listed?.let { pool.onPreloadsListed(MAIN_NAVIGATOR, it) }
        return controller.get()
    }

    protected fun launched(): ActivityController<TestPagePoolActivity> = Robolectric.buildActivity(TestPagePoolActivity::class.java).setup().also(::forTests)

    protected fun restoredFrom(saved: Bundle): ActivityController<TestPagePoolActivity> =
        Robolectric.buildActivity(TestPagePoolActivity::class.java).setup(saved).also(::forTests)

    /** Robolectric's WebViews never draw, so pages come forward without waiting for a frame. */
    private fun forTests(controller: ActivityController<TestPagePoolActivity>) {
        controller.get().pagePool.options = options
        controller.get().pagePool.frames = FrameWaiter { _, ready -> ready() }
    }

    protected fun PagePool.settle(navigatorName: String) =
        onRendered(navigatorName, checkNotNull(state.urlOf(checkNotNull(state.loadingHostId))))

    protected fun TestPagePoolActivity.navigatorAt(hostId: Int): Navigator = checkNotNull(delegate.findNavigatorHost(hostId)?.navigator)

    protected fun TestPagePoolActivity.webFragmentAt(hostId: Int): PagePoolWebFragment =
        checkNotNull(delegate.findNavigatorHost(hostId)?.childFragmentManager?.fragments?.filterIsInstance<PagePoolWebFragment>()?.firstOrNull())

    protected fun TestPagePoolActivity.container(hostId: Int): View = findViewById(hostId)

    protected fun webViewOf(activity: TestPagePoolActivity, hostId: Int): WebView? =
        activity.delegate.findNavigatorHost(hostId)?.navigator?.session?.webView

    protected fun assertRegistered(activity: TestPagePoolActivity, hostId: Int) {
        val fragment = activity.supportFragmentManager.findFragmentById(hostId)
        assertNotNull(fragment)
        assertSame<Any?>(fragment, activity.delegate.findNavigatorHost(hostId))
    }

    protected fun memory(lowMemory: Boolean) = ActivityManager.MemoryInfo().also {
        it.availMem = 4L * 1024 * 1024 * 1024
        it.threshold = 256L * 1024 * 1024
        it.lowMemory = lowMemory
    }

    /** Launches the app with Inbox open in the first slot, on screen. */
    protected fun onInboxInASlot(): ActivityController<TestPagePoolActivity> = launched().also { controller ->
        controller.get().pagePool.navigate(inbox)
        idle()
        controller.get().pagePool.settle("page-0")
        idle()
    }

    /** Launches the app with Overview, Inbox and Calendar alive, all from owner-a's session, and Calendar on screen. */
    protected fun threePagesAsOwnerA(): TestPagePoolActivity {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.state.capacity = 3
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.navigate(calendar)
        idle()
        pool.settle("page-1")
        idle()
        return activity
    }

    /**
     * With room for two pages: Inbox is seen in the first slot and
     * left, then Calendar loads into that container while it still shows Inbox,
     * and its visit there has started.
     */
    protected fun reuseInboxSlotForCalendar(): Pair<TestPagePoolActivity, WebView> {
        val activity = inboxLeftInASlot()
        activity.pagePool.navigate(calendar)
        idle()
        val slot = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        shadowOf(slot).lastEvaluatedJavascriptCallback.onReceiveValue("true")
        return activity to slot
    }

    /** With room for two pages: Inbox is seen in the first slot, then the user goes back to main. */
    protected fun inboxLeftInASlot(): TestPagePoolActivity {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.state.capacity = 2
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.back()
        idle()
        return activity
    }
}
