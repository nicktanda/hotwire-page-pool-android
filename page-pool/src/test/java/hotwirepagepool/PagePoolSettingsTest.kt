package hotwirepagepool

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The trusted origin and what the site says about itself. Runs under Robolectric because addresses are parsed with android.net.Uri. */
@RunWith(RobolectricTestRunner::class)
class PagePoolSettingsTest {
    @After
    fun tearDown() = PagePoolSettings.reset()

    @Test
    fun `nothing is the app's until an origin is trusted`() {
        assertFalse(PagePoolSettings.isAppUrl("https://app.example.com/app/home"))
        assertEquals(emptySet(), PagePoolSettings.originRules)
    }

    @Test
    fun `only addresses on the start location's scheme, host and port are the app's`() {
        PagePoolSettings.trustOriginOf("https://app.example.com/app/home?locale=en")

        assertTrue(PagePoolSettings.isAppUrl("https://app.example.com/anywhere"))
        assertTrue(PagePoolSettings.isAppUrl("https://APP.example.com/app/inbox"), "hosts are compared ignoring case")
        assertFalse(PagePoolSettings.isAppUrl("http://app.example.com/app/inbox"), "another scheme")
        assertFalse(PagePoolSettings.isAppUrl("https://app.example.com:8443/app/inbox"), "another port")
        assertFalse(PagePoolSettings.isAppUrl("https://other.example.com/app/inbox"), "another host")
        assertFalse(PagePoolSettings.isAppUrl("https://app.example.com.evil.com/app/inbox"), "only looks like the app's host")
        assertFalse(PagePoolSettings.isAppUrl("https://app.example.com@evil.com/app/inbox"), "the app's host as user info")
        assertEquals(setOf("https://app.example.com"), PagePoolSettings.originRules)
    }

    @Test
    fun `a start location with a port trusts only that port`() {
        PagePoolSettings.trustOriginOf("http://10.0.2.2:3000/app/home")

        assertTrue(PagePoolSettings.isAppUrl("http://10.0.2.2:3000/app/inbox"))
        assertFalse(PagePoolSettings.isAppUrl("http://10.0.2.2/app/inbox"))
        assertFalse(PagePoolSettings.isAppUrl("http://10.0.2.2:3001/app/inbox"))
        assertEquals(setOf("http://10.0.2.2:3000"), PagePoolSettings.originRules)
    }

    @Test
    fun `the site's config is read`() {
        TestPagePoolActivity.configureSite()

        assertEquals(
            PagePoolSettings.Site(
                scope = "/app/",
                sparePath = "/app/page_pool/spare",
                signInPaths = listOf("/login/auth_from_access_token/", "/login/auth_from_dynamic_magic_link/"),
                ignoredQueryParams = setOf("locale", "time_format")
            ),
            PagePoolSettings.site
        )
    }

    @Test
    fun `a config that isn't JSON keeps what the site said before`() {
        TestPagePoolActivity.configureSite()
        val before = PagePoolSettings.site

        PagePoolSettings.read("not json")
        PagePoolSettings.read("")
        PagePoolSettings.read("[1, 2]")

        assertEquals(before, PagePoolSettings.site)
    }

    @Test
    fun `missing or malformed parts of the config fall back to nothing`() {
        PagePoolSettings.read("""{"sparePath": "page_pool/spare", "signInPaths": "not a list", "ignoredQueryParams": ["", "locale"]}""")

        assertEquals("", PagePoolSettings.site.scope)
        assertNull(PagePoolSettings.site.sparePath, "a spare path has to start at the root")
        assertEquals(emptyList(), PagePoolSettings.site.signInPaths)
        assertEquals(setOf("locale"), PagePoolSettings.site.ignoredQueryParams)
    }

    @Test
    fun `the spare is on the trusted origin at the site's spare path`() {
        TestPagePoolActivity.configureSite()

        assertEquals("https://app.example.com/app/page_pool/spare", PagePoolSettings.spareUrl())
    }

    @Test
    fun `there is no spare until the site sends a spare path and an origin is trusted`() {
        PagePoolSettings.trustOriginOf(TestPagePoolActivity.START_LOCATION)
        assertNull(PagePoolSettings.spareUrl(), "no spare path yet")

        PagePoolSettings.reset()
        PagePoolSettings.read(TestPagePoolActivity.CONFIG)
        assertNull(PagePoolSettings.spareUrl(), "no origin yet")
    }

    @Test
    fun `only paths under the site's scope are in scope, and nothing is until the site sends one`() {
        assertFalse(PagePoolSettings.isInScope("/app/inbox"))

        TestPagePoolActivity.configureSite()

        assertTrue(PagePoolSettings.isInScope("/app/inbox"))
        assertFalse(PagePoolSettings.isInScope("/admin/dashboard"))
        assertFalse(PagePoolSettings.isInScope("/application"))
        assertFalse(PagePoolSettings.isInScope("//evil.example.com/app/inbox"))
    }

    @Test
    fun `reset forgets the origin and the site`() {
        TestPagePoolActivity.configureSite()

        PagePoolSettings.reset()

        assertNull(PagePoolSettings.origin)
        assertEquals(PagePoolSettings.Site(), PagePoolSettings.site)
    }
}
