package io.github.mangi.eta.core

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
    fun `client blocks cleartext to public hosts and permits HTTPS or local HTTP`() {
        val client = OkHttpClient.Builder()
            .addInterceptor(CleartextNetworkPolicy.interceptor)
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()

        val publicHttp = Request.Builder().url("http://api.openai.com/v1").build()
        assertThrows(IOException::class.java) { client.newCall(publicHttp).execute() }

        val publicHttps = Request.Builder().url("https://api.openai.com/v1").build()
        client.newCall(publicHttps).execute().close()

        val localHttp = Request.Builder().url("http://127.0.0.1:11434/api/tags").build()
        client.newCall(localHttp).execute().close()
    }
}
