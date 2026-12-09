package com.aura.agent

import com.aura.agent.agent.ToolRules
import org.junit.Assert.*
import org.junit.Test

class ToolRulesTest {
    private val rules = ToolRules.parse("""[
        {"tool":"cloud_exec","match":"rm -rf|--force","action":"deny","reason":"destructive"},
        {"tool":"github_.*","action":"ask"}
    ]""")

    @Test fun rules_parse_and_the_first_match_wins() {
        assertNull(rules.error)
        val v = ToolRules.verdict(rules.rules, "cloud_exec", "{\"command\":\"RM -RF /tmp/x\"}")!!
        assertEquals("deny", v.action); assertEquals("destructive", v.reason)
        assertEquals("ask", ToolRules.verdict(rules.rules, "github_write_files", "{}")!!.action)
    }

    @Test fun a_call_that_matches_nothing_is_left_alone() {
        assertNull(ToolRules.verdict(rules.rules, "cloud_exec", "{\"command\":\"ls\"}"))
        assertNull("the tool name must match completely", ToolRules.verdict(rules.rules, "my_github_tool", "{}"))
    }

    @Test fun a_broken_rule_is_reported_in_words_not_ignored() {
        assertNotNull(ToolRules.parse("not json").error)
        assertTrue(ToolRules.parse("[{\"tool\":\"x\",\"action\":\"allow\"}]").error!!.contains("deny"))
        assertTrue(ToolRules.parse("[{\"tool\":\"(\",\"action\":\"deny\"}]").error!!.contains("not a valid pattern"))
        assertTrue(ToolRules.parse("").rules.isEmpty())
    }
}
