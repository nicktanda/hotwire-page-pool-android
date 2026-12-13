package hotwirepagepool

/** Every number the page pool runs by. The ones page-pool.js uses are listed too, and PagePoolRulesTest checks the script matches. */
object PagePoolRules {
    /** How long a page loading behind is waited on before it comes forward anyway. */
    const val LOAD_TIMEOUT_MS = 10_000L

    /** How much longer a page loading into a reused WebView waits, while it still shows its old page, before it's loaded again from scratch. */
    const val STALLED_LOAD_GIVE_UP_MS = 20_000L

    /** How long a tap on a page that has just left the screen, because a page loading behind came forward, still counts. */
    const val LATE_TAP_WINDOW_MS = 1_000L

    /** How long after a page comes forward the pool waits before loading anything out of sight. */
    const val QUIET_AFTER_MS = 1_000L

    /** How long a WebView starting out of sight is waited on before it's let go. */
    const val OUT_OF_SIGHT_GIVE_UP_MS = 10_000L

    /** How long work out of sight waits for the page on screen to finish loading before starting anyway. */
    const val SETTLE_WAIT_LIMIT_MS = 10_000L

    /** How long after a page starts refreshing itself a failure counts as the refresh's, rather than a new visit's. */
    const val REFRESH_FAILURE_WINDOW_MS = 20_000L

    /** How long a page coming forward waits for its WebView to say it has drawn before coming forward anyway. */
    const val FRAME_FALLBACK_MS = 500L

    /** How many times a tab may fail to load ahead in a session before it waits for the person to visit it. */
    const val PRELOAD_TRIES = 3

    /** The page pool version the app tells the site in its user agent, as "page-pool: 2"; the site only switches the pool on for this or later. */
    const val CONTRACT_VERSION = 2
    const val USER_AGENT_TOKEN = "page-pool: $CONTRACT_VERSION"

    /** How long the app has to be away before the page on screen checks whether it is out of date when it comes back. */
    const val RETURN_CHECK_AFTER_MS = 5 * 60_000L

    /** How long after the app comes back the page on screen's check waits, so a notification or link the app came back for is seen first. */
    const val RETURN_CHECK_DELAY_MS = 1_000L

    /** How many entries back can go through. */
    const val MAX_STACK = 50

    // --- Timings page-pool.js keeps, checked against the script ---

    /** A kept page marked to refresh in place does so when it comes back after this long away. */
    const val PAGE_REFRESH_IN_PLACE_AFTER_MS = 15_000L

    /** Any other kept page reloads when it comes back after this long away. */
    const val PAGE_RELOAD_AFTER_MS = 30_000L

    /** A tab loaded ahead, seen for the first time, refreshes once its frames have loaded, or after this long at most. */
    const val PAGE_FIRST_SHOW_REFRESH_WAIT_MS = 10_000L

    /** How long a page loaded ahead, first seen, gives its lazy frames to start loading before checking whether it has finished. */
    const val PAGE_LAZY_FRAMES_START_MS = 250L

    /** How long after each load, or frame answered, the page checks whether it has finished loading, as Turbo marks frames just after. */
    const val PAGE_SETTLE_CHECK_AFTER_MS = 50L

    /** How long a page that missed live updates out of sight waits for the app to say it's shown before checking itself. */
    const val PAGE_MISSED_UPDATES_CHECK_AFTER_MS = 1_500L

    /** How long a page visiting out of sight goes without its view transitions at most, should the visit never finish loading. */
    const val VIEW_TRANSITIONS_BACK_AFTER_MS = 10_000L
}
