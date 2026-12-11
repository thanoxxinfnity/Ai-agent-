package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxWindow
import com.aura.agent.agent.SecretScan
import com.aura.agent.data.*
import com.aura.agent.net.ThinkSplit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class ThinkTagTest {
    @Test fun a_closing_tag_without_an_opening_one_is_reasoning_not_answer() {
        val (a, t) = ThinkSplit.whole("The sandbox is responsive. Let me check the dirs.\n</think>\nSandbox is back. Let me check what survived:")
        assertEquals("Sandbox is back. Let me check what survived:", a)
        assertEquals("The sandbox is responsive. Let me check the dirs.", t)
    }

    @Test fun normal_unclosed_and_plain_texts() {
        assertEquals("b" to "a", ThinkSplit.whole("<think>a</think>b"))
        assertEquals("" to "still thinking", ThinkSplit.whole("<think>still thinking"))
        assertEquals("plain" to null, ThinkSplit.whole("plain"))
        val (a, t) = ThinkSplit.whole("x</think>y<think>z</think>w")
        assertEquals("yw", a); assertEquals("x\n\nz", t)
        assertFalse(ThinkSplit.strip("old</thinking>new").contains("</"))
    }
}

class RedactTest {
    @Test fun keys_tokens_and_passwords_never_stay_in_a_work_log() {
        val s = SecretScan.redact("Used sk-or-v1-abcdefghijklmnopqrstuvwxyz0123 and ghp_abcdefghijklmnopqrstuvwxyz0123456789. password=hunter22secret, " +
            "token: abcdefghij1234567890 and https://tejas:s3cretpw@host.example/x. Files: app/main.kt")
        assertFalse(s, s.contains("abcdefghijklmnopqrstuvwxyz0123") || s.contains("hunter22secret") || s.contains("s3cretpw") || s.contains("abcdefghij1234567890"))
        assertTrue(s, s.contains("[hidden]") && s.contains("app/main.kt"))
    }
}

class WindowHistoryTest {
    @Test fun steps_already_taken_go_to_the_sandbox_so_continue_resumes() {
        val c = "c"
        val msgs = listOf(
            MessageEntity("1", c, "user", "build the app", 1),
            MessageEntity("2", c, "assistant", "", 2, toolCalls = "[]"),
            MessageEntity("3", c, "tool", "made dir\n[exit 0]", 3, toolName = "bash", toolArgs = "{\"command\":\"mkdir app\"}"),
            MessageEntity("4", c, "assistant", "The sandbox lost this task", 4, isError = true),
        )
        val h = SandboxWindow.history(msgs, resume = true).toString()
        assertTrue(h, h.contains("build the app") && h.contains("Steps I already took") && h.contains("mkdir app") && h.contains("sandbox restarted"))
        assertFalse("error rows are not sent", h.contains("lost this task"))
    }
}

