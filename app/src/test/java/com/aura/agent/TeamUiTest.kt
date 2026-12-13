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

/** "Team" in the model sheet: the AI alone, the Auto team, or a team the user makes from a template, with a chip beside the model. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeamUiTest : UiBase() {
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

    @Test fun a_team_is_made_from_a_template_picked_and_shown_beside_the_model() {
        val app = open()
        teamRow()
        assertTrue(text("Off: one AI does everything"))
        screenAll("build/team-row.png")
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        assertTrue(text("Work alone")); assertTrue(text("Auto team")); assertTrue(text("No teams yet"))
        assertTrue("the auto team shows its members and models", text("Builder") && text("big-pro"))
        screenAll("build/team-sheet.png")
        rule.onNodeWithTag("team-new").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-tpl-tpl-app").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("member-name-0").assertTextEquals("Planner")
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-model-0"))
        rule.onNodeWithTag("member-model-0").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-model-list"))
        rule.onAllNodesWithText("big-pro", useUnmergedTree = true).filterToOne(hasAnyAncestor(hasTestTag("member-model-list"))).performClick(); rule.waitForIdle()
        screenAll("build/team-editor.png")
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-name-1"))
        rule.onNodeWithTag("member-name-1").assertTextEquals("Coder")
        rule.onNodeWithTag("team-save").performClick(); rule.waitForIdle()
        val t = app.extras.teams.value.single()
        assertEquals("App builders", t.name)
        assertEquals(listOf("Planner", "Coder", "Tester"), t.members.map { it.name })
        assertEquals("pt" to "big-pro", t.members[0].providerId to t.members[0].model)
        assertTrue("only the coder changes things", t.members.map { it.canChange } == listOf(false, true, false))
        assertEquals("a new team is put to work at once", t.id, app.extras.activeTeam.value)
        rule.onNodeWithTag("team-App builders").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-chip").assertExists()
        assertTrue(text("App builders"))
        // the chip opens the sheet; the Auto team and working alone are one tap away
        rule.onNodeWithTag("team-chip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-auto").performClick(); rule.waitForIdle()
        assertEquals("auto", app.extras.activeTeam.value)
        assertTrue(text("Auto team"))
        teamRow()
        assertTrue(text("Auto team · 3 members, led by the AI"))
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-off").performClick(); rule.waitForIdle()
        assertEquals("", app.extras.activeTeam.value)
        assertTrue("no chip while the AI works alone", rule.onAllNodesWithTag("team-chip").fetchSemanticsNodes().isEmpty())
        app.store.setTheme("system")
    }
}
