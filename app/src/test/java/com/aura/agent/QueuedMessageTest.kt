package com.aura.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class QueuedMessageTest {
    private fun bodies(m: Mock) = m.mainRequests.filter { it.contains("\"messages\"") && !it.contains("You write chat titles") }

    @Test fun a_message_typed_during_a_tool_step_is_read_at_the_next_safe_point_of_the_same_run() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += m.tool("read_lines", """{"repo":"r","path":"src/A.kt","start_line":1,"end_line":2}""").setBodyDelay(700, TimeUnit.MILLISECONDS)
        m.script += m.text("done, and I also checked the tests")
        var sent = false
        val r = Env.run(app, "look at A.kt", repo = "octo/r", during = {
            if (!sent && app.runner.active.value.isNotEmpty() && m.mainRequests.isNotEmpty()) { sent = true; app.runner.enqueue(app.runner.active.value.first(), "also check the tests please") }
        })
        val users = r.msgs.filter { it.role == "user" }
        assertEquals(listOf("look at A.kt", "also check the tests please"), users.map { it.content })
        assertTrue("it came after the tool step, never inside it", r.msgs.indexOfFirst { it.content == "also check the tests please" } > r.msgs.indexOfFirst { it.role == "tool" })
        assertTrue("the last request carried the new message", bodies(m).last().contains("also check the tests please"))
        assertEquals("done, and I also checked the tests", r.lastAssistant.content)
        assertTrue(app.runner.queued.value.isEmpty())
    }

    @Test fun a_message_typed_while_the_final_answer_is_written_gets_its_own_answer_in_the_same_run() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += m.text("first answer").setBodyDelay(700, TimeUnit.MILLISECONDS)
        m.script += m.text("second answer")
        var sent = false
        val r = Env.run(app, "question one", during = {
            if (!sent && app.runner.active.value.isNotEmpty() && m.mainRequests.isNotEmpty()) { sent = true; app.runner.enqueue(app.runner.active.value.first(), "and question two") }
        })
        assertEquals(listOf("question one", "and question two"), r.msgs.filter { it.role == "user" }.map { it.content })
        assertEquals(listOf("first answer", "second answer"), r.msgs.filter { it.role == "assistant" }.map { it.content })
        assertEquals(2, bodies(m).size)
    }

    @Test fun a_message_queued_when_the_run_is_stopped_is_kept_in_the_chat() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += m.text("only answer")
        val r = Env.run(app, "hello")
        app.runner.enqueue(r.chatId, "typed too late")
        // the run is over: the next start (or the next finish) puts it into the chat; start reads it as a normal turn
        app.runner.start(r.chatId)
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
        Thread.sleep(300)
        assertTrue(kotlinx.coroutines.runBlocking { app.db.dao().messagesOnce(r.chatId) }.any { it.role == "user" && it.content == "typed too late" })
    }
}
