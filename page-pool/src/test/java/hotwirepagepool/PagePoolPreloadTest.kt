package hotwirepagepool

import android.content.ComponentCallbacks2
import android.view.ViewGroup
import android.widget.ProgressBar
import androidx.core.view.isVisible
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.page.PageCallToken
import hotwirepagepool.R
import hotwirepagepool.page.PagePoolInterface
import hotwirepagepool.page.PageScripts
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The pages the site lists, such as the tab bar's tabs, loaded out of sight while the app is quiet. */
@RunWith(RobolectricTestRunner::class)
class PagePoolPreloadTest : PagePoolAppTest() {
    private val spare get() = TestPagePoolActivity.spareUrl()

    /** Every test here keeps a spare, as the app does, since each listed page loads within one. */
    @Before
    fun keepSpare() {
        options = options.copy(keepsSpare = true)
    }

    /** Launched on overview, with the site having the pool on, calendar and inbox listed, and the spare landed, so calendar is loading within it. */
    private fun listingCalendarAndInbox(): TestPagePoolActivity {
        val activity = poolOnWithRoom(listed = "/app/schedules/me /app/inbox")
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)
        return activity
    }

    private fun TestPagePoolActivity.startAt(hostId: Int) = navigatorAt(hostId).configuration.startLocation

    @Test
    fun `a late failure of the spare's own page doesn't drop the tab now loading in it`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        assertEquals(calendar, pool.state.urlOf(R.id.hotwire_page_pool_slot_1), "precondition: calendar is loading ahead in the spare")

        pool.onLoadFailed("page-0", spare)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.hiddenHostAt(calendar))
    }

    /** Main reports in at overview and lists the tabs again, then the spare that starts lands, so a listed page would load in it. */
    private fun PagePool.listsTheTabsAgainAndLandsASpare(): Int {
        onPageChanged(MAIN_NAVIGATOR, overview)
        onPreloadsListed(MAIN_NAVIGATOR, "/app/schedules/me /app/inbox")
        waitFor(1_000)
        val spareHost = assertNotNull(state.warmHostId, "precondition: a spare has started, which a listed page would load in")
        onPageChanged(navigatorName(spareHost), spare)
        waitFor(2_000)
        return spareHost
    }

    @Test
    fun `after the renderer is lost, nothing loads ahead again that session, even when the tabs are listed again`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        assertEquals(calendar, pool.state.urlOf(R.id.hotwire_page_pool_slot_1), "precondition: calendar was loading ahead")

        pool.onRendererLost()
        idle()
        val spareHost = pool.listsTheTabsAgainAndLandsASpare()

        assertEquals(spareHost, pool.state.warmHostId, "the spare stays a spare")
        assertNull(pool.state.hiddenHostAt(calendar))
        assertNull(pool.state.hiddenHostAt(inbox))
    }

    @Test
    fun `after the renderer is lost, a new session loads the tabs ahead again`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onRendererLost()
        idle()

        pool.onSessionChanged(MAIN_NAVIGATOR)
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        pool.listsTheTabsAgainAndLandsASpare()

        assertNotNull(pool.state.hiddenHostAt(calendar), "calendar loads ahead")
    }

    @Test
    fun `after the renderer is lost, the site switching the pool off and on again doesn't bring loading ahead back that session`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onRendererLost()
        idle()

        pool.onPageLoaded(MAIN_NAVIGATOR, "owner-a", keep = true, enabled = false)
        idle()
        pool.mainReportsIn()
        val spareHost = pool.listsTheTabsAgainAndLandsASpare()

        assertEquals(spareHost, pool.state.warmHostId, "the spare stays a spare")
        assertNull(pool.state.hiddenHostAt(calendar))
        assertNull(pool.state.hiddenHostAt(inbox))
    }

    @Test
    fun `once the spare has landed, the first listed page loads within it, out of sight, marked as loaded ahead`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        assertEquals(calendar, pool.state.urlOf(R.id.hotwire_page_pool_slot_1))
        assertNull(pool.state.warmHostId)
        val visit = shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))).lastEvaluatedJavascript
        assertTrue(visit.contains("visitLocationWithOptionsAndRestorationIdentifier") && visit.contains("__pagePoolLoadingAhead = true"), visit)
        assertFalse(activity.container(R.id.hotwire_page_pool_slot_1).isVisible)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `a list split across lines, as a multi-line attribute writes it, still loads its pages`() {
        val activity = poolOnWithRoom(listed = "\n  /app/schedules/me\n\t/app/inbox\n")
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)

        assertEquals(calendar, pool.state.urlOf(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `the listed pages load one at a time, each once the one before has landed, through a new spare`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        waitFor(1_000)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_2), "calendar hasn't landed yet")

        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)
        assertEquals(spare, activity.startAt(R.id.hotwire_page_pool_slot_2), "a new spare starts")

        pool.onPageChanged("page-1", spare)
        waitFor(1_000)
        assertEquals(inbox, pool.state.urlOf(R.id.hotwire_page_pool_slot_2))
    }

    @Test
    fun `a preloaded page is paused once it lands, so it knows it's hidden, and resumed when used`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)

        val calendarWebView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        assertTrue(shadowOf(calendarWebView).wasOnPauseCalled(), "calendar")
        assertFalse(shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))).wasOnPauseCalled(), "the page on screen")
        assertFalse(shadowOf(calendarWebView).wasOnResumeCalled())

        pool.navigate(calendar)
        idle()

        assertTrue(shadowOf(calendarWebView).wasOnResumeCalled())
    }

    @Test
    fun `a tab that never lands is let go after a while, so the next can start`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        waitFor(PagePoolRules.OUT_OF_SIGHT_GIVE_UP_MS)
        assertNull(pool.state.hiddenHostAt(calendar), "calendar is let go")

        waitFor(1_000)
        assertEquals(spare, activity.startAt(checkNotNull(pool.state.warmHostId)), "a new spare starts")
    }

    @Test
    fun `a tab let go after taking too long, then tapped, loads behind with the spinner rather than show a page that hasn't loaded`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        waitFor(PagePoolRules.OUT_OF_SIGHT_GIVE_UP_MS)

        pool.navigate(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen")
        assertNotNull(pool.state.loadingHostId, "calendar loads behind")
        spinnerRevealed()
        assertTrue(spinnerShowing(activity))
    }

    private fun spinnerShowing(activity: TestPagePoolActivity): Boolean {
        val hotwireView = activity.container(R.id.hotwire_page_pool_main).findViewById<ViewGroup>(dev.hotwire.navigation.R.id.hotwire_view)
        return hotwireView != null && (0 until hotwireView.childCount).any { hotwireView.getChildAt(it) is ProgressBar }
    }

    @Test
    fun `a tab tapped while still loading ahead loads behind with the spinner, and comes forward once it lands`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        val tab = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))

        pool.navigate(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen while calendar lands")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertEquals(PageScripts.NOT_LOADING_AHEAD, shadowOf(tab).lastEvaluatedJavascript, "what it asks for now isn't marked as loaded ahead")
        spinnerRevealed()
        assertTrue(spinnerShowing(activity))

        pool.onPageChanged("page-0", calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        val shown = shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))).lastEvaluatedJavascript
        assertTrue(
            shown.contains("__pagePoolShown(true)"),
            "told it's shown for the first time, so it fetches what the site held back while it loaded ahead: $shown"
        )
    }

    @Test
    fun `a tab tapped while loading ahead, just after a form was sent, loads afresh behind Home in the same WebView`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        val tab = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        pool.onDataChanged(MAIN_NAVIGATOR)

        pool.navigate(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "calendar loads behind, in the WebView it was loading ahead in")
        val visit = shadowOf(tab).lastEvaluatedJavascript
        assertTrue(visit.contains("visitLocationWithOptionsAndRestorationIdentifier"), visit)
        assertTrue(visit.contains("__pagePoolLoadingAhead = false"), "no longer marked as loaded ahead")
        assertEquals(calendar, pool.state.stackEntries.last().url)
    }

    @Test
    fun `a tab taken over while loading ahead, then left for another tap, gives that tap its WebView and Home stays`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.navigate(calendar)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: calendar loads behind")

        pool.navigate(inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen")
        assertEquals(overview, pool.state.urlOf(R.id.hotwire_page_pool_main), "Home is still Home")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "inbox loads in the WebView calendar had started")
        assertEquals(inbox, pool.state.loadingUrl)
    }

    @Test
    fun `a tab taken over while still loading comes forward once the load timeout passes, and is told it's shown once it lands`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        val tab = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        pool.navigate(calendar)
        idle()

        waitFor(PagePoolRules.LOAD_TIMEOUT_MS + 1_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertNull(pool.state.loadingHostId)
        assertFalse(shadowOf(tab).lastEvaluatedJavascript.orEmpty().contains("__pagePoolShown"), "not while its WebView still holds the spare")

        pool.onPageChanged("page-0", calendar)
        idle()

        assertEquals(
            PageScripts.shown(firstShow = true),
            shadowOf(tab).lastEvaluatedJavascript,
            "the site is told it's shown, for what it held back"
        )
    }

    @Test
    fun `a tab loading ahead whose WebView a tap takes loads ahead again once there is a spare`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.navigate(inbox)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: inbox loads in the WebView calendar had started")
        pool.onPageChanged("page-0", inbox)
        waitFor(1_000)

        landSpares(pool)

        assertNotNull(pool.state.hiddenHostAt(calendar), "calendar is loading ahead again")
    }

    @Test
    fun `a tab whose visit ahead is refused, as on a page without Turbo, is let go`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))).lastEvaluatedJavascriptCallback.onReceiveValue("false")
        idle()

        assertNull(pool.state.hiddenHostAt(calendar))
    }

    @Test
    fun `a tab tapped just before its visit ahead is refused is loaded from scratch for the person waiting`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        val tab = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        val refuse = shadowOf(tab).lastEvaluatedJavascriptCallback
        pool.navigate(calendar)
        idle()

        refuse.onReceiveValue("false")
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "still the load the person is waiting on")
        assertEquals(calendar, activity.navigatorAt(R.id.hotwire_page_pool_slot_1).location, "loaded through Hotwire instead")
    }

    @Test
    fun `the spare's own page reporting late isn't taken for the tab now loading in it`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        pool.onPageChanged("page-0", spare)
        idle()
        pool.navigate(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen, as calendar hasn't landed")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "the tap takes over calendar's load")
    }

    @Test
    fun `the spare's own page reporting late isn't taken for the tab loading afresh in it after a form was sent`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        val tab = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        pool.onDataChanged(MAIN_NAVIGATOR)
        pool.navigate(calendar)
        idle()
        shadowOf(tab).lastEvaluatedJavascriptCallback.onReceiveValue("true")
        idle()

        pool.onPageChanged("page-0", spare)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen, as calendar hasn't landed")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertEquals(calendar, pool.state.stackEntries.last().url)
    }

    @Test
    fun `the spare's own page reporting late isn't taken for another page a tap loads in the tab's WebView`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        val tab = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))
        pool.navigate(inbox)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: inbox loads in the WebView calendar had started")
        shadowOf(tab).lastEvaluatedJavascriptCallback.onReceiveValue("true")
        idle()

        pool.onPageChanged("page-0", spare)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen, as inbox hasn't landed")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId)
        assertEquals(inbox, pool.state.stackEntries.last().url)
    }

    @Test
    fun `back to a tab still loading ahead loads it behind with the spinner, and only tells it it's shown once it lands`() {
        val activity = poolOnWithRoom()
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged(pool.navigatorName(checkNotNull(pool.state.warmHostId)), spare)
        waitFor(1_000)
        // Calendar is seen, then Home again, and then memory takes calendar back.
        pool.navigate(calendar)
        idle()
        pool.onPageChanged(pool.navigatorName(checkNotNull(pool.state.loadingHostId)), calendar)
        idle()
        pool.navigate(overview)
        idle()
        pool.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        pool.onPreloadsListed(MAIN_NAVIGATOR, "/app/schedules/me")
        waitFor(1_000)
        pool.onPageChanged(pool.navigatorName(checkNotNull(pool.state.warmHostId)), spare)
        waitFor(2_000)
        val tabHost = assertNotNull(pool.state.hiddenHostAt(calendar), "precondition: calendar is loading ahead")
        val tab = checkNotNull(webViewOf(activity, tabHost))

        assertTrue(pool.back())
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "Home stays on screen while calendar lands")
        assertEquals(tabHost, pool.state.loadingHostId)
        assertEquals(PageScripts.NOT_LOADING_AHEAD, shadowOf(tab).lastEvaluatedJavascript, "not told it's shown before it has landed")
        spinnerRevealed()
        assertTrue(spinnerShowing(activity))

        pool.onPageChanged(pool.navigatorName(tabHost), calendar)
        idle()

        assertEquals(tabHost, pool.state.currentHostId)
        val shown = shadowOf(tab).lastEvaluatedJavascript
        assertTrue(shown.contains("__pagePoolShown(true)"), "told it's shown for the first time, for what the site held back: $shown")
        assertEquals(listOf(overview, calendar), pool.state.stackEntries.map { it.url })
    }

    @Test
    fun `a tab tapped while still loading ahead, then left with back, goes and loads ahead again`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.navigate(calendar)
        idle()

        assertTrue(pool.back())
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertFalse(pool.state.livePages.any { it.hostId == R.id.hotwire_page_pool_slot_1 }, "the tab nobody saw goes")
        repeat(3) {
            pool.state.warmHostId?.let { pool.onPageChanged(pool.navigatorName(it), spare) }
            waitFor(2_000)
        }
        assertTrue(pool.state.livePages.any { it.url == calendar }, "calendar is loading ahead again")
    }

    @Test
    fun `losing a tab while it loads ahead lets the next start`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        pool.onPageInvalidated("page-0", calendar)
        waitFor(1_000)

        assertNotNull(pool.state.warmHostId, "a new spare starts, for the tabs still to load")
    }

    /** Back, with nothing to go back to in the pool, still counts as the person moving on; then the page settles. */
    private fun PagePool.movesOn() {
        back()
        onPageSettled(MAIN_NAVIGATOR, true)
        waitFor(2_000)
    }

    @Test
    fun `Turbo asking a tab loaded ahead to reload from scratch lets it go, to load again when it's needed`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)

        pool.onPageInvalidated("page-0", calendar)
        idle()

        assertFalse(pool.state.livePages.any { it.url == calendar })
    }

    @Test
    fun `Turbo asking the spare to reload from scratch lets it go`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)
        val spareHost = checkNotNull(pool.state.warmHostId)
        val oldSpare = webViewOf(activity, spareHost)

        pool.onPageInvalidated(pool.navigatorName(spareHost), spare)
        waitFor(1_000)

        val newSpare = pool.state.warmHostId?.let { webViewOf(activity, it) }
        assertNotNull(newSpare, "a new spare starts")
        assertNotSame(oldSpare, newSpare)
    }

    /** Lands each spare that starts, for [times] spares, so the listed pages load within them. */
    private fun landSpares(pool: PagePool, times: Int = 2) = repeat(times) {
        pool.state.warmHostId?.let { pool.onPageChanged(pool.navigatorName(it), spare) }
        waitFor(2_000)
    }

    @Test
    fun `a tab that fails to load ahead isn't tried again on a timer or as the page on screen refreshes, only once the person moves on`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onLoadFailed("page-0", calendar)
        waitFor(1_000)
        assertFalse(pool.state.livePages.any { it.url == calendar })

        waitFor(60 * 60 * 1_000)
        landSpares(pool)
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        waitFor(2_000)
        landSpares(pool)
        assertFalse(pool.state.livePages.any { it.url == calendar }, "not again until the person moves on")

        pool.movesOn()
        landSpares(pool)

        assertTrue(pool.state.livePages.any { it.url == calendar }, "calendar is loading ahead again")
    }

    @Test
    fun `a tab that keeps failing to load ahead isn't loaded ahead again that session after its last try`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        repeat(PagePoolRules.PRELOAD_TRIES) { tried ->
            val hostId = checkNotNull(pool.state.hiddenHostAt(calendar)) { "calendar loading ahead, try ${tried + 1}" }
            pool.onLoadFailed(pool.navigatorName(hostId), calendar)
            waitFor(1_000)
            pool.movesOn()
            landSpares(pool)
        }

        assertNull(pool.state.hiddenHostAt(calendar), "not after ${PagePoolRules.PRELOAD_TRIES} failures")
        assertTrue(pool.state.livePages.any { it.url == inbox }, "the other listed page still loads ahead")
    }

    @Test
    fun `Turbo asking the page loading behind to reload from scratch keeps it loading, at the page the pool sent it to`() {
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            val activity = listingCalendarAndInbox()
            val pool = activity.pagePool
            pool.onPageChanged("page-0", calendar)
            waitFor(1_000)
            pool.state.warmHostId?.let { pool.onPageChanged(pool.navigatorName(it), spare) }
            waitFor(1_000)
            val settings = "https://app.example.com/app/settings"
            pool.navigate(settings)
            idle()
            val loading = checkNotNull(pool.state.loadingHostId)

            pool.onPageInvalidated(pool.navigatorName(loading), spare)
            idle()

            assertEquals(loading, pool.state.loadingHostId, "still the page the person is waiting for")
            assertTrue(
                recorded.any { it.startsWith("page's scripts changed, loaded again") && it.contains("/app/settings") },
                recorded.toString()
            )
        } finally {
            PagePoolEvents.sink = previous
        }
    }

    @Test
    fun `with the page on screen on another origin, the spare starts on the trusted origin and that page's list loads nothing`() {
        val activity =
            poolOnWithRoom(onScreen = "https://other.example.com/app/overview", listed = "/app/schedules/me /app/inbox")
        val pool = activity.pagePool
        waitFor(1_000)

        assertEquals(spare, activity.startAt(R.id.hotwire_page_pool_slot_1))

        pool.onPageChanged("page-0", spare)
        waitFor(1_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "the spare stays a spare")
        assertNull(pool.state.hiddenHostAt("https://other.example.com/app/schedules/me"))
    }

    @Test
    fun `a list from a page that has moved to another origin is ignored, and the spare on the trusted origin is kept`() {
        val activity = sparing()
        val pool = activity.pagePool
        val spareHost = checkNotNull(pool.state.warmHostId)
        checkNotNull(webViewOf(activity, spareHost)).loadUrl(spare)
        pool.onPageChanged(pool.navigatorName(spareHost), spare)
        waitFor(1_000)
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            pool.onPageChanged(MAIN_NAVIGATOR, "https://other.example.com/app/overview")
            pool.onPreloadsListed(MAIN_NAVIGATOR, "/app/schedules/me")
            waitFor(1_000)
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue(recorded.none { it.startsWith("page preloaded") || it.startsWith("spare on another site, let go") }, "$recorded")
        assertEquals(spareHost, pool.state.warmHostId)
    }

    @Test
    fun `nothing more loads than leaves room for the spare`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.state.capacity = 3

        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)
        pool.onPageChanged("page-1", spare)
        waitFor(1_000)

        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.warmHostId, "the spare is kept for the next tap rather than given to inbox")
        assertFalse(pool.state.livePages.any { it.url == inbox })
    }

    @Test
    fun `going to a preloaded page shows it straight away`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onPageChanged("page-0", calendar)

        pool.navigate(calendar)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId)
        assertNull(pool.state.loadingHostId)
        val shown = shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))).lastEvaluatedJavascript
        assertTrue(shown.contains("__pagePoolShown(true)"), "seen for the first time, so a stale page refreshes with a quick visit")
    }

    @Test
    fun `a tab loaded while quiet, which back can't reach, makes way before the pages back can reach`() {
        val activity = poolOnWithRoom(listed = "/app/schedules/me")
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)
        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)
        pool.onPageChanged("page-1", spare)
        waitFor(1_000)
        val profile = "https://app.example.com/app/profile"
        val settings = "https://app.example.com/app/settings"
        pool.navigate(profile)
        idle()
        pool.onPageChanged("page-1", profile)
        waitFor(1_000)
        pool.onPageChanged("page-2", spare)
        waitFor(1_000)

        pool.navigate(settings)
        idle()
        pool.onPageChanged("page-2", settings)
        waitFor(1_000)
        assertNull(pool.state.warmHostId, "the pool is full, so no spare")
        val tab = pool.state.hiddenHostAt(calendar)

        pool.navigate("https://app.example.com/app/hours")
        idle()

        assertEquals(tab, pool.state.loadingHostId, "the tab makes way, though it is kept longer, since back can't reach it")
        assertNotNull(pool.state.hiddenHostAt(profile), "profile is kept, since back goes there")
    }

    @Test
    fun `a tab loaded while quiet and redirected to today's date is still kept longer than an ordinary page back can't reach`() {
        val activity = poolOnWithRoom(capacity = 3, listed = "/app/schedules/me")
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)
        // The tab redirects to today's date, so where it is no longer matches the address listed.
        pool.onPageChanged("page-0", "$calendar/2026-10-28")
        waitFor(1_000)
        pool.onPageChanged("page-1", spare)
        waitFor(1_000)
        val tab = checkNotNull(pool.state.hiddenHostAt(calendar))
        val settings = "https://app.example.com/app/settings"
        pool.navigate(settings)
        idle()
        pool.onPageChanged("page-1", settings)
        waitFor(1_000)
        pool.back()
        idle()
        waitFor(1_000)
        assertNull(pool.state.warmHostId, "the pool is full, so no spare")

        pool.navigate("https://app.example.com/app/profile")
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_2, pool.state.loadingHostId, "settings, an ordinary page back can't reach, makes way first")
        assertEquals(tab, pool.state.hiddenHostAt(calendar), "the tab is kept")
    }

    @Test
    fun `only the app's own pages are loaded`() {
        val activity = poolOnWithRoom(listed = "/admin/dashboard //evil.example.com/app/inbox https://evil.example.com/app/inbox")
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "the spare stays a spare")
    }

    @Test
    fun `a list from a page out of sight is ignored`() {
        val activity = poolOnWithRoom()
        val pool = activity.pagePool
        pool.onPreloadsListed("page-0", "/app/schedules/me")
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "the spare stays a spare")
    }

    @Test
    fun `a preloaded page that fails goes, rather than show its error when the user gets there`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        pool.onLoadFailed("page-0", calendar)
        idle()

        assertFalse(pool.state.livePages.any { it.url == calendar })
    }

    @Test
    fun `a page memory took back is not loaded again that session`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)
        pool.onPageChanged("page-1", spare)
        waitFor(1_000)
        pool.onPageChanged("page-1", inbox)

        pool.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)

        assertFalse(pool.state.livePages.any { it.url == calendar || it.url == inbox })
    }

    @Test
    fun `a change in how every page looks lets the hidden tabs go, and they load ahead again`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)
        pool.onPageChanged("page-1", spare)
        waitFor(1_000)
        pool.onPageChanged("page-1", inbox)
        waitFor(1_000)
        assertNotNull(pool.state.hiddenHostAt(calendar), "precondition: calendar was loaded ahead")

        pool.onLookChanged(MAIN_NAVIGATOR)
        waitFor(1_000)
        assertFalse(pool.state.livePages.any { it.url == calendar || it.url == inbox }, "the old look's pages have gone")
        val spareHost = assertNotNull(pool.state.warmHostId, "a new spare starts")
        pool.onPageChanged(pool.navigatorName(spareHost), spare)
        waitFor(1_000)

        assertEquals(calendar, pool.state.urlOf(spareHost), "calendar loads ahead again")
    }

    @Test
    fun `only the page on screen can say every page's look changed`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool
        pool.onPageChanged("page-0", calendar)
        waitFor(1_000)
        val calendarHost = assertNotNull(pool.state.hiddenHostAt(calendar), "precondition: calendar was loaded ahead")

        pool.onLookChanged(pool.navigatorName(calendarHost))
        waitFor(1_000)

        assertEquals(calendarHost, pool.state.hiddenHostAt(calendar))
    }

    @Test
    fun `nothing is preloaded while memory is short`() {
        val activity = poolOnWithRoom()
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "precondition: a spare has started, which a listed page would load in")

        pool.memory.read = { memory(lowMemory = true) }
        pool.onPreloadsListed(MAIN_NAVIGATOR, "/app/schedules/me")
        waitFor(3_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "the spare is still waiting")
        assertFalse(pool.state.livePages.any { it.url == calendar })
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_2))
    }

    @Test
    fun `a new session forgets the list, which the next page gives again for its own session`() {
        val activity = listingCalendarAndInbox()
        val pool = activity.pagePool

        pool.onSessionChanged(MAIN_NAVIGATOR)
        // The new session's page finishes loading, so work out of sight starts again.
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "precondition: a new spare has started, which a listed page would load in")
        waitFor(1_000)

        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.warmHostId, "the spare is still waiting, with nothing listed to load")
        assertFalse(pool.state.livePages.any { it.url == calendar || it.url == inbox })
    }

    /** Launched on overview with the site having the pool on and memory to spare, so the spare starts. */
    private fun sparing(): TestPagePoolActivity {
        val activity = poolOnWithRoom()
        waitFor(1_000)
        return activity
    }

    @Test
    fun `a page that loaded behind is told it's shown as it comes forward, so the list it then sends is taken`() {
        val activity = poolOnWithRoom(capacity = 5)
        val pool = activity.pagePool
        waitFor(1_000)
        pool.onPageChanged("page-0", spare)
        waitFor(1_000)
        pool.navigate(inbox)
        idle()
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.loadingHostId, "precondition: inbox loads behind, within the spare")
        val inboxPage = PagePoolInterface("page-0", PageCallToken(TOKEN)) { pool }
        // Sent as it loads, before it comes forward, so it isn't taken.
        inboxPage.preload(TOKEN, "/app/schedules/me")
        idle()

        pool.onPageChanged("page-0", inbox)
        idle()
        assertEquals(PageScripts.shown(), shadowOf(checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_slot_1))).lastEvaluatedJavascript)
        inboxPage.preload(TOKEN, "/app/schedules/me")
        idle()
        val spareHost = assertNotNull(pool.state.warmHostId, "precondition: a new spare has started")
        pool.onPageChanged(pool.navigatorName(spareHost), spare)
        waitFor(2_000)

        assertNotNull(pool.state.hiddenHostAt(calendar), "calendar loads ahead")
    }

    private companion object {
        const val TOKEN = "page-token"
    }
}
