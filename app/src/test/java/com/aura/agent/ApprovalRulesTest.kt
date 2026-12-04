package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ApprovalRulesTest {
    private fun clear(app: com.aura.agent.App) { app.extras.approvalRules.value.forEach { app.extras.removeRule(it.id) } }

    @Test fun rules_match_with_wildcards_ignore_case_and_deny_beats_allow() {
        val m = Mock().start(); val app = Env.setup(m); clear(app)
        assertNull(app.extras.ruleFor("Open a link on your phone", "https://x.example"))
        app.extras.addRule("open a link*", true)
        assertEquals(true, app.extras.ruleFor("Open a link on your phone", "https://x.example"))
        assertNull("a rule matches from the start of the question only", app.extras.ruleFor("Please open a link", ""))
        app.extras.addRule("API request: POST api.vercel.com*", true)
        assertEquals(true, app.extras.ruleFor("API request: POST api.vercel.com/v9/projects", "body"))
        assertNull(app.extras.ruleFor("API request: POST api.other.com/x", ""))
        app.extras.addRule("Open a link on your phone", false)
        assertEquals("deny wins", false, app.extras.ruleFor("Open a link on your phone", "x"))
        assertNull(app.extras.addRule("ab", true)); assertEquals("same rule twice is one rule", 3, run { app.extras.addRule("open a link*", true); app.extras.approvalRules.value.size })
        clear(app)
    }

    @Test fun the_runner_answers_from_a_rule_without_asking_and_asks_when_there_is_none() {
        val m = Mock().start(); val app = Env.setup(m); clear(app)
        app.extras.addRule("Use Demo (MCP)*", true); app.extras.addRule("Connect MCP server*", false)
        assertTrue(runBlocking { app.runner.askApproval("c", "Use Demo (MCP)", "echo {}") })
        assertFalse(runBlocking { app.runner.askApproval("c", "Connect MCP server", "https://x.example/mcp") })
        assertNull("no dialog was shown for either", app.runner.approval.value)
        assertFalse(app.runner.ruleSafe("Dangerous command: force push")); assertFalse(app.runner.ruleSafe("Deploy to Vercel production: x")); assertFalse(app.runner.ruleSafe("Delete in Backups"))
        assertTrue(app.runner.ruleSafe("Open a link on your phone"))
        clear(app)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ApprovalRulesUiTest : UiBase() {
    @Test fun rules_are_added_flipped_and_removed_in_settings() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val ex = vm().extras; ex.approvalRules.value.forEach { ex.removeRule(it.id) }
        val click = { n: SemanticsNodeInteraction -> n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        settingsList().performScrollToNode(hasTestTag("rule-add")); rule.waitForIdle()
        assertTrue(text("No rules yet"))
        click(rule.onNodeWithTag("rule-add"))
        rule.onNodeWithTag("rule-pattern").performTextInput("Open a link on your phone")
        click(rule.onNodeWithTag("rule-save"))
        assertEquals(listOf("Open a link on your phone" to false), ex.approvalRules.value.map { it.pattern to it.allow })
        settingsList().performScrollToNode(hasTestTag("rule-row")); rule.waitForIdle()
        assertTrue(text("Always deny"))
        click(rule.onNodeWithTag("rule-flip")); assertTrue(ex.approvalRules.value.single().allow)
        click(rule.onNodeWithTag("rule-delete")); assertTrue(ex.approvalRules.value.isEmpty())
    }
}
