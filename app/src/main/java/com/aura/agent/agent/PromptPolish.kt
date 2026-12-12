package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.net.Llm
import com.aura.agent.net.LlmMsg
import com.aura.agent.net.ThinkSplit
import kotlinx.coroutines.withTimeout

/**
 * "Improve prompt": the same request, written better. The meaning, the details and the language stay exactly as the user wrote
 * them; only the wording, order and structure get clearer, so the AI understands the task the first time.
 */
object PromptPolish {
    const val SYSTEM = "You rewrite a user's message into a clearer prompt for an AI assistant. You never answer it."

    fun prompt(text: String): String =
        "Rewrite the message below into a clearer, better prompt for an AI assistant. Rules:\n" +
            "- Keep exactly what the user wants: the same goal and every detail (names, numbers, files, links, code and commands stay exact). Invent nothing, drop nothing.\n" +
            "- Same language and script as the user: Hinglish stays Roman Hinglish, Hindi stays Devanagari, English stays English. Never translate.\n" +
            "- Fix spelling and grammar, remove repetition, and put the request in a logical order.\n" +
            "- Several asks become a short numbered list; a single ask stays one or two sentences.\n" +
            "- Add how the result should look only if the user said it. No greeting, no explanation, no answer.\n" +
            "Reply with the improved prompt only.\n\n<message>\n$text\n</message>"

    /** The model's rewrite, or null when it is not one (an answer, a refusal, an explanation, or far longer or shorter than the original). */
    fun acceptable(original: String, out: String): String? {
        var t = ThinkSplit.whole(out).first.trim()
        t = t.removePrefix("<message>").removeSuffix("</message>").trim()
        t = Regex("(?is)^(improved|better|rewritten) prompt\\s*:\\s*").replace(t, "")
        if (t.startsWith("```") && t.endsWith("```")) t = t.removePrefix("```").removeSuffix("```").substringAfter('\n', t).trim()
        t = t.trim('"', '“', '”').trim()
        if (t.isBlank()) return null
        if (Regex("(?i)^(sure|certainly|of course|here('s| is)|i('m| am| can|'ll| will)|as an ai|sorry)\\b").containsMatchIn(t)) return null
        val o = original.trim()
        if (t.length > o.length * 3 + 400) return null
        if (o.length > 60 && t.length < o.length * 0.35) return null
        return t
    }

    /** The chosen model first (it writes the best prompts), then a fast free one. Null when none could do it. */
    suspend fun improve(app: App, text: String): String? {
        val tries = listOfNotNull(app.store.current(), Enhancer.pick(app)).distinct()
        for ((p, m) in tries) {
            val sb = StringBuilder()
            val ok = runCatching {
                withTimeout(45_000) { Llm.stream(p, m, SYSTEM, listOf(LlmMsg("user", prompt(text))), emptyList(), { sb.append(it) }, maxRetries = 1) }
            }.isSuccess
            if (ok) acceptable(text, sb.toString())?.let { return it }
        }
        return null
    }
}
