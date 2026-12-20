package com.aura.agent

import com.aura.agent.net.CloudClient
import com.aura.agent.net.PhoneTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * A sandbox that cannot reach websites: its browser's proxy sends them through the phone, which opens the connection and carries
 * the bytes. Runs the real sandbox server; only "can this machine reach it" is answered with no.
 */
@org.junit.runner.RunWith(androidx.test.ext.junit.runners.AndroidJUnit4::class)
@org.robolectric.annotation.Config(sdk = [34])
class PhoneTunnelTest {
    @Test fun only_public_addresses_are_opened_from_the_phone() {
        for (a in listOf("127.0.0.1", "10.0.0.5", "192.168.1.1", "172.20.0.1", "169.254.1.1", "100.64.3.4", "0.0.0.0", "::1", "fd00::1", "fe80::1"))
            assertFalse(a, PhoneTunnel.public(InetAddress.getByName(a)))
        for (a in listOf("8.8.8.8", "93.184.215.14", "2606:4700::1111")) assertTrue(a, PhoneTunnel.public(InetAddress.getByName(a)))
        assertEquals(setOf(80, 443, 8080, 8443), PhoneTunnel.PORTS)
    }

    private fun get(proxy: Int, url: String): String = Socket("127.0.0.1", proxy).use { s ->
        s.soTimeout = 60_000
        s.getOutputStream().write("GET $url HTTP/1.1\r\nHost: ${url.substringAfter("//").substringBefore('/')}\r\nConnection: close\r\n\r\n".toByteArray())
        s.getInputStream().readBytes().decodeToString()
    }

    @Test fun a_site_the_sandbox_cannot_reach_comes_through_the_phone() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("tunnel").toFile()
        val site = MockWebServer()
        site.enqueue(MockResponse().setBody("striped page " + "x".repeat(200_000)).setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_END))
        site.start()
        File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
        val script = File(javaClass.classLoader!!.getResource("tunnel_server.py")!!.toURI())
        val pb = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).redirectErrorStream(true)
        pb.environment()["HOME"] = dir.absolutePath; pb.environment().remove("AURA_USER")
        val p = pb.start()
        try {
            val ports = Json.parseToJsonElement(p.inputStream.bufferedReader().readLine()).jsonObject
            val api = ports["api"]!!.jsonPrimitive.int; val proxy = ports["proxy"]!!.jsonPrimitive.int
            val c = CloudClient("http://127.0.0.1:$api", "")
            runBlocking {
                // the phone, allowed (for this test only) to open this machine's own site
                val t = PhoneTunnel(c, ports = setOf(site.port), allow = { true }, idleMs = 1500)
                val job = launch(Dispatchers.IO) { t.run() }
                val page = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { get(proxy, "http://127.0.0.1:${site.port}/tiger") }.getOrElse { "failed: $it; phone: ${t.lastError}" } }
                assertTrue(page.take(200), page.startsWith("HTTP/1.1 200") && page.contains("striped page") && page.length > 200_000)
                assertEquals("/tiger", site.takeRequest(5, TimeUnit.SECONDS)!!.path)
                assertTrue("the bytes went through the phone", t.carried.get() > 200_000)
                job.join()   // it ends on its own once nothing more is needed
                // a phone with the real rules never opens an address in its own network: the browser gets the reason
                val strict = PhoneTunnel(c, ports = setOf(site.port), idleMs = 1500)
                val job2 = launch(Dispatchers.IO) { strict.run() }
                val refused = kotlinx.coroutines.withContext(Dispatchers.IO) { get(proxy, "http://127.0.0.1:${site.port}/inside") }
                assertTrue(refused, refused.startsWith("HTTP/1.1 502") && refused.contains("is not a public site"))
                assertEquals(1, site.requestCount)
                job2.join()
            }
        } finally {
            p.destroy(); site.shutdown(); dir.deleteRecursively()
        }
    }
}
