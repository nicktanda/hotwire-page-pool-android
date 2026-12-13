package hotwirepagepool

import android.webkit.RenderProcessGoneDetail
import hotwirepagepool.R
import dev.hotwire.core.turbo.session.Session
import java.io.File
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The pool leans on parts of Hotwire Native that Hotwire doesn't promise to
 * keep the same. These tests fail when Hotwire changes, until someone has
 * checked the pool with the new version and updated [CHECKED_WITH].
 */
@RunWith(RobolectricTestRunner::class)
class PagePoolHotwireTest : PagePoolAppTest() {
    companion object {
        /** The Hotwire Native the pool was last checked with. */
        private const val CHECKED_WITH = "1.2.5"

        private const val HOW_TO_CHECK = """
The page pool relies on parts of Hotwire Native that aren't promised to stay the same.
Before upgrading Hotwire:
  1. Check the pool with the new version, in these tests and the demo app.
  2. Fix anything that broke.
  3. Then update CHECKED_WITH in PagePoolHotwireTest to match."""
    }

    @Test
    fun `Hotwire is the version the pool was checked with`() {
        val build = File("build.gradle").readText()
        listOf("dev.hotwire:core", "dev.hotwire:navigation-fragments").forEach { library ->
            val version = Regex("""'$library:([^']+)'""").find(build)?.groupValues?.get(1)
            if (version != CHECKED_WITH) fail("$library is $version, but the pool was checked with $CHECKED_WITH.\n$HOW_TO_CHECK")
        }
    }

    @Test
    fun `Hotwire's script still visits with options and a restoration identifier, which the pool's own visits use`() {
        val script = RuntimeEnvironment.getApplication().assets.open("js/turbo.js").bufferedReader().use { it.readText() }

        assertTrue(script.contains("window.turboNative"), HOW_TO_CHECK)
        assertTrue(
            script.contains("visitLocationWithOptionsAndRestorationIdentifier(location, optionsJSON, restorationIdentifier)"),
            HOW_TO_CHECK
        )
    }

    @Test
    fun `Hotwire's script is still Turbo's adapter, with the reload the pool stands in for`() {
        val script = RuntimeEnvironment.getApplication().assets.open("js/turbo.js").bufferedReader().use { it.readText() }

        assertTrue(script.contains("Turbo.registerAdapter(this)"), HOW_TO_CHECK)
        assertTrue(script.contains("pageInvalidated()"), HOW_TO_CHECK)
    }

    @Test
    fun `Hotwire still says when the WebViews' renderer has gone, which the pool rebuilds main after`() {
        assertTrue(
            Session::class.java.methods.any {
                it.name == "isRenderProcessGone" && it.returnType == Boolean::class.javaPrimitiveType
            },
            HOW_TO_CHECK
        )
    }

    /**
     * PagePoolWebFragment.onViewCreated hears the renderer has gone from the session
     * still on the navigator. Hotwire 1.2.5 makes a new session as the page it
     * brings in is created, but doesn't keep it, so the dead one is still there
     * to read. If Hotwire starts keeping the new one, the pool would never hear.
     */
    @Test
    fun `after the renderer has gone, the page Hotwire brings in still finds the dead session on its navigator`() {
        val activity = launched().get()
        val navigator = activity.navigatorAt(R.id.hotwire_page_pool_main)
        val session = navigator.session
        val webView = session.webView

        org.robolectric.Shadows.shadowOf(webView).webViewClient.onRenderProcessGone(
            webView,
            object : RenderProcessGoneDetail() {
                override fun didCrash() = true
                override fun rendererPriorityAtExit() = 0
            }
        )
        idle()

        assertSame(session, navigator.session, HOW_TO_CHECK)
        assertTrue(navigator.session.isRenderProcessGone, HOW_TO_CHECK)
    }
}
