package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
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

/** Runs the real exec_server.py as the "sandbox" and checks the phone only shows what it does. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WindowTest {
    private fun chat(text: String) = MockResponse().setBody("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":${org.json.JSONObject.quote(text)}}}]}")
    private fun tool() = MockResponse().setBody("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"bash\",\"arguments\":\"{\\\"command\\\":\\\"echo hi-sandbox\\\"}\"}}]}}]}")

    @Test fun sandboxRunsTheTaskAndPhoneShowsIt() { runBlocking {
        var n = 0
        val llm = MockWebServer()
        llm.dispatcher = object : Dispatcher() {
            // the app names the chat with its own small request (no tools): that one is not part of the sandbox's run
            override fun dispatch(r: RecordedRequest): MockResponse = if (!r.body.readUtf8().contains("\"tools\"")) chat("Echo test") else if (++n == 1) tool() else chat("<think>check the output</think>All done")
        }
        llm.start()
        val script = File("src/main/assets/cloud/exec_server.py").absolutePath
        val port = java.net.ServerSocket(0).use { it.localPort }
        val pb = ProcessBuilder("python3", "-I", script).redirectErrorStream(true)
        pb.environment()["AURA_PORT"] = port.toString()
        val proc = pb.start()
        try {
            val base = "http://127.0.0.1:$port"
            repeat(50) { if (runCatching { java.net.URL("$base/health").readText() }.isSuccess) return@repeat else Thread.sleep(100) }
            val app = ApplicationProvider.getApplicationContext<App>()
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", llm.url("/v1").toString().trimEnd('/'), "k", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.extras.setSandboxUrl(base)
            app.extras.setWindowMode(true)
            app.window.online = { true }
            app.window.schedule = {}
            val dao = app.db.dao()
            val id = Ids.id()
            dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "run echo", Ids.now()))
            app.window.submit(id)
            assertNotNull(app.window.pending(id))
            var done = false
            repeat(100) { if (!done) { done = app.window.poll(id); if (!done) Thread.sleep(100) } }
            assertTrue("window finished", done)
            val msgs = dao.messagesOnce(id)
            assertTrue(msgs.any { it.role == "tool" && it.content.contains("hi-sandbox") })
            assertTrue(msgs.any { it.role == "assistant" && it.content == "All done" && it.thinking == "check the output" })
            assertNull(app.window.pending(id))
            assertTrue("key reached sandbox", generateSequence { llm.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS) }.any { it.getHeader("Authorization")?.contains("k") == true })
            app.window.poll(id) // idempotent
        } finally { proc.destroy(); llm.shutdown() }
    } }
}

/** An older exec_server.py on the user's sandbox is replaced by the app's own and restarts itself with the same settings. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SandboxSelfUpdateTest {
    @Test fun an_old_server_is_updated_and_restarted_in_place() { runBlocking {
        val real = File("src/main/assets/cloud/exec_server.py").readText()
        val want = Regex("VERSION = \"(\\d+)\"").find(real)!!.groupValues[1].toInt()
        val dir = java.nio.file.Files.createTempDirectory("aura-old").toFile()
        val old = File(dir, "exec_server.py").apply { writeText(real.replaceFirst("VERSION = \"$want\"", "VERSION = \"${want - 1}\"")) }
        val port = java.net.ServerSocket(0).use { it.localPort }
        val pb = ProcessBuilder("python3", old.name).directory(dir).redirectErrorStream(true)
        pb.environment()["AURA_PORT"] = port.toString()
        val proc = pb.start()
        val base = "http://127.0.0.1:$port"
        try {
            repeat(50) { if (runCatching { java.net.URL("$base/health").readText() }.isSuccess) return@repeat else Thread.sleep(100) }
            ApplicationProvider.getApplicationContext<App>()
            com.aura.agent.net.CloudClient.bundledScript = { real }
            com.aura.agent.net.CloudClient.resetUpdateTries()
            val c = com.aura.agent.net.CloudClient(base, "")
            assertEquals(want - 1, c.serverVersion())
            val notes = ArrayList<String>()
            val updated = c.updateServerIfOld { notes += it }
            assertTrue("updated: " + com.aura.agent.net.CloudClient.lastUpdateError, updated)
            assertEquals(want, c.serverVersion())
            assertTrue(notes.single().contains("v${want - 1} to v$want"))
            assertEquals("the file on the sandbox is the new one", real, old.readText())
            assertFalse("a fresh server is left alone", c.updateServerIfOld())
        } finally {
            proc.destroy()
            runCatching { java.net.URL("$base/health").readText() }   // nothing
            Runtime.getRuntime().exec(arrayOf("pkill", "-f", old.absolutePath)).waitFor()
            Runtime.getRuntime().exec(arrayOf("sh", "-c", "pkill -f 'aura-old.*exec_server.py'")).waitFor()
            dir.deleteRecursively()
        }
    } }
}
