package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import com.aura.agent.net.Gateway
import com.aura.agent.net.GatewayArtifact
import com.aura.agent.net.GatewayTask
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

class GatewayOffloadUnitTest {
    @Test fun a_login_in_the_address_is_taken_out_and_kept_apart() {
        assertEquals("https://gw.example.com", Gateway.normalize("https://tejas:s3cret@gw.example.com/"))
        assertEquals("tejas" to "s3cret", Gateway.login("https://tejas:s3cret@gw.example.com"))
        assertNull(Gateway.login("https://gw.example.com"))
    }

    @Test fun any_spelling_of_the_status_is_understood() {
        assertEquals("completed", GatewayTask("t", "COMPLETED", "x", null).status)
        assertEquals("failed", GatewayTask("t", "Error", null, "boom").status)
        assertEquals("running", GatewayTask("t", "queued", null, null).status)
        assertTrue(GatewayTask("t", "done", "x", null).done)
    }

    @Test fun artifacts_sent_apart_from_the_answer_become_cards_again() {
        val t = GatewayTask("t", "completed", null, null, answer = "Here it is.", artifacts = listOf(GatewayArtifact("App", "code", "kotlin", "fun main() {}")))
        val text = t.chatText()
        assertTrue(text, text.startsWith("Here it is.") && text.contains("<artifact title=\"App\" type=\"code\" language=\"kotlin\">\nfun main() {}\n</artifact>"))
        assertTrue(com.aura.agent.agent.ArtifactParse.has(text))
        // a full result that already carries the tags is kept as it is
        val full = "A\n<artifact title=\"x\" type=\"code\">y</artifact>"
        assertEquals(full, GatewayTask("t", "completed", full, null, answer = "A", artifacts = listOf(GatewayArtifact("x", "code", "", "y"))).chatText())
    }

    @Test fun backup_models_keep_a_free_chat_free_and_skip_the_main_model() {
        val p = Provider("p", "P", "https://openrouter.ai/api/v1", "K", models = listOf("a:free", "b:free", "paid-x", "c:free", "d:free", "e:free"))
        assertEquals(listOf("b:free", "c:free", "d:free"), com.aura.agent.net.Llm.fallbackModels(p, "a:free"))
        assertEquals(listOf("a:free", "b:free", "c:free"), com.aura.agent.net.Llm.fallbackModels(p, "paid-x"))
        val b = Gateway.body(listOf("user" to "hi"), p, "a:free", "", "")
        assertEquals(3, b["provider"]!!.jsonObject["fallbackModels"]!!.jsonArray.size)
        val spec = com.aura.agent.net.Llm.windowSpec(p, "a:free")!!
        assertEquals("b:free", spec["fallbacks"]!!.jsonArray.first().jsonPrimitive.content)
    }

    @Test fun the_body_asks_for_streaming_and_four_automatic_continuations() {
        val p = Provider("p", "P", "https://api.example.com/v1", "FAKE-KEY", models = listOf("m"))
        val b = Gateway.body(listOf("system" to "be Aura", "user" to "hi"), p, "m", "", "")
        assertEquals("be Aura", b["system"]!!.jsonPrimitive.content)
        assertTrue(b["stream"]!!.jsonPrimitive.boolean); assertTrue(b["autoContinue"]!!.jsonPrimitive.boolean)
        assertEquals(4, b["maxContinues"]!!.jsonPrimitive.int)
    }
}

