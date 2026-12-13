package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * A sandbox whose network does not reach the model's provider (as on hosts that let only a few sites through): the real server gives
 * its model calls to the phone, the phone makes them with the user's key, and a busy provider (503) is waited for, not given up on.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WindowRelayTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun a_sandbox_that_cannot_reach_the_provider_works_through_the_phone() {
        Assume.assumeTrue(has("python3"))
        val app = ApplicationProvider.getApplicationContext<App>()
        val calls = CopyOnWriteArrayList<String>()
        val n = AtomicInteger()
        val model = MockWebServer()
        model.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                calls += r.getHeader("Authorization").orEmpty()
                // the first answer: the provider is busy; then a real answer, streamed
                return if (n.incrementAndGet() == 1) MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"message":"The service is busy and the admission queue is full. Please retry shortly.","type":"rate_limit_error"}}""")
                else MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Hello from \"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"the phone relay\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            }
        }
        model.start()
        val home = Files.createTempDirectory("relayhome").toFile()
        val port = java.net.ServerSocket(0).use { it.localPort }
        val pb = ProcessBuilder("python3", File("src/main/assets/cloud/exec_server.py").absolutePath).directory(home).redirectErrorStream(true)
            .redirectOutput(File(home, "server.log"))
        val env = pb.environment()
        listOf("no_proxy", "NO_PROXY", "all_proxy", "ALL_PROXY").forEach { env.remove(it) }
        // this machine's way out goes nowhere: every request it makes to the provider is refused
        env["http_proxy"] = "http://127.0.0.1:9"; env["HTTP_PROXY"] = "http://127.0.0.1:9"
        env["https_proxy"] = "http://127.0.0.1:9"; env["HTTPS_PROXY"] = "http://127.0.0.1:9"
        env["HOME"] = home.absolutePath; env["AURA_PORT"] = port.toString(); env["AURA_HOST"] = "127.0.0.1"
        env.remove("AURA_USER"); env.remove("AURA_PASS")
        val server = pb.start()
        try {
            val base = "http://127.0.0.1:$port"
            val up = (1..100).any { runCatching { java.net.URL("$base/health").openStream().use { it.readBytes() } }.isSuccess || run { Thread.sleep(100); false } }
            assertTrue("the server started: " + File(home, "server.log").readText(), up)

            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("relay-p", "Relay", model.url("/v1").toString(), "sk-phone-key", models = listOf("m"), defaultModel = "m"))
            app.store.select("relay-p", "m")
            app.extras.setSandboxUrl(base)
            app.extras.setWindowMode(true)
            app.window.online = { true }; app.window.schedule = {}; app.window.followMs = 200
            val dao = app.db.dao(); val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "say hello", Ids.now()))
                app.window.submit(id)
                val end = System.currentTimeMillis() + 90_000
                while (app.window.pending(id) != null && System.currentTimeMillis() < end) { app.window.poll(id); Thread.sleep(200) }
            }
            val msgs = runBlocking { dao.messagesOnce(id) }
            val log = File(home, "server.log").readText()
            assertNull("the task ended: $msgs\n$log", runBlocking { app.window.pending(id) })
            assertEquals(msgs.toString() + "\n" + log, "Hello from the phone relay", msgs.last { it.role == "assistant" }.content)
            assertFalse(msgs.toString(), msgs.any { it.isError })
            // the busy answer was waited for, then asked again; every call went out from the phone, with the phone's key (after the
            // answer, the chat's title is made too)
            assertTrue(calls.toString(), calls.size >= 2)
            assertTrue(calls.toString(), calls.all { it == "Bearer sk-phone-key" })
            assertTrue(log, "cannot reach localhost:${model.port}" in log && "the phone makes the model calls" in log)
            assertTrue("nothing is followed once the task ended", app.window.relayChats.value.isEmpty() || run { Thread.sleep(1000); app.window.relayChats.value.isEmpty() })
            app.extras.setWindowMode(false)
        } finally {
            server.destroy(); server.waitFor(10, TimeUnit.SECONDS)
            model.shutdown(); home.deleteRecursively()
        }
    }
}
