package hotwirepagepool.page

import hotwirepagepool.TestPagePoolActivity
import hotwirepagepool.PagePoolSettings
import android.os.Looper
import android.webkit.JavascriptInterface
import hotwirepagepool.page.PageCallToken
import hotwirepagepool.PagePoolEvents
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

private const val PAGE_TOKEN = "page-token"
private val PAGE_CALL_TOKEN = PageCallToken(PAGE_TOKEN)

/** The bridge a page talks to: what it hands the pool, and what it leaves to the page. */
@RunWith(RobolectricTestRunner::class)
class PagePoolInterfaceTest {
    @Before
    fun configureSite() = TestPagePoolActivity.configureSite()

    @After
    fun forgetSite() = PagePoolSettings.reset()

    private class FakeControls(var current: String = "main", var canGoBack: Boolean = false) : PagePoolControls {
        override var switchedOn = true
        val navigated = mutableListOf<String>()
        var backs = 0

        override fun isCurrent(navigatorName: String) = navigatorName == current
        var replacedByLoad: String? = null
        override fun leftScreenForALoad(navigatorName: String) = navigatorName == replacedByLoad
        override fun canGoBackFromAnyThread() = canGoBack
        override fun navigate(url: String) {
            navigated += url
        }
        override fun back(): Boolean {
            backs++
            return backSucceeds
        }
        val loads = mutableListOf<Triple<String, String, Boolean>>()
        val reloads = mutableListOf<String>()
        var pendingLoad = false
        var cancels = 0
        var lastEnabled: Boolean? = null
        override fun onPageLoaded(navigatorName: String, owner: String, keep: Boolean, enabled: Boolean) {
            loads += Triple(navigatorName, owner, keep)
            lastEnabled = enabled
        }
        val backsFrom = mutableListOf<String>()
        override fun backFrom(navigatorName: String) {
            backsFrom += navigatorName
        }
        var backSucceeds = true
        override fun reloadPage(navigatorName: String) {
            reloads += navigatorName
        }
        val invalidated = mutableListOf<Pair<String, String>>()
        override fun onPageInvalidated(navigatorName: String, url: String) {
            invalidated += navigatorName to url
        }
        override fun onRefreshingInPlace(navigatorName: String) = Unit
        override fun onRefreshEnded(navigatorName: String) = Unit
        override fun onTyping(navigatorName: String, typing: Boolean) = Unit

        val settled = mutableListOf<Pair<String, Boolean>>()

        override fun onPageSettled(navigatorName: String, settled: Boolean) {
            this.settled += navigatorName to settled
        }
        override fun onDataChanged(navigatorName: String) = Unit
        val lookChanges = mutableListOf<String>()
        override fun onLookChanged(navigatorName: String) {
            lookChanges += navigatorName
        }
        val failures = mutableListOf<Pair<String, String>>()
        override fun onLoadFailed(navigatorName: String, url: String) {
            failures += navigatorName to url
        }
        override fun hasPendingLoad() = pendingLoad
        override fun cancelLoad() {
            cancels++
        }
        val preloadLists = mutableListOf<Pair<String, String>>()
        override fun onPreloadsListed(navigatorName: String, paths: String) {
            preloadLists += navigatorName to paths
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `the page on screen hands its visits to the pool`() {
        val controls = FakeControls()

        assertTrue(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.navigate(PAGE_TOKEN, "https://app.example.com/app/leave"))
        idle()

        assertEquals(listOf("https://app.example.com/app/leave"), controls.navigated)
    }

    @Test
    fun `a visit to a site the app does not belong to is left to the page`() {
        val controls = FakeControls()

        assertFalse(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.navigate(PAGE_TOKEN, "https://evil.example.com/app/leave"))
        assertFalse(
            PagePoolInterface("main", PAGE_CALL_TOKEN) {
                controls
            }.navigate(PAGE_TOKEN, "http://app.example.com/app/leave"),
            "nor one that isn't https"
        )
        idle()

        assertTrue(controls.navigated.isEmpty())
    }

    @Test
    fun `a page out of sight keeps its own visits, so it cannot move what is on screen`() {
        val controls = FakeControls(current = "page-0")

        assertFalse(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.navigate(PAGE_TOKEN, "https://app.example.com/app/leave"))
        idle()

        assertTrue(controls.navigated.isEmpty())
    }

    @Test
    fun `back is left to the page when the pool has nothing behind it`() {
        val controls = FakeControls(canGoBack = false)

        assertFalse(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.back(PAGE_TOKEN))
        idle()

        assertTrue(controls.backsFrom.isEmpty())
    }

    @Test
    fun `the page on screen is told whether the pool has a page behind it`() {
        assertEquals(
            PagePoolInterface.BACK_TO_PAGE,
            PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls(canGoBack = true) }.canGoBack(PAGE_TOKEN)
        )
        assertEquals(
            PagePoolInterface.NOTHING_BEHIND,
            PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls(canGoBack = false) }.canGoBack(PAGE_TOKEN)
        )
    }

