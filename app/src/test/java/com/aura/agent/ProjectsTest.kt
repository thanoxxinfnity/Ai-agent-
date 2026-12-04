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
class ProjectsTest {
    private fun clear(app: com.aura.agent.App) { app.extras.projects.value.forEach { app.extras.removeProject(it.id) } }

    @Test fun projects_are_created_unique_edited_and_removed_with_their_chat_links() {
        val m = Mock().start(); val app = Env.setup(m); clear(app)
        val p = app.extras.addProject("Job search", "Help me find a job in Pune")!!
        assertEquals(p.id, app.extras.addProject("job SEARCH", "x")!!.id)   // same name, same project
        assertNull(app.extras.addProject("a", ""))
        app.extras.setChatProject("c1", p.id); app.extras.setChatProject("c2", p.id)
        assertEquals("Job search", app.extras.projectOf("c1")!!.name)
        app.extras.updateProject(p.id, "Job hunt", "New brief")
        assertEquals("Job hunt", app.extras.projectOf("c2")!!.name); assertEquals("New brief", app.extras.projectOf("c2")!!.instructions)
        app.extras.setChatProject("c2", null); assertNull(app.extras.projectOf("c2"))
        app.extras.removeProject(p.id); assertNull("removing a project frees its chats", app.extras.projectOf("c1")); assertTrue(app.extras.projects.value.isEmpty())
    }

    @Test fun the_projects_instructions_reach_the_agent_and_its_chats_share_notes() {
        val m = Mock().start(); val app = Env.setup(m); clear(app)
        val p = app.extras.addProject("Trip planning", "Always compare two options and mention the cost.")!!
        val key = "project:${p.id}"
        app.extras.setHandoff(key, "Last session (1 Jan)\nAsked: plan goa\nResult: 3 days planned")
        app.extras.addDecision(DecisionNote("pd1", key, "Travel by train", "cheaper", false))
        // a chat of the same project (no repository): its notes key is the project's
        val chat = "proj-chat-b"
        runBlocking { app.db.dao().upsertChat(ChatEntity(chat, "Manali", Ids.now(), Ids.now())); app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "now plan Manali", Ids.now())) }
        app.extras.setChatProject(chat, p.id)
        assertEquals(key, Handoff.keyFor(app, "", chat))
        m.script += m.text("ok")
        app.runner.start(chat)
        val end = System.currentTimeMillis() + 20000
        while (System.currentTimeMillis() < end && (app.runner.active.value.isNotEmpty() || m.mainRequests.none { it.contains("\"messages\"") })) Thread.sleep(30)
        val sys = m.mainRequests.first { it.contains("\"messages\"") }
        assertTrue(sys, sys.contains("belongs to the project") && sys.contains("Trip planning") && sys.contains("compare two options") && sys.contains("Asked: plan goa") && sys.contains("Travel by train"))
        app.extras.clearNotes(key); clear(app)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProjectsUiTest : UiBase() {
    private fun click(n: SemanticsNodeInteraction) { n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun a_chat_is_moved_into_a_new_project_from_its_menu_and_the_menu_filters_by_project() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = vm().appRef
        app.extras.projects.value.forEach { app.extras.removeProject(it.id) }
        runBlocking { app.db.dao().upsertChat(ChatEntity("pj1", "Alpha chat", Ids.now(), Ids.now())); app.db.dao().upsertChat(ChatEntity("pj2", "Beta chat", Ids.now(), Ids.now())) }
        rule.runOnUiThread { vm().openChat("pj1") }; rule.waitForIdle()
        click(rule.onNodeWithTag("chat-menu")); click(rule.onNodeWithTag("menu-project"))
        click(rule.onNodeWithTag("move-new"))
        rule.onNodeWithTag("project-name").performTextInput("Launch"); rule.onNodeWithTag("project-brief").performTextInput("Ship the app")
        click(rule.onNodeWithTag("project-save"))
        val p = app.extras.projects.value.single()
        assertEquals("Launch", p.name); assertEquals("Ship the app", p.instructions); assertEquals(p.id, app.extras.chatProject.value["pj1"])
        assertNull(app.extras.chatProject.value["pj2"])
    }

    @Test fun home_shows_the_panels_that_were_built_and_waiting_checks() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = vm().appRef
        app.extras.panels.value.forEach { Panels.delete(app, it.id) }
        val meta = Panels.save(app, null, "Habit streak", "<div>hi</div><script>1</script>").first!!
        app.extras.scheduled.value.forEach { app.extras.removeScheduled(it.id) }
        app.extras.addScheduled(ScheduledCheck("hs1", "x", System.currentTimeMillis() + 600_000, "look again"))
        rule.runOnUiThread { vm().openChat(null) }; rule.waitForIdle()
        assertTrue(text("Habit streak")); assertTrue(text("1 check(s) waiting"))
        click(rule.onNodeWithTag("home-panel", useUnmergedTree = true))
        assertTrue(text("Habit streak"))
        app.extras.removeScheduled("hs1"); Panels.delete(app, meta.id)
    }
}
