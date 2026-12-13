package hotwirepagepool.loading

import android.webkit.WebView
import hotwirepagepool.PagePoolRules

internal fun interface FrameWaiter {
    fun whenReady(webView: WebView, ready: () -> Unit)
}

/**
 * Waits until a WebView has drawn a frame of its page. Hotwire reports a page
 * rendered once its HTML is in, not once it has painted, so a page brought
 * forward then shows an empty first frame. If the WebView never says, the page
 * comes forward after [PagePoolRules.FRAME_FALLBACK_MS] anyway.
 */
internal object VisualStateFrames : FrameWaiter {
    override fun whenReady(webView: WebView, ready: () -> Unit) {
        var done = false
        val once = {
            if (!done) {
                done = true
                ready()
            }
        }
        webView.postVisualStateCallback(
            0,
            object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) = once()
            }
        )
        webView.postDelayed({ once() }, PagePoolRules.FRAME_FALLBACK_MS)
    }
}