/**
 * The whole path for real: the app hands a chat to the user's own sandbox (exec_server.py) as gateway, the app installs aura_gateway.js
 * there by itself, the gateway runs the agent loop (a tool call, a streamed answer cut by the length limit and continued), and the
 * finished answer comes back with its thinking and artifact; the gateway then forgets the task.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GatewayOffloadTest {
    private fun sse(vararg chunks: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(chunks.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")

    @Test fun the_sandbox_gateway_runs_the_task_and_the_answer_comes_home() { runBlocking {
        Assume.assumeTrue("node is needed", runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        var n = 0
        val llmBodies = java.util.concurrent.CopyOnWriteArrayList<String>()
        val llm = MockWebServer()
        llm.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                if (r.path == "/page") return MockResponse().setHeader("Content-Type", "text/html").setBody("<html><body><p>Kotlin 2.1 notes</p></body></html>")
                llmBodies += r.body.readUtf8()
                return when (++n) {
                    1 -> sse("""{"choices":[{"delta":{"reasoning_content":"plan it"}}]}""",
                        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"fetch_url","arguments":"{\"url\":\"${llm.url("/page")}\"}"}}]},"finish_reason":"tool_calls"}]}""")
                    2 -> sse("""{"choices":[{"delta":{"content":"<think>inner</think>Here:\n<artifact title=\"App\" type=\"code\" language=\"js\">\nconsole.log(1)\n"}}]}""",
                        """{"choices":[{"delta":{},"finish_reason":"length"}]}""")
                    else -> sse("""{"choices":[{"delta":{"content":"console.log(2)\n</artifact>\nDone."},"finish_reason":"stop"}]}""")
                }
            }
        }
        llm.start()
        val home = java.nio.file.Files.createTempDirectory("aura-home").toFile()
        val dir = java.nio.file.Files.createTempDirectory("aura-sbx").toFile()
        File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))   // alone: the gateway must be installed by the app
        val port = java.net.ServerSocket(0).use { it.localPort }
        val gwPort = java.net.ServerSocket(0).use { it.localPort }
        val pb = ProcessBuilder("python3", "exec_server.py").directory(dir).redirectErrorStream(true)
        pb.environment().apply { put("AURA_PORT", "$port"); put("AURA_USER", "tejas"); put("AURA_PASS", "pw"); put("HOME", home.absolutePath); put("AURA_GATEWAY_PORT", "$gwPort") }
        val proc = pb.start()
        val base = "http://127.0.0.1:$port"
        try {
            repeat(50) { if (runCatching { java.net.Socket("127.0.0.1", port).close() }.isSuccess) return@repeat else Thread.sleep(100) }
            val app = ApplicationProvider.getApplicationContext<App>()
            Gateway.bundledScript = { File("src/main/assets/cloud/aura_gateway.js").readText() }
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", llm.url("/v1").toString().trimEnd('/'), "k-secret", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.extras.setSandboxUrl(base); app.extras.setSandboxAuth("tejas", "pw")
            app.extras.setGatewayUrl(base)   // the sandbox address is the gateway address; its login comes from the sandbox fields
            var kicks = 0
            app.cloud.online = { true }; app.cloud.schedule = {}; app.cloud.kick = { kicks++ }
            val dao = app.db.dao()
            val id = Ids.id()
            dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "write the app", Ids.now()))
            app.cloud.submit(id)
            val row = app.cloud.pending(id)
            assertNotNull("installed and sent: ${Gateway.lastInstallNote} / ${dao.messagesOnce(id).map { it.content }}", row?.toolCallId)
            assertEquals("the expedited and periodic checks are scheduled", 1, kicks)
            assertTrue("the gateway was installed on the sandbox", File(home, "aura_gateway.js").isFile)
            val taskId = row!!.toolCallId!!
            var done = false
            repeat(150) { if (!done) { done = app.cloud.poll(id); if (!done) Thread.sleep(100) } }
            assertTrue("finished: ${dao.messagesOnce(id).map { it.content }}", done)
            val a = dao.messagesOnce(id).last { it.role == "assistant" }
            assertFalse(a.content, a.isError)
            assertTrue(a.content, a.content.contains("<artifact title=\"App\"") && a.content.contains("console.log(1)\nconsole.log(2)") && a.content.trim().endsWith("Done."))
            assertTrue("thinking: ${a.thinking}", a.thinking!!.contains("plan it") && a.thinking!!.contains("inner"))
            assertTrue("the page was read on the server", llmBodies[1].contains("Kotlin 2.1 notes"))
            assertTrue("the cut answer was continued", llmBodies[2].contains("Continue exactly where you stopped"))
            assertTrue("the request asked for a stream", llmBodies[0].contains("\"stream\":true"))
            assertTrue("on its own sandbox the cloud gets the coding tools", llmBodies[0].contains("\"name\":\"bash\"") && llmBodies[0].contains("\"name\":\"edit_file\""))
            // the gateway forgot the task once the answer was saved, and never wrote the key to disk
            val gone = okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url("$base/api/tasks/$taskId").header("Authorization", okhttp3.Credentials.basic("tejas", "pw")).build()).execute()
            assertEquals(404, gone.code); gone.close()
            assertTrue(File(home, "aura-gateway-tasks").walk().filter { it.isFile }.none { it.readText().contains("k-secret") })
            // without the login the gateway is closed
            val anon = okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url("$base/api/tasks/$taskId").build()).execute()
            assertEquals(401, anon.code); anon.close()
        } finally {
            runCatching { ProcessBuilder("kill", File(home, ".aura-gateway.pid").readText().trim()).start().waitFor() }
            proc.destroy(); llm.shutdown()
            app().extras.setGatewayUrl(""); app().extras.setSandboxUrl(""); app().extras.setSandboxAuth("", "")
        }
    } }

    private fun app() = ApplicationProvider.getApplicationContext<App>()
}
