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
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * A provider that keeps saying "busy, the admission queue is full" (503 LX-503-QUEUE): the sandbox asks it again by itself, far past
 * the old few minutes of tries, and the task goes on to its answer without the user saying anything. An empty balance is not waited for.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WindowBusyTest {
    private var rig: StudioRig? = null
    private val model = MockWebServer()
    @After fun stop() { rig?.stop(); runCatching { model.shutdown() } }

    private fun busy() = MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json")
        .setBody("""{"error":{"message":"The service is busy and the admission queue is full. Please retry shortly.","type":"rate_limit_error","code":"LX-503-QUEUE"}}""")

    private fun run(app: App, ask: String): List<MessageEntity> {
        val dao = app.db.dao(); val id = Ids.id()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now(), titled = true))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", ask, Ids.now()))
            app.window.submit(id)
            val end = System.currentTimeMillis() + 90_000
            while (app.window.pending(id) != null && System.currentTimeMillis() < end) { app.window.poll(id); Thread.sleep(200) }
            assertNull("the task ended: " + rig!!.log().takeLast(2000), app.window.pending(id))
        }
        return runBlocking { dao.messagesOnce(id) }
    }

    @Test fun a_busy_provider_is_asked_again_until_it_answers() {
        Assume.assumeTrue(StudioRig.usable())
        rig = StudioRig(mapOf("AURA_RETRY_SCALE" to "0.01"))
        val app = ApplicationProvider.getApplicationContext<App>()
        val n = AtomicInteger()
        var broke = false
        model.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                if (!body.contains("\"tools\"")) return MockResponse().setHeader("Content-Type", "application/json")   // the chat title
                    .setBody("""{"choices":[{"message":{"role":"assistant","content":"Title"}}]}""")
                if (body.contains("top up")) return MockResponse().setResponseCode(429).setHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"message":"Insufficient balance: your credit is used up.","type":"insufficient_quota"}}""").also { broke = true }
                // twenty times "busy" (the old limit gave up after fourteen tries), then the answer
                return if (n.incrementAndGet() <= 20) busy()
                else MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Built it after the queue cleared.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            }
        }
        model.start()
        app.store.setSupabase("", "", false)
        app.store.upsertProvider(Provider("busy-p", "B", model.url("/v1").toString(), "sk-b", models = listOf("m"), defaultModel = "m"))
        app.store.select("busy-p", "m")
        app.extras.setSandboxUrl(rig!!.base); app.extras.setWindowMode(true)
        app.window.online = { true }; app.window.schedule = {}; app.window.followMs = 200

        val msgs = run(app, "build the game")
        assertEquals(21, n.get())
        assertEquals("Built it after the queue cleared.", msgs.last { it.role == "assistant" }.content)
        assertFalse("no error for the user: $msgs", msgs.any { it.isError })

        // an empty balance is said at once, not waited for
        val t0 = System.currentTimeMillis()
        val bad = run(app, "build it again, top up")
        assertTrue(broke)
        assertTrue(bad.last().isError && "balance" in bad.last().content.lowercase())
        assertTrue("not waited for: ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 60_000)
        app.extras.setWindowMode(false)
    }
}
