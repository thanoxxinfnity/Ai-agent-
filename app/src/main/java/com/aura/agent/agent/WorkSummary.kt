package com.aura.agent.agent

import com.aura.agent.data.MessageEntity

/**
 * The "Work summary" page of a chat: when the AI finishes a task that did real work, it writes a short log of it (goal, what was done
 * with file paths, how to run it, state, what is left). It is the user's own record: it is never put back into the AI's context, and
 * keys, tokens and passwords are removed before it is kept (SecretScan.redact), even if the AI wrote one by mistake.
 * In window mode the sandbox writes it at the end of the task; on the phone it is written after a run that used tools.
 */
object WorkSummary {
    const val SYSTEM = "You write short, accurate work logs."
    const val PROMPT = "Write the work log entry for the task above, for the user to read later (not for you). Plain English, short " +
        "markdown: **Goal** (one line), **Done** (bullets: what was built or changed, with file paths), **How to run or use it** " +
        "(if it applies), **State** (works / partly / failed, and why), **Next** (what is left). Never write API keys, tokens, " +
        "passwords or other secrets, not even partly; write [hidden] instead. No preamble."

    /** True when these messages include real work (a tool step), so a summary is worth one small request. */
    fun worthIt(msgs: List<MessageEntity>) = msgs.any { it.role == "tool" }

    /** A compact transcript (requests, steps, answers), not the whole conversation, so the request stays small. */
    fun transcript(msgs: List<MessageEntity>, max: Int = 14_000): String {
        val lines = ArrayList<String>()
        for (m in msgs) when {
            m.role == "user" -> lines += "USER: " + m.content.take(800)
            m.role == "assistant" && !m.isError && m.content.isNotBlank() -> lines += "AI: " + com.aura.agent.net.ThinkSplit.strip(m.content).take(600)
            m.role == "tool" -> lines += "STEP ${m.toolName} ${m.toolArgs.orEmpty().take(200)} -> " + (if (m.isError) "FAILED " else "") + m.content.take(200).replace(Regex("\\s+"), " ")
            m.role == "summary" -> lines += "EARLIER (summary): " + m.content.take(1500)
        }
        val t = lines.joinToString("\n")
        return if (t.length > max) t.take(3000) + "\n...\n" + t.takeLast(max - 3000) else t
    }
}
