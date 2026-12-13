package hotwirepagepool.decisions

import hotwirepagepool.PagePoolSettings
import hotwirepagepool.TestPagePoolActivity
import hotwirepagepool.PagePoolRules
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The pool's decisions on their own, without any views. Runs under Robolectric
 * because addresses are parsed with android.net.Uri.
 */
@RunWith(RobolectricTestRunner::class)
class PagePoolStateTest {
    @Before
    fun configureSite() = TestPagePoolActivity.configureSite()

    @After
    fun forgetSite() = PagePoolSettings.reset()

    private val main = 100
    private val spares = listOf(1, 2, 3)

    private val overview = "https://app.example.com/app/overview"
    private val leave = "https://app.example.com/app/leave"
    private val roster = "https://app.example.com/app/schedules/me"
    private val settings = "https://app.example.com/app/settings"

    private var clock = 0L

    private fun pool(capacity: Int = 4) = PagePoolState(main, spares).apply {
        this.capacity = capacity
        onPageChanged(main, "$overview?locale=en&time_format=12")
        onShown(main, ++clock)
    }

    private fun PagePoolState.visit(url: String, canGrow: Boolean = true): PoolAction? =
        navigate(url, canGrow).also { action -> action?.let { onLanded(it, url) } }

    private fun PagePoolState.goBack(): PoolAction? = back(canGrow = true)?.also { action ->
        onLanded(action, stackEntries.last().url)
    }

    /**
     * Lands [action] at [url] in the order the pool sees it: a page loading
     * behind reports where it landed and then comes forward, while a page
     * already alive comes forward and then reports.
     */
    private fun PagePoolState.onLanded(action: PoolAction, url: String) {
        when (action) {
            is PoolAction.Cancel -> return
            is PoolAction.Load -> {
                onPageChanged(action.hostId, url)
                onShown(action.hostId, ++clock)
            }
            is PoolAction.Show -> {
                onShown(action.hostId, ++clock)
                onPageChanged(action.hostId, url)
            }
        }
    }

    // -------------------------------------------------------------- going forward

    @Test
    fun `a new page loads into a new webview while there is room`() {
        val pool = pool()

        assertEquals(PoolAction.Load(1, leave, create = true), pool.visit(leave))
    }

    @Test
    fun `a page that is still live is shown, with nothing to load`() {
        val pool = pool()
        pool.visit(leave)

        assertEquals(PoolAction.Show(main), pool.visit(overview))
    }

    @Test
    fun `the launch parameters do not make a page different`() {
        val pool = pool()
        pool.visit(leave)

        assertEquals(PoolAction.Show(main), pool.visit("$overview?time_format=24"))
    }

    private fun PagePoolState.openSettlingOn(url: String, landing: String): Int {
        val action = navigate(url, canGrow = true) as PoolAction.Load
        onPageChanged(action.hostId, landing)
        onShown(action.hostId, ++clock)
        return action.hostId
    }

    @Test
    fun `a page that moved straight on from the address it was opened at is shown when that address is asked for again`() {
        val pool = pool()
        val rosterHost = pool.openSettlingOn(roster, "$roster/2026-10-14")
        pool.visit(leave)

        assertEquals(PoolAction.Show(rosterHost), pool.visit(roster))
    }

    @Test
    fun `a page shown before it moved on, as on a slow load's timeout, still answers to the address it was opened at`() {
        val pool = pool()
        val action = pool.navigate(roster, canGrow = true) as PoolAction.Load
        pool.onShown(action.hostId, ++clock)
        pool.onPageChanged(action.hostId, "$roster/2026-10-14")
        pool.visit(leave)

        assertEquals(PoolAction.Show(action.hostId), pool.visit(roster))
    }

    @Test
    fun `the next day, the address a page was opened at loads again, as it may now redirect somewhere else`() {
        val pool = pool()
        var day = java.time.LocalDate.of(2026, 10, 14)
        pool.today = { day }
        pool.openSettlingOn(roster, "$roster/2026-10-14")
        pool.visit(leave)

        day = day.plusDays(1)

        assertTrue(pool.visit(roster) is PoolAction.Load)
    }

