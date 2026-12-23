package io.github.mangi.eta.core

import java.io.IOException
import java.net.InetAddress
import java.util.Locale
import okhttp3.Interceptor

/**
 * Enforces HTTPS for all outbound API/model/OAuth/download traffic except loopback
 * and private LAN addresses. Android's Network Security Config cannot express
 * RFC1918 CIDR ranges, so the allowance is enforced here for the shared OkHttp
 * client while [network_security_config.xml] documents the platform-level exception.
 */
internal object CleartextNetworkPolicy {
    val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.url.scheme.equals("http", ignoreCase = true) &&
            !isLocalOrPrivateHost(request.url.host)
        ) {
            throw IOException(
                "Cleartext HTTP is only permitted for loopback and private LAN hosts: ${request.url.host}",
            )
        }
        chain.proceed(request)
    }

    fun isLocalOrPrivateHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty()) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        val literal = host.removePrefix("[").removeSuffix("]")
        // IPv6 unique local addresses (fc00::/7) are the IPv6 equivalent of RFC1918.
        if (literal.contains(':') && (literal.startsWith("fc") || literal.startsWith("fd"))) return true
        val address = runCatching { InetAddress.getByName(literal) }.getOrNull() ?: return false
        return address.isLoopbackAddress ||
            address.isSiteLocalAddress ||
            address.isLinkLocalAddress ||
            address.isAnyLocalAddress
    }
}
