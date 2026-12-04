package com.aura.agent

import androidx.compose.ui.test.*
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
class HandoffTest {
    private fun clean(app: com.aura.agent.App, key: String) { app.extras.clearNotes(key) }

    @Test fun a_finished_run_leaves_a_handoff_with_what_was_asked_changed_and_what_is_next() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += m.tool("edit_file_diff", "{\"repo\":\"r\",\"path\":\"src/A.kt\",\"search\":\"    println(\\\"hello\\\")\",\"replace\":\"    println(\\\"hello world\\\")\"}")
        m.script += m.text("I changed x to 2 in A.kt.")
        val r = Env.run(app, "please change x to 2", repo = "octo/r")
        val h = app.extras.handoffFor("octo/r")
        assertNotNull(h)
        assertTrue(h!!.text, h.text.contains("Asked: please change x to 2") && h.text.contains("Result: I changed x to 2 in A.kt.") && h.text.contains("Changed: src/A.kt") && h.text.contains("Next:"))
        clean(app, "octo/r")
    }

    @Test fun the_next_session_of_the_same_project_gets_the_handoff_and_the_decisions_in_its_instructions() {
        val m = Mock().start(); val app = Env.setup(m)
        app.extras.setHandoff("octo/r", "Last session (1 Jan)\nAsked: set up CI\nResult: CI added\nNext: ask the user")
        app.extras.addDecision(DecisionNote("d1", "octo/r", "Use Room, not SQLDelight", "already in the project"))
        app.extras.addDecision(DecisionNote("d2", "octo/r", "Do not use Gradle 9", "the build broke", rejected = true))
        m.script += m.text("ok")
        Env.run(app, "continue", repo = "octo/r")
        val sys = m.mainRequests.first { it.contains("\"messages\"") }
        assertTrue(sys, sys.contains("Notes from earlier sessions on this project") && sys.contains("Asked: set up CI"))
        assertTrue(sys.contains("Decisions made") && sys.contains("Use Room, not SQLDelight") && sys.contains("Tried and rejected") && sys.contains("Do not use Gradle 9"))
        clean(app, "octo/r")
        val m2 = Mock().start(); val app2 = Env.setup(m2)
        m2.script += m2.text("ok"); Env.run(app2, "hi", repo = "octo/other")
        assertFalse("another project sees none of it", m2.mainRequests.first { it.contains("\"messages\"") }.contains("Notes from earlier sessions"))
    }

    @Test fun the_agent_can_record_decisions_and_duplicates_and_workers_are_refused() {
        val m = Mock().start(); val app = Env.setup(m)
        val chat = "hd-chat"
        runBlocking { app.db.dao().upsertChat(ChatEntity(chat, "t", Ids.now(), Ids.now(), repo = "octo/r")) }
        fun ctx(ro: Boolean = false) = ToolCtx(app, chat, "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), approve = { _, _ -> true }, readOnly = ro)
        val a = runBlocking { Tools.execute(ctx(), "record_decision", """{"text":"Use Compose Material 3","why":"matches the app"}""") }
        assertTrue(a, a.startsWith("Decision noted"))
        assertTrue(runBlocking { Tools.execute(ctx(), "record_decision", """{"text":"Use Compose Material 3"}""") }.contains("Already noted"))
        assertTrue(runBlocking { Tools.execute(ctx(), "record_decision", """{"text":"Do not use XML layouts","kind":"rejected"}""") }.contains("rejected"))
        assertEquals(2, app.extras.decisionsFor("octo/r").size)
        assertTrue(runBlocking { Tools.execute(ctx(), "record_decision", """{"text":"x"}""") }.startsWith("ERROR"))
        assertTrue(runBlocking { Tools.execute(ctx(true), "record_decision", """{"text":"workers may not write notes"}""") }.startsWith("ERROR"))
        clean(app, "octo/r")
    }

    @Test fun a_stopped_run_with_an_error_says_so_in_the_next_step() {
        val text = Handoff.draft(listOf(MessageEntity("u", "c", "user", "build it", 1)), "u", "The provider is rate limiting requests", false, 0, false)
        assertTrue(text, text.contains("Stopped with: The provider is rate limiting") && text.contains("fix its cause"))
        val pending = Handoff.draft(listOf(MessageEntity("u", "c", "user", "plan it", 1), MessageEntity("a", "c", "assistant", "Plan: ...", 2)), "u", null, false, 0, true)
        assertTrue(pending, pending.contains("waiting for the user's approval"))
        assertEquals("", Handoff.block(null, emptyList()))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NotesUiTest : UiBase() {
    @Test fun the_chat_menu_shows_the_handoff_and_decisions_and_lets_them_be_removed() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = rule.activity.application as com.aura.agent.App
        val click = { n: SemanticsNodeInteraction -> n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
        runBlocking { app.db.dao().upsertChat(ChatEntity("nt1", "Notes chat", Ids.now(), Ids.now())) }
        app.extras.clearNotes("nt1")
        app.extras.setHandoff("nt1", "Last session (1 Jan)\nAsked: tidy up")
        app.extras.addDecision(DecisionNote("nd1", "nt1", "Keep the Room database", "it works", false))
        app.extras.addDecision(DecisionNote("nd2", "nt1", "Do not retry the plugin", "it crashed", true))
        rule.runOnUiThread { vm().openChat("nt1") }; rule.waitForIdle()
        click(rule.onNodeWithTag("chat-menu")); click(rule.onNodeWithTag("menu-notes"))
        assertTrue(text("Asked: tidy up")); assertTrue(text("Decided: Keep the Room database")); assertTrue(text("Rejected: Do not retry the plugin"))
        rule.onAllNodesWithTag("decision-delete")[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle()
        assertEquals(1, app.extras.decisionsFor("nt1").size)
        click(rule.onNodeWithTag("notes-clear"))
        assertNull(app.extras.handoffFor("nt1")); assertTrue(app.extras.decisionsFor("nt1").isEmpty())
    }
}
