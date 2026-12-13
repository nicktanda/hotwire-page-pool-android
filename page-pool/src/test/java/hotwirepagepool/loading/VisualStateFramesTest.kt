package hotwirepagepool.loading

import android.webkit.WebView
import hotwirepagepool.PagePoolRules
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A page coming forward waits for its WebView to say it has drawn, but not for long, and comes forward once. */
@RunWith(RobolectricTestRunner::class)
class VisualStateFramesTest {
    private val drawn = slot<WebView.VisualStateCallback>()
    private val fallback = slot<Runnable>()
    private val webView = mockk<WebView> {
        every { postVisualStateCallback(any(), capture(drawn)) } returns Unit
        every { postDelayed(capture(fallback), any()) } returns true
    }
    private var ready = 0

    @Test
    fun `the page is ready once its WebView says it has drawn, and only once`() {
        VisualStateFrames.whenReady(webView) { ready++ }
        assertEquals(0, ready, "not before it has drawn")

        drawn.captured.onComplete(0)
        fallback.captured.run()

        assertEquals(1, ready)
    }

    @Test
    fun `a WebView that never says it has drawn is ready after the wait anyway, and only once`() {
        VisualStateFrames.whenReady(webView) { ready++ }

        fallback.captured.run()
        drawn.captured.onComplete(0)

        assertEquals(1, ready)
        verify { webView.postDelayed(any(), PagePoolRules.FRAME_FALLBACK_MS) }
    }
}
