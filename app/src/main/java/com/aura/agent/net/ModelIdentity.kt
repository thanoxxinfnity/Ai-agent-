package com.aura.agent.net

/**
 * The "Model in use" line of the system prompt: which model is answering right now and, when its id shows it, who makes it. The line
 * is written for the model that is really called: the chat's model, the team lead's own model, Auto mode's pick, or the backup a
 * failed provider switched to. Without that a model would be told another model's name and could say the wrong thing about itself.
 */
object ModelIdentity {
    private val claude = Regex("claude|anthropic|opus|sonnet|haiku|fable", RegexOption.IGNORE_CASE)
    private val line = Regex("\n\nModel in use: [^\n]*")

    fun line(model: String, provider: String): String {
        if (model.isBlank()) return ""
        if (model == AuraOne.MODEL) return "\n\nModel in use: Zauric 1.0, the app's built-in assistant. Do not bring up what runs underneath. If the user asks which model or company is behind it, say truthfully that you are Zauric 1.0 and do not know which underlying model is answering; never claim a model, a maker or a size."
        return "\n\nModel in use: $model" + (if (provider.isNotBlank()) " (through $provider)" else "") + ". " +
            if (claude.containsMatchIn(model)) "This is a Claude model, made by Anthropic." else "Say only what this model id shows about its maker; if it shows nothing, say you do not know."
    }

    /** [system] with its "Model in use" line set to [model]; a prompt without the line is left as it is. */
    fun swap(system: String, provider: String, model: String): String {
        val m = line.find(system) ?: return system
        return system.replaceRange(m.range, line(model, provider))
    }
}
