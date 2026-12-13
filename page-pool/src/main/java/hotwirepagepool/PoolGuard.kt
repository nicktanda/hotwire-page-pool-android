package hotwirepagepool

/**
 * Runs each way into the pool, so a bug in the pool switches it off through [onFault] rather than crash the app.
 * Work started inside a guarded call is part of that call, so only the outermost one handles what goes wrong.
 */
internal class PoolGuard(
    private val onFault: (Exception) -> Unit,
    private val afterEach: () -> Unit
) {
    private var depth = 0

    fun <T> run(otherwise: T, work: () -> T): T {
        depth++
        try {
            return work()
        } catch (fault: Exception) {
            if (depth > 1) throw fault
            onFault(fault)
            return otherwise
        } finally {
            depth--
            if (depth == 0) afterEach()
        }
    }

    fun run(work: () -> Unit) = run(Unit, work)

    fun runnable(work: () -> Unit) = Runnable { run(work) }
}
