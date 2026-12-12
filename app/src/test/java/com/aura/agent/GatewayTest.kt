package com.aura.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.CloudTasks
import com.aura.agent.data.*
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
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** A stand-in for the user's Cloud Agent Gateway. */
class FakeGateway {
    val server = MockWebServer()
    val seen = CopyOnWriteArrayList<RecordedRequest>()
    val bodies = CopyOnWriteArrayList<JsonObject>()
    @Volatile var status = "queued"; @Volatile var result: String? = null; @Volatile var error: String? = null; @Volatile var gone = false; @Volatile var postCode = 200
    val url get() = server.url("/").toString().trimEnd('/')
    fun start(): FakeGateway {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val j = { b: String -> MockResponse().setHeader("Content-Type", "application/json").setBody(b) }
                if (request.method == "POST" && request.path == "/api/tasks") {
                    bodies += Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    return if (postCode != 200) j("""{"ok":false,"error":"bad provider"}""").setResponseCode(postCode) else j("""{"ok":true,"taskId":"task_1","status":"queued"}""")
                }
                if (request.method == "GET" && request.path == "/api/tasks/task_1") {
                    if (gone) return j("""{"ok":false,"error":"not found"}""").setResponseCode(404)
                    val t = buildJsonObject { put("id", "task_1"); put("status", status); put("result", result?.let { JsonPrimitive(it) } ?: JsonNull); put("error", error?.let { JsonPrimitive(it) } ?: JsonNull) }
                    return j(buildJsonObject { put("ok", true); put("task", t) }.toString())
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start(); return this
    }
}

class GatewayClientTest {
    @Test fun only_https_or_this_phone_is_accepted() {
        assertEquals("https://gw.example.com", Gateway.normalize(" https://gw.example.com/ "))
        assertEquals("http://127.0.0.1:8080", Gateway.normalize("http://127.0.0.1:8080"))
        assertNull(Gateway.normalize("http://gw.example.com"))
        assertNull(Gateway.normalize("ftp://x")); assertNull(Gateway.normalize("not a url"))
        assertNull(Gateway.problem("")); assertNotNull(Gateway.problem("http://gw.example.com"))
    }

    @Test fun the_task_body_has_the_agreed_shape() = runBlocking {
        val g = FakeGateway().start()
        val p = Provider("p", "P", "https://api.example.com/v1", "FAKE-KEY", headers = mapOf("X-Org" to "o1"), models = listOf("m"))
        val body = Gateway.body(listOf("system" to "be brief", "user" to "hi"), p, "m", "https://s.example.com/search", "https://b.example.com/sse")
        assertEquals("task_1", Gateway.submit(g.url, body))
        val sent = g.bodies.single()
        assertEquals("user", sent["messages"]!!.jsonArray[1].jsonObject["role"]!!.jsonPrimitive.content)
        val pr = sent["provider"]!!.jsonObject
        assertEquals("https://api.example.com/v1", pr["baseUrl"]!!.jsonPrimitive.content); assertEquals("FAKE-KEY", pr["apiKey"]!!.jsonPrimitive.content)
        assertEquals("m", pr["model"]!!.jsonPrimitive.content); assertEquals("o1", pr["headers"]!!.jsonObject["X-Org"]!!.jsonPrimitive.content)
        assertEquals("https://s.example.com/search", sent["searchUrl"]!!.jsonPrimitive.content); assertEquals("https://b.example.com/sse", sent["mcpUrl"]!!.jsonPrimitive.content)
        val bare = Gateway.body(listOf("user" to "x"), p, "m", "", "")
        assertFalse(bare.containsKey("searchUrl")); assertFalse(bare.containsKey("mcpUrl"))
        g.server.shutdown()
    }

