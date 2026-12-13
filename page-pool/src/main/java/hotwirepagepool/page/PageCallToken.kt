package hotwirepagepool.page

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Android exposes JavaScript interfaces to every frame whatever its site, and can't say which frame called. So a call
 * only counts when it carries this secret, which only the app's own sites' top frame is given.
 */
class PageCallToken(val value: String = newValue()) {
    /** Compared in constant time, so timing gives nothing away. */
    fun matches(token: String?): Boolean = token != null && MessageDigest.isEqual(token.toByteArray(), value.toByteArray())

    fun scriptStart(): String = "if (window !== window.top) return; var token = \"$value\";"

    private companion object {
        fun newValue(): String = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
