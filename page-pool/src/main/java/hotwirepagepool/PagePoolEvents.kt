package hotwirepagepool

import android.net.Uri
import android.util.Log
import hotwirepagepool.decisions.isSignInAddress

/**
 * Records every decision the pool makes, so a report of a wrong or stale page
 * can be traced. Addresses lose their query and fragment, and a sign-in address is
 * recorded only as "sign-in", since either can carry a token. Fallbacks and faults
 * are logged in every build, and tests fail on any fault.
 */
object PagePoolEvents {
    private const val TAG = "PagePool"

    enum class Kind { FALLBACK, FAULT }

    var sink: (String) -> Unit = { if (PagePoolSettings.debug) Log.i(TAG, it) }

    var problems: (Kind, String, Throwable?) -> Unit = { kind, line, error ->
        when (kind) {
            Kind.FAULT -> Log.e(TAG, line, error)
            Kind.FALLBACK -> Log.w(TAG, line)
        }
    }

    fun record(event: String, vararg details: Pair<String, Any?>) {
        sink(describe(event, details))
    }

    fun fallback(event: String, vararg details: Pair<String, Any?>) {
        val line = describe(event, details)
        sink(line)
        problems(Kind.FALLBACK, line, null)
    }

    fun fault(event: String, error: Throwable?, vararg details: Pair<String, Any?>) {
        val line = describe(event, details)
        sink(line)
        problems(Kind.FAULT, line, error)
    }

    private fun describe(name: String, details: Array<out Pair<String, Any?>>): String {
        val described = details.joinToString(" ") { (key, value) -> "$key=${safe(value)}" }
        return if (described.isEmpty()) name else "$name $described"
    }

    private fun safe(value: Any?): Any? {
        if (value !is String || !(value.startsWith("https://") || value.startsWith("http://"))) return value
        if (isSignInAddress(value)) return "sign-in"
        val uri = Uri.parse(value)
        return "${uri.scheme}://${uri.host}${uri.path.orEmpty()}"
    }
}