    @Test fun results_and_problems_are_told_apart() = runBlocking {
        val g = FakeGateway().start()
        g.status = "completed"; g.result = "the answer"
        val t = Gateway.fetch(g.url, "task_1"); assertTrue(t.done && !t.failed); assertEquals("the answer", t.result)
        g.gone = true
        val gone = runCatching { Gateway.fetch(g.url, "task_1") }.exceptionOrNull() as GatewayException
        assertFalse("a deleted task is final, not a network problem", gone.network)
        g.postCode = 400
        val refused = runCatching { Gateway.submit(g.url, Gateway.body(listOf("user" to "x"), Provider("p", "P", "https://a", "k"), "m", "", "")) }.exceptionOrNull() as GatewayException
        assertFalse(refused.network); assertEquals("bad provider", refused.message)
        g.server.shutdown()
        val down = runCatching { Gateway.fetch(g.url, "task_1") }.exceptionOrNull() as GatewayException
        assertTrue("no connection is a network problem", down.network)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CloudTasksTest {
    private val m = Mock().start()
    private val app = Env.setup(m)
    private val dao get() = app.db.dao()
    private var wakes = 0
    init { app.cloud.online = { true }; app.cloud.schedule = { wakes++ } }   // Robolectric has no network: say so explicitly
    @After fun after() { app.extras.setGatewayUrl(""); app.cloud.online = { true } }

    private fun chat(text: String = "what is Kotlin"): String {
        val id = Ids.id()
        runBlocking { dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now())); dao.upsertMessage(MessageEntity(Ids.id(), id, "user", text, Ids.now())) }
        return id
    }
    private fun row(id: String) = runBlocking { app.cloud.pending(id) }
    private fun msgs(id: String) = runBlocking { dao.messagesOnce(id) }

    @Test fun offline_the_message_waits_for_the_hotspot_and_nothing_is_sent() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        app.cloud.online = { false }; app.cloud.schedule = { wakes++ }
        val id = chat()
        runBlocking { app.cloud.submit(id) }
        assertEquals(CloudTasks.WAITING, row(id)!!.content)
        assertEquals("one WorkManager wake-up is scheduled", 1, wakes)
        assertTrue("no request went out", g.seen.isEmpty())
        assertTrue("no error message in the chat", msgs(id).none { it.isError })
        g.server.shutdown()
    }

    @Test fun back_online_it_is_sent_then_the_answer_is_fetched_and_the_task_row_goes() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        app.cloud.online = { false }; app.cloud.schedule = { wakes++ }
        val id = chat("explain coroutines")
        runBlocking { app.cloud.submit(id) }
        app.cloud.online = { true }
        assertFalse(runBlocking { app.cloud.poll(id) })                      // sends it
        assertEquals(CloudTasks.PROCESSING, row(id)!!.content); assertEquals("task_1", row(id)!!.toolCallId)
        val sent = g.bodies.single()
        assertEquals("explain coroutines", sent["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("k", sent["provider"]!!.jsonObject["apiKey"]!!.jsonPrimitive.content)
        assertTrue("the status row never stores the key", msgs(id).none { it.content.contains("\"k\"") })
        g.status = "running"
        assertFalse(runBlocking { app.cloud.poll(id) })                      // still working
        g.status = "completed"; g.result = "Coroutines are light threads."
        assertTrue(runBlocking { app.cloud.poll(id) })
        assertNull(row(id))
        val a = msgs(id).last(); assertEquals("assistant", a.role); assertEquals("Coroutines are light threads.", a.content); assertFalse(a.isError)
        // the title is made in the background: give it a moment on a busy machine
        val until = System.currentTimeMillis() + 10_000
        while (runBlocking { dao.chat(id) }?.titled != true && System.currentTimeMillis() < until) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(50) }
        assertEquals("a chat title is set", true, runBlocking { dao.chat(id) }!!.titled)
        g.server.shutdown()
    }

