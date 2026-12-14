package hotwirepagepool.decisions

import hotwirepagepool.PagePoolSettings
import hotwirepagepool.TestPagePoolActivity
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The rules for when two addresses are the same page. Runs under Robolectric because addresses are parsed with android.net.Uri. */
@RunWith(RobolectricTestRunner::class)
class PageUrlsTest {
    private val calendar = "https://app.example.com/app/schedules/me"

    @Before
    fun setUp() = TestPagePoolActivity.configureSite()

    @After
    fun tearDown() = PagePoolSettings.reset()

    @Test
    fun `an address with a trailing slash is the same page`() {
        assertTrue(samePage(calendar, "$calendar/"))
    }

    @Test
    fun `the same query in another order is the same page`() {
        assertTrue(samePage("$calendar?week=2&team=5", "$calendar?team=5&week=2"))
    }

    @Test
    fun `the language and time format the app adds do not make a different page`() {
        assertTrue(samePage(calendar, "$calendar?locale=en&time_format=24"))
    }

    @Test
    fun `another query, path or site is a different page`() {
        assertFalse(samePage("$calendar?week=2", "$calendar?week=3"))
        assertFalse(samePage(calendar, "https://app.example.com/app/inbox"))
        assertFalse(samePage(calendar, "https://other.example.com/app/schedules/me"))
    }

    @Test
    fun `a missing address is never the same page`() {
        assertFalse(samePage(null, calendar))
        assertFalse(samePage(null, null))
    }

    @Test
    fun `only the trusted origin is the app's`() {
        assertTrue(isAppUrl(calendar))
        assertFalse(isAppUrl("https://other.example.com/app/overview"), "another origin")
        assertFalse(isAppUrl("https://app.example.com:8443/app/overview"), "another port")
        assertFalse(isAppUrl("http://app.example.com/app/overview"), "not over the trusted scheme")
        assertFalse(isAppUrl("https://example.com/app/overview"))
        assertFalse(isAppUrl("https://app.example.com.example.com/app/overview"), "only looks like the app's site")
    }

    @Test
    fun `the addresses that sign the user in are known`() {
        assertTrue(isSignInAddress("https://app.example.com/login/auth_from_access_token/secret-token"))
        assertTrue(isSignInAddress("https://app.example.com/login/auth_from_dynamic_magic_link/magic-token"))
        assertFalse(isSignInAddress(calendar))
        assertFalse(isSignInAddress("https://app.example.com/app/login"), "the page that asks for an email carries no token")
    }
}
