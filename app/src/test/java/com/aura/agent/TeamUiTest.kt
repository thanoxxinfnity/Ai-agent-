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
        // the screen's model may still hold the app of an earlier test in this class: clear the teams both see
        for (ex in listOf(app.extras, vm().extras)) { ex.teams.value.forEach { ex.removeTeam(it.id) }; ex.setActiveTeam("") }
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
        // a blank new team: the lead has a box of its own, and the one member's card is open
        assertTrue(text("WHO LEADS")); assertTrue(text("Team lead"))
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-name-0"))
        rule.onNodeWithTag("member-name-0").assertExists()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("team-name"))
        rule.onNodeWithTag("team-tpl-tpl-app").performClick(); rule.waitForIdle()
        // from a template the members fold into short rows
        assertTrue(rule.onAllNodesWithTag("member-name-0").fetchSemanticsNodes().isEmpty())
        // who leads: the lead's own model and how it should lead
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("lead-model"))
        rule.onNodeWithTag("lead-model").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-model-list"))
        rule.onAllNodesWithText("small-mini", useUnmergedTree = true).filterToOne(hasAnyAncestor(hasTestTag("member-model-list"))).performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("lead-note"))
        rule.onNodeWithTag("lead-note").performTextInput("Plan first, then hand out the work.")
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("team-lead"))
        screenAll("build/team-editor-lead.png")
        // a member opens with a tap; only one is open at a time
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-head-0"))
        rule.onNodeWithTag("member-head-0").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-name-0"))
        rule.onNodeWithTag("member-name-0").assertTextEquals("Planner")
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-model-0"))
        rule.onNodeWithTag("member-model-0").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-model-list"))
        rule.onAllNodesWithText("big-pro", useUnmergedTree = true).filterToOne(hasAnyAncestor(hasTestTag("member-model-list"))).performClick(); rule.waitForIdle()
        screenAll("build/team-editor.png")
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-head-1"))
        rule.onNodeWithTag("member-head-1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-name-1"))
        rule.onNodeWithTag("member-name-1").assertTextEquals("Coder")
        assertTrue(rule.onAllNodesWithTag("member-name-0").fetchSemanticsNodes().isEmpty())
        // a new member gets a card of its own, open, with other examples than the first
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-add"))
        rule.onNodeWithTag("member-add").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-name-3"))
        assertTrue(rule.onAllNodesWithTag("member-name-1").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("member-name-3").performTextInput("Designer")
        screenAll("build/team-editor-new-member.png")
        rule.onNodeWithTag("team-save").performClick(); rule.waitForIdle()
        val t = app.extras.teams.value.single()
        assertEquals("App builders", t.name)
        assertEquals(listOf("Planner", "Coder", "Tester", "Designer"), t.members.map { it.name })
        assertEquals("pt" to "big-pro", t.members[0].providerId to t.members[0].model)
        assertEquals("pt" to "small-mini", t.leadProviderId to t.leadModel)
        assertEquals("Plan first, then hand out the work.", t.leadNote)
        assertTrue("only the coder changes things", t.members.map { it.canChange } == listOf(false, true, false, false))
        assertTrue("the list shows who leads", text("small-mini"))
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

    @Test fun a_quick_team_needs_only_members_and_the_lead_gives_the_roles() {
        val app = open()
        teamRow()
        rule.onNodeWithTag("team-row").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-new").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("team-name").performTextInput("Quick team")
        // a new team starts with the lead deciding: a member has only an optional name, a model and the change switch
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("lead-assigns"))
        rule.onNodeWithTag("lead-assigns").assertIsOn()
        assertTrue(text("Just add members. The lead gives every member their work on each task; a role you type is kept."))
        // everything about a member is optional
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-what-0"))
        assertTrue(text("Role (optional)") && text("Empty: the lead decides"))
        repeat(2) {
            rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-add"))
            rule.onNodeWithTag("member-add").performClick(); rule.waitForIdle()
        }
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-head-2"))
        assertTrue(text("Member 3 · role from the lead"))
        screenAll("build/team-editor-quick.png")
        // the user may still say who handles what: the third member gets a role, the others get theirs from the lead
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-role-2"))
        rule.onNodeWithTag("member-role-2").performTextInput("Tester")
        rule.onNodeWithTag("team-editor").performScrollToNode(hasTestTag("member-head-2"))
        assertTrue(text("Member 3 · Tester"))
        rule.onNodeWithTag("team-save").assertIsEnabled().performClick(); rule.waitForIdle()
        val ex = vm().extras   // what the screen saved to
        val t = ex.teams.value.single()
        assertEquals("Quick team", t.name)
        assertTrue(t.leadAssigns)
        assertEquals(listOf("Member 1", "Member 2", "Member 3"), t.members.map { it.name })
        assertEquals(listOf("", "", "Tester"), t.members.map { it.role })
        assertTrue("members the lead places may build", t.members.all { it.canChange })
        assertEquals(t.id, ex.activeTeam.value)
        app.store.setTheme("system")
    }
}
