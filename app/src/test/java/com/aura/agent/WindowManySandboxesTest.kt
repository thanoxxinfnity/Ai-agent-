package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxPool
import com.aura.agent.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Window mode with two sandboxes: each chat's task goes to the one it was given, a free one, or the one the user picks. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WindowManySandboxesTest {
    @Test fun tasks_go_where_they_should() { runBlocking {
        val app = ApplicationProvider.getApplicationContext<App>()
        val a = FakeSandbox("A", busy = 1); val b = FakeSandbox("B")
        val llm = MockWebServer().apply { dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(r: okhttp3.mockwebserver.RecordedRequest) = MockResponse().setBody("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"A title\"}}]}")
        } }
        llm.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", llm.url("/v1").toString().trimEnd('/'), "k", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.extras.setSandboxUrl(a.url)
            app.extras.saveSandbox(SandboxConn("b", "Build box", b.url))
            app.extras.setWindowMode(true)
            app.window.online = { true }
            app.window.schedule = {}
            val dao = app.db.dao()
            suspend fun chat(text: String): String {
                val id = Ids.id()
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", text, Ids.now()))
                return id
            }
            suspend fun finish(id: String) {
                var done = false
                repeat(100) { if (!done) { done = app.window.poll(id); if (!done) Thread.sleep(50) } }
                assertTrue("finished", done)
            }

            // 1) "a free one" is on: the busy sandbox is skipped without a question
            app.extras.setSandboxPick("free")
            val c1 = chat("build it")
            app.window.submit(c1)
            assertNull(app.sandboxes.ask.value)
            finish(c1)
            assertEquals(0, a.starts.size); assertEquals(1, b.starts.size)
            assertTrue(dao.messagesOnce(c1).any { it.role == "assistant" && it.content == "Done on B" })
            assertEquals("b", app.extras.chatSandbox.value[c1])

            // 2) asking: a new chat waits for the answer, shows that it waits, and a poll meanwhile starts nothing
            app.extras.setSandboxPick("ask")
            a.busy = 0; b.busy = 1
            val c2 = chat("test it")
            val sending = async(Dispatchers.IO) { app.window.submit(c2) }
            var ask: SandboxPool.Ask? = null
            repeat(750) { if (ask == null) { ask = app.sandboxes.ask.value; if (ask == null) Thread.sleep(20) } }
            assertNotNull("the user is asked", ask)
            assertEquals(c2, ask!!.chatId)
            assertEquals("the free one is first", "Sandbox 1", ask!!.options.first().sb.name)
            assertEquals(SandboxPool.PICKING, app.window.pending(c2)!!.content)
            assertFalse(app.window.poll(c2))
            assertEquals("nothing started while asking", 0, a.starts.size + b.starts.size - 1)
            // the user types the answer in the chat
            assertTrue(app.sandboxes.answerByText(c2, "jo khali hai"))
            sending.await()
            finish(c2)
            assertEquals(1, a.starts.size); assertEquals(1, b.starts.size)
            assertTrue(dao.messagesOnce(c2).any { it.role == "assistant" && it.content == "Done on A" })

            // 3) chat 1 again: its own sandbox is busy now, the user picks it anyway (its files are there)
            val more = MessageEntity(Ids.id(), c1, "user", "and deploy", Ids.now())
            dao.upsertMessage(more)
            val again = async(Dispatchers.IO) { app.window.submit(c1) }
            var ask2: SandboxPool.Ask? = null
            repeat(750) { if (ask2 == null) { ask2 = app.sandboxes.ask.value; if (ask2 == null) Thread.sleep(20) } }
            assertNotNull(ask2)
            assertTrue(ask2!!.options.single { it.sb.id == "b" }.mine)
            app.sandboxes.resolve(ask2!!.id, "b")
            again.await()
            finish(c1)
            assertEquals(2, b.starts.size)

            // 4) its sandbox is free again: no question at all
            b.busy = 0
            dao.upsertMessage(MessageEntity(Ids.id(), c1, "user", "thanks, one more", Ids.now()))
            app.window.submit(c1)
            assertNull(app.sandboxes.ask.value)
            finish(c1)
            assertEquals(3, b.starts.size); assertEquals(1, a.starts.size)

            // 5) Stop while the question is open: the question goes away and nothing is started
            a.busy = 1; b.busy = 1
            val c3 = chat("third")
            val third = async(Dispatchers.IO) { app.window.submit(c3) }
            repeat(750) { if (app.sandboxes.ask.value == null) Thread.sleep(20) }
            assertNotNull(app.sandboxes.ask.value)
            app.window.cancel(c3)
            third.await()
            assertNull(app.sandboxes.ask.value)
            assertNull(app.window.pending(c3))
            assertEquals(4, a.starts.size + b.starts.size)

            // 6) the sandbox a waiting task is on is removed: the chat says so instead of asking another machine
            a.busy = 0; b.busy = 0
            dao.upsertMessage(MessageEntity(Ids.id(), c1, "user", "last one", Ids.now()))
            app.window.submit(c1)
            assertNotNull(app.window.pending(c1)?.toolCallId)
            app.extras.removeSandbox("b")
            assertTrue(app.window.poll(c1))
            assertTrue(dao.messagesOnce(c1).last().content.contains("The sandbox this chat worked on was removed"))
        } finally { a.stop(); b.stop(); llm.shutdown() }
    } }

    /** the sandbox's server restarts (it was just updated) while a task is sent and read: the task waits for it and ends normally */
    @Test fun a_restarting_sandbox_never_ends_a_task() { runBlocking {
        val app = ApplicationProvider.getApplicationContext<App>(); val a = FakeSandbox("A")
        val llm = MockWebServer().apply { enqueue(MockResponse().setBody("{}")); start() }
        try {
            app.store.setSupabase("", "", false); app.store.upsertProvider(Provider("p", "T", llm.url("/v1").toString().trimEnd('/'), "k", models = listOf("m"), defaultModel = "m")); app.store.select("p", "m")
            app.extras.extraSandboxes.value.forEach { app.extras.removeSandbox(it.id) }
            app.extras.setSandboxUrl(a.url); app.window.online = { true }; app.window.schedule = {}
            val dao = app.db.dao(); val id = Ids.id()
            dao.upsertChat(ChatEntity(id, "Game", Ids.now(), Ids.now(), titled = true)); dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "build it", Ids.now()))
            a.away.set(2); app.window.submit(id)
            assertEquals("waiting, not failed", 0, dao.messagesOnce(id).count { it.isError })
            assertFalse(app.window.poll(id)); assertNotNull(app.window.pending(id))
            a.away.set(0); repeat(3) { if (a.starts.isEmpty()) app.window.poll(id) }
            assertEquals(1, a.starts.size)
            if (app.window.pending(id) != null) { a.away.set(1); assertFalse(app.window.poll(id)) }
            repeat(50) { if (app.window.pending(id) != null) { app.window.poll(id); Thread.sleep(30) } }
            val all = dao.messagesOnce(id); assertTrue(all.any { it.content == "Done on A" }); assertTrue(all.none { it.isError || "<html" in it.content })
        } finally { a.stop(); llm.shutdown(); app.extras.setSandboxUrl("") }
    } }

    @Test fun web_pages_never_reach_the_chat_as_errors() {
        val page = "<!DOCTYPE html><html><head><title>Bad gateway</title></head></html>"
        assertTrue(com.aura.agent.net.CloudClient.refused(502, page) is java.io.IOException)
        assertTrue(com.aura.agent.net.CloudClient.refused(404, "<html>ERR_NGROK_3200 offline</html>") is java.io.IOException)
        assertEquals("Cloud 500: Bad gateway", com.aura.agent.net.CloudClient.refused(500, page).message)
        assertEquals("Cloud 502: {\"error\":\"x\"}", com.aura.agent.net.CloudClient.refused(502, "{\"error\":\"x\"}").message)
    }
}
