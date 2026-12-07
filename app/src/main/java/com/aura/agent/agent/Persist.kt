package com.aura.agent.agent

/**
 * Finishes the job: a model sometimes ends its turn with "Let me read the file now:" and no tool call, which would stop the whole task after one step.
 * [unfinished] spots that kind of half-sentence; the runner then sends [CONTINUE] (hidden from the chat) so the work goes on. A question to the user, a long answer
 * or a closing summary is never mistaken for it.
 */
object Persist {
    const val CONTINUE = "[auto-continue] You stopped after announcing the next step instead of doing it. Do it now with your tools, do not describe it again, and keep going until the whole task is finished. Only write the final summary when everything is done. If you really need an answer from the user, ask one short question."
    const val MAX_CONTINUES = 3

    private val intent = Regex("""\b(let me|let's|i'll|i will|i am going to|i'm going to|now i|next,? i|first,? i|going to (check|read|look|run|create|update|fix|open|search|write|build))\b|\b(ab main|ab hum|main ab|dekhta hoon|dekhta hu|karta hoon|karta hu|karunga|karungi|chalata hoon|dekhte hain|check karta|pehle main|phir main)\b""")
    private val closing = Regex("""\b(done|completed|finished|all set|here is|here's|summary|ho gaya|ho gayi|kar diya|kar di|complete ho)\b""")

    /** [ranTools]: this run already used tools, so a short "I'll do X" is a pause in the middle of work, not a chat reply. */
    fun unfinished(text: String, ranTools: Boolean): Boolean {
        val t = text.trim().removeSuffix("```").trim()
        if (t.isEmpty() || t.length > 700 || t.endsWith("?")) return false
        if (t.endsWith(":") || t.endsWith("...") || t.endsWith("…")) return true
        if (!ranTools) return false
        val last = t.lowercase().split(Regex("\n\\s*\n")).last()
        return intent.containsMatchIn(last) && !closing.containsMatchIn(last)
    }
}
