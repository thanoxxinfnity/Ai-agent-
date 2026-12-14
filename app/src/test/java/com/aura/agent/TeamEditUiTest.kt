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

/** A team is changed and deleted from the team sheet: an older team with roles comes back as a name and members only. */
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
}
