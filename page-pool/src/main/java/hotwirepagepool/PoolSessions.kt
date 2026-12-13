package hotwirepagepool

/** Every page shows one user's session, so when the user signs out or switches account, the old session's pages go. */
internal class PoolSessions(
    private val pages: PoolPages,
    private val resets: PoolResets,
    private val show: (Int) -> Unit
) {
    private val state get() = pages.state

    /** Every other page shows the old session, so they are dropped and main starts again out of sight. */
    fun onSessionChanged(from: String? = null) {
        if (!takesSessionChangeFrom(from)) return
        pages.markers.forgetSession()
        dropOtherSessions(from)
    }

    /** Only the page on screen may change the session, or the page loading behind, which then comes forward. */
    fun takesSessionChangeFrom(from: String?): Boolean {
        val caller = from?.let(pages::hostIdFor) ?: return true
        if (state.isOutOfSight(caller)) return false
        if (caller == state.loadingHostId) show(caller)
        return true
    }

    fun dropOtherSessions(from: String?) {
        PagePoolEvents.record("session changed", "from" to from)
        resets.letGo(PoolResets.Keeping.PAGE_ON_SCREEN, restartMainAt = pages.host.initialUrl())
    }
}