/**
 * The real exec_server.py as the sandbox, with a streaming model: the phone shows what it is doing live, a message typed during the
 * work reaches the running task, Stop ends a long command at once, a sandbox that restarts mid-task continues by itself, and the
 * work summary is kept with secrets removed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WindowLiveTest {
    private val requests = CopyOnWriteArrayList<String>()

    private fun sse(vararg deltas: String, finish: String = "stop"): MockResponse {
        val body = deltas.joinToString("") { "data: {\"choices\":[{\"delta\":$it}]}\n\n" } +
            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"$finish\"}]}\n\ndata: [DONE]\n\n"
        return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body).throttleBody(48, 120, TimeUnit.MILLISECONDS)
    }
    private fun q(s: String) = org.json.JSONObject.quote(s)
    private fun bash(cmd: String) = sse("{\"reasoning_content\":${q("**Planning the build steps**\nFirst I run it. ")}}",
        "{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"bash\",\"arguments\":${q("{\"command\":${q(cmd)}}")}}}]}", finish = "tool_calls")

    private val llm = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val b = r.body.readUtf8(); requests += b
                val tools = Regex("\"role\":\\s*\"tool\"").findAll(b).count()
                return when {
                    !b.contains("\"tools\"") -> sse("{\"content\":${q("**Goal** build it\n**Done** set up with key sk-or-v1-abcdefghijklmnopqrstuvwxyz0123")}}")
                    b.contains("sandbox restarted") -> sse("{\"content\":\"Resumed fine\"}")
                    b.contains("stop me") && tools == 0 -> bash("sleep 60; echo never")
                    b.contains("restart me") && tools == 0 -> bash("sleep 4; echo s1")
                    tools == 0 -> bash("sleep 2; echo step-one")
                    b.contains("also make it blue") -> sse("{\"content\":\"Done, and it is blue\"}")
                    else -> sse("{\"content\":\"Done\"}")
                }
            }
        }
        start()
    }

    private fun startServer(port: Int, home: File): Process {
        val pb = ProcessBuilder("python3", "-I", File("src/main/assets/cloud/exec_server.py").absolutePath).redirectErrorStream(true)
        pb.environment()["AURA_PORT"] = port.toString(); pb.environment()["HOME"] = home.absolutePath
        pb.environment()["AURA_GATEWAY_PORT"] = java.net.ServerSocket(0).use { it.localPort }.toString()
        val p = pb.start()
        repeat(80) { if (runCatching { java.net.URL("http://127.0.0.1:$port/health").readText() }.isSuccess) return p else Thread.sleep(100) }
        return p
    }

    private suspend fun setup(port: Int): App {
        val app = ApplicationProvider.getApplicationContext<App>()
        app.store.setSupabase("", "", false)
        app.store.upsertProvider(Provider("p", "T", llm.url("/v1").toString().trimEnd('/'), "k", models = listOf("m"), defaultModel = "m"))
        app.store.select("p", "m")
        app.extras.setSandboxUrl("http://127.0.0.1:$port")
        app.extras.setWindowMode(true)
        app.window.online = { true }
        app.window.schedule = {}
        return app
    }

    private suspend fun newChat(app: App, text: String): String {
        val id = Ids.id()
        app.db.dao().upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
        app.db.dao().upsertMessage(MessageEntity(Ids.id(), id, "user", text, Ids.now()))
        app.window.submit(id)
        return id
    }

    @Test fun live_status_queue_and_summary() { runBlocking {
        val home = java.nio.file.Files.createTempDirectory("win-live").toFile()
        val port = java.net.ServerSocket(0).use { it.localPort }
        val proc = startServer(port, home)
        try {
            val app = setup(port); val dao = app.db.dao()
            val id = newChat(app, "build the thing")
            val seen = LinkedHashSet<String>()
            var done = false; var queued = false
            repeat(300) {
                if (done) return@repeat
                done = app.window.poll(id)
                app.window.pending(id)?.content?.let { seen += it }
                if (!queued && dao.messagesOnce(id).any { it.role == "tool" }) { app.window.enqueue(id, "also make it blue", null); queued = true }
                if (!done) Thread.sleep(100)
            }
            assertTrue("finished: " + dao.messagesOnce(id).joinToString(" | ") { "${it.role}/${it.toolName}: ${it.content.take(60)}" }, done)
            assertTrue("the row says what the sandbox is doing: $seen", seen.any { it.startsWith("Running sleep 2") } && seen.any { it == "Planning the build steps" })
            val msgs = dao.messagesOnce(id)
            assertTrue("the queued message reached the running task", msgs.any { it.role == "assistant" && it.content == "Done, and it is blue" })
            assertTrue("the queued message is a normal message now", msgs.filter { it.role == "user" }.all { it.toolName == null })
            assertTrue("reasoning sent apart by the provider is shown as thinking", msgs.any { it.thinking?.contains("Planning the build steps") == true })
            val log = app.extras.workLogFor(id)
            assertEquals(1, log.size)
            assertTrue(log[0].text, log[0].text.contains("**Goal**") && log[0].text.contains("[hidden]") && !log[0].text.contains("abcdefghijklmnop"))
        } finally { proc.destroy(); home.deleteRecursively() }
    } }

    @Test fun stop_ends_a_long_command_at_once() { runBlocking {
        val home = java.nio.file.Files.createTempDirectory("win-stop").toFile()
        val port = java.net.ServerSocket(0).use { it.localPort }
        val proc = startServer(port, home)
        try {
            val app = setup(port); val dao = app.db.dao()
            val id = newChat(app, "stop me please")
            repeat(100) { if (dao.messagesOnce(id).none { it.role == "tool" }) { app.window.poll(id); Thread.sleep(100) } }
            val task = app.window.pending(id)!!.toolCallId!!
            Thread.sleep(500)
            val t0 = System.currentTimeMillis()
            app.window.cancel(id)
            assertNull("the chat stops waiting at once", app.window.pending(id))
            assertTrue(dao.messagesOnce(id).any { it.content == "Stopped." })
            assertTrue("stopped quickly", System.currentTimeMillis() - t0 < 5000)
            assertTrue("the poll does not bring the row back", app.window.poll(id))
            assertNull(app.window.pending(id))
            val code = (java.net.URL("http://127.0.0.1:$port/agent/events?task=$task&after=0").openConnection() as java.net.HttpURLConnection).responseCode
            assertEquals("the sandbox forgot the stopped task", 404, code)
            val busy = java.net.URL("http://127.0.0.1:$port/health").readText()
            assertTrue(busy, busy.contains("\"busy\": 0"))
        } finally { proc.destroy(); home.deleteRecursively() }
    } }

    @Test fun a_sandbox_restart_mid_task_resumes_by_itself() { runBlocking {
        val home = java.nio.file.Files.createTempDirectory("win-restart").toFile()
        val port = java.net.ServerSocket(0).use { it.localPort }
        var proc = startServer(port, home)
        try {
            val app = setup(port); val dao = app.db.dao()
            val id = newChat(app, "restart me now")
            repeat(100) { if (dao.messagesOnce(id).none { it.role == "tool" }) { app.window.poll(id); Thread.sleep(100) } }
            val first = app.window.pending(id)!!.toolCallId
            proc.destroyForcibly().waitFor()
            proc = startServer(port, home)
            var done = false
            repeat(200) { if (!done) { done = app.window.poll(id); if (!done) Thread.sleep(100) } }
            assertTrue("finished after the restart", done)
            val msgs = dao.messagesOnce(id)
            assertTrue(msgs.joinToString { it.content }, msgs.any { it.role == "assistant" && it.content == "Resumed fine" })
            assertFalse("no 'lost this task' error", msgs.any { it.isError })
            assertTrue("the new task got the steps already taken", requests.any { it.contains("Steps I already took") && it.contains("sleep 4") })
            assertNotEquals(first, null)
        } finally { proc.destroy(); home.deleteRecursively() }
    } }
}
