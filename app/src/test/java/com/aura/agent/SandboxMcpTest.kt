package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.ImageEndpoint
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import com.aura.agent.net.McpServer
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
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Window mode: the sandbox uses the user's MCP servers (Streamable HTTP and the older SSE transport) and image generator itself, with
 * a real exec_server (window_mcp_check.py). The phone runs only the tools of a server the sandbox cannot reach.
 */
class SandboxMcpServerTest {
    @Test fun the_sandbox_uses_the_users_mcp_servers_and_makes_pictures_itself() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("sbmcp").toFile()
        val o = try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_mcp_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(200, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            Json.parseToJsonElement(out.trim().lines().last()).jsonObject
        } finally { dir.deleteRecursively() }
        fun strings(k: String) = o[k]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue(o["done"]!!.jsonPrimitive.boolean)
        // the tools are named as the app names them, so the model sees the same ones in both modes
        assertTrue(strings("tools").containsAll(listOf("generate_image", "mcp__docs_hub__search_docs", "mcp__docs_hub__get_page", "mcp__legacy__echo", "mcp__offline_tools__ping")))
        assertEquals("each tool once", strings("tools").size, strings("tools").toSet().size)
        val r = strings("results")
        assertEquals("found 3 docs for godot export (served with [hidden])", r[0])
        assertEquals("the older SSE transport works too", "echo: hello", r[1])
        assertEquals("only the server the sandbox cannot reach goes to the phone", "pong from the phone", r[2])
        assertEquals(listOf(listOf("tool", "mcp__offline_tools__ping")), o["asks"]!!.jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.content } })
        assertTrue(o["auth_ok"]!!.jsonPrimitive.boolean); assertEquals(listOf("sess-1"), strings("sessions"))
        assertTrue("the model is told which server it could not reach", o["note"]!!.jsonPrimitive.boolean)
        // pictures: the user's own generator, then the free one when that generator refuses
        assertTrue(r[3], r[3].startsWith("Made a 256x256 PNG image (70 bytes)") && "with My Images" in r[3] && "Sent icon.png" in r[3])
        assertTrue(r[4], "My Images rejected the key (401)" in r[4] && "Pollinations (free)" in r[4])
        assertEquals(listOf("Bearer img-key-4567890", "Bearer img-key-4567890"), strings("img_auth"))
        assertEquals("the free limit is waited out, then it is asked again", 2, o["pollinations"]!!.jsonPrimitive.int)
        val files = o["files"]!!.jsonArray.map { it.jsonObject }
        assertEquals("icon.png", files[0]["name"]!!.jsonPrimitive.content); assertEquals("89504e47", files[0]["head"]!!.jsonPrimitive.content)
        assertEquals("ffd8ffe0", files[1]["head"]!!.jsonPrimitive.content)
        assertTrue(strings("saved").contains("icons/icon.png"))
        assertEquals(listOf(false, false, false, false, false), o["errs"]!!.jsonArray.map { it.jsonPrimitive.boolean })
        assertTrue("no key in any result", r.none { "mcp-secret-token-123" in it || "img-key-4567890" in it })
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SandboxMcpAppTest {
    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun a_sandbox_task_carries_the_mcp_servers_and_the_image_generator_and_the_phone_runs_only_what_the_sandbox_cannot_reach() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val mcp = FakeMcp(requireAuth = "Bearer T-12345").start()
        val starts = CopyOnWriteArrayList<String>(); val answers = CopyOnWriteArrayList<String>()
        var polls = 0
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p == "/agent/start" -> { starts += r.body.readUtf8(); json("{\"task\":\"t1\"}") }
                    p == "/agent/llm_answer" -> { answers += r.body.readUtf8(); json("{\"ok\":true}") }
                    p.startsWith("/agent/events") -> if (answers.isEmpty() && polls++ < 200)
                        json("{\"events\":[],\"done\":false,\"next\":0,\"live\":\"Your phone is using docs_hub (MCP)\",\"asks\":[{\"id\":\"t1\",\"kind\":\"tool\",\"name\":\"mcp__docs_hub__echo\",\"args\":{\"text\":\"hi\"},\"call\":\"c1\",\"url\":\"\"}]}")
                        else json("{\"events\":[{\"i\":0,\"t\":\"text\",\"d\":\"Done.\"}],\"done\":true,\"next\":1,\"live\":\"\"}")
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", s.url("/v1").toString(), "sk-1", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.extras.setSandboxUrl(s.url("/").toString().trimEnd('/'))
            app.extras.setWindowMode(true)
            app.extras.upsertMcp(McpServer("m1", "Docs Hub", mcp.url, mapOf("Authorization" to "Bearer T-12345")))
            app.extras.upsertMcp(McpServer("m2", "Switched Off", "https://off.example.com/mcp", enabled = false))
            app.extras.upsertImage(ImageEndpoint("i1", "My Images", "https://img.example.com/v1", "img-key-12345", "img-1")); app.extras.setImageActive("i1")
            app.window.online = { true }; app.window.schedule = {}; app.window.followMs = 100
            val dao = app.db.dao(); val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "search my docs", Ids.now()))
                app.window.submit(id)
                val end = System.currentTimeMillis() + 20_000
                while (app.window.pending(id) != null && System.currentTimeMillis() < end) { app.window.poll(id); Thread.sleep(100) }
            }
            val body = Json.parseToJsonElement(starts.single()).jsonObject
            // the servers switched on, with their headers, for the sandbox to use itself
            val m = body["mcp"]!!.jsonArray.single().jsonObject
            assertEquals("Docs Hub", m["name"]!!.jsonPrimitive.content); assertEquals(mcp.url, m["url"]!!.jsonPrimitive.content)
            assertEquals("Bearer T-12345", m["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)
            // their tools as this phone knows them, for the ones the sandbox cannot reach
            val phone = body["phone_tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
            assertEquals(listOf("mcp__docs_hub__echo", "mcp__docs_hub__add", "mcp__docs_hub__boom", "make_game_apk", "model_search", "model_get", "model_make"), phone)
            val img = body["image"]!!.jsonObject
            assertEquals("https://img.example.com/v1", img["base"]!!.jsonPrimitive.content); assertEquals("img-key-12345", img["key"]!!.jsonPrimitive.content)
            assertEquals("img-1", img["model"]!!.jsonPrimitive.content)
            // the sandbox asked the phone for a tool of a server it could not reach: the phone ran it, with no approval of its own
            val a = Json.parseToJsonElement(answers.first()).jsonObject
            assertEquals("echo: hi", a["text"]!!.jsonPrimitive.content); assertEquals("t1", a["id"]!!.jsonPrimitive.content)
        } finally {
            s.shutdown(); mcp.server.shutdown()
            app.extras.removeMcp("m1"); app.extras.removeMcp("m2"); app.extras.removeImage("i1"); app.mcp.disconnect("m1")
        }
    }
}
