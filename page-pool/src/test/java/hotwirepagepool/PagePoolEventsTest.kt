package hotwirepagepool

import android.os.Bundle
import hotwirepagepool.decisions.StackEntry
import hotwirepagepool.restore.Opening
import hotwirepagepool.restore.PagePoolSavedState
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the pool records in its decision log. */
@RunWith(RobolectricTestRunner::class)
class PagePoolEventsTest : PagePoolAppTest() {
    @Test
    fun `the pool records what it decides, so a report of a wrong page can be traced`() {
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            val pool = launched().get().pagePool
            pool.navigate(leave)
            idle()
            pool.settle("page-0")
            idle()
            pool.back()
            idle()

            assertTrue(recorded.any { it.startsWith("page loaded page=page-0") }, recorded.toString())
            assertTrue(recorded.any { it.startsWith("kept page shown page=main") }, recorded.toString())
        } finally {
            PagePoolEvents.sink = previous
        }
    }

    @Test
    fun `an address is recorded without its query or fragment, which can carry a token`() {
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            PagePoolEvents.record("page loaded", "url" to "https://app.example.com/app/leave?token=abc#top")
        } finally {
            PagePoolEvents.sink = previous
        }

        assertEquals(listOf("page loaded url=https://app.example.com/app/leave"), recorded)
    }

    @Test
    fun `signing in never puts the user's token in the log`() {
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            val pool = launched().get().pagePool
            pool.signIn(TestPagePoolActivity.signInWithTokenUrl("tok-secret"))
            idle()
        } finally {
            PagePoolEvents.sink = previous
        }

        assertTrue(recorded.any { it.startsWith("main restarted") }, recorded.toString())
        assertTrue(recorded.none { it.contains("tok-secret") }, recorded.toString())
    }

    @Test
    fun `an address that signs in is recorded without its token, wherever it comes up`() {
        val recorded = mutableListOf<String>()
        val previous = PagePoolEvents.sink
        PagePoolEvents.sink = { recorded += it }
        try {
            PagePoolEvents.record("page loaded", "url" to TestPagePoolActivity.signInWithMagicLinkUrl("magic-secret"))
        } finally {
            PagePoolEvents.sink = previous
        }

        assertEquals(listOf("page loaded url=sign-in"), recorded)
    }

    @Test
    fun `an address that signs in is never saved across a recreate`() {
        val signIn = TestPagePoolActivity.signInWithMagicLinkUrl("magic-secret")
        val outState = Bundle()

        PagePoolSavedState(
            currentHostId = 0,
            currentUrl = signIn,
            mainUrl = signIn,
            stack = listOf(StackEntry(signIn, 0)),
            mainRestart = null,
            mainRestartIsSignIn = false,
            currentOpening = Opening(signIn, signIn, null),
            mainOpening = null
        ).writeTo(outState)

        val restored = PagePoolSavedState.readFrom(outState, mainHostId = 0)
        assertNull(restored.currentUrl)
        assertNull(restored.mainUrl)
        assertEquals(emptyList(), restored.stack)
        assertNull(restored.currentOpening?.openedFor)
        assertNull(restored.currentOpening?.landedOn)
    }

    @Test
    fun `fallbacks and faults are logged in every build, a fault with its error, and with no query`() {
        val problems = mutableListOf<Triple<PagePoolEvents.Kind, String, Throwable?>>()
        val previous = PagePoolEvents.problems
        PagePoolEvents.problems = { kind, line, error -> problems += Triple(kind, line, error) }
        try {
            PagePoolEvents.record("page loaded", "page" to "page-0", "url" to "https://app.example.com/app/leave?token=secret")
            PagePoolEvents.fallback("load timed out", "page" to "page-0", "url" to "https://app.example.com/app/leave?token=secret")
            val bug = IllegalStateException("a bug")
            PagePoolEvents.fault("pool switched off after a fault", bug, "current" to "main")

            assertEquals(
                listOf<Triple<PagePoolEvents.Kind, String, Throwable?>>(
                    Triple(PagePoolEvents.Kind.FALLBACK, "load timed out page=page-0 url=https://app.example.com/app/leave", null),
                    Triple(PagePoolEvents.Kind.FAULT, "pool switched off after a fault current=main", bug)
                ),
                problems,
                "a decision isn't one of them, and an address loses its query, since one can carry a token"
            )
        } finally {
            PagePoolEvents.problems = previous
        }
    }
}
