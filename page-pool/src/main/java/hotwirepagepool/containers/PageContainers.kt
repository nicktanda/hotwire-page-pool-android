package hotwirepagepool.containers

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.Lifecycle
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.navigator.NavigatorHost

/**
 * The fragments that hold the live pages: which are shown, and how far each
 * one's lifecycle may go. Changes can happen after the activity has stopped,
 * so they allow state loss; the pool saves its own state and rebuilds from it.
 */
internal class PageContainers(
    private val activity: HotwireActivity,
    private val hosts: PageHosts,
    private val appStarted: () -> Boolean
) {
    /**
     * Puts a new page's fragment in the container [hostId]. The old fragment is
     * removed in a transaction of its own first: Hotwire only registers a new
     * fragment in a container with none registered, and an old one leaving
     * clears whatever is registered, so swapping both at once would leave the
     * container with no navigator.
     */
    fun replaceHost(hostId: Int, maxLifecycle: Lifecycle.State? = null) {
        val old = webViewIn(hostId)
        removeHost(hostId)
        old?.let(::destroy)
        val host = NavigatorHost()
        commit {
            add(hostId, host)
            maxLifecycle?.let { setMaxLifecycle(host, it) }
        }
    }

    fun removeHost(hostId: Int) {
        hostFragment(hostId)?.let { fragment -> commit { remove(fragment) } }
    }

    /** Removes the page in [hostId] and destroys its WebView, so its memory is freed straight away. */
    fun destroy(hostId: Int) {
        val webView = webViewIn(hostId)
        removeHost(hostId)
        activity.findViewById<View>(hostId)?.isVisible = false
        webView?.let(::destroy)
    }

    /** Hotwire gives the next activity new WebViews, and a hidden page that hasn't drawn would otherwise keep the old activity in memory. */
    fun destroyAllAfterTeardown() {
        val webViews = hosts.allHostIds.mapNotNull(::webViewIn)
        Handler(Looper.getMainLooper()).post { webViews.forEach(::destroy) }
    }

    private fun destroy(webView: WebView) {
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    /**
     * The WebView in [hostId]. Hotwire only registers a fragment once its view
     * exists, so for a fragment removed before then, as after a recreate, its
     * own navigator is asked instead.
     */
    private fun webViewIn(hostId: Int): WebView? = hosts.webViewFor(hostId)
        ?: (hostFragment(hostId) as? NavigatorHost)?.let { host -> runCatching { host.navigator.session.webView }.getOrNull() }

    /** Lets only the page on screen be resumed, so only it answers bottom bar taps, sets the page spacer and handles back. */
    fun capLifecycles(currentHostId: Int) {
        commit {
            hosts.allHostIds.forEach { hostId ->
                val host = hostFragment(hostId) ?: return@forEach
                setMaxLifecycle(host, if (hostId == currentHostId) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
            }
        }
    }

    /** Pages out of sight are paused so they know they're hidden, and while the app is away the page on screen stays paused too. */
    fun resumeOnly(currentHostId: Int) {
        val appOnScreen = appStarted()
        hosts.allHostIds.forEach { hostId ->
            val webView = hosts.webViewFor(hostId) ?: return@forEach
            if (hostId == currentHostId && appOnScreen) webView.onResume() else webView.onPause()
        }
    }

    fun pauseAll() {
        hosts.allHostIds.forEach { hosts.webViewFor(it)?.onPause() }
    }

    private var announcedHostId: Int? = null

    /**
     * Shows the page on screen, with the page loading behind it also visible
     * underneath, because a hidden WebView never reports that it has drawn.
     */
    fun show(currentHostId: Int, loadingHostId: Int?) {
        hosts.allHostIds.forEach { hostId ->
            val container = activity.findViewById<View>(hostId) ?: return@forEach
            // Only the page on screen is a pane, so the page loading behind appearing underneath isn't announced.
            if (hostId != currentHostId) container.accessibilityPaneTitle = null
            container.isVisible = hostId == currentHostId || hostId == loadingHostId
            container.translationZ = if (hostId == currentHostId) 1f else 0f
            // The page loading behind is visible underneath only so it draws; TalkBack reads only the page on screen.
            container.importantForAccessibility = if (hostId == currentHostId) {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        }
        announceIfNew(currentHostId)
    }

    /** TalkBack treats another page coming on screen as a new screen, as VoiceOver does; the app's first page is already announced. */
    private fun announceIfNew(currentHostId: Int) {
        val previous = announcedHostId
        announcedHostId = currentHostId
        if (previous == null || previous == currentHostId) return
        val container = activity.findViewById<View>(currentHostId) ?: return
        val webView = hosts.webViewFor(currentHostId)
        container.accessibilityPaneTitle = webView?.title?.takeIf { it.isNotBlank() } ?: activity.title
        container.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        webView?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    private fun commit(changes: FragmentTransaction.() -> Unit) {
        val manager = activity.supportFragmentManager
        if (manager.isDestroyed) return
        manager.beginTransaction().apply(changes).commitNowAllowingStateLoss()
    }

    private fun hostFragment(hostId: Int) = activity.supportFragmentManager.findFragmentById(hostId)
}
