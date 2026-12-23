package io.github.mangi.eta.core

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CleartextNetworkPolicyTest {
    @Test
    fun `allows loopback and private LAN hosts`() {
        for (host in listOf(
            "localhost",
            "127.0.0.1",
            "10.0.0.5",
            "172.16.4.2",
            "192.168.1.10",
            "::1",
            "fc00::1",
            "fd12:3456::1",
            "printer.local",
            "nas.localhost",
        )) {
            assertTrue(host, CleartextNetworkPolicy.isLocalOrPrivateHost(host))
        }
    }

    @Test
    fun `rejects public hosts`() {
        for (host in listOf("api.openai.com", "example.com", "8.8.8.8", "1.1.1.1")) {
            assertFalse(host, CleartextNetworkPolicy.isLocalOrPrivateHost(host))
        }
    }

    @Test
    fun `interceptor blocks cleartext to public hosts and permits HTTPS`() {
        val publicHttp = chainFor("http://api.openai.com/v1")
        assertThrows(IOException::class.java) { CleartextNetworkPolicy.interceptor.intercept(publicHttp) }

        val publicHttps = chainFor("https://api.openai.com/v1")
        CleartextNetworkPolicy.interceptor.intercept(publicHttps)

        val localHttp = chainFor("http://127.0.0.1:11434/api/tags")
        CleartextNetworkPolicy.interceptor.intercept(localHttp)
    }

    private fun chainFor(url: String): Interceptor.Chain = object : Interceptor.Chain {
        override fun request(): Request = Request.Builder().url(url).build()
        override fun proceed(request: Request): Response = throw AssertionError("Unexpected proceed for $url")
        override fun connection(): Connection? = null
        override fun connectTimeoutMillis(): Int = 0
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun readTimeoutMillis(): Int = 0
        override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun writeTimeoutMillis(): Int = 0
        override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun call(): Call = throw UnsupportedOperationException()
    }
}