    @Test fun a_lost_connection_says_processing_in_cloud_not_an_error() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url); app.cloud.schedule = { wakes++ }
        val id = chat()
        runBlocking { app.cloud.submit(id) }
        assertEquals("task_1", row(id)!!.toolCallId)
        g.server.shutdown()                                                  // the hotspot drops
        assertFalse(runBlocking { app.cloud.poll(id) })
        assertEquals(CloudTasks.PROCESSING, row(id)!!.content)
        assertTrue(msgs(id).none { it.isError })
        app.cloud.online = { false }
        assertFalse(runBlocking { app.cloud.poll(id) })                      // offline: no request at all, still no error
        assertTrue(msgs(id).none { it.isError })
    }

    @Test fun a_failed_task_and_a_vanished_task_end_as_errors_in_the_chat() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        val id = chat(); runBlocking { app.cloud.submit(id) }
        g.status = "failed"; g.error = "provider said 401"
        assertTrue(runBlocking { app.cloud.poll(id) })
        assertTrue(msgs(id).last().let { it.isError && it.content.contains("provider said 401") })
        val id2 = chat(); runBlocking { app.cloud.submit(id2) }
        g.gone = true
        // a task the gateway lost is sent again, twice; the third loss is an error
        assertFalse(runBlocking { app.cloud.poll(id2) }); assertFalse(runBlocking { app.cloud.poll(id2) })
        assertTrue(runBlocking { app.cloud.poll(id2) })
        assertTrue(msgs(id2).last().isError && msgs(id2).last().content.contains("lost this task"))
        g.server.shutdown()
    }

    @Test fun a_task_lost_by_a_restarting_gateway_is_sent_again_and_the_answer_arrives() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        app.cloud.online = { true }; app.cloud.schedule = { wakes++ }
        val id = chat("hello"); runBlocking { app.cloud.submit(id) }
        g.gone = true
        assertFalse(runBlocking { app.cloud.poll(id) })
        assertEquals("the same request went out again", 2, g.bodies.size)
        g.gone = false; g.status = "completed"; g.result = "Hi there"
        assertTrue(runBlocking { app.cloud.poll(id) })
        assertEquals("Hi there", msgs(id).last { it.role == "assistant" }.content)
        assertTrue(msgs(id).none { it.isError })
        g.server.shutdown()
    }

    @Test fun two_polls_at_once_deliver_the_answer_only_once() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        app.cloud.online = { true }; app.cloud.schedule = { wakes++ }
        val id = chat("hello"); runBlocking { app.cloud.submit(id) }
        g.status = "completed"; g.result = "Only once"
        val ts = (1..4).map { Thread { runBlocking { app.cloud.poll(id) } }.also { it.start() } }
        ts.forEach { it.join() }
        assertEquals(1, msgs(id).count { it.role == "assistant" })
        assertTrue(msgs(id).none { it.isError })
        g.server.shutdown()
    }

    @Test fun a_refused_task_is_an_error_but_server_trouble_just_waits() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url); app.cloud.schedule = { wakes++ }
        g.postCode = 400
        val id = chat(); runBlocking { app.cloud.submit(id) }
        assertNull(row(id)); assertTrue(msgs(id).last().isError)
        g.postCode = 503
        val id2 = chat(); runBlocking { app.cloud.submit(id2) }
        assertEquals(CloudTasks.WAITING, row(id2)!!.content); assertTrue(msgs(id2).none { it.isError })
        g.server.shutdown()
    }

    @Test fun resumeAll_brings_home_answers_and_stopping_removes_the_wait() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        val id = chat(); runBlocking { app.cloud.submit(id) }
        g.status = "completed"; g.result = "done while you were away"
        assertFalse(runBlocking { app.cloud.resumeAll() })
        assertEquals("done while you were away", msgs(id).last().content)
        val id2 = chat(); runBlocking { app.cloud.submit(id2) }; assertNotNull(row(id2))
        runBlocking { app.cloud.cancel(id2) }; assertNull(row(id2))
        g.server.shutdown()
    }

    @Test fun resumeAll_keeps_asking_to_be_woken_while_a_long_task_is_still_running() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        val id = chat(); runBlocking { app.cloud.submit(id) }
        g.status = "running"
        assertTrue("a task still processing in the cloud must keep WorkManager retrying, not give up after one check", runBlocking { app.cloud.resumeAll() })
        assertEquals(CloudTasks.PROCESSING, row(id)!!.content)
        g.status = "completed"; g.result = "finally done"
        assertFalse(runBlocking { app.cloud.resumeAll() })
        assertEquals("finally done", msgs(id).last().content)
        g.server.shutdown()
    }

    @Test fun the_search_and_browser_addresses_come_from_the_settings_fields_only() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        app.extras.setSearch("", ""); app.extras.setCloudMcpUrl("")
        runBlocking { app.cloud.submit(chat()) }
        assertFalse("empty fields send nothing", g.bodies[0].containsKey("searchUrl") || g.bodies[0].containsKey("mcpUrl"))
        app.extras.setSearch("https://s.test.example/search", ""); app.extras.setCloudMcpUrl("https://b.test.example/sse")
        runBlocking { app.cloud.submit(chat()) }
        assertEquals("https://s.test.example/search", g.bodies[1]["searchUrl"]!!.jsonPrimitive.content)
        assertEquals("https://b.test.example/sse", g.bodies[1]["mcpUrl"]!!.jsonPrimitive.content)
        app.extras.setSearch("", ""); app.extras.setCloudMcpUrl("")
        g.server.shutdown()
    }

    @Test fun the_gateway_is_told_how_much_to_think_and_think_tags_in_the_answer_become_the_thought() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        app.store.setThinkMode(com.aura.agent.agent.ThinkMode.ULTRA)
        app.cloud.online = { true }; app.cloud.schedule = { wakes++ }
        val id = chat("solve it")
        runBlocking { app.cloud.submit(id) }
        val sys = g.bodies.single()["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(sys, sys.contains("Thinking: ultra") && sys.contains("<think>"))
        g.status = "completed"; g.result = "<think>step 1, step 2</think>The answer is 4."
        assertTrue(runBlocking { app.cloud.poll(id) })
        val a = msgs(id).last()
        assertEquals("The answer is 4.", a.content); assertEquals("step 1, step 2", a.thinking)
        app.store.setThinkMode(com.aura.agent.agent.ThinkMode.HIGH)
        g.server.shutdown()
    }

    @Test fun a_tool_call_from_the_model_is_run_by_the_app_and_the_next_round_is_sent() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url); app.extras.setCloudMcpUrl("")
        app.cloud.online = { true }; app.cloud.schedule = { wakes++ }
        val id = chat("look at this repo")
        runBlocking { app.cloud.submit(id) }
        val sys = g.bodies.single()["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(sys, sys.contains("web_search") && sys.contains("browse_page"))
        g.status = "completed"
        g.result = "{\"tool\": \"browse_page\", \"url\": \"http://localhost/x\"}\n{\"tool\": \"web_search\", \"query\": \"\"}"
        assertFalse("a new round is started, not an answer", runBlocking { app.cloud.poll(id) })
        assertTrue("the second request carries the tool result", g.bodies.size == 2 && g.bodies[1].toString().contains("Tool result"))
        assertTrue("the model sees its own call", g.bodies[1].toString().contains("browse_page"))
        assertTrue("no JSON shown in the chat", msgs(id).none { it.role == "assistant" })
        g.result = "Here is what the page says."
        assertTrue(runBlocking { app.cloud.poll(id) })
        val a = msgs(id).last { it.role == "assistant" }
        assertEquals("Here is what the page says.", a.content)
        g.server.shutdown()
    }

    @Test fun a_cloud_answer_that_stops_half_way_is_continued() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url)
        app.cloud.online = { true }; app.cloud.schedule = { wakes++ }
        val id = chat("do the job")
        runBlocking { app.cloud.submit(id) }
        g.status = "completed"; g.result = "Let me open the page now:"
        assertFalse(runBlocking { app.cloud.poll(id) })
        assertEquals(2, g.bodies.size)
        assertTrue(g.bodies[1].toString().contains("auto-continue"))
        assertTrue("no half sentence in the chat", msgs(id).none { it.role == "assistant" })
        g.result = "All done: here is the result."
        assertTrue(runBlocking { app.cloud.poll(id) })
        assertEquals("All done: here is the result.", msgs(id).last { it.role == "assistant" }.content)
        g.server.shutdown()
    }

    @Test fun an_answer_that_only_contains_braces_is_left_alone_and_endless_tool_rounds_stop() {
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url); app.extras.setCloudMcpUrl("")
        app.cloud.online = { true }; app.cloud.schedule = { wakes++ }
        val id = chat("json please")
        runBlocking { app.cloud.submit(id) }
        g.status = "completed"; g.result = "Here: {\"tool\": \"x\"} is a sample."
        assertTrue(runBlocking { app.cloud.poll(id) })
        assertTrue(msgs(id).last().content.startsWith("Here:"))
        val id2 = chat("keep searching")
        runBlocking { app.cloud.submit(id2) }
        g.result = "{\"tool\": \"browse_page\", \"url\": \"http://localhost/x\"}"
        var rounds = 0
        while (!runBlocking { app.cloud.poll(id2) } && rounds < 12) rounds++
        assertTrue("stops after the limit ($rounds)", rounds in 1..CloudTasks.MAX_ROUNDS + 1)
        assertTrue(msgs(id2).last { it.role == "assistant" }.isError)
        g.server.shutdown()
    }

    @Test fun with_no_gateway_address_the_old_direct_mode_is_used() {
        assertFalse(app.cloud.enabled())
        app.extras.setGatewayUrl("https://gw.example.com"); assertTrue(app.cloud.enabled())
    }
}
