package com.aura.agent.net

import com.aura.agent.data.Provider

/**
 * Smart routing for Auto mode: heavy work (code, debugging, reasoning, long or multi-step requests) goes to the strongest model the user has,
 * quick chat and small questions to the fastest one. Strength is read from the model id (opus, pro, gpt-5, r1, 70b, ...), so it works with any
 * provider without a lookup table that ages. Only used when the user switched Auto mode on; a chosen model is never replaced.
 */
object IntentRouter {
    enum class Intent { HEAVY, LIGHT, NORMAL }

    private val heavyWords = Regex(
        "\\b(code|coding|bug|debug|fix|error|exception|stack ?trace|crash|build|compile|refactor|implement|algorithm|architecture|optimi[sz]e|" +
            "prove|derive|analy[sz]e|reason|step by step|plan|design|deploy|migrate|kotlin|python|javascript|typescript|java|rust|golang|sql|regex|api|app|website|" +
            "banao|bana do|likho code|theek karo|fix karo)\\b", RegexOption.IGNORE_CASE)
    private val heavyProfiles = Regex("^\\s*(/(code|fix|deep|plan|research)\\b|\\[Profile: (Code|Fix|Deep|Plan|Research)\\])", RegexOption.IGNORE_CASE)

    fun classify(text: String): Intent {
        val t = text.trim()
        if (t.isEmpty()) return Intent.NORMAL
        if (heavyProfiles.containsMatchIn(t) || "```" in t || t.length > 600) return Intent.HEAVY
        val hits = heavyWords.findAll(t).count()
        if (hits >= 2 || (hits == 1 && t.length > 120)) return Intent.HEAVY
        if (t.length < 80 && hits == 0) return Intent.LIGHT
        return Intent.NORMAL
    }

    // matched against whole parts of the id ("gemini-2.5-pro" has "pro", not "mini" from "gemini")
    private val strong = mapOf(
        "opus" to 10, "fable" to 10, "o3" to 9, "o1" to 8, "r1" to 8, "reasoning" to 8, "reasoner" to 8, "thinking" to 8, "405b" to 8, "480b" to 8, "235b" to 7, "sonnet" to 8,
        "ultra" to 9, "pro" to 7, "k2" to 7, "v3" to 6, "70b" to 6, "72b" to 6, "large" to 6, "coder" to 6, "max" to 5, "qwen3" to 5,
    )
    private val fast = mapOf("nano" to 9, "lite" to 8, "flash" to 7, "haiku" to 7, "mini" to 7, "small" to 7, "instant" to 8, "tiny" to 9, "8b" to 7, "7b" to 7, "3b" to 8, "1b" to 9, "turbo" to 4)

    /** How strong a model looks from its id (higher = stronger); a "fast" marker lowers it. */
    fun strength(model: String): Int {
        val m = model.lowercase()
        val parts = m.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
        val gpt = Regex("gpt-?(\\d+)").find(m)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it >= 5) 9 else 6 }
        val up = (parts.mapNotNull { strong[it] } + listOfNotNull(gpt)).maxOrNull() ?: 4
        val down = parts.mapNotNull { fast[it] }.maxOrNull() ?: 0
        return up * 2 - down
    }

    /** A small, quick and usually cheap model that can still use tools (flash, mini, haiku, lite...), not one of the very small ones. */
    fun isQuick(model: String): Boolean {
        val parts = model.lowercase().split(Regex("[^a-z0-9]+")).toSet()
        return parts.any { it in quickMarks } && parts.none { it in tinyMarks }
    }
    private val quickMarks = setOf("nano", "lite", "flash", "haiku", "mini", "small", "instant", "turbo", "fast", "air", "8b", "9b", "14b")
    private val tinyMarks = setOf("tiny", "1b", "2b", "3b", "4b")

    /** How quick a model looks (higher = quicker). */
    fun speed(model: String): Int = -strength(model)

    /**
     * The Auto mode queue for this request: for each provider its best model for the intent (from the models the user lists for it),
     * providers in the order the intent prefers, the current choice first when the intent is neutral.
     */
    fun route(cands: List<Pair<Provider, String>>, pool: Map<Provider, List<String>>, intent: Intent): List<Pair<Provider, String>> {
        if (intent == Intent.NORMAL || cands.size <= 1 && pool.values.all { it.size <= 1 }) return cands
        val score: (String) -> Int = if (intent == Intent.HEAVY) ::strength else ::speed
        val best = cands.map { (p, m) -> p to ((pool[p].orEmpty() + m).filter { it.isNotBlank() }.maxByOrNull(score) ?: m) }
        return best.sortedByDescending { score(it.second) }
    }
}
