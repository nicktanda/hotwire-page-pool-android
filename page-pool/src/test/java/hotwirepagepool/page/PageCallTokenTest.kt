package hotwirepagepool.page

import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Test

class PageCallTokenTest {
    private val token = PageCallToken("page-token")

    @Test
    fun `only a call carrying the token counts`() {
        assertTrue(token.matches("page-token"))
        assertFalse(token.matches("not-the-token"))
        assertFalse(token.matches(""))
        assertFalse(token.matches(null))
    }

    @Test
    fun `a page script hands the token on only in the top frame`() {
        val start = token.scriptStart()

        assertTrue(start.startsWith("if (window !== window.top) return;"), start)
        assertTrue(start.contains("var token = \"page-token\";"), start)
    }

    @Test
    fun `every WebView gets its own token`() {
        assertNotEquals(PageCallToken().value, PageCallToken().value)
    }
}
