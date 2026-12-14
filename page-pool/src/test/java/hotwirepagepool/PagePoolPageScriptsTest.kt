package hotwirepagepool

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import hotwirepagepool.page.PagePoolInterface
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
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

/**
 * What each WebView is given so the app's own pages can talk to the pool: the
 * scripts added as each page starts, and the interface that answers them. And
 * what a page out of sight is kept from doing that only the page on screen should.
 */
@RunWith(RobolectricTestRunner::class)
class PagePoolPageScriptsTest : PagePoolAppTest() {
    private lateinit var controller: org.robolectric.android.controller.ActivityController<TestPagePoolActivity>

    /** Launches the app on a WebView new enough to add scripts as each page starts, returning each WebView's scripts in the order added. */
    private fun launchedAddingScripts(test: (TestPagePoolActivity, Map<WebView, List<String>>) -> Unit) {
        val added = linkedMapOf<WebView, MutableList<String>>()
        mockkStatic(WebViewFeature::class, WebViewCompat::class)
        try {
            every { WebViewFeature.isFeatureSupported(any()) } answers { firstArg<String>() == WebViewFeature.DOCUMENT_START_SCRIPT }
            every { WebViewCompat.addDocumentStartJavaScript(any(), any(), any()) } answers {
                assertEquals(setOf("https://app.example.com"), thirdArg<Set<String>>(), "only for the app's own origin")
                added.getOrPut(firstArg()) { mutableListOf() } += secondArg<String>()
                mockk(relaxed = true)
            }
            controller = launched()
            test(controller.get(), added)
        } finally {
            unmockkStatic(WebViewFeature::class, WebViewCompat::class)
        }
    }

    private fun asset(name: String) = File("src/main/assets/hotwire-page-pool/$name").readText()

    private fun tokenIn(script: String) = checkNotNull(Regex("""var token = "(\w+)"""").find(script)).groupValues[1]

    @Test
    fun `each WebView gets the pool's interface, then the pool's own scripts, as each page starts`() {
        launchedAddingScripts { activity, added ->
            val main = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
            val scripts = checkNotNull(added[main])

            assertEquals(3, scripts.size, "$scripts")
            assertTrue(scripts[0].contains("window.PagePool = {"), "the pool's interface, which the pool's scripts need first")
            assertEquals(PagePoolWebFragment.PAGE_SCRIPTS.map(::asset), scripts.drop(1))
            assertNotNull(shadowOf(main).getJavascriptInterface(PagePoolInterface.NAME))
        }
    }

    @Test
    fun `the token the page is given is the one the pool's interface answers, and no other`() {
        launchedAddingScripts { activity, added ->
            val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
            val token = tokenIn(checkNotNull(added[webView])[0])
            val pool = shadowOf(webView).getJavascriptInterface(PagePoolInterface.NAME) as PagePoolInterface

            pool.pageLoaded("not-the-token", "owner-a", true, true)
            idle()
            assertFalse(activity.pagePool.switchedOn)

            pool.pageLoaded(token, "owner-a", true, true)
            idle()
            assertTrue(activity.pagePool.switchedOn)
        }
    }

    @Test
    fun `every WebView gets its own token`() {
        launchedAddingScripts { activity, added ->
            activity.pagePool.navigate(inbox)
            idle()
            val main = tokenIn(checkNotNull(added[webViewOf(activity, R.id.hotwire_page_pool_main)])[0])
            val slot = tokenIn(checkNotNull(added[webViewOf(activity, R.id.hotwire_page_pool_slot_1)])[0])

            assertNotEquals(main, slot)
        }
    }

    @Test
    fun `a page's call arriving after the activity has gone is ignored`() {
        launchedAddingScripts { activity, added ->
            val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))
            val token = tokenIn(checkNotNull(added[webView])[0])
            val pool = shadowOf(webView).getJavascriptInterface(PagePoolInterface.NAME) as PagePoolInterface
            pool.pageLoaded(token, "owner-a", true, true)
            idle()
            assertTrue(pool.navigate(token, settings), "precondition: taken while the activity is here")
            idle()

            controller.pause().stop().destroy()

            assertFalse(pool.navigate(token, calendar))
            pool.pageLoaded(token, "owner-a", true, false)
            idle()
            assertTrue(faults.isEmpty(), "$faults")
            assertTrue(activity.pagePool.switchedOn, "the call that would switch the pool off never reached it")
        }
    }

    @Test
    fun `the page loading behind may have the location and camera as it loads, but shows no dialog until it is on screen`() {
        val activity = launched().get()
        activity.pagePool.navigate(inbox)
        idle()
        val loading = activity.webFragmentAt(R.id.hotwire_page_pool_slot_1)
        val onScreen = activity.webFragmentAt(R.id.hotwire_page_pool_main)

        assertTrue(loading.isInUse())
        assertFalse(loading.isOnScreen())
        assertTrue(onScreen.isInUse())

        activity.pagePool.settle("page-0")
        idle()

        assertTrue(loading.isOnScreen())
        assertFalse(onScreen.isInUse(), "main is out of sight now")
    }

    @Test
    fun `a WebView too old for scripts at page start isn't given the pool's interface, which nothing on it could use`() {
        mockkStatic(WebViewFeature::class)
        try {
            every { WebViewFeature.isFeatureSupported(any()) } returns false
            val activity = launched().get()
            val webView = checkNotNull(webViewOf(activity, R.id.hotwire_page_pool_main))

            assertNull(shadowOf(webView).getJavascriptInterface(PagePoolInterface.NAME))
        } finally {
            unmockkStatic(WebViewFeature::class)
        }
    }
}