    @Test
    fun `back from a page out of sight, or with the pool off, is left to the page's own history`() {
        assertEquals(
            PagePoolInterface.BACK_LEFT_TO_PAGE,
            PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls(current = "page-0", canGoBack = true) }.canGoBack(PAGE_TOKEN)
        )
        val off = FakeControls(canGoBack = true).apply { switchedOn = false }
        assertEquals(PagePoolInterface.BACK_LEFT_TO_PAGE, PagePoolInterface("main", PAGE_CALL_TOKEN) { off }.canGoBack(PAGE_TOKEN))
    }

    @Test
    fun `a call without the page's token is left to the page's own history`() {
        assertEquals(
            PagePoolInterface.BACK_LEFT_TO_PAGE,
            PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls(canGoBack = true) }.canGoBack("another-token")
        )
    }

    @Test
    fun `back is taken by the pool when there is a page behind`() {
        val controls = FakeControls(canGoBack = true)

        assertTrue(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.back(PAGE_TOKEN))
        idle()

        assertEquals(listOf("main"), controls.backsFrom)
    }

    @Test
    fun `with the pool off, the page on screen asking to be loaded again is still passed on, as the site may have rested its live updates`() {
        val controls = FakeControls(current = "page-0")
        controls.switchedOn = false

        assertTrue(PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.reloadPage(PAGE_TOKEN))
        idle()

        assertEquals(listOf("page-0"), controls.reloads)
    }

    @Test
    fun `a page saying every page's look changed is passed on with which page it is`() {
        val controls = FakeControls(current = "page-0")

        PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.lookChanged(PAGE_TOKEN)
        idle()

        assertEquals(listOf("page-0"), controls.lookChanges)
    }

    @Test
    fun `a page out of sight, or one a page loading behind is about to replace, is told it won't be loaded again`() {
        val controls = FakeControls(current = "main")

        assertFalse(PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.reloadPage(PAGE_TOKEN))
        controls.pendingLoad = true
        assertFalse(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.reloadPage(PAGE_TOKEN))
        idle()

        assertTrue(controls.reloads.isEmpty())
    }

    @Test
    fun `back while a page loads behind is taken by the pool, which cancels the load first`() {
        val controls = FakeControls(current = "main")
        controls.pendingLoad = true

        assertTrue(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.cancelLoad(PAGE_TOKEN))
        idle()

        assertEquals(listOf("main"), controls.backsFrom)
    }

    @Test
    fun `with nothing loading, cancelling leaves back to the page`() {
        val controls = FakeControls(current = "main")

        assertFalse(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.cancelLoad(PAGE_TOKEN))
    }

    @Test
    fun `a back the pool accepted still runs if another page came forward meanwhile`() {
        val controls = FakeControls(current = "main", canGoBack = true)
        val pagePool = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        assertTrue(pagePool.back(PAGE_TOKEN))
        controls.current = "page-0"
        idle()

        assertEquals(listOf("main"), controls.backsFrom)
    }

    @Test
    fun `a visit still runs if its page only left the screen because a page loading behind came forward`() {
        val controls = FakeControls(current = "main")
        val pagePool = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        assertTrue(pagePool.navigate(PAGE_TOKEN, "https://app.example.com/app/leave"))
        controls.current = "page-0"
        controls.replacedByLoad = "main"
        idle()

        assertEquals(listOf("https://app.example.com/app/leave"), controls.navigated)
    }

    @Test
    fun `a page that just left the screen for a load can still hand over the visit the user tapped on it`() {
        val controls = FakeControls(current = "page-0")
        controls.replacedByLoad = "main"

        assertTrue(PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.navigate(PAGE_TOKEN, "https://app.example.com/app/leave"))
        idle()

        assertEquals(listOf("https://app.example.com/app/leave"), controls.navigated)
    }

    @Test
    fun `a visit that failed in the page is reported with the address that failed`() {
        val controls = FakeControls()

        PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.visitFailed(PAGE_TOKEN, "https://app.example.com/app/missing")
        idle()

        assertEquals(listOf("page-0" to "https://app.example.com/app/missing"), controls.failures)
    }

    @Test
    fun `a failed visit is only taken for the app's own sites over https`() {
        val controls = FakeControls()

        PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.visitFailed(PAGE_TOKEN, "https://evil.example.com/app/missing")
        PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.visitFailed(PAGE_TOKEN, "http://app.example.com/app/missing")
        idle()

        assertTrue(controls.failures.isEmpty())
    }

    @Test
    fun `moving on within the page abandons a page loading behind`() {
        val controls = FakeControls(current = "main")
        controls.pendingLoad = true

        PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.abandonLoad(PAGE_TOKEN)
        idle()

        assertEquals(1, controls.cancels)
    }

    @Test
    fun `moving on within the page after a load finished does not go back`() {
        val controls = FakeControls(current = "main")
        controls.pendingLoad = true

        PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.abandonLoad(PAGE_TOKEN)
        controls.pendingLoad = false
        idle()

        assertEquals(0, controls.cancels, "the load already finished, so there's nothing to cancel")
        assertTrue(controls.backsFrom.isEmpty(), "sending a form is not a back")
    }

    @Test
    fun `a page that left the screen before its move on reached the app doesn't abandon the load`() {
        val controls = FakeControls(current = "main")
        controls.pendingLoad = true

        PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.abandonLoad(PAGE_TOKEN)
        controls.current = "page-0"
        idle()

        assertEquals(0, controls.cancels)
    }

    @Test
    fun `with the pool switched off, moving on within the page abandons nothing`() {
        val controls = FakeControls(current = "main")
        controls.pendingLoad = true

        PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }.abandonLoad(PAGE_TOKEN)
        controls.switchedOn = false
        idle()

        assertEquals(0, controls.cancels, "switched off before it reached the app")
    }

    @Test
    fun `a page out of sight cannot abandon the load the page on screen started`() {
        val controls = FakeControls(current = "main")
        controls.pendingLoad = true

        PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.abandonLoad(PAGE_TOKEN)
        idle()

        assertEquals(0, controls.cancels)
    }

    @Test
    fun `a page reports whether the site has the pool switched on`() {
        val controls = FakeControls()

        PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }.pageLoaded(PAGE_TOKEN, "owner-a", true, false)
        idle()

        assertEquals(false, controls.lastEnabled)
    }

    @Test
    fun `a visit is dropped if its page left the screen before it ran`() {
        val controls = FakeControls(current = "main")
        val pagePool = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            assertTrue(pagePool.navigate(PAGE_TOKEN, "https://app.example.com/app/leave"))
            controls.current = "page-0"
            idle()
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue(controls.navigated.isEmpty())
        assertEquals(listOf("visit dropped, its page left the screen page=main url=https://app.example.com/app/leave"), recorded)
    }

    @Test
    fun `with the pool switched off, visits and back stay in the page, whatever its document still says`() {
        val controls = FakeControls(current = "main", canGoBack = true)
        controls.pendingLoad = true
        controls.switchedOn = false
        val pagePool = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        assertFalse(pagePool.navigate(PAGE_TOKEN, "https://app.example.com/app/leave"))
        assertFalse(pagePool.back(PAGE_TOKEN))
        assertFalse(pagePool.cancelLoad(PAGE_TOKEN))
        idle()

        assertTrue(controls.navigated.isEmpty())
        assertTrue(controls.backsFrom.isEmpty())
    }

    @Test
    fun `the page on screen lists the pages to load while the app is quiet`() {
        val controls = FakeControls()
        val bridge = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        bridge.preload(PAGE_TOKEN, "/app/overview /app/leave")
        idle()

        assertEquals(listOf("main" to "/app/overview /app/leave"), controls.preloadLists)
    }

    @Test
    fun `the first page of a launch lists its pages though its report switching the pool on hasn't run yet`() {
        val controls = FakeControls().apply { switchedOn = false }
        val bridge = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        // The page reports itself loaded, then lists its pages, before the main thread has handled either.
        bridge.preload(PAGE_TOKEN, "/app/leave")
        controls.switchedOn = true
        idle()

        assertEquals(listOf("main" to "/app/leave"), controls.preloadLists)
    }

    @Test
    fun `a list from a page whose site has the pool off is ignored`() {
        val controls = FakeControls().apply { switchedOn = false }
        val bridge = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        bridge.preload(PAGE_TOKEN, "/app/leave")
        idle()

        assertEquals(emptyList(), controls.preloadLists)
    }

    @Test
    fun `a page out of sight lists nothing`() {
        val controls = FakeControls(current = "page-0")
        val bridge = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        bridge.preload(PAGE_TOKEN, "/app/overview")
        idle()

        assertEquals(emptyList(), controls.preloadLists)
    }

    @Test
    fun `a list of pages without the page's token is ignored`() {
        val controls = FakeControls()
        val pagePool = PagePoolInterface("main", PAGE_CALL_TOKEN) { controls }

        pagePool.preload("guessed", "/app/leave")
        idle()

        assertEquals(emptyList(), controls.preloadLists)
    }

    @Test
    fun `the page saying it has finished loading, or started again, is passed to the pool, but only with its token`() {
        val controls = FakeControls()
        val pagePool = PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }

        pagePool.pageSettled(PAGE_TOKEN, true)
        pagePool.pageSettled("guessed", false)
        pagePool.pageSettled(PAGE_TOKEN, false)
        idle()

        assertEquals(listOf("page-0" to true, "page-0" to false), controls.settled)
    }

    @Test
    fun `Turbo asking for a full reload is taken by the pool, with the page Turbo meant, only with the token and the pool on`() {
        val controls = FakeControls()
        val pagePool = PagePoolInterface("page-0", PAGE_CALL_TOKEN) { controls }

        assertTrue(pagePool.pageInvalidated(PAGE_TOKEN, "https://app.example.com/app/leave"))
        assertFalse(pagePool.pageInvalidated("guessed", "https://app.example.com/app/leave"))
        assertFalse(pagePool.pageInvalidated(PAGE_TOKEN, "https://evil.example.com/app/leave"))
        controls.switchedOn = false
        assertFalse(pagePool.pageInvalidated(PAGE_TOKEN, "https://app.example.com/app/leave"), "left to Hotwire with the pool off")
        idle()

        assertEquals(listOf("page-0" to "https://app.example.com/app/leave"), controls.invalidated)
    }

    @Test
    fun `every call a page can make takes the page's token first, and the page script passes it`() {
        val script = PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls() }.pageScript()
        val calls = PagePoolInterface::class.java.declaredMethods.filter { it.isAnnotationPresent(JavascriptInterface::class.java) }

        assertTrue(calls.isNotEmpty())
        calls.forEach { call ->
            assertEquals(String::class.java, call.parameterTypes.firstOrNull(), "${call.name} must take the page's token first")
            assertTrue(script.contains("app.${call.name}(token"), "window.PagePool must pass the token to ${call.name}")
        }
    }

    @Test
    fun `a call without the page's token reaches nothing in the app, whatever it asks`() {
        var asked = 0
        val app = PagePoolInterface("main", PAGE_CALL_TOKEN) {
            asked++
            FakeControls()
        }
        val calls = PagePoolInterface::class.java.declaredMethods.filter { it.isAnnotationPresent(JavascriptInterface::class.java) }

        calls.forEach { call ->
            val args = call.parameterTypes.drop(
                1
            ).map<Class<*>, Any> { type -> if (type == Boolean::class.javaPrimitiveType) true else "https://app.example.com/app/leave" }
            call.invoke(app, "not-the-token", *args.toTypedArray())
            assertEquals(0, asked, "${call.name} reached the pool without the page's token")
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, asked)
    }

    @Test
    fun `everything the pool's scripts call on window PagePool is in the page script`() {
        val script = PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls() }.pageScript()
        val given = Regex("""(\w+): function""").findAll(script).map { it.groupValues[1] }.toSet()
        val called = listOf("page-pool.js", "page-pool-navigation.js").flatMap { name ->
            Regex("""PagePool\.(\w+)\(""").findAll(File("src/main/assets/hotwire-page-pool/$name").readText()).map { it.groupValues[1] }.toList()
        }.toSet()

        assertTrue(called.isNotEmpty(), "found what the scripts call")
        assertEquals(emptySet(), called - given, "the scripts call these, which window.PagePool doesn't have")
    }

    @Test
    fun `the site's page-pool-config is read only from a call carrying the page's token`() {
        val bridge = PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls() }
        val guessed = """{"scope": "/evil/", "sparePath": "/evil/spare"}"""

        bridge.configure("not-the-token", guessed)
        bridge.configure(null, guessed)
        assertEquals("/app/", PagePoolSettings.site.scope, "a call without the token changes nothing")

        bridge.configure(PAGE_TOKEN, """{"scope": "/portal/", "sparePath": "/portal/spare"}""")
        assertEquals("/portal/", PagePoolSettings.site.scope)
        assertEquals("https://app.example.com/portal/spare", PagePoolSettings.spareUrl())
    }

    @Test
    fun `the app's scope is only told to a call carrying the page's token`() {
        val bridge = PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls() }

        assertEquals("/app/", bridge.scope(PAGE_TOKEN))
        assertEquals("", bridge.scope("not-the-token"))
        assertEquals("", bridge.scope(null))
    }

    @Test
    fun `the page script hands the site's config and asks for the scope through the token`() {
        val script = PagePoolInterface("main", PAGE_CALL_TOKEN) { FakeControls() }.pageScript()

        assertTrue(script.contains("app.configure(token, String(json))"), script)
        assertTrue(script.contains("app.scope(token)"), script)
    }
}
