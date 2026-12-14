package hotwirepagepool

import android.os.Bundle
import android.os.Parcel
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import hotwirepagepool.containers.PageHosts.Companion.MAIN_NAVIGATOR
import hotwirepagepool.restore.PagePoolSavedState
import dev.hotwire.core.bridge.BridgeComponent
import dev.hotwire.core.bridge.BridgeComponentFactory
import dev.hotwire.core.bridge.BridgeDelegate
import dev.hotwire.core.bridge.Message
import dev.hotwire.core.config.Hotwire
import dev.hotwire.navigation.config.registerBridgeComponents
import dev.hotwire.navigation.destinations.HotwireDestination
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.mockk.mockk
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The app around the pool: stopping, being recreated, and the renderer dying. */
@RunWith(RobolectricTestRunner::class)
class PagePoolLifecycleTest : PagePoolAppTest() {
    private val magicLink = TestPagePoolActivity.signInWithMagicLinkUrl("magic-abc")

    /** What an app does with a magic link: sign in through the pool, dropping the old session's pages. */
    private fun TestPagePoolActivity.openMagicLink() {
        pagePool.onOpenedFromOutside()
        pagePool.signIn(magicLink)
    }

    @Test
    fun `recreating the activity while a page loads behind restores cleanly, leaving that load behind`() {
        val controller = launched()
        controller.get().pagePool.navigate(inbox)
        idle()
        assertNotNull(controller.get().pagePool.state.loadingHostId)

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved)
        idle()

        assertEquals(R.id.hotwire_page_pool_main, restored.get().pagePool.state.currentHostId)
        assertNull(restored.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `recreating the activity on a page in a slot rebuilds that page at its real address`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageChanged("page-0", calendar)

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved)
        idle()

