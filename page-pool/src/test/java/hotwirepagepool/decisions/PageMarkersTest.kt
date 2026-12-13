package hotwirepagepool.decisions

import hotwirepagepool.decisions.PageMarkers.Outcome
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** What a page's markers mean, decided on their own, without any pages or views. */
class PageMarkersTest {
    private val onScreen = 1
    private val hidden = 2

    private fun PageMarkers.loaded(
        hostId: Int,
        owner: String = "owner-a",
        keep: Boolean = true,
        enabled: Boolean = true,
        decides: Boolean = hostId == onScreen
    ) = onPageLoaded(hostId, owner, keep, enabled, decides)

    private fun switchedOn() = PageMarkers().apply { loaded(onScreen) }

    @Test
    fun `the pool stays off until a page says the site has it on`() {
        val markers = PageMarkers()

        assertEquals(Outcome.NONE, markers.loaded(onScreen, enabled = false))
        assertFalse(markers.enabled)
    }

    @Test
    fun `the first page to load says whose session it is, without changing anything`() {
        val markers = PageMarkers()

        assertEquals(Outcome.NONE, markers.loaded(onScreen))
        assertTrue(markers.enabled)
    }

    @Test
    fun `the same session loading another page changes nothing`() {
        assertEquals(Outcome.NONE, switchedOn().loaded(hidden))
    }

    @Test
    fun `the page on screen showing someone else's session changes the session`() {
        val markers = switchedOn()

        assertEquals(Outcome.SESSION_CHANGED, markers.loaded(onScreen, owner = "owner-b"))
        assertEquals(Outcome.NONE, markers.loaded(hidden, owner = "owner-b"), "the new session is now the one pages are measured against")
    }

    @Test
    fun `a hidden page showing someone else's session only goes itself`() {
        val markers = switchedOn()

        assertEquals(Outcome.LET_GO, markers.loaded(hidden, owner = "owner-b"))
        assertEquals(Outcome.NONE, markers.loaded(onScreen), "the session is still the one the page on screen showed")
    }

    @Test
    fun `the page on screen without the switch marker switches the pool off`() {
        val markers = switchedOn()

        assertEquals(Outcome.SWITCH_OFF, markers.loaded(onScreen, enabled = false))
        markers.switchOff()
        assertFalse(markers.enabled)
    }

    @Test
    fun `a hidden page without the switch marker only goes itself, leaving the pool on`() {
        val markers = switchedOn()

        assertEquals(Outcome.LET_GO, markers.loaded(hidden, enabled = false))
        assertTrue(markers.enabled)
    }

    @Test
    fun `a page asking not to be kept is kept again once a page that may be loads in its place`() {
        val markers = switchedOn()

        markers.loaded(hidden, keep = false)
        assertFalse(markers.isKept(hidden))
        markers.loaded(hidden, keep = true)
        assertTrue(markers.isKept(hidden))
    }

    @Test
    fun `a page that went no longer counts as not to be kept`() {
        val markers = switchedOn()
        markers.loaded(hidden, keep = false)

        markers.forget(hidden)

        assertTrue(markers.isKept(hidden))
    }

    @Test
    fun `after the session is forgotten, the next page to load sets it again`() {
        val markers = switchedOn()

        markers.forgetSession()

        assertEquals(Outcome.NONE, markers.loaded(onScreen, owner = "owner-b"))
    }
}
