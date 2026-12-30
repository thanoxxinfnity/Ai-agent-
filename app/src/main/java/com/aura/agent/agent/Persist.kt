package com.aura.agent.agent

/**
 * Finishes the job: a model sometimes ends its turn with "Let me read the file now:" and no tool call, which would stop the whole task after one step.
 * [unfinished] spots that kind of half-sentence; the runner then sends [CONTINUE] (hidden from the chat) so the work goes on. A question to the user, a long answer
 * or a closing summary is never mistaken for it.
 */
object Persist {
    const val CONTINUE = "[auto-continue] You stopped after announcing the next step instead of doing it. Do it now with your tools, do not describe it again, and keep going until the whole task is finished. Only write the final summary when everything is done. If you really need an answer from the user, ask one short question."
    const val MAX_CONTINUES = 3
    /** a message the user typed while the agent worked: answer it, and keep the work going */
    const val HEARD = "[The user sent the message above while you were working. Answer it now in a short reply, and in that same reply keep calling the tools you need to go on with the task you were doing: do not stop it. Stop or change course only if they ask you to.]"
    const val DONE_MARK = "(nothing left)"
    const val GO_ON = "[auto-continue] Now go on with the task you were working on before the user's message, from where you left off. If that task is already finished, or the user asked you to stop it, reply with only $DONE_MARK"
    fun isDoneMark(text: String) = com.aura.agent.net.ThinkSplit.whole(text).first.trim().trim('.').lowercase().let { it == DONE_MARK || it == DONE_MARK.trim('(', ')') }
    const val FAKED = "[auto-continue] You wrote a tool result yourself, but no tool ran: results only come back from real tool calls. Call the tool now (a real function call, not text) and wait for its result. Never write results, outputs or errors for a tool you did not call."
    const val RAW_CALL = "[auto-continue] You wrote a tool call as text, and it was incomplete or could not be read, so nothing ran. Make the call again as a real function call, not as text. If it was cut off because it was long, write big files in several smaller steps."
    const val STEP_LOG = "[auto-continue] You wrote a line of a step log as text, so nothing ran and the user saw nothing. Now do the next step with a real function call, or, when the work is finished, write the answer for the user in your own words."
    const val RAW_STOP = "The model kept writing its tool calls as text, so the work stopped here. Send \"continue\" to try again, or pick another model."
    const val NO_ANSWER = "[auto-continue] Your last reply had only reasoning and no answer for the user. Now either call the tool you need or write the answer itself (plain text, no think tags)."

    private val intent = Regex("""\b(let me|let's|i'll|i will|i am going to|i'm going to|now i|next,? i|first,? i|going to (check|read|look|run|create|update|fix|open|search|write|build))\b|\b(ab main|ab hum|main ab|dekhta hoon|dekhta hu|karta hoon|karta hu|karunga|karungi|chalata hoon|dekhte hain|check karta|pehle main|phir main)\b""")
    private val action = Regex("""\b(create|write|read|open|check|look|run|build|make|fix|update|search|add|install|edit|start|set up|implement|dekh|bana|likh|khol|chala|kar)""")
    private val closing = Regex("""\b(done|completed|finished|all set|here is|here's|summary|ho gaya|ho gayi|kar diya|kar di|complete ho)\b""")

    /**
     * Some models cannot use the tool interface and write the call as text instead: {"tool":"web_search","query":"..."} or {"name":"read_lines","arguments":{...}},
     * one per line or in a code block. When every such object names a tool Aura really has, they are returned as calls so the work goes on instead of stopping on the JSON.
     */
    fun textCalls(text: String, known: Set<String>): List<com.aura.agent.net.ToolCall>? {
        var x = text.trim()
        if (x.isEmpty() || x.length > 20_000) return null
        x = x.replace(Regex("(?s)<tool_call>(.*?)</tool_call>"), "$1").replace("```json", "").replace("```", "").trim()
        val json = kotlinx.serialization.json.Json { isLenient = true }
        val objs = ArrayList<kotlinx.serialization.json.JsonObject>()
        fun take(e: kotlinx.serialization.json.JsonElement?): Boolean = when (e) {
            is kotlinx.serialization.json.JsonObject -> { objs += e; true }
            is kotlinx.serialization.json.JsonArray -> e.all { take(it) }
            else -> false
        }
        val whole = runCatching { json.parseToJsonElement(x) }.getOrNull()
        if (whole != null) { if (!take(whole)) return null }
        else for (line in x.lines().filter { it.isNotBlank() }) { if (!take(runCatching { json.parseToJsonElement(line.trim()) }.getOrNull())) return null }
        if (objs.isEmpty() || objs.size > 8) return null
        val out = ArrayList<com.aura.agent.net.ToolCall>()
        for ((i, o) in objs.withIndex()) {
            fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            val nameKey = listOf("tool", "name", "tool_name", "function").firstOrNull { str(it) != null } ?: return null
            val name = str(nameKey)!!
            if (name !in known) return null
            val argKey = listOf("arguments", "args", "parameters", "input").firstOrNull { o[it] != null }
            val args = when (val a = argKey?.let { o[it] }) {
                is kotlinx.serialization.json.JsonObject -> a.toString()
                is kotlinx.serialization.json.JsonPrimitive -> a.content.takeIf { it.trim().startsWith("{") } ?: "{}"
                else -> kotlinx.serialization.json.JsonObject(o.filterKeys { it != nameKey }).toString()
            }
            out += com.aura.agent.net.ToolCall("txt_" + System.nanoTime() + "_" + i, name, args)
        }
        return out
    }

    /** [ranTools]: this run already used tools, so a short "I'll do X" is a pause in the middle of work, not a chat reply. */
    fun unfinished(text: String, ranTools: Boolean): Boolean {
        val t = text.trim().removeSuffix("```").trim()
        if (t.isEmpty() || t.length > 700 || t.endsWith("?")) return false
        if (t.endsWith(":") || t.endsWith("...") || t.endsWith("…")) return true
        val last = t.lowercase().split(Regex("\n\\s*\n")).last()
        // before any tool ran only a short announcement counts ("I'll create the file"), so ordinary chat replies are not pushed
        return intent.containsMatchIn(last) && !closing.containsMatchIn(last) && (ranTools || (t.length < 280 && action.containsMatchIn(last)))
    }
}
