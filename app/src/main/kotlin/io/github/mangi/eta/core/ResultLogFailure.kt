package io.github.mangi.eta.core

/**
 * Terminal handler for best-effort [Result] calls whose failure must not be
 * silently discarded. Keeps failures visible in logcat (or stderr on the JVM)
 * without allowing cleanup/logging errors to escape.
 */
internal fun <T> Result<T>.logFailure(tag: String, action: String) {
    onFailure { cause ->
        val message = "$tag: $action failed (${cause.javaClass.simpleName}: ${cause.message})"
        try {
            android.util.Log.w(tag, message, cause)
        } catch (_: RuntimeException) {
            // Plain JVM unit tests do not stub android.util.Log.
            System.err.println(message)
        }
    }
}
