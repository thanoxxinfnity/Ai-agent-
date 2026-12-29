package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Auto mode on the sandbox: a provider with an empty balance is passed over, the next provider goes on with the same conversation. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WindowSwitchTest {
    private var rig: StudioRig? = null
    private val servers = ArrayList<MockWebServer>()
    @After fun stop() { rig?.stop(); servers.forEach { runCatching { it.shutdown() } } }

    private val seen = CopyOnWriteArrayList<Pair<String, String>>()   // model -> request body
    private fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    private val empty = json(403, """{"error":{"message":"Insufficient balance. (request id: 1)","type":"api_error","code":"insufficient_user_quota"},"message":"Please recharge to continue using the service."}""")
    private fun says(delta: String, end: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":$delta,\"finish_reason\":\"$end\"}]}\n\ndata: [DONE]\n\n")

    private fun provider(answer: (model: String, n: Int) -> MockResponse): MockWebServer = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                if (!body.contains("\"tools\"")) return json(200, """{"choices":[{"message":{"role":"assistant","content":"Title"}}]}""")
                val m = Regex("\"model\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1]
                seen += m to body
                return answer(m, seen.count { it.first == m })
            }
        }
        start(); servers += this
    }

    private fun run(app: App, ask: String): List<MessageEntity> {
        val dao = app.db.dao(); val id = Ids.id()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now(), titled = true))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", ask, Ids.now()))
            app.window.submit(id)
            val end = System.currentTimeMillis() + 60_000
            while (app.window.pending(id) != null && System.currentTimeMillis() < end) { app.window.poll(id); Thread.sleep(150) }
            assertNull("the task ended: " + rig!!.log().takeLast(2000), app.window.pending(id))
        }
        return runBlocking { dao.messagesOnce(id) }
    }

    @Test fun in_auto_mode_an_empty_balance_hands_the_task_to_the_next_provider() {
        Assume.assumeTrue(StudioRig.usable())
        rig = StudioRig(mapOf("AURA_RETRY_SCALE" to "0.01"))
        val app = ApplicationProvider.getApplicationContext<App>()
        // the first provider works for one step, then its balance is empty
        val a = provider { _, n -> if (n == 1) says("""{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"bash","arguments":"{\"command\":\"echo hi\"}"}}]}""", "tool_calls") else empty }
        var second = says("""{"content":"Done by the second."}""", "stop")
        val b = provider { _, _ -> second }
        app.store.setSupabase("", "", false); app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.store.upsertProvider(Provider("sw-a", "First", a.url("/v1").toString(), "sk-first-key", models = listOf("alpha"), defaultModel = "alpha"))
        app.store.upsertProvider(Provider("sw-b", "Second", b.url("/v1").toString(), "sk-second-key", models = listOf("beta"), defaultModel = "beta"))
        app.store.select("sw-a", "alpha")
        app.extras.setSandboxUrl(rig!!.base); app.extras.setWindowMode(true)
        app.window.online = { true }; app.window.schedule = {}; app.window.followMs = 200

        // a model the user picked themselves is never exchanged for another one
        seen.clear(); seen += "alpha" to ""
        assertTrue(run(app, "hello there").last().let { it.isError && "balance" in it.content })
        assertTrue(seen.none { it.first == "beta" })

        app.store.setAuto(true); seen.clear()
        val msgs = run(app, "hello there")
        assertEquals("Done by the second.", msgs.last { it.role == "assistant" }.content)
        assertFalse(msgs.toString(), msgs.any { it.isError })
        assertEquals(listOf("alpha", "alpha", "beta"), seen.map { it.first })
        assertTrue("the user sees the change", msgs.any { it.role == "switch" && it.content.startsWith("Switched to beta (Second) because alpha (First)") })
        val taken = seen.last().second
        assertTrue("the work goes on, with the step already done", "echo hi" in taken); assertTrue("Model in use: beta" in taken); assertFalse("Model in use: alpha" in taken)

        // nobody can answer: said at once, with both reasons
        second = empty; seen.clear(); seen += "alpha" to ""
        val bad = run(app, "hello again").last()
        assertTrue(bad.content, bad.isError && "None of your 2 models" in bad.content && "alpha" in bad.content && "beta" in bad.content)

        // the paid model has no balance: the same provider's free one answers
        app.store.deleteProvider("sw-b"); second = says("""{"content":"Free one here."}""", "stop")
        val c = provider { m, _ -> if (m == "paid-m") empty else second }
        app.store.upsertProvider(Provider("sw-a", "First", c.url("/v1").toString(), "sk-first-key", models = listOf("paid-m", "zero-m"), defaultModel = "paid-m", free = listOf("zero-m"), priced = true))
        app.store.select("sw-a", "paid-m"); app.store.setAuto(true)
        assertEquals("Free one here.", run(app, "hello once more").last { it.role == "assistant" }.content)
        app.store.setAuto(false); app.extras.setWindowMode(false)
    }
}
