package com.aura.agent

import com.aura.agent.net.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** A fake MCP server of the older SSE kind: GET opens an event stream naming a POST address, answers come back on the stream. */
class FakeSseMcp(private val ssePath: String = "/sse", private val needAuth: String? = null) {
    private val ss = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    private val hold = CountDownLatch(1)
    @Volatile private var out: java.io.OutputStream? = null
    val seenAuth = CopyOnWriteArrayList<String?>()
    val base get() = "http://127.0.0.1:${ss.localPort}"

    @Synchronized private fun push(o: JsonObject) {
        out?.let { it.write("event: message\ndata: $o\n\n".toByteArray()); it.flush() }
    }

    private fun plain(os: java.io.OutputStream, code: String) { os.write("HTTP/1.1 $code\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); os.flush() }

    private fun handle(sock: java.net.Socket) {
        try {
            val inp = java.io.BufferedInputStream(sock.getInputStream()); val os = sock.getOutputStream()
            fun line(): String { val sb = StringBuilder(); while (true) { val c = inp.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) sb.append(c.toChar()) }; return sb.toString() }
            val first = line().split(" "); val method = first[0]; val path = first[1].substringBefore('?')
            val headers = HashMap<String, String>()
            while (true) { val l = line(); if (l.isEmpty()) break; headers[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
            val body = ByteArray(headers["content-length"]?.toInt() ?: 0).also { var n = 0; while (n < it.size) { val r = inp.read(it, n, it.size - n); if (r < 0) break; n += r } }
            seenAuth += headers["authorization"]
            if (needAuth != null && headers["authorization"] != needAuth) { plain(os, "401 Unauthorized"); sock.close(); return }
            if (method == "GET" && path == ssePath) {
                os.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n".toByteArray())
                os.write("event: endpoint\ndata: /messages?sessionId=s1\n\n".toByteArray()); os.flush()
                out = os
                hold.await(); sock.close()
            } else if (method == "POST" && path == "/messages") {
                val o = Json.parseToJsonElement(String(body)).jsonObject
                plain(os, "202 Accepted"); sock.close()
                val id = o["id"]
                fun reply(r: JsonObject) = push(buildJsonObject { put("jsonrpc", "2.0"); put("id", id ?: JsonNull); put("result", r) })
                when (o["method"]?.jsonPrimitive?.content) {
                    "initialize" -> reply(buildJsonObject { put("protocolVersion", "2024-11-05"); putJsonObject("capabilities") { } })
                    "tools/list" -> reply(buildJsonObject { putJsonArray("tools") { add(buildJsonObject { put("name", "browse_page"); put("description", "Open a page"); putJsonObject("inputSchema") { put("type", "object") } }) } })
                    "tools/call" -> {
                        val url = o["params"]!!.jsonObject["arguments"]!!.jsonObject["url"]!!.jsonPrimitive.content
                        reply(buildJsonObject { putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", "page: $url") }) } })
                    }
                }
            } else { plain(os, "405 Method Not Allowed"); sock.close() }
        } catch (_: Exception) { runCatching { sock.close() } }
    }

    fun start(): FakeSseMcp {
        Thread { while (!ss.isClosed) { val s = runCatching { ss.accept() }.getOrNull() ?: break; Thread { handle(s) }.apply { isDaemon = true }.start() } }.apply { isDaemon = true }.start()
        return this
    }

    fun stop() { hold.countDown(); runCatching { ss.close() } }
}

class SseMcpTest {
    @Test fun an_address_ending_in_sse_connects_lists_and_calls() = runBlocking {
        val f = FakeSseMcp().start()
        val c = McpClient(McpServer("s", "Browser", f.base + "/sse"))
        try {
            val tools = c.connect()
            assertEquals(listOf("browse_page"), tools.map { it.name })
            assertEquals("page: https://example.com", c.call("browse_page", buildJsonObject { put("url", "https://example.com") }))
        } finally { c.close(); f.stop() }
    }

    @Test fun an_address_that_only_speaks_sse_is_found_without_the_sse_suffix() = runBlocking {
        val f = FakeSseMcp(ssePath = "/mcp").start()     // POST /mcp answers 405, GET /mcp is the event stream
        val c = McpClient(McpServer("s", "Browser", f.base + "/mcp"))
        try {
            assertEquals(1, c.connect().size)
            assertEquals("page: https://a.test", c.call("browse_page", buildJsonObject { put("url", "https://a.test") }))
        } finally { c.close(); f.stop() }
    }

    @Test fun the_users_header_goes_on_both_the_stream_and_the_messages() = runBlocking {
        val f = FakeSseMcp(needAuth = "Bearer FAKE-TOKEN").start()
        val ok = McpClient(McpServer("s", "B", f.base + "/sse", mapOf("Authorization" to "Bearer FAKE-TOKEN")))
        try {
            assertEquals(1, ok.connect().size)
            assertTrue(f.seenAuth.size >= 2 && f.seenAuth.all { it == "Bearer FAKE-TOKEN" })
        } finally { ok.close() }
        val bad = runCatching { McpClient(McpServer("s", "B", f.base + "/sse", mapOf("Authorization" to "Bearer nope"))).connect() }.exceptionOrNull()
        f.stop()
        assertTrue(bad?.message, bad is McpException)
    }

    @Test fun an_unknown_address_still_gets_the_clear_message() = runBlocking {
        val s = MockWebServer(); s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(404) }; s.start()
        val e = runCatching { McpClient(McpServer("x", "X", s.url("/whatever").toString())).connect() }.exceptionOrNull()
        s.shutdown()
        assertTrue(e?.message, e is McpException && e.message!!.contains("Streamable HTTP") && e.message!!.contains("/sse"))
    }
}

class CustomSearchTest {
    private val log = CopyOnWriteArrayList<RecordedRequest>()
    private var server: MockWebServer? = null
    private fun serve(h: (RecordedRequest) -> MockResponse): String {
        val s = MockWebServer(); s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { log += request; return h(request) } }
        s.start(); server = s; return s.url("/").toString().trimEnd('/')
    }
    @After fun after() { server?.shutdown(); Web.custom = null; Web.config = WebConfig() }
    private fun json(b: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(b)

    @Test fun the_address_gets_the_query_with_or_without_the_placeholder() {
        assertEquals("https://h.test/search?q=a+b%26c", Web.customUrl("https://h.test/search", "a b&c", 5))
        assertEquals("https://h.test/s?x=1&q=hi", Web.customUrl("https://h.test/s?x=1", "hi", 5))
        assertEquals("https://h.test/find/hi?n=3", Web.customUrl("https://h.test/find/{q}?n={max}", "hi", 3))
    }

    @Test fun usual_json_shapes_are_read() {
        val a = Web.parseCustom("""{"ok":true,"results":[{"title":"T","href":"https://x.test/1","body":"snippet"}]}""")
        assertEquals("T", a[0].title); assertEquals("https://x.test/1", a[0].url); assertEquals("snippet", a[0].snippet)
        val b = Web.parseCustom("""{"web":{"results":[{"name":"N","url":"https://x.test/2","description":"d"}]}}""")
        assertEquals("N", b[0].title)
        val c = Web.parseCustom("""[{"link":"https://x.test/3","content":"c"}]""")
        assertEquals("https://x.test/3", c[0].title)
        val e = runCatching { Web.parseCustom("""{"ok":false,"error":"No results found."}""") }.exceptionOrNull()
        assertEquals("No results found.", e?.message)
        assertTrue(runCatching { Web.parseCustom("<html>no</html>") }.exceptionOrNull() is WebException)
    }

    @Test fun the_users_address_is_asked_first_with_their_header() = runBlocking {
        val base = serve { json("""{"ok":true,"results":[{"title":"Mine","href":"https://mine.test/a","body":"from my service"}]}""") }
        Web.config = WebConfig(allowPrivate = true, backoffMs = 10)
        Web.custom = CustomSearch("$base/search", mapOf("Authorization" to "Bearer FAKE-1"))
        val r = Web.search("kotlin flow", 3)
        assertEquals("Mine", r.results[0].title)
        assertTrue(r.engine, r.engine.startsWith("Your search"))
        assertEquals("Bearer FAKE-1", log.first().getHeader("Authorization"))
        assertEquals("/search?q=kotlin+flow", log.first().path)
    }

    @Test fun a_broken_address_falls_back_to_the_built_in_engines() = runBlocking {
        val base = serve { req ->
            if (req.path!!.startsWith("/search")) MockResponse().setResponseCode(500)
            else if (req.path!!.startsWith("/wiki")) json("""{"query":{"search":[{"title":"Kotlin","snippet":"a <b>language</b>"}]}}""")
            else MockResponse().setResponseCode(503)
        }
        Web.config = WebConfig(ddg = "$base/ddg", lite = "$base/lite", bing = "$base/bing", wiki = "$base/wiki", allowPrivate = true, backoffMs = 10)
        Web.custom = CustomSearch("$base/search")
        val r = Web.search("kotlin", 3)
        assertEquals("Wikipedia", r.engine)
    }
}
