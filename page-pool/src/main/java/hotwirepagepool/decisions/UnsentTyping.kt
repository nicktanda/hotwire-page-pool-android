package hotwirepagepool.decisions

/**
 * The pages holding something the user has typed but not sent in any text
 * field, as page-pool.js reports it. The pool reuses and drops these pages
 * last, so what was typed usually survives. It isn't a guarantee: when the
 * pool can't open another page and every page out of sight holds typing, one
 * of them is reused, which loses its typing just as tapping a link did before
 * the pool.
 */
internal class UnsentTyping {
    private val hosts = mutableSetOf<Int>()

    fun set(hostId: Int, typing: Boolean) {
        if (typing) hosts += hostId else hosts -= hostId
    }

    fun has(hostId: Int): Boolean = hostId in hosts

    fun forget(hostId: Int) {
        hosts -= hostId
    }
}
