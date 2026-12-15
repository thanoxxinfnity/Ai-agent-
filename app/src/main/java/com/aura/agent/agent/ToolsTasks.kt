package com.aura.agent.agent

import com.aura.agent.data.ChatTask
import com.aura.agent.data.TaskList
import kotlinx.serialization.json.*

/**
 * The chat's task list for long work: the AI writes its plan as tasks, marks the one it works on and ticks each off when it is done,
 * so the user sees how far it got (a strip above the box and the Tasks sheet). The user can add and tick tasks too; the AI reads them
 * in its instructions.
 */
object ToolsTasks {
    val NAMES = setOf("task_create", "task_update", "task_list")

    /** what the three tools say about when to use them; the sandbox's copies say the same */
    const val WHEN = "Use the task list for work with three or more real steps or when the user gives several things to do: write each step as a task " +
        "first, mark one in_progress right before you start it, and mark it completed as soon as it is really done (not when tests fail or it is half done). " +
        "Keep only one task in progress. Do not use it for a question or a one-step change."

    val defs: List<com.aura.agent.net.ToolDef> = listOf(
        com.aura.agent.net.ToolDef(
            "task_create",
            "Add a task to this chat's task list, which the user sees live. $WHEN",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("subject") { put("type", "string"); put("description", "Short title in the imperative, like \"Run the tests\" (max 120 characters)") }
                    putJsonObject("description") { put("type", "string"); put("description", "What needs to be done and how you will know it is done") }
                    putJsonObject("active_form") { put("type", "string"); put("description", "The title in the -ing form shown while it is worked on, like \"Running the tests\"") }
                }
                putJsonArray("required") { add("subject") }
            },
        ),
        com.aura.agent.net.ToolDef(
            "task_update",
            "Change a task in this chat's task list: its status (pending, in_progress, completed, or deleted to remove it), title or description, " +
                "or add a note to its history (what you found, why it is blocked). Mark a task completed only when it is fully done.",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("id") { put("type", "string"); put("description", "The task's number, like \"3\"") }
                    putJsonObject("status") { put("type", "string"); put("description", "pending, in_progress, completed or deleted") }
                    putJsonObject("subject") { put("type", "string"); put("description", "A new title") }
                    putJsonObject("description") { put("type", "string"); put("description", "A new description") }
                    putJsonObject("note") { put("type", "string"); put("description", "A short line for the task's history") }
                }
                putJsonArray("required") { add("id") }
            },
        ),
        com.aura.agent.net.ToolDef(
            "task_list",
            "Read this chat's task list with each task's number and status, including tasks the user added or ticked.",
            buildJsonObject { put("type", "object"); putJsonObject("properties") {} },
        ),
    )

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val tasks = ctx.app.tasks
        return when (name) {
            "task_list" -> TaskList.forModel(tasks.of(ctx.chatId))
            "task_create" -> {
                var made: ChatTask? = null
                var err: String? = null
                tasks.edit(ctx.chatId) { list ->
                    TaskList.create(list, a.s("subject"), a.s("description"), a.s("active_form") ?: a.s("activeForm")).fold({ made = it.second; it.first }, { err = it.message; list })
                }
                err?.let { "ERROR: $it" } ?: "Task #${made!!.id} created: ${made!!.subject}"
            }
            else -> {
                var t: ChatTask? = null
                var err: String? = null
                var gone = false
                val list = tasks.edit(ctx.chatId) { list ->
                    TaskList.update(list, a.s("id") ?: a.s("task_id") ?: a.s("taskId"), a.s("status"), a.s("subject"), a.s("description"), a.s("note"), a.s("active_form"))
                        .fold({ t = it.second; gone = it.second == null; it.first }, { err = it.message; list })
                }
                when {
                    err != null -> "ERROR: $err"
                    gone -> "Task #${a.s("id").orEmpty().removePrefix("#")} deleted. " + TaskList.progress(list)
                    else -> "Task #${t!!.id} is ${t!!.status.replace('_', ' ')}: ${t!!.subject}. " + TaskList.progress(list) +
                        (TaskList.open(list).firstOrNull { !it.working }?.takeIf { t!!.done }?.let { " Next pending: #${it.id} ${it.subject}" } ?: "")
                }
            }
        }
    }
}
