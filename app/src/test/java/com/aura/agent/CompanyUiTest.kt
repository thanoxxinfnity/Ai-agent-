package com.aura.agent

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.Company
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Company in the team sheet: pick it, change who is the CEO, the seats (name, role, model, lock), the workers of a department
 * and the rules of a run; nothing is saved until Save. In the chat a card shows the run live, with Pause and Resume.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompanyUiTest : UiBase() {
    private fun open() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        app.store.setTheme("dark")
        for (ex in listOf(app.extras, vm().extras)) { ex.setActiveTeam(""); ex.setCompany(Company.defaultSetup()) }
        for (st in listOf(app.store, vm().store)) {
            st.upsertProvider(Provider("pt", "Test AI", "https://t.example/v1", "k", models = listOf("big-pro", "small-mini", "acme/models/deep-coder"), defaultModel = "big-pro"))
            st.select("pt", "big-pro")
        }
        Company.live.value = emptyMap(); Company.paused.clear()
        runBlocking {
            app.db.dao().upsertChat(ChatEntity("co-chat", "Shop app", Ids.now(), Ids.now(), titled = true))
            app.db.dao().upsertMessage(MessageEntity("co1", "co-chat", "user", "build me a shop app", Ids.now()))
        }
        rule.runOnUiThread { vm().openChat("co-chat") }; rule.waitForIdle()
    }

    private fun value(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("")
    private fun scrollTo(tag: String) { rule.onNodeWithTag("company-editor").performScrollToNode(hasTestTag(tag)); rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag, useUnmergedTree = true).performClick(); rule.waitForIdle() }

    @Test fun the_company_is_picked_and_changed_in_the_team_sheet_and_saved_only_on_save() {
        open()
        val ex = vm().extras
        rule.onNodeWithTag("model-chip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("team-row")); rule.waitForIdle()
        click("team-row")
        assertTrue(text("For big projects: a CEO and four departments of AIs."))
        assertTrue("the CEO and the departments", text("the chat's model") && text("4 heads, 12 workers"))
        assertTrue(text("Aurion"))
        assertTrue("the old name is gone", rule.onAllNodesWithText("company", substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        // the editor
        click("team-company-edit")
        assertTrue(text("The CEO splits a big job into tickets."))
        rule.onNodeWithTag("company-save").assertIsNotEnabled()
        assertTrue(value("seat-app-head-model"), value("seat-app-head-model").startsWith("Auto: big-pro · Head: takes over a ticket after 2 failed tries"))
        assertTrue(value("seat-game-head-model"), value("seat-game-head-model").startsWith("Auto: deep-coder"))
        assertEquals("Auto: small-mini · Worker", value("seat-app-w1-model"))
        assertTrue("3 workers is the least: none can be removed", rule.onAllNodesWithTag("seat-app-w1-remove").fetchSemanticsNodes().isEmpty())
        assertTrue("the old name is gone", rule.onAllNodesWithText("company", substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        screenAll("build/company-editor.png")
        // a department grows to 6 workers at most and shrinks to 3 at least
        repeat(3) { scrollTo("company-add-app"); click("company-add-app") }
        scrollTo("company-add-app")
        rule.onNodeWithTag("company-add-app").assertIsNotEnabled().assertTextContains("App & Web has 6 workers")
        scrollTo("seat-app-w4"); click("seat-app-w4-remove")
        assertTrue(rule.onAllNodesWithTag("seat-app-w4").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("company-save").assertIsEnabled()
        // a seat: its name (its own), role, model and lock
        scrollTo("seat-app-w1"); click("seat-app-w1")
        assertTrue(text("Pick a model first; a seat on Auto can't be locked"))
        click("seat-lock")
        rule.onNodeWithTag("seat-lock").assertIsOff()   // a seat on Auto cannot be locked
        rule.onNodeWithTag("seat-name").performTextClearance()
        rule.onNodeWithTag("seat-name").performTextInput("App & Web Worker 2"); rule.waitForIdle()
        rule.onNodeWithTag("seat-name-taken").assertExists()
        rule.onNodeWithTag("seat-done").assertIsNotEnabled()
        rule.onNodeWithTag("seat-name").performTextClearance()
        rule.onNodeWithTag("seat-name").performTextInput("Compose expert")
        rule.onNodeWithTag("seat-role").performTextInput("Kotlin and Compose UI"); rule.waitForIdle()
        click("seat-model")
        assertTrue("Auto names the model the AI picked", text("Auto: small-mini"))
        rule.onNodeWithTag("seat-picker").performScrollToNode(hasTestTag("seat-pick-acme/models/deep-coder"))
        click("seat-pick-acme/models/deep-coder")
        assertEquals("deep-coder", value("seat-model-name"))
        click("seat-lock")
        rule.onNodeWithTag("seat-lock").assertIsOn()
        assertTrue(text("The CEO never moves this seat to another model"))
        screenAll("build/company-seat.png")
        click("seat-done")
        scrollTo("seat-app-w1")
        assertEquals("deep-coder · locked · Kotlin and Compose UI", value("seat-app-w1-model"))
        // the CEO's model
        rule.onNodeWithTag("company-editor").performScrollToNode(hasTestTag("company-ceo")); rule.waitForIdle()
        click("company-ceo")
        click("ceo-pick-big-pro")
        assertTrue(value("company-ceo-model"), value("company-ceo-model").startsWith("big-pro"))
        // the rules of a run
        scrollTo("company-attempts-up"); click("company-attempts-up"); click("company-attempts-up")
        assertEquals("5 is the most", "5", value("company-attempts-value"))
        scrollTo("company-budget-up"); click("company-budget-up")
        assertEquals("500", value("company-budget-value"))
        click("company-budget-down"); click("company-budget-down"); click("company-budget-down")
        assertEquals("100", value("company-budget-value"))
        scrollTo("company-parallel-down"); click("company-parallel-down"); click("company-parallel-down"); click("company-parallel-down")
        assertEquals("1 is the least", "1", value("company-parallel-value"))
        scrollTo("company-plan-first"); click("company-plan-first")
        screenAll("build/company-rules.png")
        assertEquals("nothing is saved before Save", Company.defaultSetup(), ex.company.value)
        click("company-save")
        val c = ex.company.value
        val w1 = c.seats.first { it.id == "app-w1" }
        assertEquals(listOf("Compose expert", "Kotlin and Compose UI", "pt", "acme/models/deep-coder", "true"), listOf(w1.name, w1.role, w1.providerId, w1.model, w1.locked.toString()))
        assertEquals(5, Company.workers(c, "app").size)
        assertEquals(listOf(5, 100, 1, false), listOf(c.attempts, c.budget, c.parallel, c.planFirst))
        assertEquals("pt" to "big-pro", c.ceoProviderId to c.ceoModel)
        // pick it: the chat runs on the CEO's model and the row names the Company
        click("team-company")
        assertEquals(Company.ID, ex.activeTeam.value)
        rule.onNodeWithTag("team-chip").assertExists()
        rule.onNodeWithTag("model-chip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("team-row")); rule.waitForIdle()
        assertTrue(text("Aurion · 18 members, led by the CEO (big-pro)"))
        ex.setActiveTeam(""); ex.setCompany(Company.defaultSetup())
        (rule.activity.application as App).store.setTheme("system")
    }

    private fun live(state: String, done: Int, calls: Int, active: List<Triple<String, String, Int>> = emptyList()) = buildJsonObject {
        put("state", state); put("project", "/home/me/shop"); put("goal", "a shop"); put("done", done); put("failed", 0); put("total", 3); put("calls", calls); put("budget", 300)
        putJsonArray("active") { for ((t, who, n) in active) add(buildJsonObject { put("ticket", t); put("who", who); put("dept", "App & Web"); put("attempt", n); put("head", false) }) }
        putJsonArray("tickets") {
            add(buildJsonObject { put("id", "T1"); put("title", "Calculator"); put("dept", "App & Web"); put("status", if (done >= 1) "done" else "running"); put("by", "App & Web Worker 1"); put("attempts", 1) })
            add(buildJsonObject { put("id", "T2"); put("title", "Server"); put("dept", "AI & Backend"); put("status", if (state == "running") "running" else "todo"); put("by", "AI & Backend Worker 1"); put("attempts", 2) })
            add(buildJsonObject { put("id", "T3"); put("title", "Review"); put("dept", "QA & Testing"); put("status", "todo"); put("by", ""); put("attempts", 0) })
        }
    }

    @Test fun the_chat_shows_the_company_at_work_with_pause_and_resume() {
        open()
        rule.runOnUiThread { Company.update("co-chat", live("running", 1, 12, listOf(Triple("T2", "AI & Backend Worker 1", 2), Triple("T3", "QA & Testing Worker 1", 1)))) }
        rule.waitForIdle()
        assertEquals("Aurion · 1 of 3 done", value("company-strip-text"))
        assertEquals("AI & Backend Worker 1 on T2 (attempt 2) + 1 more · 12/300 calls", value("company-strip-now"))
        click("company-strip-text")
        assertEquals("done · App & Web Worker 1", value("company-ticket-T1"))
        assertEquals("working · AI & Backend Worker 1", value("company-ticket-T2"))
        assertEquals("waiting", value("company-ticket-T3"))
        screenAll("build/company-strip.png")
        // Pause: shown at once, the run stops at the next step; Resume takes it back while it has not stopped yet
        click("company-pause")
        assertTrue("co-chat" in Company.paused)
        assertEquals("Pausing: the running tickets stop at their next step · 12/300 calls", value("company-strip-now"))
        rule.onNodeWithTag("company-pause").assertDoesNotExist()
        click("company-resume")
        assertFalse("co-chat" in Company.paused)
        assertEquals("AI & Backend Worker 1 on T2 (attempt 2) + 1 more · 12/300 calls", value("company-strip-now"))
        // the run stopped for the pause: Resume asks the CEO to go on with the saved board
        click("company-pause")
        rule.runOnUiThread { Company.update("co-chat", live("paused", 1, 14)) }
        rule.waitForIdle()
        assertEquals("Paused. 2 tickets left · 14/300 calls", value("company-strip-now"))
        click("company-resume")
        assertTrue("the CEO is asked to resume", text("Resume the Aurion work."))
        vm().stop()
        // a finished run can be closed
        rule.runOnUiThread { Company.update("co-chat", live("done", 3, 30)) }
        rule.waitForIdle()
        assertEquals("Every ticket passed its check · 30/300 calls", value("company-strip-now"))
        click("company-close")
        rule.onNodeWithTag("company-strip").assertDoesNotExist()
        (rule.activity.application as App).store.setTheme("system")
    }
}
