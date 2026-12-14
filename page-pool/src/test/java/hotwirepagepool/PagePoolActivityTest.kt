package hotwirepagepool

import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.hotwire.core.config.Hotwire
import dev.hotwire.navigation.config.defaultFragmentDestination
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What PagePoolActivity sets up before Hotwire makes its first WebView. */
@RunWith(RobolectricTestRunner::class)
class PagePoolActivityTest : PagePoolAppTest() {
    private fun withPagePoolWebView(test: () -> Unit) {
        mockkStatic(WebViewFeature::class, WebViewCompat::class)
        try {
            every { WebViewFeature.isFeatureSupported(any()) } answers { firstArg<String>() == WebViewFeature.DOCUMENT_START_SCRIPT }
            every { WebViewCompat.addDocumentStartJavaScript(any(), any(), any()) } returns mockk(relaxed = true)
            test()
        } finally {
            unmockkStatic(WebViewFeature::class, WebViewCompat::class)
        }
    }

    private fun withUserAgentPrefix(prefix: String?, test: () -> Unit) {
        val before = Hotwire.config.applicationUserAgentPrefix
        Hotwire.config.applicationUserAgentPrefix = prefix
        try {
            test()
        } finally {
            Hotwire.config.applicationUserAgentPrefix = before
        }
    }

    @Test
    fun `a WebView that runs the pool says so in its user agent, after the app's own prefix, once however often the activity starts`() =
        withPagePoolWebView {
            withUserAgentPrefix("my-app |") {
                launched()
                launched()
                restoredFrom(android.os.Bundle())

                assertEquals("my-app | ${PagePoolRules.USER_AGENT_TOKEN}", Hotwire.config.applicationUserAgentPrefix)
                assertEquals("page-pool: ${PagePoolRules.CONTRACT_VERSION}", PagePoolRules.USER_AGENT_TOKEN)
            }
        }

    @Test
    fun `with no prefix of the app's own, the user agent prefix is just the pool's token`() = withPagePoolWebView {
        withUserAgentPrefix(null) {
            launched()

            assertEquals(PagePoolRules.USER_AGENT_TOKEN, Hotwire.config.applicationUserAgentPrefix)
        }
    }

    @Test
    fun `a WebView that can't run the pool's scripts doesn't say it has the pool, so the site leaves it off`() {
        withUserAgentPrefix("my-app |") {
            assertFalse(PagePoolActivity.runsPagePool(), "precondition: Robolectric's WebView can't add scripts as pages start")
            launched()

            assertEquals("my-app |", Hotwire.config.applicationUserAgentPrefix)
        }
    }

    @Test
    fun `a WebView that can't be asked, as while it updates, counts as not running the pool rather than crashing the app`() {
        mockkStatic(WebViewFeature::class)
        try {
            every { WebViewFeature.isFeatureSupported(any()) } throws IllegalStateException("WebView is updating")

            assertFalse(PagePoolActivity.runsPagePool())
        } finally {
            unmockkStatic(WebViewFeature::class)
        }
    }

    @Test
    fun `the activity trusts its start location's origin and pages use the pool's web fragment`() {
        PagePoolSettings.reset()
        PagePoolSettings.read(TestPagePoolActivity.CONFIG)

        launched()

        assertTrue(PagePoolSettings.isAppUrl("https://app.example.com/app/inbox"))
        assertFalse(PagePoolSettings.isAppUrl("https://other.example.com/app/inbox"))
        assertEquals(PagePoolWebFragment::class, Hotwire.defaultFragmentDestination)
    }

    @Test
    fun `a link from outside to another origin goes to main's navigator, never the pool`() {
        val activity = launched().get()
        activity.pagePool.mainReportsIn()
        idle()

        activity.openFromOutside("https://other.example.com/app/inbox")
        idle()

        assertEquals(R.id.hotwire_page_pool_main, activity.pagePool.state.currentHostId)
        assertEquals(null, activity.pagePool.state.loadingHostId)
        assertEquals(null, activity.supportFragmentManager.findFragmentById(R.id.hotwire_page_pool_slot_1))
    }

    @Test
    fun `a link from outside to the app's origin loads behind the page on screen once the pool is on`() {
        val activity = launched().get()
        activity.pagePool.mainReportsIn()
        idle()

        activity.openFromOutside(inbox)
        idle()

        assertEquals(R.id.hotwire_page_pool_slot_1, activity.pagePool.state.loadingHostId)
    }
}
