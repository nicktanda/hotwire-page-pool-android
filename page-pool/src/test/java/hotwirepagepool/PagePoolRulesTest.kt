package hotwirepagepool

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/** Keeps page-pool.js in step with PagePoolRules. */
class PagePoolRulesTest {
    private val pageScript = File("src/main/assets/hotwire-page-pool/page-pool.js")

    @Test
    fun `page-pool js uses the timings PagePoolRules lists`() {
        val script = pageScript.readText()
        mapOf(
            "REFRESH_IN_PLACE_AFTER_MS" to PagePoolRules.PAGE_REFRESH_IN_PLACE_AFTER_MS,
            "RELOAD_AFTER_MS" to PagePoolRules.PAGE_RELOAD_AFTER_MS,
            "FIRST_SHOW_REFRESH_WAIT_MS" to PagePoolRules.PAGE_FIRST_SHOW_REFRESH_WAIT_MS,
            "LAZY_FRAMES_START_MS" to PagePoolRules.PAGE_LAZY_FRAMES_START_MS,
            "SETTLE_CHECK_AFTER_MS" to PagePoolRules.PAGE_SETTLE_CHECK_AFTER_MS,
            "MISSED_UPDATES_CHECK_AFTER_MS" to PagePoolRules.PAGE_MISSED_UPDATES_CHECK_AFTER_MS,
            "VIEW_TRANSITIONS_BACK_AFTER_MS" to PagePoolRules.VIEW_TRANSITIONS_BACK_AFTER_MS
        ).forEach { (name, expected) ->
            val written = Regex("""var $name = ([0-9 *]+);""").find(script)?.groupValues?.get(1)
            assertTrue(written != null, "page-pool.js no longer has $name")
            val value = written.split('*').map { it.trim().toLong() }.reduce(Long::times)
            assertEquals(expected, value, "page-pool.js's $name should be what PagePoolRules says")
        }
    }
}
