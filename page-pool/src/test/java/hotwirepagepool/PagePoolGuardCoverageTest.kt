package hotwirepagepool

import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * A bug in the pool only switches the pool off, rather than crash the app, if
 * the code it happens in was reached through the guard. These read PagePool's
 * code, so a new way in that skips the guard fails here, not in someone's hand.
 */
class PagePoolGuardCoverageTest {
    private val pool = File("src/main/java/hotwirepagepool")

    /** PagePool's ways in that don't change the pool, so have nothing to guard: reads, which are safe from any thread. */
    private val unguardedOnPurpose = setOf(
        "configurations",
        "navigatorName",
        "hostIdFor",
        "isCurrent",
        "isInUse",
        "leftScreenForALoad",
        "canGoBackFromAnyThread",
        "hasPendingLoad"
    )

    @Test
    fun `every way into the pool goes through the guard`() {
        assertTrue(pool.isDirectory, "the pool's code is at ${pool.absolutePath}")
        val source = withoutComments(File(pool, "PagePool.kt").readText())
        val ways = Regex("""\n {4}(?:override |internal )?fun (?:<[^>]+> )?(\w+)\(""").findAll(source)
            .map { it.groupValues[1] to it.range.first }.toList()

        val unguarded = ways.mapIndexedNotNull { index, (name, start) ->
            val end = ways.getOrNull(index + 1)?.second ?: source.length
            val body = source.substring(start, end).substringBefore("\n    private ")
            name.takeIf { it !in unguardedOnPurpose && !body.contains("guard.run") }
        }

        assertTrue(ways.size > unguardedOnPurpose.size, "found PagePool's ways in: ${ways.map { it.first }}")
        assertTrue(unguardedOnPurpose.all { name -> ways.any { it.first == name } }, "a way in left unguarded on purpose is gone")
        assertTrue(unguarded.isEmpty(), "PagePool's ways in that skip the guard: $unguarded. Wrap them in guard.run { }.")
    }

    @Test
    fun `a guard only mentioned in a comment doesn't count`() {
        val source = withoutComments(
            """
            |    /** Runs through guard.run, says this, but doesn't. */
            |    fun onThing() {
            |        // guard.run { } would go here
            |        work()
            |    }
            """.trimMargin()
        )

        assertFalse(source.contains("guard.run"))
    }

    /** [source] with its comments taken out, so a way in only described as guarded isn't taken for one. */
    private fun withoutComments(source: String): String = source
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
        .lines().joinToString("\n") { it.substringBefore("// ") }
}
