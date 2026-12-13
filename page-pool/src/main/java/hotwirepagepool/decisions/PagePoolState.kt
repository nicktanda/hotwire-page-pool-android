package hotwirepagepool.decisions

import java.time.LocalDate

/**
 * Decides which page goes in which container, and what back shows; the pool carries it out. Main is never dropped, and a
 * page loading behind joins the back stack only once shown, so the stack only holds pages the user has seen.
 */
class PagePoolState(
    val mainHostId: Int,
    private val slotHostIds: List<Int>
) {
    private val pages = linkedMapOf(mainHostId to LivePage(mainHostId, null, 0L))
    private val stack = BackStack()
    private val load = LoadInProgress()
    private val pending: LoadInProgress.Load? get() = load.current

    /** The spare holds no page, so nothing finds, keeps or goes back to it. */
    var warmHostId: Int? = null
        private set

    var currentHostId: Int = mainHostId
        private set

    /** How many pages, including main, may be alive at once. Set from the device's memory. */
    var capacity: Int = 1 + slotHostIds.size

    /** When set, a tap never waits for a WebView to start from scratch; it reuses a started one instead. */
    var growsThroughSpare = false

    var keptLonger: (Int) -> Boolean = { false }

    /** Told the address a page nobody has seen was opened for when a tap takes its container, so it may load ahead again. */
    var onUnseenReused: (String) -> Unit = {}

    var isStarted: (Int) -> Boolean = { true }

    private val warmReady: Boolean get() = warmHostId?.let(isStarted) ?: false

    var today: () -> LocalDate = { LocalDate.now() }

    val livePages: Collection<LivePage> get() = pages.values

    val canGoBack: Boolean get() = pending != null || stack.size > 1

    val stackEntries: List<StackEntry> get() = stack.toList()

    /** The back stack without a page that is still loading, which is what is worth saving. */
    val settledStackEntries: List<StackEntry> get() = pending?.stackBefore ?: stack.toList()

    val loadingHostId: Int? get() = pending?.hostId

    val loadToken: Int? get() = pending?.token

    val loadingUrl: String? get() = pending?.url

    /** Whether the page loading behind went into a container that held another page, which may still report. */
    val loadReusesContainer: Boolean get() = pending?.previousUrl != null

    /**
     * Whether the page loading behind still shows another page it held before, so it mustn't come forward early. The
     * spare only ever showed an empty page, so a load into it can come forward like one into a new WebView.
     */
    val loadShowsAnotherPage: Boolean get() = pending?.let { it.previousUrl != null && !it.intoSpare } == true

    fun isPreviousPageFailure(hostId: Int, url: String): Boolean = load.isPreviousPageFailure(hostId, url)

    fun isStaleRender(hostId: Int, url: String): Boolean = load.isStaleRender(hostId, url)

    /**
     * A late report from the spare's empty page can arrive after the spare was given to a page loaded ahead, or to a tap
     * that took that page's WebView. No page the person asks for is at the spare's address, so it never counts.
     */
    fun isSpareReport(hostId: Int, url: String): Boolean = hostId != warmHostId && load.isSpare(hostId, url)

    fun onLoadStarted(hostId: Int, token: Int) = load.onStarted(hostId, token)

    fun urlOf(hostId: Int): String? = pages[hostId]?.url

    /** Whether the page in [hostId] is at [url]; see [LivePage.isAt]. */
    fun holds(hostId: Int, url: String): Boolean = pages[hostId]?.isAt(url, today()) ?: false

    /** The container of a page out of sight that is at [url], if there is one. */
    fun hiddenHostAt(url: String): Int? = pages.values.firstOrNull { it.hostId != currentHostId && it.isAt(url, today()) }?.hostId

    /** A visit can arrive before the page on screen has reported where it is, as a deep link does at launch. */
    fun startStackWith(hostId: Int, url: String) {
        if (stack.isNotEmpty()) return
        pages[hostId]?.let { if (it.url == null) it.url = url }
        stack.add(StackEntry(url, hostId))
    }

    /** What to do when the user goes to [url]; see [actionFor]. Null when the page on screen is already there. */
    fun navigate(url: String, canGrow: Boolean, replaceCurrent: Boolean = false, holdsTyping: (Int) -> Boolean = { false }): PoolAction? {
        if (holds(currentHostId, url)) return null

        val stackBefore = stack.snapshot()
        val urlsBefore = urlsByHost()
        val action = actionFor(url, canGrow, replaceCurrent, holdsTyping)
        stack.push(StackEntry(url, action.hostId))
        beginIfLoading(action, stackBefore, urlsBefore)
        return action
    }

    /** Cancels a page still loading behind, else goes to the page before. Null when there is nothing to go back to. */
    fun back(canGrow: Boolean, replaceCurrent: Boolean = false, holdsTyping: (Int) -> Boolean = { false }): PoolAction? {
        cancelPending()?.let { return PoolAction.Cancel(it) }
        if (stack.size <= 1) return null

        val stackBefore = stack.snapshot()
        val urlsBefore = urlsByHost()
        val previous = stack.pop()
        val action = actionFor(previous.url, canGrow, replaceCurrent, holdsTyping)
        previous.hostId = action.hostId
        beginIfLoading(action, stackBefore, urlsBefore)
        return action
    }

    fun warmSpare(url: String): Int? {
        if (warmHostId != null || pending != null || !roomFor(1)) return null
        val free = freeHostId() ?: return null
        warmHostId = free
        // Remembering the empty page lets its late reports be told apart from the page that next loads in this container.
        load.spareIn(free, url)
        return free
    }

    /** Needs room for the next spare too, since every new page comes through one. */
    fun preload(url: String): Int? {
        val warm = warmHostId?.takeIf(isStarted) ?: return null
        if (pending != null || !roomFor(2)) return null
        if (pages.values.any { it.isAt(url, today()) }) return null
        warmHostId = null
        openNew(warm, url)
        return warm
    }

    /** Where back goes next. Null while a page is loading behind, as back then cancels that load instead. */
    val backTo: String? get() = stack.belowTop?.url?.takeIf { pending == null }

    /**
     * The page loading ahead becomes the page loading behind, as if the tap had started it, so back can still cancel it.
     * [goingBack] is for back to that page, which leaves the page on screen rather than add one.
     */
    fun takeOverLoadAhead(hostId: Int, url: String, goingBack: Boolean = false) {
        val stackBefore = stack.snapshot()
        if (goingBack) stack.pop().hostId = hostId else stack.push(StackEntry(url, hostId))
        // Its container only showed the spare's empty page, whose late reports are still told apart, so it comes forward on time.
        load.begin(hostId, url, stackBefore, heldBefore = null, isNew = false, intoSpare = true)
    }

    fun isInUse(hostId: Int): Boolean = hostId == currentHostId || hostId == pending?.hostId

    fun isOutOfSight(hostId: Int): Boolean = !isInUse(hostId)

    fun isUnseen(hostId: Int): Boolean = hostId != mainHostId && isOutOfSight(hostId) && pages[hostId]?.lastShownAt == 0L

    fun holdsNothing(hostId: Int): Boolean = isUnseen(hostId) && pages[hostId]?.url == null

    fun dropWarm(): Int? {
        val warm = warmHostId ?: return null
        warmHostId = null
        load.forget(warm)
        return warm
    }

    /** Puts the back stack back as it was and returns the cancelled load's container. */
    fun cancelPending(): Int? {
        val abandoned = load.end() ?: return null
        stack.replaceWith(abandoned.stackBefore)
        if (pages[abandoned.hostId]?.url == null) load.leftBehindIn(abandoned.hostId, abandoned.url)
        forgetAddressOf(abandoned.hostId)
        return abandoned.hostId
    }

    fun onShown(hostId: Int, now: Long) {
        if (pending?.hostId == hostId) {
            load.end()
            // Where it finally landed may be the page below, as when a link sends the user back where they came from.
            stack.dropRepeatBelowTop()
        }
        currentHostId = hostId
        pages[hostId]?.lastShownAt = now
    }

    /** Once a page has landed, anywhere it goes next means the user moved on, so it no longer answers to the address it was opened for. */
    fun onPageChanged(hostId: Int, url: String) {
        if (isStaleRender(hostId, url) || isSpareReport(hostId, url)) return
        val page = pages[hostId] ?: return
        when {
            // A page not yet seen that stays under its own address, as a tab sends itself on to today, hasn't moved on.
            hostId == pending?.hostId || page.landedOn == null || (isUnseen(hostId) && isUnder(url, page.openedFor)) -> page.landedOn = url
            !samePage(url, page.openedFor) && !samePage(url, page.landedOn) -> {
                page.openedFor = null
                page.landedOn = null
            }
        }
        page.url = url

        val entry = StackEntry(url, hostId)
        val top = stack.top
        // A page loading behind may still move on, so whether it repeats the page below is only settled once it's shown.
        if (hostId == pending?.hostId) {
            if (top?.hostId == hostId) stack.updateTop(entry)
            return
        }
        if (hostId != currentHostId || pending != null) return

        if (top?.hostId == hostId) stack.replaceTop(entry) else stack.push(entry)
    }

    /** The pages that can be dropped to free memory: those out of sight, apart from main, in the order they go. */
    fun droppable(): List<Int> = inOrderToGo(
        pages.values.filter { it.hostId != mainHostId && isOutOfSight(it.hostId) }
    ).map { it.hostId }

    /** A page back can't reach goes before one it can, so going back stays instant, and tabs go last of those back can't reach. */
    private fun inOrderToGo(candidates: Collection<LivePage>): List<LivePage> = candidates
        .sortedBy { it.lastShownAt }
        .sortedBy {
            when {
                backReaches(it.hostId) -> 2
                keptLonger(it.hostId) -> 1
                else -> 0
            }
        }

    /** The back stack holds the address the user asked for, so a page redirected elsewhere, as a tab is to today, still counts. */
    private fun backReaches(hostId: Int): Boolean {
        val page = pages[hostId] ?: return false
        val today = today()
        return stack.anyBelowTop(hostId) { page.isAt(it, today) }
    }

    fun isLive(hostId: Int): Boolean = hostId in pages

    /** Lets the page in [hostId] go. Main and the page on screen are never dropped. */
    fun drop(hostId: Int) {
        if (hostId == mainHostId || hostId == currentHostId) return
        if (hostId == warmHostId) warmHostId = null
        pages.remove(hostId)
        load.forget(hostId)
    }

    /** Every other page shows the old session, so only the page on screen and main stay. Returns the containers to drop. */
    fun onSessionChanged(): List<Int> {
        cancelPending()
        // The spare WebView loaded its empty page under the old session too, so it goes as well.
        val toDrop = pages.keys.filter { it != mainHostId && it != currentHostId } + listOfNotNull(warmHostId)
        toDrop.forEach(::drop)
        if (currentHostId != mainHostId) forgetAddressOf(mainHostId)

        stack.keepTopOnly()
        return toDrop
    }

    fun reset() {
        load.clear()
        warmHostId = null
        pages.keys.filter { it != mainHostId }.forEach(pages::remove)
        pages[mainHostId]?.forgetAddress()
        stack.clear()
        currentHostId = mainHostId
    }

    fun pageIn(hostId: Int): LivePage? = pages[hostId]

    /** Gives a page restored after the app was recreated back the address it was opened for, so its tab still finds it. */
    fun restoreOpening(hostId: Int, openedFor: String?, landedOn: String?, openedOn: LocalDate?) {
        val page = pages[hostId] ?: return
        page.openedFor = openedFor
        page.landedOn = landedOn
        page.openedOn = openedOn
    }

    /** Puts back the pages and back stack saved before the app was recreated, before any page has reported in. */
    fun restore(livePages: List<LivePage>, entries: List<StackEntry>, currentHostId: Int) {
        livePages.forEach { pages[it.hostId] = it }
        warmHostId = null
        stack.replaceWith(entries)
        this.currentHostId = currentHostId
    }

    /** How main is let go. The old address is remembered, as a late report from it must not be taken for the next page. */
    fun forgetAddressOf(hostId: Int) {
        val page = pages[hostId] ?: return
        page.url?.let { load.leftBehindIn(hostId, it) }
        page.forgetAddress()
    }

    private fun urlsByHost(): Map<Int, String?> = pages.mapValues { it.value.url }

    private fun freeHostId(): Int? = slotHostIds.firstOrNull { it !in pages && it != warmHostId }

    private fun roomFor(extra: Int): Boolean = pages.size + extra <= capacity

    private fun openNew(hostId: Int, url: String) {
        pages[hostId] = LivePage(hostId, url, 0L).also { it.openFor(url, today()) }
    }

    /** Only a reused container can report the page it held before. */
    private fun beginIfLoading(action: PoolAction, stackBefore: List<StackEntry>, urlsBefore: Map<Int, String?>) {
        if (action !is PoolAction.Load || action.hostId == currentHostId) return
        load.begin(
            action.hostId,
            action.url,
            stackBefore,
            heldBefore = urlsBefore[action.hostId],
            isNew = action.create,
            intoSpare = action.warm
        )
    }

    private fun actionFor(url: String, canGrow: Boolean, replaceCurrent: Boolean, holdsTyping: (Int) -> Boolean): PoolAction {
        hiddenHostAt(url)?.let { return PoolAction.Show(it) }

        // The spare WebView is already started, so it takes the new page even when memory is short, once it has finished starting.
        warmHostId?.takeIf { warmReady }?.let { warm ->
            warmHostId = null
            openNew(warm, url)
            return PoolAction.Load(warm, url, create = false, warm = true)
        }

        val hidden = inOrderToGo(pages.values.filter { it.hostId != currentHostId })
        val freeHostId = freeHostId()
        // Through the spare, a new WebView only starts from scratch when the page on screen and every hidden page hold typing.
        val startsFromScratch = !growsThroughSpare || (holdsTyping(currentHostId) && hidden.all { holdsTyping(it.hostId) })
        // A spare still starting counts too, so the pool never runs one WebView over its limit.
        if (canGrow && startsFromScratch && freeHostId != null && roomFor(1 + (if (warmHostId == null) 0 else 1))) {
            openNew(freeHostId, url)
            return PoolAction.Load(freeHostId, url, create = true)
        }

        if (replaceCurrent) {
            pages[currentHostId]?.openFor(url, today())
            return PoolAction.Load(currentHostId, url, create = false)
        }

        // Through the spare, the page on screen gives up its WebView before a hidden page holding typing does.
        val reused = hidden.firstOrNull { !holdsTyping(it.hostId) }?.hostId
            ?: currentHostId.takeIf { growsThroughSpare && !holdsTyping(it) }
            ?: hidden.firstOrNull()?.hostId
            ?: currentHostId
        if (isUnseen(reused)) pages[reused]?.openedFor?.let(onUnseenReused)
        pages[reused]?.openFor(url, today())
        return PoolAction.Load(reused, url, create = false)
    }
}

private val PoolAction.hostId: Int
    get() = when (this) {
        is PoolAction.Show -> hostId
        is PoolAction.Load -> hostId
        is PoolAction.Cancel -> hostId
    }
