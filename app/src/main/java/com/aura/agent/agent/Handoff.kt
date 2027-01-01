package com.aura.agent.agent

import com.aura.agent.data.DecisionNote
import com.aura.agent.data.HandoffNote
import com.aura.agent.data.MessageEntity
import com.aura.agent.net.AppJsonLenient
import kotlinx.serialization.json.*

/**
 * "Nothing ends without a note": when a run stops, a short handoff is drafted from what really happened (no extra model request),
 * and lasting decisions and rejected approaches are kept next to it. The next session of the same project starts from them.
 */
object Handoff {
    /** notes belong to the repository when the chat has one, otherwise to the chat */
    fun keyOf(repo: String, chatId: String) = repo.ifBlank { chatId }

    /** the key of this chat's notes: its repository, else its project (so all chats of a project share them), else the chat itself */
    fun keyFor(app: com.aura.agent.App, repo: String, chatId: String): String =
        repo.ifBlank { app.extras.projectOf(chatId)?.let { "project:" + it.id } ?: chatId }

    private val CHANGERS = setOf(
        "edit_file_diff", "cloud_edit_file", "write_file", "github_write_file", "github_create_file", "folder_write", "folder_edit", "folder_delete", "folder_copy",
        "attachment_to_repo", "github_delete_file", "github_commit_files", "generate_image", "push_folder_to_repo", "cloud_upload", "vercel_deploy",
    )

    private val COMPANY_DONE = Regex("^- \\S+ \\[[^\\]]+] .*?: done by .*?\\. Files: (.+?)(?:\\. Check passed: .*|\\. .*|\\.?)$")

    private fun flat(s: String, max: Int) = s.replace(Regex("\\s+"), " ").trim().let { if (it.length > max) it.take(max - 1) + "..." else it }

    /** the files this run touched, read from the tool calls it made */
    fun changedFiles(msgs: List<MessageEntity>): List<String> {
        val out = LinkedHashSet<String>()
        for (m in msgs) if (m.role == "tool" && !m.isError && m.toolName in Company.RUN_NAMES) {
            // the Company's report names the files of each ticket that passed its check
            for (line in m.content.lines()) COMPANY_DONE.find(line)?.let { r -> r.groupValues[1].split(", ").map { it.trim() }.filter { it.isNotBlank() }.forEach { out += it } }
        }
        for (m in msgs) if (m.role == "tool" && !m.isError && m.toolName in CHANGERS) {
            val o = runCatching { AppJsonLenient.parseToJsonElement(m.toolArgs.orEmpty()) as? JsonObject }.getOrNull() ?: continue
            val p = (o["path"] as? JsonPrimitive)?.contentOrNull ?: (o["save_to_repo_path"] as? JsonPrimitive)?.contentOrNull ?: (o["project"] as? JsonPrimitive)?.contentOrNull
            if (!p.isNullOrBlank()) out += p
        }
        return out.toList()
    }

    /** The handoff for a run: [msgs] are the chat's messages, [turnId] the user message that started the run. */
    fun draft(msgs: List<MessageEntity>, turnId: String, error: String?, verified: Boolean, verifyFailures: Int, planPending: Boolean, now: Long = System.currentTimeMillis()): String {
        val start = msgs.indexOfFirst { it.id == turnId }.coerceAtLeast(0)
        val turn = msgs.drop(start)
        val asked = turn.firstOrNull { it.role == "user" }?.content.orEmpty()
        val result = turn.lastOrNull { it.role == "assistant" && !it.isError && it.content.isNotBlank() }?.content.orEmpty()
        val files = changedFiles(turn)
        val b = StringBuilder()
        b.append("Last session (").append(java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.ENGLISH).format(java.util.Date(now))).append(")\n")
        b.append("Asked: ").append(flat(asked, 220).ifBlank { "(nothing)" }).append('\n')
        b.append(if (error != null) "Stopped with: " + flat(error, 240) else "Result: " + flat(result, 420).ifBlank { "(no final answer yet)" }).append('\n')
        if (files.isNotEmpty()) b.append("Changed: ").append(files.take(12).joinToString(", ")).append(if (files.size > 12) " and ${files.size - 12} more" else "").append('\n')
        b.append("Checks: ").append(when { verified -> "build or tests passed"; verifyFailures > 0 -> "failed $verifyFailures time(s), not fixed yet"; files.isNotEmpty() -> "changes were not verified"; else -> "nothing to verify" }).append('\n')
        b.append("Next: ").append(when {
            error != null -> "start from the problem above and fix its cause"
            planPending -> "the plan is waiting for the user's approval"
            verifyFailures > 0 && !verified -> "fix the failing checks, then verify again"
            else -> "ask the user what to do next, or continue the task if it is not finished"
        })
        return b.toString()
    }

    /** the system-prompt block: the handoff, the decisions to keep and the approaches not to repeat */
    fun block(handoff: HandoffNote?, decisions: List<DecisionNote>): String {
        if (handoff == null && decisions.isEmpty()) return ""
        val b = StringBuilder("Notes from earlier sessions on this project (written by Zauric, kept on this phone; they may be out of date, so check before relying on them):\n")
        handoff?.let { b.append(it.text.trim()).append('\n') }
        val keep = decisions.filter { !it.rejected }
        val no = decisions.filter { it.rejected }
        if (keep.isNotEmpty()) b.append("Decisions made (do not undo one without telling the user why):\n").append(keep.joinToString("\n") { "- " + it.text + if (it.why.isNotBlank()) " (why: ${it.why})" else "" }).append('\n')
        if (no.isNotEmpty()) b.append("Tried and rejected (do not retry these):\n").append(no.joinToString("\n") { "- " + it.text + if (it.why.isNotBlank()) " (why: ${it.why})" else "" }).append('\n')
        return b.toString().trimEnd()
    }
}
