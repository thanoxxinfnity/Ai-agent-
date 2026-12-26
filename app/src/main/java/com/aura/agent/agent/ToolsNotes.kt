package com.aura.agent.agent

import com.aura.agent.data.DecisionNote
import com.aura.agent.data.Ids
import kotlinx.serialization.json.*

/** Lets the agent write down lasting decisions and rejected approaches so a later session does not repeat or undo them. */
object ToolsNotes {
    val NAMES = setOf("record_decision", "suggest_actions", Ask.TOOL)

    val defs: List<com.aura.agent.net.ToolDef> = listOf(
        Ask.def,
        com.aura.agent.net.ToolDef(
            "record_decision",
            "Write down a lasting decision (kind=decision: a library, structure, approach or rule chosen on purpose) or an approach that failed or the user rejected (kind=rejected), with the reason. They are shown to every later session of this project so nobody repeats the failed path or undoes the choice by accident. Keep each to one short sentence; do not record small details.",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("text") { put("type", "string"); put("description", "The decision or the rejected approach, one sentence") }
                    putJsonObject("why") { put("type", "string"); put("description", "The reason, one short sentence") }
                    putJsonObject("kind") { put("type", "string"); put("description", "decision (default) or rejected") }
                }
                putJsonArray("required") { add("text") }
            },
        ),
        com.aura.agent.net.ToolDef(
            "suggest_actions",
            "Show the user up to 4 one-tap buttons under your answer for the most likely next steps (for example \"Run the build\", \"Make it dark\", \"Pay the invoice\"). Tapping a button sends its text as the user's next message. Use it at the end of finished work when there are clear next steps, never for steps you could simply do now, not for every answer, and keep the labels short.",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("actions") {
                        put("type", "array"); put("description", "1 to 4 buttons")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("label") { put("type", "string"); put("description", "Short button text (max 40 characters)") }
                                putJsonObject("text") { put("type", "string"); put("description", "The message sent when tapped, written as the user would say it") }
                            }
                            putJsonArray("required") { add("label"); add("text") }
                        }
                    }
                }
                putJsonArray("required") { add("actions") }
            },
        ),
    )

    /** the buttons in a suggest_actions call: (label, text) pairs, cleaned and limited */
    fun parseActions(argsJson: String?): List<Pair<String, String>> {
        val arr = (runCatching { com.aura.agent.net.AppJsonLenient.parseToJsonElement(argsJson.orEmpty()) as? JsonObject }.getOrNull()?.get("actions") as? JsonArray) ?: return emptyList()
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val label = (o["label"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().take(40)
            val text = (o["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().take(300)
            if (label.isBlank() || text.isBlank()) null else label to text
        }.take(4)
    }

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        if (name == Ask.TOOL) return Ask.run(a)
        if (name == "suggest_actions") {
            val n = parseActions(a.toString()).size
            return if (n == 0) "ERROR: give 1 to 4 actions, each with a label and a text." else "Shown to the user as $n button(s). Do not repeat them in words: end your turn."
        }
        val text = (a["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (text.length < 5) return "ERROR: text required: one short sentence."
        val rejected = (a["kind"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() == "rejected"
        val why = (a["why"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val repo = ctx.app.db.dao().chat(ctx.chatId)?.repo.orEmpty()
        val key = Handoff.keyFor(ctx.app, repo, ctx.chatId)
        val added = ctx.app.extras.addDecision(DecisionNote(Ids.id(), key, text.take(300), why.take(300), rejected, System.currentTimeMillis()))
        return if (added) (if (rejected) "Noted as rejected: later sessions will not retry it." else "Decision noted: later sessions will see it.") else "Already noted."
    }
}
