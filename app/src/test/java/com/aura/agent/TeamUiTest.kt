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
 * "Team" in the model sheet: the AI alone, the Auto team, or a team the user makes: only a name (1 to 35 characters) and members
 * picked from the model list, many at once. A chip beside the model shows the team in use.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeamUiTest : UiBase() {
    private fun open(models: List<String> = listOf("big-pro", "small-mini", "acme/models/deep-coder")): App {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        app.store.setTheme("dark")
        // the screen's model may still hold the app of an earlier test in this class: clear the teams both see
        for (ex in listOf(app.extras, vm().extras)) { ex.teams.value.forEach { ex.removeTeam(it.id) }; ex.setActiveTeam("") }
        // the screen's model may hold another test's store: give both the same models
        for (st in listOf(app.store, vm().store)) { st.upsertProvider(Provider("pt", "Test AI", "https://t.example/v1", "k", models = models, defaultModel = "big-pro")); st.select("pt", "big-pro") }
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

    private fun countText() = rule.onNodeWithTag("team-name-count", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")

    @Test fun a_team_is_a_name_and_models_picked_at_once_and_shown_beside_the_model() {
        val app = open()
        teamRow()
        assertTrue(text("Off: one AI does everything"))
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        assertTrue(text("Work alone")); assertTrue(text("Auto team")); assertTrue(text("No teams yet"))
        assertTrue("the auto team shows its members and models", text("Builder") && text("big-pro"))
        rule.onNodeWithTag("team-new").performClick(); rule.waitForIdle()
        // a new team: only a name and members, nothing else to fill in
        assertTrue(text("New team")); assertTrue(text("No members yet"))
        assertTrue(text("Nothing about that is saved to the team: a new chat starts fresh."))
        assertTrue("no roles, goal or lead settings", rule.onAllNodesWithText("WHO LEADS").fetchSemanticsNodes().isEmpty() && rule.onAllNodesWithText("Role (optional)").fetchSemanticsNodes().isEmpty())
        assertEquals("0/35 · 1 to 35 characters", countText())
        rule.onNodeWithTag("team-save").assertIsNotEnabled()
        rule.onNodeWithTag("team-name").performTextInput("A".repeat(40))
        assertEquals("the name stops at 35 characters", "35/35", countText())
        rule.onNodeWithTag("team-name").performTextClearance()
        rule.onNodeWithTag("team-name").performTextInput("App builders")
        rule.onNodeWithTag("team-save").assertIsNotEnabled()   // still no members
        screenAll("build/team-editor.png")
        // Add members: the model list, many ticked at once
        rule.onNodeWithTag("member-add").performClick(); rule.waitForIdle()
        assertTrue(text("Tick every model you want on the team (up to 12 more)."))
        rule.onNodeWithTag("picker-add").assertIsNotEnabled()
        rule.onNodeWithTag("pick-acme/models/deep-coder").performClick()
        rule.onNodeWithTag("pick-big-pro").performClick(); rule.waitForIdle()
        assertTrue("the short model name, no provider path", text("deep-coder"))
        rule.onNodeWithTag("picker-add").assertTextContains("Add 2")
        screenAll("build/team-picker.png")
        rule.onNodeWithTag("picker-add").performClick(); rule.waitForIdle()
        assertEquals("in the order they were ticked", "deep-coder", rule.onNodeWithTag("member-name-0", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString(""))
        rule.onNodeWithTag("member-name-1", useUnmergedTree = true).assertTextEquals("big-pro")
        // once more: what is on the team shows as added and cannot be ticked again
        rule.onNodeWithTag("member-add").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("pick-big-pro").assertIsNotEnabled()
        assertTrue(text("Test AI · on the team"))
        rule.onNodeWithTag("pick-small-mini").performClick()
        rule.onNodeWithTag("picker-add").performClick(); rule.waitForIdle()
        assertTrue(text("MEMBERS  3/12"))
        rule.onNodeWithTag("member-remove-2").performClick(); rule.waitForIdle()
        assertTrue(text("MEMBERS  2/12"))
        screenAll("build/team-editor-members.png")
        // the lead: the chat's model until the user picks one of the models
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("team-lead"))
        rule.onNodeWithTag("team-lead-name", useUnmergedTree = true).assertTextEquals("The chat's model")
        rule.onNodeWithTag("team-lead").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("lead-picker").assertExists()
        rule.onNodeWithTag("lead-small-mini").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-lead-name", useUnmergedTree = true).assertTextEquals("small-mini")
        rule.onNodeWithTag("team-lead").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("lead-chat").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-lead-name", useUnmergedTree = true).assertTextEquals("The chat's model")
        rule.onNodeWithTag("team-lead").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("lead-big-pro").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-save").assertIsEnabled().performClick(); rule.waitForIdle()
        val ex = vm().extras
        val t = ex.teams.value.single()
        assertEquals("App builders", t.name)
        assertEquals(listOf("deep-coder", "big-pro"), t.members.map { it.name })
        assertEquals(listOf("acme/models/deep-coder", "big-pro"), t.members.map { it.model })
        assertTrue("nothing about who does what is saved", t.members.all { it.role.isEmpty() && it.instructions.isEmpty() } && t.leadAssigns)
        assertEquals("the lead the user picked", "pt" to "big-pro", t.leadProviderId to t.leadModel)
        assertEquals("a new team is put to work at once", t.id, ex.activeTeam.value)
        assertTrue("the list shows the lead and the members", text("Lead") && text("big-pro") && text("deep-coder"))
        rule.onNodeWithTag("team-App builders").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-chip").assertExists()
        // the chip opens the sheet; the Auto team and working alone are one tap away
        rule.onNodeWithTag("team-chip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-auto").performClick(); rule.waitForIdle()
        assertEquals("auto", ex.activeTeam.value)
        teamRow()
        assertTrue(text("Auto team · 3 members, led by the AI"))
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-off").performClick(); rule.waitForIdle()
        assertEquals("", ex.activeTeam.value)
        assertTrue("no chip while the AI works alone", rule.onAllNodesWithTag("team-chip").fetchSemanticsNodes().isEmpty())
        app.store.setTheme("system")
    }

    @Test fun the_picker_searches_and_stops_at_the_team_limit() {
        val app = open((1..14).map { "model-%02d".format(it) } + "big-pro")
        teamRow()
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-new").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-name").performTextInput("Big team")
        rule.onNodeWithTag("member-add").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("picker-search").performTextInput("model-")
        rule.waitForIdle()
        assertTrue("the search hides other models", rule.onAllNodesWithTag("pick-big-pro").fetchSemanticsNodes().isEmpty())
        for (n in 1..12) {
            val tag = "pick-model-%02d".format(n)
            rule.onNodeWithTag("member-picker").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).performClick(); rule.waitForIdle()
        }
        rule.onNodeWithTag("member-picker").performScrollToNode(hasTestTag("pick-model-13"))
        rule.onNodeWithTag("pick-model-13").assertIsNotEnabled()
        rule.onNodeWithTag("picker-add").assertTextContains("Add 12").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-add")); rule.waitForIdle()
        rule.onNodeWithTag("member-add").assertIsNotEnabled()
        assertTrue(text("The team is full"))
        rule.onNodeWithTag("team-save").performClick(); rule.waitForIdle()
        assertEquals(12, vm().extras.teams.value.single().members.size)
        app.store.setTheme("system")
    }
}
