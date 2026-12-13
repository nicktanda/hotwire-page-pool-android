package hotwirepagepool

import hotwirepagepool.containers.PageContainers
import hotwirepagepool.containers.PageHosts
import hotwirepagepool.decisions.PageMarkers
import hotwirepagepool.decisions.PagePoolMemory
import hotwirepagepool.decisions.PagePoolState
import hotwirepagepool.decisions.PagePreloads
import hotwirepagepool.decisions.UnsentTyping
import hotwirepagepool.loading.RefreshesInPlace
import dev.hotwire.navigation.activities.HotwireActivity

/**
 * The pages the pool holds and what is known about each, shared by every part of the pool. Parts are wired together
 * in PagePool, and [published] holds what a page's JavaScript interface may read from its own thread.
 */
internal class PoolPages(
    val activity: HotwireActivity,
    val host: PagePoolHost,
    val hosts: PageHosts
) {
    val markers = PageMarkers()

    val preloads = PagePreloads()
    val refreshes = RefreshesInPlace()
    val unsent = UnsentTyping()
    val startedWork = StartedWork(activity.lifecycle)
    val containers = PageContainers(activity, hosts) { startedWork.isStarted }
    val memory = PagePoolMemory(activity)

    /** Tests switch parts off; the app runs with all of them on. */
    var options = PagePoolOptions()
        set(value) {
            field = value
            state.growsThroughSpare = value.keepsSpare
        }

    /** Tests replace this, as their WebViews never start. */
    var webViewReady: (Int) -> Boolean = { hosts.isReady(it) }

    val state = PagePoolState(hosts.mainHostId, hosts.slotHostIds).apply {
        capacity = memory.capacity(hosts.allHostIds.size)
        growsThroughSpare = options.keepsSpare
        // The pages the site lists, such as the bottom bar's tabs, go last when a page has to make way.
        keptLonger = { hostId -> pageIn(hostId)?.let { preloads.lists(it, today()) } ?: false }
        onUnseenReused = preloads::loadAgain
        isStarted = { webViewReady(it) }
    }

    private val forgetters = mutableListOf<(Int) -> Unit>()

    fun onForget(forget: (Int) -> Unit) {
        forgetters += forget
    }

    private val restarters = mutableListOf<(Int) -> Unit>()

    fun onLoadingFromScratch(restart: (Int) -> Unit) {
        restarters += restart
    }

    /** The page that left the screen for a page loading behind, and when, since its late taps still count for a moment. */
    var replacedByLoad: Pair<String, Long>? = null

    /** Main is on screen from the start, before anything has been published. */
    @Volatile var published = Published(current = hosts.navigatorName(hosts.mainHostId))
        private set

    data class Published(
        val switchedOn: Boolean = false,
        val current: String? = null,
        val loading: String? = null,
        val canGoBack: Boolean = false,
        val replacedByLoad: Pair<String, Long>? = null
    ) {
        val hasPendingLoad: Boolean get() = loading != null

        fun isInUse(navigatorName: String): Boolean = navigatorName == current || navigatorName == loading
    }

    fun navigatorName(hostId: Int): String = hosts.navigatorName(hostId)

    fun hostIdFor(navigatorName: String): Int? = hosts.hostIdFor(navigatorName)

    fun forgetPage(hostId: Int) {
        forgetters.forEach { it(hostId) }
        markers.forget(hostId)
        refreshOver(hostId)
        unsent.forget(hostId)
    }

    fun removePage(hostId: Int) {
        forgetPage(hostId)
        if (!hosts.close(hostId)) return
        containers.destroy(hostId)
        host.onPageDropped(navigatorName(hostId))
    }

    fun drop(hostId: Int) {
        if (hostId == state.loadingHostId) return
        PagePoolEvents.record("dropped", "page" to navigatorName(hostId))
        state.drop(hostId)
        removePage(hostId)
    }

    fun discard(hostId: Int) {
        PagePoolEvents.record("let go", "page" to navigatorName(hostId), "url" to state.urlOf(hostId))
        if (hostId == state.mainHostId) state.forgetAddressOf(hostId) else drop(hostId)
    }

    /** The spare is the first to go when memory runs low, since it holds nothing the user has seen. */
    fun dropSpare() {
        val hostId = state.dropWarm() ?: return
        PagePoolEvents.record("spare let go", "page" to navigatorName(hostId))
        removePage(hostId)
    }

    /** Pages out of sight showing the old look go, the spare too, and their tabs load ahead again. Any holding typing stay. */
    fun dropOldLook() {
        val toGo = sheddable()
        PagePoolEvents.record("look changed", "dropping" to toGo.size)
        dropSpare()
        toGo.forEach { hostId ->
            state.pageIn(hostId)?.let { it.openedFor ?: it.url }?.let(preloads::loadAgain)
            drop(hostId)
        }
    }

    fun freeMemory(why: String, toGo: List<Int>) {
        PagePoolEvents.record(why, "dropping" to toGo.size)
        dropSpare()
        toGo.forEach(::drop)
    }

    /**
     * The page starts with nothing typed, though its script only says so once it has loaded, and nothing starts out of sight
     * until it finishes loading.
     */
    fun loadingFromScratch(hostId: Int) {
        unsent.forget(hostId)
        restarters.forEach { it(hostId) }
        refreshOver(hostId)
    }

    /** A failure from now on isn't the refresh's to hide. */
    fun refreshOver(hostId: Int) {
        refreshes.end(hostId)
    }

    fun letGoUnlessTyping(hostId: Int) {
        if (unsent.has(hostId)) {
            PagePoolEvents.record("kept, holds typing", "page" to navigatorName(hostId))
        } else {
            discard(hostId)
        }
    }

    fun startStack() {
        val hostId = state.currentHostId
        val url = hosts.webViewFor(hostId)?.url ?: hosts.configurationFor(hostId)?.startLocation ?: return
        state.startStackWith(hostId, url)
    }

    /** Main, the page on screen and pages holding typing never go to free memory. */
    fun sheddable(): List<Int> = state.droppable().filterNot(unsent::has)

    fun showContainers() {
        containers.show(state.currentHostId, state.loadingHostId)
    }

    fun putOnScreen(hostId: Int) {
        containers.capLifecycles(hostId)
        containers.show(hostId, state.loadingHostId)
        hosts.configurationFor(hostId)?.let(activity.delegate::setCurrentNavigator)
    }

    fun syncBack() {
        publish()
        host.onBackChanged(state.canGoBack)
    }

    /** Reports a fault when the pool's records disagree, so a broken rule shows up in everyday use and in every test. */
    fun checkRecords() {
        val broken = brokenRecords() ?: return
        PagePoolEvents.fault("the pool's records disagree: $broken", null)
    }

    private fun brokenRecords(): String? {
        val current = state.currentHostId
        return when {
            !state.isLive(current) -> "the page on screen isn't one the pool holds"
            state.loadingHostId == current -> "the page on screen is also loading behind itself"
            state.warmHostId != null && state.warmHostId == current -> "the spare is on screen"
            state.warmHostId != null && state.warmHostId == state.loadingHostId -> "the spare is also loading a page"
            state.loadingHostId == null && state.stackEntries.isNotEmpty() && state.stackEntries.last().hostId != current ->
                "back's record doesn't end at the page on screen"
            else -> null
        }
    }

    fun publish() {
        published = Published(
            switchedOn = markers.enabled,
            current = navigatorName(state.currentHostId),
            loading = state.loadingHostId?.let(::navigatorName),
            canGoBack = state.canGoBack,
            replacedByLoad = replacedByLoad
        )
    }
}
