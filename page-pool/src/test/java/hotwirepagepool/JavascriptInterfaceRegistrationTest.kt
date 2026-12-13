package hotwirepagepool

import android.app.Activity
import android.webkit.WebView
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * addJavascriptInterface replaces the Java object, but a page that is already
 * loaded keeps its old JavaScript proxies, because Android only binds these at
 * page load. Registering again under a live page leaves every call from it
 * silently doing nothing.
 */
@RunWith(RobolectricTestRunner::class)
class JavascriptInterfaceRegistrationTest {

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    @Test
    fun `a new webview is claimed once and not again`() {
        val activity = activity()
        val webView = WebView(activity)

        assertTrue(PagePoolWebFragment.claimJavascriptInterface(webView, activity))
        assertFalse(
            PagePoolWebFragment.claimJavascriptInterface(webView, activity),
            "a second fragment on the same webview must not re-register"
        )
    }

    @Test
    fun `a different webview is claimed again`() {
        val activity = activity()
        PagePoolWebFragment.claimJavascriptInterface(WebView(activity), activity)

        assertTrue(PagePoolWebFragment.claimJavascriptInterface(WebView(activity), activity))
    }

    @Test
    fun `a webview claimed before another one is still claimed afterwards`() {
        val activity = activity()
        val first = WebView(activity)
        PagePoolWebFragment.claimJavascriptInterface(first, activity)
        PagePoolWebFragment.claimJavascriptInterface(WebView(activity), activity)

        assertFalse(
            PagePoolWebFragment.claimJavascriptInterface(first, activity),
            "each live page keeps its own claim, so claiming another must not undo it"
        )
    }

    @Test
    fun `a recreated activity is claimed again`() {
        val webView = WebView(activity())
        PagePoolWebFragment.claimJavascriptInterface(webView, activity())

        assertTrue(
            PagePoolWebFragment.claimJavascriptInterface(webView, activity()),
            "the interface captures the activity, so a new one needs it"
        )
    }
}
