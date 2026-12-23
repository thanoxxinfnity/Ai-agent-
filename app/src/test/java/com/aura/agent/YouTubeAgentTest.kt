package com.aura.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.LinkReader
import com.aura.agent.agent.SandboxWindow
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A YouTube link in a message is read before the AI answers, in every mode, and shows as a step. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class YouTubeAgentTest {
    private val yt = FakeYouTube().start()
    @After fun tearDown() { runCatching { yt.server.shutdown() } }

    private fun bodies(m: Mock) = m.mainRequests.filter { it.contains("\"messages\"") && !it.contains("You write chat titles") && !it.contains("**Goal**") }

    @Test fun a_link_in_the_message_is_read_before_the_answer_and_shows_as_a_step() {
        val m = Mock().start(); val app = Env.setup(m); yt.use()
        m.script += m.text("It explains how rockets work.")
        val r = Env.run(app, "what is this video about? https://youtu.be/dQw4w9WgXcQ?si=x")
        val step = r.tools.single()
        assertEquals("youtube_info", step.toolName); assertTrue(step.toolCallId!!.startsWith(LinkReader.PREFIX)); assertFalse(step.isError)
        assertTrue(step.content, step.content.contains("YouTube video: How Rockets Work") && step.content.contains("Rockets push gas"))
        assertEquals("user, then the step, then the answer", listOf("user", "tool", "assistant"), r.msgs.filter { it.role in setOf("user", "tool", "assistant") }.map { it.role })
        val b = bodies(m)
        assertEquals("one model call: the video was read before it", 1, b.size)
        val msgs = Json.parseToJsonElement(b[0]).jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
        val note = msgs.last()
        assertEquals("the video goes to the model as part of the user's turn", "user", note["role"]!!.jsonPrimitive.content)
        assertTrue(note.toString(), note.toString().contains("Aura read the YouTube link") && note.toString().contains("In space there is no air"))
        assertTrue("no tool call the model never made", msgs.none { it["role"]?.jsonPrimitive?.content == "tool" })
        assertEquals("It explains how rockets work.", r.lastAssistant.content)
    }

    @Test fun with_a_gemini_key_the_video_is_watched_and_every_model_gets_what_was_seen() {
        val m = Mock().start(); val app = Env.setup(m); yt.use(); app.store.setVoiceKey("gem-key")
        val asked = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String?, String>>()
        val g = okhttp3.mockwebserver.MockWebServer()
        g.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                asked += Triple(request.path.orEmpty(), request.getHeader("x-goog-api-key"), request.body.readUtf8())
                // the first model is over its limit: the lighter one watches instead
                return if (asked.size == 1) okhttp3.mockwebserver.MockResponse().setResponseCode(429).setBody("{}")
                else okhttp3.mockwebserver.MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"hmm","thought":true},{"text":"[0:05] A red rocket stands on a beach."}]}}]}""")
            }
        }
        g.start(); val old = com.aura.agent.net.VideoWatch.base; com.aura.agent.net.VideoWatch.base = g.url("/v1beta").toString(); com.aura.agent.net.VideoWatch.clearCache()
        try {
            m.script += m.text("It is red.")
            val r = Env.run(app, "what colour is the rocket? https://youtu.be/dQw4w9WgXcQ")
            val step = r.tools.single().content
            assertTrue(step, step.contains("A red rocket stands on a beach") && step.contains("Rockets push gas") && !step.contains("hmm"))
            assertTrue("the chat's own model reads the notes", bodies(m)[0].contains("A red rocket stands on a beach"))
            val (path, key, body) = asked[1]
            assertTrue(path, path.endsWith(":generateContent") && path != asked[0].first); assertEquals("gem-key", key)
            assertTrue(body, body.contains("\"fileUri\":\"https://www.youtube.com/watch?v=dQw4w9WgXcQ\"") && body.contains("what colour is the rocket?"))
            app.extras.setYoutubeWatch(false); asked.clear()
            assertFalse(runBlocking { com.aura.agent.agent.LocalTools.youtube(app, "https://youtu.be/dQw4w9WgXcQ") }.contains("red rocket")); assertTrue(asked.isEmpty())
        } finally { com.aura.agent.net.VideoWatch.base = old; g.shutdown() }
        assertEquals("the newer kind of answer is read too", "Hi", com.aura.agent.net.VideoWatch.textOf("""{"steps":[{"type":"model_output","content":[{"type":"text","text":"Hi"}]}]}"""))
    }

    @Test fun switched_off_nothing_is_read_but_the_ai_can_still_call_the_tool() {
        val m = Mock().start(); val app = Env.setup(m); yt.use(); app.extras.setYoutubeAuto(false)
        m.script += m.tool("youtube_info", """{"url":"https://www.youtube.com/watch?v=dQw4w9WgXcQ"}""")
        m.script += m.text("Read it myself.")
        val r = Env.run(app, "https://youtu.be/dQw4w9WgXcQ")
        val step = r.tools.single()
        assertFalse("the model asked for this one", step.toolCallId!!.startsWith(LinkReader.PREFIX))
        assertTrue(step.content.contains("Space Lab"))
        assertTrue("its result goes back as a normal tool result", bodies(m)[1].contains("\"role\":\"tool\"") && bodies(m)[1].contains("Rockets push gas"))
    }

    @Test fun a_video_that_cannot_be_read_is_reported_and_the_answer_still_comes() {
        val m = Mock().start(); val app = Env.setup(m); yt.use(); yt.privateVideo = true
        m.script += m.text("I could not open that video.")
        val r = Env.run(app, "summarise youtu.be/dQw4w9WgXcQ please")
        assertTrue(r.tools.single().isError)
        assertTrue(bodies(m)[0].contains("could not"))
        assertEquals("I could not open that video.", r.lastAssistant.content)
    }

    @Test fun only_new_links_are_read_and_at_most_three() {
        val chat = "c"
        val u1 = MessageEntity("u1", chat, "user", "https://youtu.be/aaaaaaaaaaa", 1)
        val step = MessageEntity("s1", chat, "tool", "YouTube video: A", 2, toolCallId = LinkReader.callId("u1", "aaaaaaaaaaa"), toolName = "youtube_info")
        val answer = MessageEntity("a1", chat, "assistant", "It is about A.", 3)
        val u2 = MessageEntity("u2", chat, "user", "and youtu.be/bbbbbbbbbbb youtu.be/ccccccccccc youtu.be/ddddddddddd youtu.be/eeeeeeeeeee, also youtu.be/aaaaaaaaaaa", 4)
        assertTrue("answered already", LinkReader.todo(listOf(u1, step, answer)).isEmpty())
        assertEquals(listOf("bbbbbbbbbbb", "ccccccccccc", "ddddddddddd"), LinkReader.todo(listOf(u1, step, answer, u2)).map { it.id.takeLast(11) })
        assertEquals("a link with no answer yet is read on the next run", 1, LinkReader.todo(listOf(u1)).size)
    }

    @Test fun window_mode_sends_the_video_with_the_message() {
        val u = MessageEntity("u", "c", "user", "about youtu.be/dQw4w9WgXcQ?", 1)
        val step = MessageEntity("s", "c", "tool", "YouTube video: How Rockets Work\nTranscript (...):\n[0:01] Rockets push gas", 2, toolCallId = LinkReader.callId("u", "dQw4w9WgXcQ"), toolName = "youtube_info", toolArgs = "{}")
        val h = SandboxWindow.history(listOf(u, step), resume = false)
        assertEquals(listOf("user", "user"), h.map { it.jsonObject["role"]!!.jsonPrimitive.content })
        assertTrue(h[1].toString().contains("Rockets push gas"))
        assertFalse("not squeezed into the step list", h.toString().contains("Steps I already took"))
        // a message sent while the sandbox works carries the video text too
        val c = SandboxWindow.withExtra(buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", "hi") }); add(buildJsonObject { put("type", "image_url") }) }, "VIDEO")
        assertEquals("hi\n\nVIDEO", c!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive("hi\n\nVIDEO"), SandboxWindow.withExtra(JsonPrimitive("hi"), "VIDEO"))
        assertNull(SandboxWindow.withExtra(null, "VIDEO"))
    }

    @Test fun gateway_mode_reads_the_video_on_the_phone_and_sends_it_with_the_task() {
        val m = Mock().start(); val app = Env.setup(m); yt.use()
        val g = FakeGateway().start(); app.extras.setGatewayUrl(g.url); app.extras.setCloudMcpUrl("")
        app.cloud.online = { true }; app.cloud.schedule = { }
        val dao = app.db.dao(); val id = Ids.id()
        runBlocking {
            dao.upsertChat(com.aura.agent.data.ChatEntity(id, "New chat", Ids.now(), Ids.now()))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "explain https://www.youtube.com/watch?v=dQw4w9WgXcQ", Ids.now()))
            app.cloud.submit(id)
        }
        val sent = g.bodies.single()["messages"]!!.jsonArray.map { it.jsonObject }
        assertTrue(sent.toString(), sent.last()["role"]!!.jsonPrimitive.content == "user" && sent.last()["content"]!!.jsonPrimitive.content.contains("Rockets push gas"))
        assertTrue("the step is in the chat", runBlocking { dao.messagesOnce(id) }.any { LinkReader.isAuto(it) && !it.isError })
        g.server.shutdown()
    }
}