    @Test
    fun `asking for the address a page was opened at while on it loads nothing`() {
        val pool = pool()
        pool.openSettlingOn(roster, "$roster/2026-10-14")

        assertNull(pool.navigate(roster, canGrow = true))
    }

    @Test
    fun `a refresh that lands the page where it first landed keeps the address it was opened at`() {
        val pool = pool()
        val rosterHost = pool.openSettlingOn(roster, "$roster/2026-10-14")
        pool.onPageChanged(rosterHost, roster)
        pool.onPageChanged(rosterHost, "$roster/2026-10-14")
        pool.visit(leave)

        assertEquals(PoolAction.Show(rosterHost), pool.visit(roster))
    }

    @Test
    fun `a page the user has moved on elsewhere no longer answers to the address it was opened at`() {
        val pool = pool()
        val rosterHost = pool.openSettlingOn(roster, "$roster/2026-10-14")
        pool.onPageChanged(rosterHost, "$roster/2026-10-21")
        pool.visit(leave)

        val action = pool.visit(roster)

        assertTrue(action is PoolAction.Load && action.hostId != rosterHost)
    }

    @Test
    fun `a container reused for another page forgets the address it was opened at before`() {
        val pool = pool(capacity = 2)
        val rosterHost = pool.openSettlingOn(roster, "$roster/2026-10-14")
        pool.visit(overview)

        assertEquals(PoolAction.Load(rosterHost, leave, create = false), pool.visit(leave))
        assertFalse(pool.holds(rosterHost, roster))
    }

    @Test
    fun `other query parameters do`() {
        val pool = pool()
        pool.visit(leave)

        assertTrue(pool.visit("$overview?date=2026-10-13") is PoolAction.Load)
    }

    @Test
    fun `going to the page already on screen does nothing`() {
        val pool = pool()

        assertNull(pool.visit(overview))
    }

    @Test
    fun `once full, the page seen longest ago is reused`() {
        val pool = pool(capacity = 3)
        pool.visit(leave)
        pool.visit(roster)

        assertEquals(PoolAction.Load(main, settings, create = false), pool.visit(settings))
    }

    @Test
    fun `once full, the page seen longest ago is reused even when it was not the first opened`() {
        val pool = pool(capacity = 3)
        pool.visit(leave)
        pool.goBack()
        pool.visit(roster)

        // Main was opened first, but leave was seen longer ago, before going back to main.
        assertEquals(PoolAction.Load(1, settings, create = false), pool.visit(settings))
    }

    @Test
    fun `short on memory, a page is reused rather than a new webview made`() {
        val pool = pool()
        pool.visit(leave)

        assertEquals(PoolAction.Load(main, roster, create = false), pool.visit(roster, canGrow = false))
    }

    @Test
    fun `once full, a page not to be kept gives up its webview rather than one that is`() {
        val pool = pool(capacity = 2)
        pool.visit(leave)

        assertEquals(PoolAction.Load(1, roster, create = false), pool.navigate(roster, canGrow = true, replaceCurrent = true))
    }

    @Test
    fun `with room, a page not to be kept still leaves the next page a webview of its own`() {
        val pool = pool()
        pool.visit(leave)

        assertEquals(PoolAction.Load(2, roster, create = true), pool.navigate(roster, canGrow = true, replaceCurrent = true))
    }

    @Test
    fun `a page not to be kept still goes back to a page that is live`() {
        val pool = pool(capacity = 2)
        pool.visit(leave)

        assertEquals(PoolAction.Show(main), pool.back(canGrow = true, replaceCurrent = true))
    }

    // ---------------------------------------------------------------------- back

    @Test
    fun `back to a page that is still live just shows it`() {
        val pool = pool()
        pool.visit(leave)

        assertEquals(PoolAction.Show(main), pool.goBack())
    }

    @Test
    fun `back to a page whose webview was reused loads it again`() {
        val pool = pool(capacity = 2)
        pool.visit(leave)
        pool.visit(roster)

        assertEquals(PoolAction.Show(1), pool.goBack())
        assertEquals(PoolAction.Load(main, "$overview?locale=en&time_format=12", create = false), pool.goBack())
    }

    @Test
    fun `there is nothing to go back to from the first page`() {
        val pool = pool()

        assertFalse(pool.canGoBack)
        assertNull(pool.goBack())
    }

