package com.aura.agent.agent

import kotlinx.serialization.json.*

/**
 * The user's own rules for tool calls, checked before any tool runs, with no model involved.
 * Text format: a JSON list like [{"tool":"cloud_exec","match":"rm -rf|--force","action":"deny","reason":"never"},{"tool":"github_.*","action":"ask"}].
 * "tool" is a regex over the whole tool name (default: every tool), "match" an optional regex over the call's arguments,
 * "action" is deny (blocked, the model is told why) or ask (the user must approve even when guardrails are off). First matching rule wins.
 */
object ToolRules {
    class Rule(val tool: Regex, val match: Regex?, val action: String, val reason: String)
    class Verdict(val action: String, val reason: String)
    class Parsed(val rules: List<Rule>, val error: String?)

    fun parse(text: String): Parsed {
        if (text.isBlank()) return Parsed(emptyList(), null)
        val arr = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull()
            ?: return Parsed(emptyList(), "The rules must be a JSON list: [ {\"tool\": ..., \"action\": \"deny\"} ]")
        val out = ArrayList<Rule>()
        for ((i, e) in arr.withIndex()) {
            val o = e as? JsonObject ?: return Parsed(emptyList(), "Rule ${i + 1} is not an object.")
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val action = str("action")?.lowercase()
            if (action != "deny" && action != "ask") return Parsed(emptyList(), "Rule ${i + 1}: action must be \"deny\" or \"ask\".")
            val tool = runCatching { Regex(str("tool") ?: ".*") }.getOrElse { return Parsed(emptyList(), "Rule ${i + 1}: \"tool\" is not a valid pattern (${it.message?.take(60)}).") }
            val match = str("match")?.let { m -> runCatching { Regex(m, RegexOption.IGNORE_CASE) }.getOrElse { return Parsed(emptyList(), "Rule ${i + 1}: \"match\" is not a valid pattern (${it.message?.take(60)}).") } }
            out += Rule(tool, match, action, str("reason").orEmpty())
        }
        return Parsed(out, null)
    }

    fun verdict(rules: List<Rule>, tool: String, args: String): Verdict? =
        rules.firstOrNull { it.tool.matches(tool) && (it.match == null || it.match.containsMatchIn(args)) }?.let { Verdict(it.action, it.reason) }
}
