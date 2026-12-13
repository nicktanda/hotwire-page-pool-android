package hotwirepagepool.decisions

import hotwirepagepool.PagePoolRules

/**
 * The pool's own back stack. It never holds the same page twice in a row, so
 * back always leaves the page on screen.
 */
internal class BackStack {
    private val entries = mutableListOf<StackEntry>()

    val size: Int get() = entries.size

    val top: StackEntry? get() = entries.lastOrNull()

    val belowTop: StackEntry? get() = entries.getOrNull(entries.lastIndex - 1)

    fun toList(): List<StackEntry> = entries.toList()

    fun snapshot(): List<StackEntry> = entries.map { it.copy() }

    fun isNotEmpty(): Boolean = entries.isNotEmpty()

    fun anyBelowTop(hostId: Int, isThere: (String) -> Boolean): Boolean = entries.dropLast(1).any { it.hostId == hostId && isThere(it.url) }

    fun push(entry: StackEntry) {
        val top = entries.lastOrNull()
        if (top != null && samePage(top.url, entry.url)) entries[entries.lastIndex] = entry else entries.add(entry)
        while (entries.size > PagePoolRules.MAX_STACK) entries.removeAt(0)
    }

    fun replaceTop(entry: StackEntry) {
        entries[entries.lastIndex] = entry
        dropRepeatBelowTop()
    }

    /** Repeats aren't dropped here, because a page still loading behind may yet move on. */
    fun updateTop(entry: StackEntry) {
        entries[entries.lastIndex] = entry
    }

    fun pop(): StackEntry {
        entries.removeAt(entries.lastIndex)
        return entries.last()
    }

    fun dropRepeatBelowTop() {
        if (entries.size > 1 && samePage(entries[entries.lastIndex - 1].url, entries.last().url)) entries.removeAt(entries.lastIndex - 1)
    }

    fun replaceWith(saved: List<StackEntry>) {
        entries.clear()
        entries.addAll(saved.takeLast(PagePoolRules.MAX_STACK))
    }

    fun keepTopOnly() {
        val top = entries.lastOrNull()
        entries.clear()
        top?.let(entries::add)
    }

    fun clear() = entries.clear()

    fun add(entry: StackEntry) {
        entries.add(entry)
    }
}
