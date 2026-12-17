package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A team is changed and deleted from the team sheet: an older team with roles comes back as a name and members only. Every team has a
 * name of its own, members can be renamed (each name once), and the chat's model chip shows the lead's model while the team works.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeamEditUiTest : UiBase() {
    private fun open(): App {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        app.store.setTheme("dark")
        app.extras.teams.value.forEach { app.extras.removeTeam(it.id) }
        app.extras.setActiveTeam("")
        app.store.upsertProvider(Provider("pt", "Test AI", "https://t.example/v1", "k", models = listOf("big-pro", "small-mini"), defaultModel = "big-pro"))
        app.store.select("pt", "big-pro")
        runBlocking {
            app.db.dao().upsertChat(ChatEntity("team-chat", "Build an app", Ids.now(), Ids.now(), titled = true))
            app.db.dao().upsertMessage(MessageEntity("tu1", "team-chat", "user", "build me a notes app", Ids.now()))
        }
        rule.runOnUiThread { vm().openChat("team-chat") }; rule.waitForIdle()
        return app
    }

    private fun teamRow() {
        rule.onNodeWithTag("model-chip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("team-row"))
        rule.waitForIdle()
    }

    @Test fun a_team_is_changed_and_deleted() {
        val app = open()
        app.extras.saveTeam(com.aura.agent.data.AiTeam("t-x", "Research desk", "Find facts", listOf(com.aura.agent.data.TeamMember("1", "Researcher", "Researcher", "Finds facts"))))
        teamRow()
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-Research desk-edit", useUnmergedTree = true).performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-name").assertTextContains("Research desk")
        rule.onNodeWithTag("member-name-0", useUnmergedTree = true).assertTextEquals("Researcher")
        rule.onNodeWithTag("member-add").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("pick-small-mini").performClick()
        rule.onNodeWithTag("picker-add").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-save").performClick(); rule.waitForIdle()
        val t = app.extras.teams.value.single()
        assertEquals(listOf("Researcher", "small-mini"), t.members.map { it.name })
        assertTrue("no saved roles", t.members.all { it.role.isEmpty() && it.instructions.isEmpty() })
        assertEquals("editing does not switch the team on", "", app.extras.activeTeam.value)
        rule.onNodeWithTag("team-Research desk-edit", useUnmergedTree = true).performClick(); rule.waitForIdle()
        rule.onNodeWithTag("member-remove-0").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("small-mini"), app.extras.teams.value.single().members.map { it.name })
        rule.onNodeWithTag("team-Research desk-edit", useUnmergedTree = true).performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("team-delete"))
        rule.onNodeWithTag("team-delete").performClick(); rule.waitForIdle()
        assertEquals("the first tap only asks", 1, app.extras.teams.value.size)
        rule.onNodeWithTag("team-delete").performClick(); rule.waitForIdle()
        assertTrue(app.extras.teams.value.isEmpty())
        app.store.setTheme("system")
    }

    private fun said(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")

    @Test fun a_name_is_used_once_and_members_are_renamed() {
        val app = open()
        // the screen's model may hold the app of the other test in this class: give both the same models and teams
        val ex = vm().extras
        for (e in listOf(app.extras, ex)) { e.teams.value.forEach { e.removeTeam(it.id) }; e.setActiveTeam("") }
        vm().store.upsertProvider(Provider("pt", "Test AI", "https://t.example/v1", "k", models = listOf("big-pro", "small-mini"), defaultModel = "big-pro")); vm().store.select("pt", "big-pro")
        ex.saveTeam(com.aura.agent.data.AiTeam("t-r", "Research desk", members = listOf(com.aura.agent.data.TeamMember("1", "Researcher"))))
        ex.saveTeam(com.aura.agent.data.AiTeam("t-c", "Coders", members = listOf(com.aura.agent.data.TeamMember("1", "Builder"), com.aura.agent.data.TeamMember("2", "Tester"))))
        teamRow()
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-list").performScrollToNode(hasTestTag("team-Coders")); rule.waitForIdle()
        rule.onNodeWithTag("team-Coders-edit", useUnmergedTree = true).performClick(); rule.waitForIdle()
        assertTrue("its own name is fine", rule.onAllNodesWithTag("team-name-taken", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("team-name").performTextClearance()
        rule.onNodeWithTag("team-name").performTextInput("research desk"); rule.waitForIdle()
        assertEquals("You already have a team named \"research desk\". Pick another name.", said("team-name-taken"))
        rule.onNodeWithTag("team-save").assertIsNotEnabled()
        rule.onNodeWithTag("team-name").performTextClearance()
        rule.onNodeWithTag("team-name").performTextInput("Auto team"); rule.waitForIdle()
        assertEquals("\"Auto team\" is the name of the built-in team. Pick another name.", said("team-name-taken"))
        rule.onNodeWithTag("team-name").performTextClearance()
        rule.onNodeWithTag("team-name").performTextInput("App coders"); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("team-name-taken", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("team-save").assertIsEnabled()
        // rename the Tester: a name another member has is refused
        rule.onNodeWithTag("member-rename-1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("member-rename-field").assertTextEquals("Tester")
        rule.onNodeWithTag("team-save").assertIsNotEnabled()
        rule.onNodeWithTag("member-rename-field").performTextClearance()
        rule.onNodeWithTag("member-rename-field").performTextInput("builder"); rule.waitForIdle()
        assertEquals("Another member is already called \"builder\".", said("member-rename-note"))
        rule.onNodeWithTag("member-rename-save").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("member-rename-field").assertExists()
        rule.onNodeWithTag("member-rename-field").performTextClearance()
        rule.onNodeWithTag("member-rename-field").performTextInput("Checker"); rule.waitForIdle()
        screenAll("build/team-member-rename.png")
        rule.onNodeWithTag("member-rename-save").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("member-name-1", useUnmergedTree = true).assertTextEquals("Checker")
        // tapping a member's name also renames it; cancel keeps the old name
        rule.onNodeWithTag("member-name-0", useUnmergedTree = true).performClick(); rule.waitForIdle()
        rule.onNodeWithTag("member-rename-field").performTextInput("x")
        rule.onNodeWithTag("member-rename-cancel").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("member-name-0", useUnmergedTree = true).assertTextEquals("Builder")
        // a lead on its own model
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("team-lead"))
        rule.onNodeWithTag("team-lead").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("lead-small-mini").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-save").assertIsEnabled().performClick(); rule.waitForIdle()
        val t = ex.teams.value.first { it.id == "t-c" }
        assertEquals("App coders", t.name)
        assertEquals(listOf("Builder", "Checker"), t.members.map { it.name })
        // while the team works the chip shows the lead's model: that is the model answering
        rule.onNodeWithTag("team-list").performScrollToNode(hasTestTag("team-App coders")); rule.waitForIdle()
        rule.onNodeWithTag("team-App coders").performClick(); rule.waitForIdle()
        assertEquals("t-c", ex.activeTeam.value)
        rule.onNodeWithTag("model-chip").assertTextContains("small-mini", substring = true)
        ex.setActiveTeam(""); rule.waitForIdle()
        rule.onNodeWithTag("model-chip").assertTextContains("big-pro", substring = true)
        app.store.setTheme("system")
    }
}
