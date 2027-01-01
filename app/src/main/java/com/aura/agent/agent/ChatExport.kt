package com.aura.agent.agent

import com.aura.agent.data.Attachments
import com.aura.agent.data.MessageEntity

/**
 * A chat as a Markdown file to keep or share: what the user wrote, the AI's answers, a one-line note for each run of steps and the
 * names of attached files. Tool outputs stay out, and anything that looks like a key is hidden.
 */
object ChatExport {
    fun markdown(title: String, messages: List<MessageEntity>, at: Long = System.currentTimeMillis()): String {
        val out = StringBuilder("# ").append(title.ifBlank { "Chat" }).append("\n\n")
        out.append("_Exported from Zauric on ").append(java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale.US).format(java.util.Date(at))).append("_\n")
        val steps = ArrayList<MessageEntity>()
        fun flush() {
            if (steps.isEmpty()) return
            out.append("\n> ").append(StepSummary.title(steps.map { it.toolName.orEmpty() to it.toolArgs })).append('\n')
            steps.clear()
        }
        for (m in messages) {
            when {
                m.role == "tool" && m.toolName != "suggest_actions" && m.toolName != Ask.TOOL -> steps += m
                m.role == "user" && m.toolName == null -> {
                    flush()
                    out.append("\n## You\n\n").append(SecretScan.redact(m.content.trim())).append('\n')
                    Attachments.parse(m.attachments).takeIf { it.isNotEmpty() }?.let { a -> out.append("\n_Attached: ").append(a.joinToString { it.name }).append("_\n") }
                }
                m.role == "assistant" && m.content.isNotBlank() -> {
                    flush()
                    out.append("\n## Zauric\n\n").append(SecretScan.redact(m.content.trim())).append('\n')
                    Attachments.parse(m.attachments).takeIf { it.isNotEmpty() }?.let { a -> out.append("\n_Files: ").append(a.joinToString { it.name }).append("_\n") }
                }
            }
        }
        flush()
        return out.toString()
    }

    /** a file name from the chat's title: "Build a notes app.md" */
    fun fileName(title: String): String = title.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]+"), " ").trim().take(60).ifBlank { "Zauric chat" } + ".md"
}
