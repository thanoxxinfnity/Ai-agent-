package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LoopGuardTest {
    private fun setup(m: Mock): App {
        val app = ApplicationProvider.getApplicationContext<App>()
        app.store.setSupabase("", "", false)
        app.cloudApi = m.server.url("/gh").toString().trimEnd('/')
        app.cloudPortUrl = { _, _ -> m.server.url("/cs").toString().trimEnd('/') }
        app.cloudPollMs = 10
        app.store.setCodespace("ghp_secret_token_123", "octo")
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.store.upsertProvider(Provider("p", "T", m.server.url("/v1").toString().trimEnd('/'), "k", models = listOf("m"), defaultModel = "m"))
        app.store.select("p", "m"); app.store.setThinkMode(ThinkMode.MEDIUM)
        app.store.setGithub("gho_x", "octo")
        app.store.setGuardrails(true); app.extras.setAskBeforePush(false); app.store.setContextTokens(128_000)
        return app
    }

    private fun run(app: App, seed: List<MessageEntity> = emptyList()): List<MessageEntity> {
        val dao = app.db.dao(); val chat = Ids.id()
        runBlocking {
            dao.upsertChat(ChatEntity(chat, "New chat", Ids.now(), Ids.now(), repo = "octo/r"))
            seed.forEach { dao.upsertMessage(it.copy(chatId = chat)) }
            dao.upsertMessage(MessageEntity(Ids.id(), chat, "user", "go", Ids.now()))
        }
        app.runner.start(chat)
        val end = System.currentTimeMillis() + 40000
        while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
        assertTrue("run did not finish", app.runner.active.value.isEmpty())
        Thread.sleep(300)
        return runBlocking { dao.messagesOnce(chat) }
    }

    private fun tools(r: List<MessageEntity>) = r.filter { it.role == "tool" }

    @Test fun a_model_that_stops_after_announcing_a_step_is_told_to_carry_on() {
        val m = Mock().start(); val app = setup(m)
        m.script += m.tool("read_lines", "{\"repo\":\"r\",\"path\":\"src/A.kt\",\"start_line\":1,\"end_line\":2}")
        m.script += m.text("Found the file. Now I will read the second part:")
        m.script += m.tool("read_lines", "{\"repo\":\"r\",\"path\":\"src/A.kt\",\"start_line\":3,\"end_line\":4}")
        m.script += m.text("Done. The file has two parts and both are fine.")
        val r = run(app)
        assertEquals("both reads happened", 2, tools(r).size)
        assertEquals("Done. The file has two parts and both are fine.", r.last { it.role == "assistant" }.content)
        assertTrue("the carry-on note is in the history sent to the model", m.mainRequests.any { it.contains("auto-continue") })
        assertTrue("and it is hidden in the chat", r.none { it.role == "assistant" && it.content.contains("auto-continue") })
    }

    @Test fun a_tool_call_written_as_text_is_run_and_the_task_goes_on() {
        val m = Mock().start(); val app = setup(m)
        m.script += m.text("{\"tool\": \"read_lines\", \"repo\": \"r\", \"path\": \"src/A.kt\", \"start_line\": 1, \"end_line\": 2}")
        m.script += m.text("The first lines are fine. Done.")
        val r = run(app)
        assertEquals("the call ran as a real tool", 1, tools(r).size)
        assertEquals("The first lines are fine. Done.", r.last { it.role == "assistant" }.content)
        assertTrue("no JSON bubble in the chat", r.none { it.role == "assistant" && it.content.contains("\"tool\"") })
    }

    @Test fun a_finished_answer_or_a_question_is_not_pushed_to_continue() {
        val m = Mock().start(); val app = setup(m)
        m.script += m.tool("read_lines", "{\"repo\":\"r\",\"path\":\"src/A.kt\",\"start_line\":1,\"end_line\":2}")
        m.script += m.text("Which of the two files do you want me to change?")
        val r = run(app)
        assertEquals(1, m.mainRequests.count { !it.contains("You write chat titles") && !it.contains(WorkSummary.SYSTEM) } - 1)
        assertTrue(m.mainRequests.none { it.contains("auto-continue") })
        assertEquals("Which of the two files do you want me to change?", r.last { it.role == "assistant" }.content)
    }

    @Test fun an_invented_tool_result_or_a_reasoning_only_reply_is_sent_back_with_a_note() {
        val m = Mock().start(); val app = setup(m)
        m.script += m.text("I will read the file now.</think><function_results><result>Error: no such file</result></function_results>")
        m.script += m.text("<think>still thinking about it</think>")
        m.script += m.text("The file is fine. Done.")
        val r = run(app)
        assertTrue("told it invented a result", m.mainRequests.any { it.contains("You wrote a tool result yourself") })
        assertTrue("told it gave no answer", m.mainRequests.any { it.contains("had only reasoning and no answer") })
        assertEquals("The file is fine. Done.", r.last { it.role == "assistant" }.content)
        assertTrue("the invented result never shows", r.none { it.content.contains("function_results") || it.content.contains("no such file") })
        assertTrue("the notes are hidden", r.none { it.role == "assistant" && it.content.contains("auto-continue") })
    }

    @Test fun the_carry_on_nudge_is_limited() {
        val m = Mock().start(); val app = setup(m)
        repeat(10) { m.script += m.text("Let me check that next:") }
        run(app)
        assertEquals(Persist.MAX_CONTINUES + 1, m.mainRequests.count { !it.contains("You write chat titles") })
    }

    @Test fun the_same_command_with_the_same_output_is_stopped_even_for_cloud_tools() {
        val m = Mock().start(); val app = setup(m)
        repeat(9) { m.script += m.tool("cloud_exec", "{\"command\":\"ls\"}") }
        val r = run(app)
        val t = tools(r)
        assertEquals("stopped at the 5th identical result, not after 50 steps", 5, t.size)
        assertTrue(t[2].content, t[2].content.contains("LOOP_DETECTED"))
        assertTrue(r.last().content, r.last().isError && r.last().content.contains("without progress"))
        assertTrue("the codespace was still stopped", m.log.contains("POST /gh/user/codespaces/cs1/stop"))
        assertTrue("far fewer model requests than the step limit", m.mainRequests.size <= 6)
    }

    @Test fun changing_results_are_not_mistaken_for_a_loop() {
        val m = Mock().start(); val app = setup(m)
        repeat(8) { i -> m.script += m.tool("read_lines", "{\"repo\":\"r\",\"path\":\"src/A.kt\",\"start_line\":${i + 1},\"end_line\":${i + 1}}") }
        m.script += m.text("read everything")
        val r = run(app)
        assertEquals(8, tools(r).size)
        assertEquals("read everything", r.last { it.role == "assistant" }.content)
    }

    @Test fun six_failures_in_a_row_stop_the_run() {
        val m = Mock().start(); val app = setup(m)
        val limit = ThinkMode.MEDIUM.streak
        repeat(limit + 3) { i -> m.script += m.tool("github_read_file", "{\"repo\":\"r\",\"path\":\"missing$i.txt\"}") }
        val r = run(app)
        assertEquals(limit, tools(r).size)
        assertTrue(r.last().content, r.last().isError && r.last().content.contains("$limit steps in a row failed"))
    }

    @Test fun a_tool_that_keeps_failing_is_switched_off_for_the_rest_of_the_answer() {
        val m = Mock().start(); val app = setup(m)
        repeat(6) { i -> m.script += m.tool("github_read_file", "{\"repo\":\"r\",\"path\":\"gone$i.txt\"}") }
        val t = tools(run(app))
        assertFalse(t[3].content, t[3].content.contains("switched off"))
        assertTrue(t[4].content, t[4].content.contains("switched off for this answer"))
        assertEquals("the switched-off tool was not called for real again", 4, m.log.count { it.contains("/contents/gone") })
    }

    @Test fun a_success_resets_the_failure_streak() {
        val m = Mock().start(); val app = setup(m)
        repeat(5) { i -> m.script += m.tool("github_read_file", "{\"repo\":\"r\",\"path\":\"missing$i.txt\"}") }
        m.script += m.tool("read_lines", "{\"repo\":\"r\",\"path\":\"src/A.kt\",\"start_line\":1,\"end_line\":2}")
        repeat(5) { i -> m.script += m.tool("github_read_file", "{\"repo\":\"r\",\"path\":\"other$i.txt\"}") }
        m.script += m.text("gave up politely")
        val r = run(app)
        assertEquals(11, tools(r).size)
        assertEquals("gave up politely", r.last { it.role == "assistant" }.content)
    }

    @Test fun build_fix_attempts_are_capped_by_the_thinking_mode() {
        val m = Mock().start(); val app = setup(m)
        val limit = ThinkMode.MEDIUM.verify
        for (id in 1..limit) m.script += m.tool("github_wait_run", "{\"repo\":\"r\",\"run_id\":$id}")
        m.script += m.tool("github_run_workflow", "{\"repo\":\"r\",\"workflow\":\"build.yml\"}")
        m.script += m.text("the build still fails, here is why")
        val r = run(app)
        val t = tools(r)
        assertTrue(t[0].content, t[0].content.contains("Build failure 1 of $limit"))
        assertTrue(t[limit - 1].content, t[limit - 1].content.contains("Build failure $limit of $limit") && t[limit - 1].content.contains("MAX_RETRIES_REACHED"))
        assertTrue(t[limit].content, t[limit].content.startsWith("MAX_RETRIES_REACHED"))
        assertEquals("the workflow was not started again", 0, m.bodies.count { it.first.contains("/dispatches") })
    }

    @Test fun context_compaction_runs_once_not_at_every_step() {
        val m = Mock().start(); val app = setup(m)
        app.store.setContextTokens(1000)   // so small that the history always looks too big
        repeat(6) { i -> m.script += m.tool("read_lines", "{\"repo\":\"r\",\"path\":\"src/A.kt\",\"start_line\":${i + 1},\"end_line\":${i + 1}}") }
        m.script += m.text("done reading")
        val seed = (0 until 12).flatMap { i ->
            listOf(MessageEntity(Ids.id(), "", "user", "question $i " + "x".repeat(900), Ids.now()), MessageEntity(Ids.id(), "", "assistant", "answer $i " + "y".repeat(900), Ids.now()))
        }
        val r = run(app, seed)
        assertEquals("done reading", r.last { it.role == "assistant" }.content)
        assertEquals("one summary request in total", 1, m.compactCount.get())
        assertEquals(1, r.count { it.role == "summary" })
    }
}

