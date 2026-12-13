package hotwirepagepool

/** Tests of other things switch parts of the pool off to test one thing at a time; the app always runs with every part on. */
data class PagePoolOptions(
    val waitsForSettledPage: Boolean = true,
    val keepsSpare: Boolean = true
)