    @Test
    fun `a page changing in place replaces its place in the stack`() {
        val pool = pool()
        pool.visit(leave)
        pool.onPageChanged(1, "$leave/history")

        pool.goBack()

        assertFalse(pool.canGoBack)
    }

    // ---------------------------------------------------------- memory and reset

    @Test
    fun `a page still loading is left out of the way back that is saved`() {
        val pool = pool()
        pool.navigate(leave, canGrow = true)

        assertEquals(1, pool.settledStackEntries.size)
    }

    @Test
    fun `the hidden pages seen longest ago are dropped first, never main or the one on screen`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.visit(settings)

        assertEquals(listOf(1, 2), pool.droppable())
    }

    @Test
    fun `the hidden page seen longest ago is dropped first even when it was opened later`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.goBack()
        pool.goBack()

        // Leave was opened first, but roster was seen longer ago, before going back through leave.
        assertEquals(listOf(2, 1), pool.droppable())
    }

    @Test
    fun `a dropped page loads again next time`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.drop(1)

        assertTrue(pool.visit(leave) is PoolAction.Load)
    }

    @Test
    fun `signing in leaves only main, with nothing behind it`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)

        pool.reset()

        assertEquals(main, pool.currentHostId)
        assertEquals(listOf(main), pool.livePages.map { it.hostId })
        assertFalse(pool.canGoBack)
    }

    @Test
    fun `a session change keeps only the page on screen and main, with nothing to go back to`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.visit(settings)

        val dropped = pool.onSessionChanged()

        assertEquals(listOf(1, 2), dropped)
        assertEquals(setOf(main, 3), pool.livePages.map { it.hostId }.toSet())
        assertNull(pool.urlOf(main))
        assertFalse(pool.canGoBack)
    }

    @Test
    fun `a session change while on main keeps main as it is`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(overview)

        pool.onSessionChanged()

        assertTrue(samePage(pool.urlOf(main), overview))
    }

    // ------------------------------------------------------- a page loading behind

    @Test
    fun `a page loading behind joins the stack only once it is shown`() {
        val pool = pool()

        pool.navigate(leave, canGrow = true)

        assertEquals(1, pool.loadingHostId)
        assertEquals(1, pool.settledStackEntries.size)
    }

    @Test
    fun `back while a page loads behind abandons it and stays put`() {
        val pool = pool()
        pool.visit(leave)
        pool.navigate(roster, canGrow = true)

        assertEquals(PoolAction.Cancel(2), pool.back(canGrow = true))
        assertNull(pool.loadingHostId)
        assertEquals(listOf(main, 1), pool.stackEntries.map { it.hostId })
    }

    @Test
    fun `another navigation while a page loads behind abandons it first`() {
        val pool = pool()
        pool.navigate(leave, canGrow = true)

        assertEquals(1, pool.cancelPending())
        pool.visit(roster)

        assertEquals(listOf(overview, roster), pool.stackEntries.map { it.url.substringBefore("?") })
    }

    @Test
    fun `the page loading behind is never dropped for memory`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(overview)
        pool.navigate(roster, canGrow = true)

        assertFalse(2 in pool.droppable())
    }

    @Test
    fun `the stack keeps only the most recent pages`() {
        val pool = pool(capacity = 2)

        repeat(PagePoolRules.MAX_STACK + 10) { index -> pool.visit("$leave?page=$index") }

        assertEquals(PagePoolRules.MAX_STACK, pool.stackEntries.size)
        assertEquals("$leave?page=${PagePoolRules.MAX_STACK + 9}", pool.stackEntries.last().url, "the newest page is kept")
        assertEquals("$leave?page=10", pool.stackEntries.first().url, "the oldest pages go")
    }

    @Test
    fun `a visit before the first page reports in still leaves that page to go back to`() {
        val pool = PagePoolState(main, spares)
        pool.startStackWith(main, overview)

        pool.navigate(leave, canGrow = true)
        pool.onShown(1, ++clock)

        assertEquals(PoolAction.Show(main), pool.back(canGrow = true))
    }

    @Test
    fun `an abandoned load is not mistaken for the page it was heading to`() {
        val pool = pool()
        pool.navigate(leave, canGrow = true)

        pool.cancelPending()

        assertNull(pool.urlOf(1))
    }

    @Test
    fun `a page that redirects while loading is recorded where it landed`() {
        val pool = pool()
        pool.navigate(leave, canGrow = true)
        pool.onPageChanged(1, "$leave/requests")
        pool.onShown(1, ++clock)
        pool.visit(roster)

        assertEquals(PoolAction.Show(1), pool.back(canGrow = true))
    }

    @Test
    fun `a page that redirects back to the page below while loading is on the stack once`() {
        val pool = pool()
        pool.visit(roster)

        val hostId = pool.openSettlingOn(leave, landing = roster)

        assertEquals(listOf(overview, roster), pool.stackEntries.map { it.url.substringBefore("?") })
        assertEquals(hostId, pool.stackEntries.last().hostId)
        assertEquals(PoolAction.Show(main), pool.back(canGrow = true), "back leaves roster")
    }

    @Test
    fun `going to the page on screen after its address was forgotten does not put it on the stack twice`() {
        val pool = pool()
        // As when every page went blank and main was rebuilt: it has no address until it reports in, so going to its page loads it again.
        pool.forgetAddressOf(main)

        pool.navigate(overview, canGrow = true)

        assertEquals(listOf(overview), pool.stackEntries.map { it.url.substringBefore("?") }, "not twice, even while it loads")
        assertEquals(pool.loadingHostId, pool.stackEntries.last().hostId)
    }

    @Test
    fun `a page loading behind that only passes through the page below leaves it on the stack`() {
        val pool = pool()
        pool.visit(roster)
        val loading = (pool.navigate(leave, canGrow = true) as PoolAction.Load).hostId

        pool.onPageChanged(loading, roster)
        pool.onPageChanged(loading, settings)
        pool.onShown(loading, ++clock)

        assertEquals(listOf(overview, roster, settings), pool.stackEntries.map { it.url.substringBefore("?") })
    }

    @Test
    fun `cancelling a page that redirected back to the page below puts the stack back`() {
        val pool = pool()
        pool.visit(roster)
        val rosterHost = pool.currentHostId
        pool.navigate(leave, canGrow = true)
        pool.onPageChanged(pool.loadingHostId!!, roster)

        pool.cancelPending()

        assertEquals(listOf(main, rosterHost), pool.stackEntries.map { it.hostId })
    }

    @Test
    fun `a form that lands back on the page below does not put it on the stack twice`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit("$leave/new")

        pool.onPageChanged(pool.currentHostId, leave)

        assertEquals(listOf(overview, leave), pool.stackEntries.map { it.url.substringBefore("?") })
    }

    @Test
    fun `cancelling a load after back puts every entry back as it was`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.drop(1)
        val before = pool.stackEntries.map { it.copy() }

        val action = pool.back(canGrow = true)
        pool.cancelPending()

        assertTrue(action is PoolAction.Load)
        assertEquals(before, pool.stackEntries)
    }

    // ------------------------------------------------- callbacks from earlier loads

    @Test
    fun `a failure of the page a reused container held still counts as that page's once the new load has started`() {
        val pool = pool(capacity = 2)
        pool.navigate(leave, canGrow = true)
        pool.abandonAndLoad(roster)
        pool.onLoadStarted(1, checkNotNull(pool.loadToken))

        assertTrue(pool.isPreviousPageFailure(1, leave))
        assertFalse(pool.isPreviousPageFailure(1, roster))
    }

    @Test
    fun `a new container has no earlier page to blame a failure on`() {
        val pool = pool()
        pool.navigate(leave, canGrow = true)

        assertFalse(pool.loadReusesContainer)
        assertFalse(pool.isPreviousPageFailure(1, overview))
    }

    private fun PagePoolState.abandonAndLoad(url: String): PoolAction? {
        cancelPending()
        return navigate(url, canGrow = true)
    }

    @Test
    fun `a late render of an abandoned page does not take the new load's place`() {
        val pool = pool(capacity = 2)
        pool.navigate(leave, canGrow = true)
        pool.abandonAndLoad(roster)

        pool.onPageChanged(1, leave)

        assertTrue(pool.isStaleRender(1, leave))
        assertEquals(roster, pool.urlOf(1))
        assertEquals(roster, pool.stackEntries.last().url)
    }

    @Test
    fun `a late render of the page a reused container last showed is not taken for the new load`() {
        val pool = pool(capacity = 2)
        pool.visit(leave)
        pool.visit(overview)

        pool.navigate(roster, canGrow = true)

        assertEquals(1, pool.loadingHostId)
        assertTrue(pool.isStaleRender(1, leave))
    }

    @Test
    fun `a late render of a forgotten main is not taken for the load that reuses it`() {
        // Main asked not to be kept, so its address was forgotten, but it still shows the old page.
        val pool = pool(capacity = 2)
        pool.visit(leave)
        pool.forgetAddressOf(main)

        pool.navigate(roster, canGrow = true)
        pool.onPageChanged(main, overview)

        assertEquals(main, pool.loadingHostId)
        assertTrue(pool.isStaleRender(main, overview))
        assertEquals(roster, pool.stackEntries.last().url)
    }

    @Test
    fun `a late render of main forgotten at a session change is not taken for the load that reuses it`() {
        val pool = pool(capacity = 2)
        pool.visit(leave)
        pool.onSessionChanged()

        pool.navigate(roster, canGrow = true)
        pool.onPageChanged(main, overview)

        assertEquals(main, pool.loadingHostId)
        assertTrue(pool.isStaleRender(main, overview))
        assertEquals(roster, pool.stackEntries.last().url)
    }

    @Test
    fun `the new load landing somewhere else after a redirect is still its own`() {
        val pool = pool(capacity = 2)
        pool.navigate(leave, canGrow = true)
        pool.abandonAndLoad(roster)

        pool.onPageChanged(1, "$roster/week")

        assertFalse(pool.isStaleRender(1, "$roster/week"))
        assertEquals("$roster/week", pool.stackEntries.last().url)
    }

    @Test
    fun `a redirect back to the page a reused container held counts once the new load has started`() {
        val pool = pool(capacity = 2)
        pool.visit(leave)
        assertEquals(PoolAction.Load(main, roster, create = false), pool.navigate(roster, canGrow = true))

        pool.onLoadStarted(main, checkNotNull(pool.loadToken))
        pool.onPageChanged(main, overview)

        assertFalse(pool.isStaleRender(main, overview))
        assertEquals(overview, pool.urlOf(main))
        assertEquals(overview, pool.stackEntries.last().url)
    }

    @Test
    fun `a start reported by an abandoned load leaves the new load wary of the page before`() {
        val pool = pool(capacity = 2)
        pool.navigate(leave, canGrow = true)
        val abandoned = checkNotNull(pool.loadToken)
        pool.abandonAndLoad(roster)

        pool.onLoadStarted(1, abandoned)

        assertTrue(pool.isStaleRender(1, leave))
    }

    @Test
    fun `a new webview has no earlier page to mistake for its load`() {
        val pool = pool()
        pool.navigate(leave, canGrow = true)
        pool.cancelPending()
        pool.drop(1)

        pool.navigate(roster, canGrow = true)

        assertFalse(pool.isStaleRender(1, leave))
    }

    // -------------------------------------------------------------- the spare kept ready

    private val spare = "https://app.example.com" + TestPagePoolActivity.SPARE_PATH
    private val timesheets = "https://app.example.com/app/timesheets/me"

    @Test
    fun `a free container is readied as the spare while there is room for another page`() {
        val pool = pool()

        assertEquals(1, pool.warmSpare(spare))
        assertEquals(1, pool.warmHostId)
    }

    @Test
    fun `only one spare is readied at a time`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertNull(pool.warmSpare(spare))
    }

    @Test
    fun `no spare is readied without room for another page`() {
        val pool = pool(capacity = 2)
        pool.visit(leave)

        assertNull(pool.warmSpare(spare))
    }

    @Test
    fun `of the pages back can't reach, one kept longer, such as a tab, is reused and dropped only after the others`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.visit(settings)
        pool.goBack()
        pool.goBack()
        pool.keptLonger = { it == 2 }

        assertEquals(listOf(3, 2), pool.droppable(), "roster was seen longer ago, but is kept longer")
        assertEquals(
            PoolAction.Load(3, "$overview/x", create = false),
            pool.navigate("$overview/x", canGrow = false),
            "settings goes first, roster is kept longer, and main is where back goes"
        )
    }

    @Test
    fun `a page back can reach is kept over one it can't, and those back can reach go oldest first, tab or not`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.visit(settings)
        pool.keptLonger = { it == main }

        assertEquals(listOf(1, 2), pool.droppable(), "back reaches both, and leave was seen longest ago")
        assertEquals(
            PoolAction.Load(main, "$overview/x", create = false),
            pool.navigate("$overview/x", canGrow = false),
            "main is a tab, but back would reach it last"
        )
    }

    @Test
    fun `a tab loaded while quiet and sent on to today, as the Roster tab is, still counts as a page back can reach`() {
        val pool = pool(capacity = 5)
        val tab = "https://app.example.com/app/schedules/team"
        pool.warmSpare(spare)
        val tabHost = checkNotNull(pool.preload(tab))
        // It lands out of sight, so the back stack never hears where it ended up.
        pool.onPageChanged(tabHost, "$tab/2026-10-27?location=1")
        assertEquals(PoolAction.Show(tabHost), pool.navigate(tab, canGrow = true))
        pool.onShown(tabHost, ++clock)
        pool.visit(leave)
        pool.visit(settings)
        pool.keptLonger = { it == main }

        assertEquals(
            PoolAction.Load(main, "$overview/x", create = false),
            pool.navigate("$overview/x", canGrow = false),
            "the roster is where back goes next but one, so main, which back reaches last, makes way"
        )
    }

    @Test
    fun `a tab back can't reach makes way before a page it can`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(roster)
        pool.goBack()
        pool.visit(settings)
        pool.keptLonger = { it == 2 }

        assertEquals(2, pool.droppable().first(), "roster is a tab, but back no longer reaches it; leave it does")
    }

    private fun growingThroughSpare(capacity: Int = 4) = pool(capacity).apply { growsThroughSpare = true }

    @Test
    fun `a spare still starting is passed over for a page that has started, which is reused`() {
        val pool = growingThroughSpare()
        pool.warmSpare(spare)
        pool.visit(leave)
        pool.warmSpare(spare)
        pool.isStarted = { false }

        assertEquals(PoolAction.Load(main, roster, create = false), pool.navigate(roster, canGrow = true))
        assertEquals(2, pool.warmHostId, "the spare keeps starting for the next tap")
    }

    @Test
    fun `a load into the spare still has its late reports checked, but shows no other page, so it can come forward early`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertEquals(PoolAction.Load(1, leave, create = false, warm = true), pool.navigate(leave, canGrow = true))
        assertTrue(pool.loadReusesContainer, "the spare's own late report isn't taken for the new page")
        assertFalse(pool.loadShowsAnotherPage)
    }

    @Test
    fun `with no other page started, a tap visits within the page on screen rather than wait`() {
        val pool = growingThroughSpare()
        pool.warmSpare(spare)
        pool.isStarted = { false }

        assertEquals(PoolAction.Load(main, leave, create = false), pool.navigate(leave, canGrow = true))
    }

    @Test
    fun `a page on screen holding typing still gets a new webview when there is nowhere else to go`() {
        val pool = growingThroughSpare()
        pool.warmSpare(spare)
        pool.isStarted = { false }

        assertEquals(PoolAction.Load(2, leave, create = true), pool.navigate(leave, canGrow = true, holdsTyping = { it == main }))
    }

    @Test
    fun `a spare still starting counts toward the limit, so a page holding typing at the limit gives up its webview instead`() {
        val pool = growingThroughSpare(capacity = 2)
        pool.warmSpare(spare)
        pool.isStarted = { false }

        assertEquals(PoolAction.Load(main, leave, create = false), pool.navigate(leave, canGrow = true, holdsTyping = { it == main }))
    }

    @Test
    fun `the page on screen gives up its webview before a hidden page holding typing does`() {
        val pool = growingThroughSpare()
        pool.warmSpare(spare)
        pool.visit(leave)

        assertEquals(PoolAction.Load(1, roster, create = false), pool.navigate(roster, canGrow = true, holdsTyping = { it == main }))
    }

    @Test
    fun `a new page goes into the spare rather than a new webview`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertEquals(PoolAction.Load(1, leave, create = false, warm = true), pool.navigate(leave, canGrow = true))
        assertNull(pool.warmHostId)
    }

    @Test
    fun `the spare takes a new page even when memory is short, as it is started already`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertEquals(PoolAction.Load(1, leave, create = false, warm = true), pool.navigate(leave, canGrow = false))
    }

    @Test
    fun `the page after the spare is used goes into a new webview, not the spare's`() {
        val pool = pool()
        pool.warmSpare(spare)
        pool.visit(leave)

        assertEquals(PoolAction.Load(2, roster, create = true), pool.visit(roster))
    }

    @Test
    fun `a late report of the spare page is not the new page's`() {
        val pool = pool()
        pool.warmSpare(spare)
        pool.navigate(leave, canGrow = true)

        assertTrue(pool.isStaleRender(1, spare))
        assertFalse(pool.isStaleRender(1, leave))
    }

    @Test
    fun `the spare holds no page, so nothing finds it, keeps it or goes back to it`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertFalse(pool.isLive(1))
        assertNull(pool.hiddenHostAt(spare))
        assertEquals(emptyList(), pool.droppable())
        assertFalse(pool.canGoBack)
    }

    @Test
    fun `letting the spare go frees its container for a new webview`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertEquals(1, pool.dropWarm())

        assertEquals(PoolAction.Load(1, leave, create = true), pool.navigate(leave, canGrow = true))
    }

    @Test
    fun `the spare goes with the session, as it was loaded under the previous one`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertEquals(listOf(1), pool.onSessionChanged())
        assertNull(pool.warmHostId)
    }

    @Test
    fun `signing in leaves no spare`() {
        val pool = pool()
        pool.warmSpare(spare)

        pool.reset()

        assertNull(pool.warmHostId)
    }

    // -------------------------------------------------------------- loading ahead

    @Test
    fun `a listed page loads within the spare once it has started, and going there shows it`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertEquals(1, pool.preload(roster))
        assertNull(pool.warmHostId, "the next spare starts afresh")
        assertEquals(PoolAction.Show(1), pool.navigate(roster, canGrow = true))
    }

    @Test
    fun `a late report from the spare's page doesn't stop a listed page sent on elsewhere being found by its tab`() {
        val pool = pool()
        pool.warmSpare(spare)
        val tab = checkNotNull(pool.preload(roster))

        pool.onPageChanged(tab, spare)
        pool.onPageChanged(tab, "$roster/2026-10-28")

        assertEquals(PoolAction.Show(tab), pool.navigate(roster, canGrow = true))
    }

    @Test
    fun `a listed page that sends itself on to today in a second visit, out of sight, is still found by its tab`() {
        val pool = pool()
        pool.warmSpare(spare)
        val tab = checkNotNull(pool.preload(timesheets))

        pool.onPageChanged(tab, timesheets)
        pool.onPageChanged(tab, "$timesheets/2026-10-28")

        assertEquals(PoolAction.Show(tab), pool.navigate(timesheets, canGrow = true))
    }

    @Test
    fun `a listed page sent elsewhere out of sight after it landed no longer answers to its tab`() {
        val pool = pool()
        pool.warmSpare(spare)
        val tab = checkNotNull(pool.preload(roster))
        pool.onPageChanged(tab, "$roster/2026-10-28")

        pool.onPageChanged(tab, leave)

        assertNotEquals(PoolAction.Show(tab), pool.navigate(roster, canGrow = true))
    }

    @Test
    fun `a spare still starting isn't given to a listed page`() {
        val pool = pool()
        pool.warmSpare(spare)
        pool.isStarted = { false }

        assertNull(pool.preload(roster))
        assertEquals(1, pool.warmHostId)
    }

    @Test
    fun `nothing is preloaded before the spare, which every other new page needs`() {
        val pool = pool()

        assertNull(pool.preload(roster))
    }

    @Test
    fun `pages are preloaded only while there is room for them and the spare`() {
        val pool = pool(capacity = 3)
        pool.warmSpare(spare)
        assertEquals(1, pool.preload(roster))
        pool.warmSpare(spare)

        assertNull(pool.preload(settings), "no room for it and the next spare")
    }

    @Test
    fun `a page already live is not preloaded again`() {
        val pool = pool()
        pool.warmSpare(spare)

        assertNull(pool.preload(overview))
    }

    @Test
    fun `a preloaded page is unseen until it is first shown`() {
        val pool = pool()
        pool.warmSpare(spare)
        pool.preload(roster)

        assertTrue(pool.isUnseen(1))
        pool.visit(roster)
        assertFalse(pool.isUnseen(1))
        assertFalse(pool.isUnseen(main))
    }

    @Test
    fun `a preloaded page the user never saw is the first to go when memory runs low`() {
        val pool = pool()
        pool.visit(leave)
        pool.visit(overview)
        pool.warmSpare(spare)

        assertEquals(2, pool.preload(roster))
        assertEquals(listOf(2, 1), pool.droppable())
    }

    @Test
    fun `a tap that takes the container of a page loaded ahead, which nobody saw, says that page may load ahead again`() {
        val pool = growingThroughSpare()
        pool.warmSpare(spare)
        val tab = checkNotNull(pool.preload(roster))
        val loadAgain = mutableListOf<String>()
        pool.onUnseenReused = { loadAgain += it }

        assertEquals(PoolAction.Load(tab, leave, create = false), pool.navigate(leave, canGrow = true))
        assertEquals(listOf(roster), loadAgain)
    }

    @Test
    fun `a tab taken over while loading ahead has its late reports checked, but shows no other page, so it can come forward on time`() {
        val pool = pool()
        pool.warmSpare(spare)
        val tab = checkNotNull(pool.preload(roster))

        pool.takeOverLoadAhead(tab, roster)

        assertTrue(pool.loadReusesContainer, "the spare's own late report isn't taken for the tab")
        assertFalse(pool.loadShowsAnotherPage)
    }

    @Test
    fun `back to a tab still loading ahead takes over its load, and cancelling it puts the page on screen back on top`() {
        val pool = pool()
        pool.visit(roster)
        pool.visit(settings)
        val onScreen = pool.currentHostId
        pool.drop(1)
        pool.warmSpare(spare)
        val tab = checkNotNull(pool.preload(roster))
        assertEquals(roster, pool.backTo, "precondition: back goes to roster")

        pool.takeOverLoadAhead(tab, roster, goingBack = true)

        assertEquals(onScreen, pool.currentHostId)
        assertEquals(tab, pool.loadingHostId)
        assertEquals(listOf(overview, roster), pool.stackEntries.map { it.url.substringBefore("?") })
        assertEquals(tab, pool.stackEntries.last().hostId)
        assertNull(pool.backTo, "back now cancels the load")
        pool.cancelPending()
        assertEquals(listOf(overview, roster, settings), pool.stackEntries.map { it.url.substringBefore("?") })
    }

    @Test
    fun `a late report from the spare's page is ignored once a tap reuses the tab loading ahead in it, even after the tap's visit started`() {
        val pool = pool()
        pool.warmSpare(spare)
        val tab = checkNotNull(pool.preload(roster))
        assertEquals(PoolAction.Load(tab, leave, create = false), pool.navigate(leave, canGrow = false), "precondition: leave reuses the tab")
        pool.onLoadStarted(tab, checkNotNull(pool.loadToken))

        pool.onPageChanged(tab, spare)

        assertTrue(pool.isSpareReport(tab, spare))
        assertEquals(leave, pool.stackEntries.last().url)
        assertEquals(leave, pool.urlOf(tab))
    }

    @Test
    fun `nothing is preloaded while a page loads behind`() {
        val pool = pool()
        val warm = checkNotNull(pool.warmSpare(spare))
        // The spare is still starting, so the tap goes to a new container and the spare stays.
        pool.isStarted = { it != warm }
        pool.navigate(leave, canGrow = true)
        pool.isStarted = { true }
        assertEquals(warm, pool.warmHostId, "precondition: a started spare is waiting")
        val loading = checkNotNull(pool.loadingHostId) { "precondition: a page is loading behind" }

        assertNull(pool.preload(roster))

        pool.onShown(loading, ++clock)
        assertEquals(warm, pool.preload(roster), "once it has come forward, the spare takes the listed page")
    }
}
