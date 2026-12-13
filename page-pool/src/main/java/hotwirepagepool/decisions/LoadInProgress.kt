package hotwirepagepool.decisions

/** The page loading behind. A reused container or a cancelled load can report late, so neither is taken for the new page. */
internal class LoadInProgress {
    /** [replacedUrl] is cleared once this load's visit starts; [previousUrl] keeps it to tell the old page's failure apart. */
    data class Load(
        val hostId: Int,
        val stackBefore: List<StackEntry>,
        val token: Int,
        val url: String,
        val replacedUrl: String?,
        val previousUrl: String? = replacedUrl,
        val intoSpare: Boolean = false
    )

    var current: Load? = null
        private set

    private var lastToken = 0

    private val leftBehind = mutableMapOf<Int, String>()

    /** Each container's spare address, kept until the container goes, as no page the person asks for is ever there. */
    private val spares = mutableMapOf<Int, String>()

    fun begin(hostId: Int, url: String, stackBefore: List<StackEntry>, heldBefore: String?, isNew: Boolean, intoSpare: Boolean = false) {
        val leftThere = leftBehind.remove(hostId)
        val replacedUrl = if (isNew) null else heldBefore ?: leftThere
        current = Load(hostId, stackBefore, ++lastToken, url, replacedUrl, intoSpare = intoSpare)
    }

    fun end(): Load? = current.also { current = null }

    fun leftBehindIn(hostId: Int, url: String) {
        leftBehind[hostId] = url
    }

    fun spareIn(hostId: Int, url: String) {
        spares[hostId] = url
        leftBehindIn(hostId, url)
    }

    fun isSpare(hostId: Int, url: String): Boolean = samePage(spares[hostId], url)

    fun forget(hostId: Int) {
        leftBehind.remove(hostId)
        spares.remove(hostId)
    }

    fun clear() {
        current = null
        leftBehind.clear()
        spares.clear()
    }

    fun isPreviousPageFailure(hostId: Int, url: String): Boolean {
        val load = current?.takeIf { it.hostId == hostId } ?: return false
        return samePage(load.previousUrl, url) && !samePage(load.url, url)
    }

    /** A render of the page the container held before; one where that old page redirected elsewhere can't be caught. */
    fun isStaleRender(hostId: Int, url: String): Boolean {
        val load = current?.takeIf { it.hostId == hostId } ?: return false
        return samePage(load.replacedUrl, url) && !samePage(load.url, url)
    }

    fun onStarted(hostId: Int, token: Int) {
        val load = current?.takeIf { it.hostId == hostId && it.token == token } ?: return
        current = load.copy(replacedUrl = null)
    }
}
