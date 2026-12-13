package hotwirepagepool.decisions

import hotwirepagepool.TestPagePoolActivity
import hotwirepagepool.PagePoolSettings
import hotwirepagepool.PagePoolRules
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Runs under Robolectric because pages are compared with android.net.Uri. */
@RunWith(RobolectricTestRunner::class)
class PagePreloadsTest {
    @Before
    fun configureSite() = TestPagePoolActivity.configureSite()

    @After
    fun forgetSite() = PagePoolSettings.reset()

    private val overview = "https://app.example.com/app/overview"
    private val roster = "https://app.example.com/app/schedules/me"

    @Test
    fun `the next page to load is the first listed that isn't live already`() {
        val preloads = PagePreloads().apply { set(listOf(overview, roster)) }

        assertEquals(roster, preloads.next { it == overview })
    }

    @Test
    fun `each page is loaded once a session, even once it has gone again`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }

        preloads.loading(roster)

        assertNull(preloads.next { false })
    }

    @Test
    fun `a new list replaces the old one`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }

        preloads.set(listOf(overview))

        assertEquals(overview, preloads.next { false })
    }

    @Test
    fun `a new session starts with no list, and every page worth loading again`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }
        preloads.loading(roster)

        preloads.forgetSession()

        assertNull(preloads.next { false })
        preloads.set(listOf(roster))
        assertEquals(roster, preloads.next { false })
    }

    @Test
    fun `pages load in the order the site lists them`() {
        val preloads = PagePreloads().apply { set(listOf(roster, overview)) }

        assertEquals(roster, preloads.next { false })
        preloads.loading(roster)
        assertEquals(overview, preloads.next { false })
    }

    @Test
    fun `a page that failed waits for the person to move on, then may load again`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }
        preloads.loading(roster)

        preloads.failed(roster)
        assertNull(preloads.next { false }, "not straight away")

        preloads.tryFailedAgain()
        assertEquals(roster, preloads.next { false })
    }

    @Test
    fun `moving on with nothing failed doesn't load a page again`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }
        preloads.loading(roster)

        preloads.tryFailedAgain()

        assertNull(preloads.next { false })
    }

    @Test
    fun `a page that has failed as often as it may isn't loaded ahead again that session`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }
        repeat(PagePoolRules.PRELOAD_TRIES - 1) {
            preloads.loading(roster)
            preloads.failed(roster)
            preloads.tryFailedAgain()
            assertEquals(roster, preloads.next { false }, "try ${it + 2} may load")
        }

        preloads.loading(roster)
        preloads.failed(roster)
        preloads.tryFailedAgain()

        assertNull(preloads.next { false })
    }

    @Test
    fun `a page that went through no fault of its own may load again straight away, and doesn't count as a failure`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }
        repeat(PagePoolRules.PRELOAD_TRIES + 1) {
            preloads.loading(roster)
            preloads.loadAgain(roster)
        }

        assertEquals(roster, preloads.next { false })
    }

    @Test
    fun `starting over, as when the site switches the pool off, forgets the list but stays stopped after a renderer loss`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }
        preloads.stopForTheSession()

        preloads.startOver()
        preloads.set(listOf(roster))

        assertNull(preloads.next { false })
        preloads.forgetSession()
        preloads.set(listOf(roster))
        assertEquals(roster, preloads.next { false }, "a new session loads ahead again")
    }

    @Test
    fun `a new session forgets failures`() {
        val preloads = PagePreloads().apply { set(listOf(roster)) }
        repeat(PagePoolRules.PRELOAD_TRIES) {
            preloads.loading(roster)
            preloads.failed(roster)
            preloads.tryFailedAgain()
        }

        preloads.forgetSession()
        preloads.set(listOf(roster))

        assertEquals(roster, preloads.next { false })
    }
}
