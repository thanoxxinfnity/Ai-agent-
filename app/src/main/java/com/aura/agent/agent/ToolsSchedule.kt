package com.aura.agent.agent

import com.aura.agent.data.Ids
import com.aura.agent.data.ScheduledCheck
import kotlinx.serialization.json.*

/**
 * Lets the agent ask to be woken up later (to look at a build, a deploy or a long job again) so the user does not have to type "continue".
 * Limits keep it harmless: a few waiting checks per chat, at most 12 hours ahead, and a chain of wake-ups ends after [MAX_CHAIN] without a message from the user.
 */
object ToolsSchedule {
    val NAMES = setOf("schedule_check", "schedule_cancel")
    const val MAX_PER_CHAT = 3
    const val MAX_TOTAL = 10
    const val MAX_CHAIN = 8
    const val MAX_MINUTES = 720
    const val MIN_REPEAT = 60
    const val MAX_REPEAT = 10_080   // a week
    const val MAX_REPEATS = 14

    val defs: List<com.aura.agent.net.ToolDef> = listOf(
        com.aura.agent.net.ToolDef(
            "schedule_check",
            "Ask Zauric to wake you up in this chat after some minutes, so you can look again without the user typing continue. Use it when you must wait for something slow (a build, a deploy, a long job): start it, call schedule_check with the number of minutes and a note saying exactly what to check, then end your turn with a short message. When the time comes you get a message with your note. Do not poll in a loop and do not wait inside a tool.",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("minutes") { put("type", "number"); put("description", "Minutes from now, 1 to $MAX_MINUTES") }
                    putJsonObject("note") { put("type", "string"); put("description", "What to check and what to do next, written for yourself") }
                    putJsonObject("repeat_every_minutes") { put("type", "number"); put("description", "Optional: wake you again every this many minutes ($MIN_REPEAT to $MAX_REPEAT), for a daily or weekly routine such as a morning briefing or a price check") }
                    putJsonObject("repeat_times") { put("type", "number"); put("description", "How many more times to repeat, 1 to $MAX_REPEATS (needed with repeat_every_minutes)") }
                }
                putJsonArray("required") { add("minutes"); add("note") }
            },
        ),
        com.aura.agent.net.ToolDef("schedule_cancel", "Cancel the wake-ups you scheduled in this chat (for example when the job already finished).", buildJsonObject { put("type", "object"); putJsonObject("properties") { } }),
    )

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val ex = ctx.app.extras
        return when (name) {
            "schedule_check" -> {
                val minutes = (a["minutes"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong() ?: return "ERROR: minutes required (1 to $MAX_MINUTES)."
                val note = (a["note"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (minutes !in 1..MAX_MINUTES) return "ERROR: minutes must be between 1 and $MAX_MINUTES."
                if (note.length < 3) return "ERROR: note required: say what to check when you wake up."
                val every = (a["repeat_every_minutes"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: 0
                val times = (a["repeat_times"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: 0
                if (every != 0 && every !in MIN_REPEAT..MAX_REPEAT) return "ERROR: repeat_every_minutes must be between $MIN_REPEAT and $MAX_REPEAT."
                if (every != 0 && times !in 1..MAX_REPEATS) return "ERROR: repeat_times must be between 1 and $MAX_REPEATS when you repeat."
                if (every == 0 && ex.chainOf(ctx.chatId) >= MAX_CHAIN) return "ERROR: this chat already woke itself up $MAX_CHAIN times without a message from the user. Stop scheduling: tell the user the current state and what they should do next."
                val mine = ex.scheduled.value.count { it.chatId == ctx.chatId }
                if (mine >= MAX_PER_CHAT) return "ERROR: $MAX_PER_CHAT wake-ups are already waiting in this chat. Use schedule_cancel first, or wait for one."
                if (ex.scheduled.value.size >= MAX_TOTAL) return "ERROR: too many wake-ups are waiting across chats ($MAX_TOTAL). Tell the user instead."
                val at = System.currentTimeMillis() + minutes * 60_000L
                ex.addScheduled(ScheduledCheck(Ids.id(), ctx.chatId, at, note.take(400), if (every != 0) every else 0, if (every != 0) times else 0))
                Scheduler.arm(ctx.app)
                (if (every != 0) "Recurring: " else "") + "Scheduled: Zauric will wake you up in this chat in $minutes minute(s)${if (every != 0) ", then every ${every} minute(s) for $times more time(s)," else ""} with your note. Now end your turn with a short message telling the user you will check again then; do not keep working or polling."
            }
            else -> {
                val n = ex.clearScheduledFor(ctx.chatId)
                Scheduler.arm(ctx.app)
                if (n == 0) "No wake-ups were waiting in this chat." else "Cancelled $n wake-up(s)."
            }
        }
    }
}