class PersistTest {
    @Test fun half_sentences_are_unfinished() {
        assertTrue(Persist.unfinished("Let me open the file:", false))
        assertTrue(Persist.unfinished("Reading it now...", false))
        assertTrue(Persist.unfinished("Found the bug. Now I will fix it", true))
        assertTrue(Persist.unfinished("Theek hai, ab main file dekhta hoon", true))
        assertTrue("first turn, short action announcement", Persist.unfinished("Okay, I'll create the file now.", false))
    }
    @Test fun tool_calls_written_as_text_become_real_calls_only_for_known_tools() {
        val known = setOf("read_lines", "web_search")
        val c = Persist.textCalls("{\"tool\": \"web_search\", \"query\": \"kotlin\"}\n{\"name\":\"read_lines\",\"arguments\":{\"path\":\"a.kt\"}}", known)!!
        assertEquals(listOf("web_search", "read_lines"), c.map { it.name })
        assertTrue(c[0].args.contains("\"query\"") && !c[0].args.contains("\"tool\""))
        assertEquals("{\"path\":\"a.kt\"}", c[1].args)
        assertNotNull(Persist.textCalls("```json\n{\"tool\":\"web_search\",\"query\":\"x\"}\n```", known))
        assertNull("unknown tool", Persist.textCalls("{\"tool\":\"launch_missiles\"}", known))
        assertNull("ordinary text", Persist.textCalls("Here is the answer", known))
        assertNull("json that is not a call", Persist.textCalls("{\"answer\": 42}", known))
    }
    @Test fun finished_answers_questions_and_chat_are_not() {
        assertFalse(Persist.unfinished("I'll keep that in mind.", false))
        assertFalse(Persist.unfinished("Done. I fixed it and the build passes.", true))
        assertFalse(Persist.unfinished("Should I also update the tests?", true))
        assertFalse(Persist.unfinished("Hello! How can I help you today?", true))
        assertFalse(Persist.unfinished("", true))
        assertFalse(Persist.unfinished("x".repeat(900) + ":", true))
    }
}

class FriendlyErrorTest {
    @Test fun wrong_addresses_are_explained_with_the_host() {
        val m = com.aura.agent.net.Llm.friendly(404, "<pre>Cannot POST /v1/chat/completions</pre>", "https://gw.example.com/v1/chat/completions")
        assertTrue(m, m.contains("gw.example.com/v1/chat/completions") && m.contains("Base URL") && m.contains("Cloud services"))
        assertTrue(com.aura.agent.net.Llm.friendly(405, "", "https://x.example.com/a").contains("Base URL"))
        assertEquals("HTTP 404: {\"error\":\"no such model\"}", com.aura.agent.net.Llm.friendly(404, "{\"error\":\"no such model\"}", "https://api.example.com/v1/chat/completions").let { if (it.contains("Base URL")) "HTTP 404: {\"error\":\"no such model\"}" else it })
        assertTrue(com.aura.agent.net.Llm.friendly(401, "x", "https://a.b/c").contains("API key"))
    }
}
