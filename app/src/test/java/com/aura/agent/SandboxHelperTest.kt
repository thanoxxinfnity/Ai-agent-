package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.AgentService
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import com.aura.agent.net.McpServer
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A real exec_server (relay_reach_check.py): it gives its model calls to the phone only when it truly cannot reach the provider (a
 * busy one that drops connections is not that), makes them itself again as soon as it can, and says when it needs the phone.
 */
class SandboxHelperServerTest {
    @Test fun the_sandbox_asks_the_phone_only_when_it_must_and_says_so() {
        org.junit.Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("relayreach").toFile()
        val o = try {
            java.io.File("src/main/assets/cloud/exec_server.py").copyTo(java.io.File(dir, "exec_server.py"))
            val script = java.io.File(javaClass.classLoader!!.getResource("relay_reach_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            kotlinx.serialization.json.Json.parseToJsonElement(out.trim().lines().last()).let { it as kotlinx.serialization.json.JsonObject }
        } finally { dir.deleteRecursively() }
        fun obj(k: String) = o[k] as kotlinx.serialization.json.JsonObject
        fun b(k: String, f: String) = (obj(k)[f] as kotlinx.serialization.json.JsonPrimitive).content.toBoolean()
        assertTrue("a provider's own answer means it is reachable", b("reach", "provider"))
        assertFalse("a firewall's refusal does not", b("reach", "firewall")); assertFalse(b("reach", "dead"))
        // a busy provider that drops connections: its errors come back (the usual retries handle them), the phone is not dragged in
        assertFalse(o.toString(), b("slow", "relayed")); assertFalse(b("slow", "phone"))
        assertTrue(o.toString(), (obj("slow")["errors"] as kotlinx.serialization.json.JsonArray).none { "relay" in it.toString() })
        // cut off: the phone makes the call; reachable again: this machine makes it, and no longer needs the phone
        assertEquals("made by the phone", (obj("recover")["via_phone"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertTrue(b("recover", "need_while_cut")); assertTrue(b("recover", "direct"))
        assertEquals("made by the phone", (o["built_in"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertFalse(b("recover", "relayed_after")); assertFalse(b("recover", "phone_after"))
        assertTrue(b("tool", "recent")); assertFalse(b("tool", "old")); assertFalse(b("tool", "done"))
    }
}

/**
 * The phone keeps itself awake for a sandbox task (with a notification) only while the sandbox needs it, and the notification's Stop
 * really stops the sandbox task it is there for.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SandboxHelperTest {
    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun setUp(app: App, s: MockWebServer) {
        app.store.setSupabase("", "", false)
        app.store.upsertProvider(Provider("p", "T", s.url("/v1").toString(), "sk-1", models = listOf("m"), defaultModel = "m"))
        app.store.select("p", "m")
        app.extras.setSandboxUrl(s.url("/").toString().trimEnd('/'))
        app.extras.setWindowMode(true)
        app.window.online = { true }; app.window.schedule = {}; app.window.followMs = 100
    }

    private fun chat(app: App, text: String): String = runBlocking {
        val dao = app.db.dao(); val id = Ids.id()
        dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
        dao.upsertMessage(MessageEntity(Ids.id(), id, "user", text, Ids.now()))
        id
    }

    private fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return true; Thread.sleep(50) }
        return ok()
    }

    @Test fun the_phone_lets_go_once_the_sandbox_works_on_its_own_again() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val mcp = FakeMcp().start()
        val answers = CopyOnWriteArrayList<String>()
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p == "/agent/start" -> json("{\"task\":\"t1\"}")
                    p == "/agent/llm_answer" -> { answers += r.body.readUtf8(); json("{\"ok\":true}") }
                    p.startsWith("/agent/events") -> when {
                        finished.get() -> json("{\"events\":[{\"i\":0,\"t\":\"text\",\"d\":\"Done.\"}],\"done\":true,\"next\":1,\"live\":\"\",\"phone\":false}")
                        // the sandbox needs the phone for one step (a server it cannot reach)...
                        answers.isEmpty() -> json("{\"events\":[],\"done\":false,\"next\":0,\"live\":\"Your phone is using docs_hub (MCP)\",\"phone\":true,\"asks\":[{\"id\":\"t1\",\"kind\":\"tool\",\"name\":\"mcp__docs_hub__echo\",\"args\":{\"text\":\"hi\"},\"call\":\"c1\",\"url\":\"\"}]}")
                        // ...then goes on by itself: a long build, say
                        else -> json("{\"events\":[],\"done\":false,\"next\":0,\"live\":\"Building\",\"phone\":false}")
                    }
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            setUp(app, s)
            app.extras.upsertMcp(McpServer("m1", "Docs Hub", mcp.url))
            val id = chat(app, "build the app")
            runBlocking { app.window.submit(id); app.window.poll(id) }
            assertTrue("the phone ran the step", waitFor(15_000) { answers.isNotEmpty() })
            assertTrue("it said what it does for the sandbox", app.window.relayNote.value.contains("a step your sandbox cannot reach"))
            // the task still runs on the sandbox, but the phone no longer keeps itself awake (and no notification stays) for it
            assertTrue("the phone let go", waitFor(10_000) { app.window.relayChats.value.isEmpty() })
            assertNotNull("the task still runs", runBlocking { app.window.pending(id) })
            assertEquals("", app.window.relayNote.value)
            finished.set(true)
            assertTrue(waitFor(10_000) { runBlocking { app.window.poll(id); app.window.pending(id) == null } })
        } finally {
            s.shutdown(); mcp.server.shutdown(); app.extras.removeMcp("m1"); app.mcp.forget("m1")
        }
    }

    @Test fun stop_in_the_notification_stops_the_sandbox_task_it_is_there_for() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val cancels = CopyOnWriteArrayList<String>()
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p == "/agent/start" -> json("{\"task\":\"t2\"}")
                    p == "/agent/cancel" -> { cancels += r.body.readUtf8(); json("{\"ok\":true}") }
                    p == "/agent/delete" -> json("{\"ok\":true}")
                    // a sandbox that reaches its model only through the phone: it needs the phone the whole time
                    p.startsWith("/agent/events") -> json("{\"events\":[],\"done\":false,\"next\":0,\"live\":\"Thinking\",\"phone\":true}")
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            setUp(app, s)
            val id = chat(app, "write the docs")
            runBlocking { app.window.submit(id); app.window.poll(id) }
            assertTrue("followed while the sandbox needs the phone", waitFor(5_000) { id in app.window.relayChats.value })
            AgentService.stopEverything(app)
            assertTrue("the sandbox was told to stop", waitFor(10_000) { cancels.any { "t2" in it } })
            assertTrue("the chat stopped waiting", waitFor(10_000) { runBlocking { app.window.pending(id) } == null })
            assertTrue("nothing is followed any more", waitFor(5_000) { app.window.relayChats.value.isEmpty() })
            assertTrue(runBlocking { app.db.dao().messagesOnce(id) }.any { it.content == "Stopped." })
        } finally {
            s.shutdown()
        }
    }
}

/** A real exec_server on a machine with a small disk (disk_guard_check.py): it never lets a command run the machine over its limit. */
class DiskGuardTest {
    @Test fun a_command_that_would_fill_the_disk_is_stopped_and_the_users_files_stay() {
        org.junit.Assume.assumeTrue(java.io.File("/proc/self/io").canRead() && runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("diskguard").toFile()
        val o = try {
            java.io.File("src/main/assets/cloud/exec_server.py").copyTo(java.io.File(dir, "exec_server.py"))
            val script = java.io.File(javaClass.classLoader!!.getResource("disk_guard_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            kotlinx.serialization.json.Json.parseToJsonElement(out.trim().lines().last()) as kotlinx.serialization.json.JsonObject
        } finally { dir.deleteRecursively() }
        fun s(k: String) = (o[k] as kotlinx.serialization.json.JsonPrimitive).content
        assertEquals("fine", s("small"))
        assertTrue(o.toString(), "disk is almost full" in s("said") && "finished" !in s("said") && s("exit") != "0")
        assertTrue("the limit was never passed: $o", s("used_after").toInt() < 400)
        assertEquals("a cache is downloaded again by itself", "false", s("cache")); assertEquals("the user's file is not touched", "true", s("mine")); assertEquals("true", s("alive"))
        assertTrue(o.toString(), "df shows" in s("start") && "0.4 GB" in s("start") && "holiday.zip" in s("start") && "asking them first" in s("after"))
    }
}