        val configuration = restored.get().navigatorConfigurations().first { it.navigatorHostId == R.id.hotwire_page_pool_slot_1 }
        assertEquals(calendar, configuration.startLocation)
        assertEquals(R.id.hotwire_page_pool_slot_1, restored.get().pagePool.state.currentHostId)
        assertRegistered(restored.get(), R.id.hotwire_page_pool_slot_1)
    }

    @Test
    fun `the page on screen when the activity was recreated counts as seen, not as a tab nobody has opened`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved).get().pagePool
        idle()

        val page = restored.state.pageIn(R.id.hotwire_page_pool_slot_1)
        assertNotNull(page)
        assertTrue(page.lastShownAt > 0, "shown when restored")
    }

    @Test
    fun `a slot the pool no longer tracks is cleared after a restore`() {
        val controller = launched()
        controller.get().pagePool.navigate(inbox)
        idle()

        val saved = Bundle()
        controller.saveInstanceState(saved)
        saved.remove("page_pool_current_url")
        val restored = restoredFrom(saved)
        idle()

        assertNull(restored.get().supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `back after a while away, the page on screen checks whether it is out of date`() {
        val controller = launched()
        controller.get().pagePool.mainReportsIn()
        val mainWebView = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_main))
        controller.pause().stop()
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)

        controller.start()
        waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)

        assertTrue(shadowOf(mainWebView).lastEvaluatedJavascript.orEmpty().contains("__pagePoolShown(false)"))
    }

    @Test
    fun `with the pool off, back after a while away, the page on screen is left alone, as before the pool`() {
        val controller = launched()
        val mainWebView = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_main))
        controller.pause().stop()
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)

        controller.start()
        waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)

        assertFalse(controller.get().pagePool.switchedOn, "precondition")
        assertFalse(shadowOf(mainWebView).lastEvaluatedJavascript.orEmpty().contains("__pagePoolShown"))
    }

    @Test
    fun `back after a while away for a magic link, the page on screen is left alone and main signs in afresh`() {
        val controller = launched()
        controller.get().pagePool.mainReportsIn()
        val mainWebView = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_main))
        controller.pause().stop()
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)

        // Android can hand over the link before the app has started again.
        controller.get().openMagicLink()
        controller.start()
        waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)

        assertFalse(shadowOf(mainWebView).lastEvaluatedJavascript.orEmpty().contains("__pagePoolShown"))
        assertEquals(magicLink, controller.get().navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `a magic link while the pool is on drops every page from the old session`() {
        val controller = onInboxInASlot()
        val pool = controller.get().pagePool
        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = true)

        controller.get().openMagicLink()
        idle()

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertFalse(pool.state.isLive(R.id.hotwire_page_pool_slot_1))
        assertFalse(pool.state.canGoBack)
    }

    @Test
    fun `back after a while away for a notification, the page on screen is left alone while the notification's page loads`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        val mainWebView = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_main))
        controller.pause().stop()
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)

        // Android starts the app, then hands over the notification's intent.
        controller.start()
        controller.get().openFromOutside(inbox)
        waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)

        assertFalse(shadowOf(mainWebView).lastEvaluatedJavascript.orEmpty().contains("__pagePoolShown"))
        assertEquals(inbox, pool.state.stackEntries.last().url, "the notification's page is on its way")
    }

    @Test
    fun `back from a short trip, such as picking a file, the page on screen is left alone`() {
        val controller = launched()
        controller.get().pagePool.mainReportsIn()
        val mainWebView = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_main))
        controller.pause().stop()
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS / 2)

        controller.start()
        waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)

        assertFalse(shadowOf(mainWebView).lastEvaluatedJavascript.orEmpty().contains("__pagePoolShown"))
    }

    @Test
    fun `back after a while away, nothing starts out of sight before the page on screen has checked whether it is out of date`() {
        options = PagePoolOptions(waitsForSettledPage = false, keepsSpare = true)
        val controller = launched()
        controller.pause().stop()
        val pool = poolOnWithRoom(controller).pagePool
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            controller.start()
            idle()
            assertNull(pool.state.warmHostId, "not before the check")
            waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)
        } finally {
            PagePoolEvents.sink = previous
        }

        val checked = recorded.indexOfFirst { it.startsWith("back after a while away") }
        val started = recorded.indexOfFirst { it.startsWith("spare started") }
        assertTrue(checked >= 0 && started > checked, "$recorded")
    }

    @Test
    fun `back after a while away, nothing starts out of sight until the page on screen says it has finished again, as it may refresh`() {
        options = PagePoolOptions(waitsForSettledPage = true, keepsSpare = true)
        val controller = launched()
        controller.pause().stop()
        val pool = poolOnWithRoom(controller).pagePool
        pool.onPageSettled(MAIN_NAVIGATOR, true)
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)

        controller.start()
        waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS + PagePoolRules.QUIET_AFTER_MS)
        assertNull(pool.state.warmHostId, "the page on screen may be refreshing")

        pool.onPageSettled(MAIN_NAVIGATOR, true)
        waitFor(PagePoolRules.QUIET_AFTER_MS)
        assertNotNull(pool.state.warmHostId)
    }

    @Test
    fun `fragment changes while the app is stopped do not crash`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.navigate(inbox)
        idle()
        controller.pause().stop()

        pool.onSessionChanged(MAIN_NAVIGATOR)
        pool.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        idle()

        assertNull(pool.state.loadingHostId)
    }

    @Test
    fun `a renderer that dies under the page is noticed by the page Hotwire brings in, and main is rebuilt`() {
        val activity = launched().get()
        activity.pagePool.navigate(inbox)
        idle()
        val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }

        try {
            // As WebView reports it: Hotwire marks the session gone and brings in a new page, which tells the pool.
            shadowOf(webView).webViewClient.onRenderProcessGone(
                webView,
                object : RenderProcessGoneDetail() {
                    override fun didCrash() = true
                    override fun rendererPriorityAtExit() = 0
                }
            )
            idle()
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue("renderer lost" in recorded, "the pool heard: $recorded")
        assertRegistered(activity, R.id.hotwire_page_pool_main)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `main comes back with a registered navigator after the renderer is lost`() {
        val controller = launched()
        val activity = controller.get()
        activity.pagePool.navigate(inbox)
        idle()

        activity.pagePool.onRendererLost()
        idle()

        assertRegistered(activity, R.id.hotwire_page_pool_main)
        assertNotNull(activity.delegate.currentNavigator)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `after the renderer is lost main is rebuilt once, on a new page at the address it was showing`() {
        val activity = launched().get()
        val pool = activity.pagePool
        pool.onPageChanged(MAIN_NAVIGATOR, inbox)
        val before = activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main)

        pool.onRendererLost()
        pool.onRendererLost()
        idle()

        val after = activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main)
        assertNotNull(after)
        assertNotSame(before, after)
        assertEquals(1, activity.supportFragmentManager.fragments.count { it.id == R.id.hotwire_page_pool_main })
        assertEquals(inbox, activity.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `a page restored after the app was recreated is still found by the address it was opened at`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.state.capacity = 3
        pool.navigate(calendar)
        idle()
        pool.onRendered("page-0", "$calendar/2026-10-14")
        idle()

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved).get().pagePool
        idle()
        restored.navigate(inbox)
        idle()
        restored.settle("page-1")
        idle()

        restored.navigate(calendar)
        idle()

        assertNull(restored.state.loadingHostId, "the restored page is just shown")
        assertEquals(R.id.hotwire_page_pool_slot_1, restored.state.currentHostId)
    }

    @Test
    fun `main asked to restart twice while the app is stopped restarts once, at the address asked for last`() {
        val controller = launched()
        val pool = controller.get().pagePool
        controller.pause().stop()
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            pool.mainRestarts.restartAt(inbox)
            pool.mainRestarts.restartAt(calendar)
            controller.start().resume()
            idle()
        } finally {
            PagePoolEvents.sink = previous
        }

        assertEquals(listOf("main restarted url=$calendar"), recorded.filter { it.startsWith("main restarted") })
        assertEquals(calendar, controller.get().navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `with the pool off, recreating the activity leaves main where it starts and saves no way back`() {
        val controller = launched()
        val pool = controller.get().pagePool
        val start = controller.get().navigatorAt(R.id.hotwire_page_pool_main).location
        pool.onPageChanged(MAIN_NAVIGATOR, calendar)
        assertFalse(pool.switchedOn, "precondition")

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved).get()
        idle()

        assertEquals(start, restored.navigatorAt(R.id.hotwire_page_pool_main).location, "the app comes back as it always has")
        assertFalse(restored.pagePool.state.canGoBack)
    }

    @Test
    fun `a page in a slot comes back from two recreates before a page reports in, with the way back`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()

        val first = Bundle()
        controller.saveInstanceState(first)
        val once = restoredFrom(first)
        idle()
        assertFalse(once.get().pagePool.switchedOn, "precondition: no page has reported in yet")
        val second = Bundle()
        once.saveInstanceState(second)
        val twice = restoredFrom(second).get()
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, twice.pagePool.state.currentHostId)
        assertTrue(twice.pagePool.state.canGoBack)
    }

    @Test
    fun `recreating the activity twice before a page reports in keeps the way back behind main`() {
        val controller = onInboxInASlot()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        // Every page went blank, so main is rebuilt at inbox with the page behind it still there to go back to.
        pool.onRendererLost()
        idle()
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "precondition")
        assertTrue(pool.state.canGoBack, "precondition")

        val first = Bundle()
        controller.saveInstanceState(first)
        val once = restoredFrom(first)
        idle()
        val second = Bundle()
        once.saveInstanceState(second)
        val twice = restoredFrom(second).get()
        idle()

        assertTrue(twice.pagePool.state.canGoBack)
    }

    @Test
    fun `once a page reports the pool off after a restore, only main is in use and nothing is saved`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.onPageChanged(MAIN_NAVIGATOR, calendar)

        val first = Bundle()
        controller.saveInstanceState(first)
        val once = restoredFrom(first)
        idle()
        // Main's page loads at calendar again and says the pool is off.
        once.get().pagePool.onPageChanged(MAIN_NAVIGATOR, calendar)
        once.get().pagePool.onPageLoaded(MAIN_NAVIGATOR, "owner-a", keep = true, enabled = false)
        idle()
        val second = Bundle()
        once.saveInstanceState(second)

        assertNotNull(PagePoolSavedState.readFrom(first, R.id.hotwire_page_pool_main).mainUrl, "precondition: saved while the pool was on")
        assertNull(PagePoolSavedState.readFrom(second, R.id.hotwire_page_pool_main).mainUrl, "the pool is off and only main is in use")
    }

    @Test
    fun `a page left on screen when the site switched the pool off comes back after a recreate`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.onPageLoaded("page-0", "owner-a", keep = true, enabled = false)
        idle()
        assertFalse(pool.switchedOn, "precondition")
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId, "precondition: the page on screen stays")

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved).get()
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, restored.pagePool.state.currentHostId)
    }

    @Test
    fun `recreating the activity keeps the way back`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.state.capacity = 3
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.navigate(calendar)
        idle()
        pool.settle("page-1")
        idle()
        val stack = pool.state.stackEntries.map { it.url }

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved).get().pagePool
        idle()

        assertEquals(stack, restored.state.stackEntries.map { it.url })
        assertTrue(restored.state.canGoBack)
        assertTrue(restored.back())
        assertEquals(inbox, restored.state.stackEntries.last().url)
    }

    @Test
    fun `a sign-in waiting for the app to start survives the activity being recreated, without its token being saved`() {
        val controller = launched()
        val signIn = TestPagePoolActivity.signInWithTokenUrl("tok-secret")
        TestPagePoolActivity.storedSignIn = signIn
        controller.pause().stop()
        controller.get().pagePool.signIn(signIn)
        idle()

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved).get()
        idle()

        assertFalse(savedBytesContain(saved, "tok-secret"), "the token is never saved")
        assertEquals(signIn, restored.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    /**
     * Whether [text] is anywhere in [bundle] as Android would write it out,
     * including inside each fragment's saved state, which toString() doesn't
     * show. A Parcel writes strings as UTF-16, but a value could also be held
     * as UTF-8 bytes, so both are looked for.
     */
    private fun savedBytesContain(bundle: Bundle, text: String): Boolean {
        val parcel = Parcel.obtain()
        val bytes = try {
            bundle.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
        return listOf(Charsets.UTF_16LE, Charsets.UTF_8).any { charset -> bytes.indexOf(text.toByteArray(charset)) >= 0 }
    }

    private fun ByteArray.indexOf(part: ByteArray): Int =
        (0..size - part.size).firstOrNull { start -> part.indices.all { this[start + it] == part[it] } } ?: -1

    @Test
    fun `a sign-in waiting for the app to start is not undone by a page main reported before the activity was recreated`() {
        val controller = launched()
        val pool = controller.get().pagePool
        val signIn = TestPagePoolActivity.signInWithTokenUrl("tok-secret")
        TestPagePoolActivity.storedSignIn = signIn
        controller.pause().stop()
        pool.signIn(signIn)
        idle()
        pool.onPageChanged(MAIN_NAVIGATOR, inbox)

        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = restoredFrom(saved).get()
        idle()

        assertEquals(signIn, restored.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `after the renderer is lost on a page in a slot, main is rebuilt at that page, keeping the way back`() {
        val controller = onInboxInASlot()
        val pool = controller.get().pagePool

        pool.onRendererLost()
        idle()

        assertEquals(inbox, controller.get().navigatorAt(R.id.hotwire_page_pool_main).location)
        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId)
        assertTrue(pool.state.canGoBack, "the page behind inbox is still there to go back to")
        assertTrue(pool.back())
        idle()
        assertNotNull(pool.state.loadingHostId, "and loads again, as its WebView went with the renderer")
    }

    @Test
    fun `recreating the activity destroys the WebViews of the pages it leaves behind`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.state.capacity = 3
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        pool.navigate(calendar)
        idle()
        pool.settle("page-1")
        idle()
        val saved = Bundle()
        controller.saveInstanceState(saved)

        val created = mutableListOf<WebView>()
        val previous = Hotwire.config.makeCustomWebView
        Hotwire.config.makeCustomWebView = { context -> previous(context).also { created += it } }
        val restored = try {
            Robolectric.buildActivity(TestPagePoolActivity::class.java).setup(saved).get().also { idle() }
        } finally {
            Hotwire.config.makeCustomWebView = previous
        }

        val live = listOf(R.id.hotwire_page_pool_main, R.id.hotwire_page_pool_slot_1, R.id.hotwire_page_pool_slot_2, R.id.hotwire_page_pool_slot_3).mapNotNull { webViewOf(restored, it) }
        val thrownAway = created.filterNot { it in live }
        assertTrue(thrownAway.isNotEmpty(), "the restore built WebViews for pages it then removed")
        assertTrue(thrownAway.all { shadowOf(it).wasDestroyCalled() })
    }

    @Test
    fun `destroying the activity destroys every page's WebView, so the old activity can be freed`() {
        val controller = launched()
        controller.get().pagePool.navigate(inbox)
        idle()
        controller.get().pagePool.settle("page-0")
        idle()
        val webViews = listOf(R.id.hotwire_page_pool_main, R.id.hotwire_page_pool_slot_1).map { assertNotNull(webViewOf(controller.get(), it)) }

        controller.pause().stop().destroy()
        idle()

        assertTrue(webViews.all { shadowOf(it).wasDestroyCalled() })
    }

    /** The Hotwire bridge's hold on the screen showing [webView], which Hotwire keeps for as long as the process runs. */
    /** Hotwire only gives a WebView a bridge when the app registers a bridge component. */
    private fun withABridgeComponent(test: () -> Unit) {
        val previous = Hotwire.config.registeredBridgeComponentFactories
        Hotwire.registerBridgeComponents(BridgeComponentFactory("probe", ::ProbeComponent))
        try {
            test()
        } finally {
            Hotwire.config.registeredBridgeComponentFactories = previous
        }
    }

    private class ProbeComponent(name: String, delegate: BridgeDelegate<HotwireDestination>) : BridgeComponent<HotwireDestination>(name, delegate) {
        override fun onReceive(message: Message) = Unit
    }

    private fun bridgeScreenOf(webView: WebView): Any? {
        val instances = dev.hotwire.core.bridge.Bridge::class.java.getDeclaredField("instances").apply { isAccessible = true }
        val bridge = (instances.get(null) as List<*>).firstOrNull { bridge ->
            val held = bridge!!.javaClass.getDeclaredField("webViewRef").apply { isAccessible = true }.get(bridge)
            (held as? java.lang.ref.WeakReference<*>)?.get() === webView
        } ?: return null
        return bridge.javaClass.getDeclaredField("delegate").apply { isAccessible = true }.get(bridge)
    }

    @Test
    fun `destroying the activity lets go of each screen the Hotwire bridge held, so the old activity can be freed`() = withABridgeComponent {
        val controller = launched()
        controller.get().pagePool.navigate(inbox)
        idle()
        controller.get().pagePool.settle("page-0")
        idle()
        val webViews = listOf(R.id.hotwire_page_pool_main, R.id.hotwire_page_pool_slot_1).map { assertNotNull(webViewOf(controller.get(), it)) }
        assertTrue(webViews.all { bridgeScreenOf(it) != null }, "precondition: the bridge holds each page's screen")

        controller.pause().stop().destroy()
        idle()

        assertTrue(webViews.all { bridgeScreenOf(it) == null })
    }

    @Test
    fun `a renderer lost while the app is away rebuilds main once the app is back`() {
        val controller = onInboxInASlot()
        val activity = controller.get()
        controller.pause().stop()
        val before = activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main)

        activity.pagePool.onRendererLost()
        idle()
        assertSame(before, activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main), "nothing is rebuilt while the app is away")

        controller.start()
        idle()
        assertNotSame(before, activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main))
        assertEquals(inbox, activity.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    @Test
    fun `the renderer reported lost again while the app is away still rebuilds main at the page that was on screen`() {
        val controller = onInboxInASlot()
        val activity = controller.get()
        controller.pause().stop()
        val before = activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main)

        // Each page Hotwire brings in on the dead renderer reports it, so the report comes more than once before main is rebuilt.
        activity.pagePool.onRendererLost()
        idle()
        activity.pagePool.onRendererLost()
        idle()
        controller.start()
        idle()

        assertNotSame(before, activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main))
        assertEquals(1, activity.supportFragmentManager.fragments.count { it.id == R.id.hotwire_page_pool_main }, "main is rebuilt once")
        assertEquals(inbox, activity.navigatorAt(R.id.hotwire_page_pool_main).location, "not the start page")
        assertTrue(activity.pagePool.state.canGoBack, "the page behind inbox is still there to go back to")
    }

    @Test
    fun `once main has been rebuilt after the renderer was lost, the renderer going again is recovered from too`() {
        val controller = onInboxInASlot()
        val activity = controller.get()
        activity.pagePool.onRendererLost()
        idle()
        val rebuilt = activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main)
        activity.pagePool.onPageChanged(MAIN_NAVIGATOR, inbox)

        activity.pagePool.onRendererLost()
        idle()

        assertNotSame(rebuilt, activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_main))
        assertEquals(inbox, activity.navigatorAt(R.id.hotwire_page_pool_main).location)
    }

    /** A WebView that remembers whether it was last told to run or to pause. */

    @Test
    fun `a page that comes forward while the app is away stays paused until the app is back`() {
        val previous = Hotwire.config.makeCustomWebView
        Hotwire.config.makeCustomWebView = { context -> TrackedWebView(context) }
        try {
            val controller = launched()
            val pool = controller.get().pagePool
            pool.navigate(inbox)
            idle()
            val loading = webViewOf(controller.get(), R.id.hotwire_page_pool_slot_1) as TrackedWebView
            controller.pause().stop()

            pool.settle("page-0")
            idle()
            assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.currentHostId, "precondition: it came forward")
            assertFalse(loading.running, "paused while the app is away")

            controller.start()
            idle()
            assertTrue(loading.running)
        } finally {
            Hotwire.config.makeCustomWebView = previous
        }
    }

    @Test
    fun `once the activity has gone, nothing the pool had waiting runs`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            // A load waiting to time out, a renderer recovery waiting to run, and the return check.
            pool.onRendererLost()
            controller.pause().stop().destroy()
            waitFor(PagePoolRules.LOAD_TIMEOUT_MS + PagePoolRules.STALLED_LOAD_GIVE_UP_MS)
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue(recorded.none { it.startsWith("load timed out") || it.startsWith("main restarted") }, "$recorded")
    }

    @Test
    fun `once the activity has gone, no spare starts, even one asked for after the app stopped`() {
        options = PagePoolOptions(waitsForSettledPage = false)
        val controller = launched()
        poolOnWithRoom(controller)
        val pool = controller.get().pagePool
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            controller.pause().stop()
            pool.onPageSettled(MAIN_NAVIGATOR, true)
            controller.destroy()
            waitFor(PagePoolRules.QUIET_AFTER_MS)
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue(recorded.none { it.startsWith("spare started") }, "$recorded")
        assertNull(pool.state.warmHostId)
    }

    @Test
    fun `back after a while away, a tab loading ahead that lands in that moment starts nothing out of sight before the check`() {
        options = PagePoolOptions(waitsForSettledPage = false, keepsSpare = true)
        val controller = launched()
        val pool = poolOnWithRoom(controller, listed = "/app/schedules/me").pagePool
        waitFor(PagePoolRules.QUIET_AFTER_MS)
        pool.onPageChanged("page-0", TestPagePoolActivity.spareUrl())
        waitFor(PagePoolRules.QUIET_AFTER_MS)
        assertEquals(R.id.hotwire_page_pool_slot_1, pool.state.hiddenHostAt(calendar), "precondition: calendar loads ahead in what was the spare")
        assertNull(pool.state.warmHostId, "precondition")
        controller.pause().stop()
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            controller.start()
            pool.onPageChanged("page-0", calendar)
            idle()
            assertNull(pool.state.warmHostId, "not before the check")
            waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)
        } finally {
            PagePoolEvents.sink = previous
        }

        val checked = recorded.indexOfFirst { it.startsWith("back after a while away") }
        val started = recorded.indexOfFirst { it.startsWith("spare started") }
        assertTrue(checked >= 0 && started > checked, "$recorded")
    }

    @Test
    fun `back after a while away, a back straight away counts as moving on, so the page it shows is told only once that it's shown`() {
        val controller = launched()
        val pool = controller.get().pagePool
        pool.mainReportsIn()
        pool.navigate(inbox)
        idle()
        pool.settle("page-0")
        idle()
        controller.pause().stop()
        waitFor(PagePoolRules.RETURN_CHECK_AFTER_MS)
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            controller.start()
            assertTrue(pool.back())
            idle()
            waitFor(PagePoolRules.RETURN_CHECK_DELAY_MS)
        } finally {
            PagePoolEvents.sink = previous
        }

        assertEquals(R.id.hotwire_page_pool_main, pool.state.currentHostId, "precondition: back showed main")
        assertTrue(recorded.none { it.startsWith("back after a while away") }, "$recorded")
    }

    @Test
    fun `the WebViews a launch makes, fresh or restored, say whether they have the page pool, as that is set before any is made`() {
        val before = Hotwire.config.applicationUserAgentPrefix
        mockkStatic(WebViewFeature::class, WebViewCompat::class)
        try {
            every { WebViewFeature.isFeatureSupported(any()) } answers { firstArg<String>() == WebViewFeature.DOCUMENT_START_SCRIPT }
            every { WebViewCompat.addDocumentStartJavaScript(any(), any(), any()) } returns mockk(relaxed = true)
            Hotwire.config.applicationUserAgentPrefix = "stale |"
            val fresh = launched()
            val saved = Bundle()
            fresh.saveInstanceState(saved)
            Hotwire.config.applicationUserAgentPrefix = "stale |"
            val restored = restoredFrom(saved)

            listOf(fresh, restored).forEach { controller ->
                val userAgent = checkNotNull(webViewOf(controller.get(), R.id.hotwire_page_pool_main)).settings.userAgentString
                assertTrue(userAgent.contains(PagePoolRules.USER_AGENT_TOKEN), userAgent)
            }
        } finally {
            unmockkStatic(WebViewFeature::class, WebViewCompat::class)
            Hotwire.config.applicationUserAgentPrefix = before
        }
    }
}
