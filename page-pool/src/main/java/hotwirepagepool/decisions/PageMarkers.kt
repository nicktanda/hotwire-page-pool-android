package hotwirepagepool.decisions

/**
 * Decides what the pool should do with what each page says about itself, as
 * page-pool.js reports it: whether the site has the pool switched on, whose
 * session the page shows, and whether it may be kept once the user leaves it.
 */
internal class PageMarkers {
    enum class Outcome {
        /** Nothing for the pool to do. */
        NONE,

        /** The page on screen, or the one loading, says the site has the pool switched off. */
        SWITCH_OFF,

        /** A hidden page disagrees with the rest, so that page alone is dropped. */
        LET_GO,

        /** The page on screen, or the one loading, shows a different user's session. */
        SESSION_CHANGED
    }

    /** Whether the site has the pool switched on. Pages read it from their own thread through what the pool publishes. */
    var enabled = false
        private set

    private var sessionOwner: String? = null

    var switchedOffSinceOn = false
        private set

    private val notKept = mutableSetOf<Int>()

    /**
     * A page has loaded and reported its markers. [decides] is true for the
     * page on screen or the one loading: only those can switch the pool off or
     * change the session. A hidden page can load after the user has already
     * signed out or switched account, since every page shares one cookie jar,
     * so when a hidden page disagrees, only that page is dropped.
     */
    fun onPageLoaded(hostId: Int, owner: String, keep: Boolean, enabled: Boolean, decides: Boolean): Outcome {
        if (!enabled || faultedThisRun) {
            return when {
                !this.enabled -> Outcome.NONE
                decides -> Outcome.SWITCH_OFF
                else -> Outcome.LET_GO
            }
        }
        this.enabled = true
        switchedOffSinceOn = false
        if (keep) notKept -= hostId else notKept += hostId

        val previous = sessionOwner
        return when {
            previous == null || previous == owner -> {
                sessionOwner = owner
                Outcome.NONE
            }
            decides -> {
                sessionOwner = owner
                Outcome.SESSION_CHANGED
            }
            else -> Outcome.LET_GO
        }
    }

    /**
     * False for a page marked page-pool=skip, which is dropped once the user
     * leaves it. A skip page holding typing the user hasn't sent is kept anyway,
     * so a half-filled form is still there when they come back.
     */
    fun isKept(hostId: Int): Boolean = hostId !in notKept

    fun forget(hostId: Int) {
        notKept -= hostId
    }

    fun forgetSession() {
        sessionOwner = null
    }

    fun switchOff() {
        if (enabled) switchedOffSinceOn = true
        enabled = false
        sessionOwner = null
    }

    fun switchOffForThisRun() {
        faultedThisRun = true
        switchOff()
    }

    companion object {
        /** Set after a fault for the whole process, as the activity and the pool with it are recreated on a theme, font size or language change. */
        @Volatile internal var faultedThisRun = false
    }
}
