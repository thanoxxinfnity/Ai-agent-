package com.aura.agent.agent

import com.aura.agent.data.DecisionNote
import com.aura.agent.data.Ids
import kotlinx.serialization.json.*

/** Lets the agent write down lasting decisions and rejected approaches so a later session does not repeat or undo them. */
object ToolsNotes {
    val NAMES = setOf("record_decision")

    val defs: List<com.aura.agent.net.ToolDef> = listOf(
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
    )

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val text = (a["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (text.length < 5) return "ERROR: text required: one short sentence."
        val rejected = (a["kind"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() == "rejected"
        val why = (a["why"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val repo = ctx.app.db.dao().chat(ctx.chatId)?.repo.orEmpty()
        val key = Handoff.keyOf(repo, ctx.chatId)
        val added = ctx.app.extras.addDecision(DecisionNote(Ids.id(), key, text.take(300), why.take(300), rejected, System.currentTimeMillis()))
        return if (added) (if (rejected) "Noted as rejected: later sessions will not retry it." else "Decision noted: later sessions will see it.") else "Already noted."
    }
}
