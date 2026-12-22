package io.github.mangi.eta.core

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Reads at most [limit] bytes without relying on InputStream.readNBytes (API 33). */
internal fun InputStream.readAtMostBytes(limit: Int): ByteArray {
    require(limit >= 0) { "limit must be non-negative" }
    val output = ByteArrayOutputStream(minOf(limit, 8 * 1024))
    val buffer = ByteArray(minOf(limit.coerceAtLeast(1), 8 * 1024))
    var remaining = limit
    while (remaining > 0) {
        val count = read(buffer, 0, minOf(buffer.size, remaining))
        when {
            count < 0 -> break
            count == 0 -> {
                val single = read()
                if (single < 0) break
                output.write(single)
                remaining--
            }
            else -> {
                output.write(buffer, 0, count)
                remaining -= count
            }
        }
    }
    return output.toByteArray()
}
