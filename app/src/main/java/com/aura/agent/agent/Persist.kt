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

    // the same patterns as _unfinished in exec_server.py; both are checked with unfinished.json
    private val intent = Regex("""\b(let me|let's|i'll|i will|i am going to|i'm (now )?going to|now i|next,? i|first,? i|going to (check|read|look|run|create|update|fix|open|search|write|build)|please wait|one moment|just a (moment|second|minute)|hold on)\b|\bi(?:'| a)?m (now |just )?(\w+ing)\b|\b(ab main|ab hum|main ab|dekhte hain|check karta|pehle main|phir main|ruko|thod[ie] der)\b|\b\w+(ta|ti) (hoon|hu|hun)\b|\b(raha|rahi) (hoon|hu|hun)\b|\brahe hain\b|\b\w+(unga|ungi|oonga|oongi|enge)\b|(रहा|रही|ता|ती) (हूँ|हूं|हु)|रहे हैं|(ूंगा|ूँगा|ूंगी|ूँगी|ऊंगा|ऊँगा|ऊंगी|ऊँगी|एंगे)""", RegexOption.IGNORE_CASE)
    private val action = Regex("""\b(creat|writ|read|open|check|look|run|build|mak(e|ing)|fix|updat|search|add|install|edit|start|set(ting)? up|implement|download|upload|send|deploy|generat|convert|fetch|extract|analy|dekh|bana|likh|khol|chala|kar|bhej|nikal)|कर|बना|देख|भेज|डाउनलोड|खोल|लिख|चला""", RegexOption.IGNORE_CASE)
    private val closing = Regex("""\b(done|completed|finished|all set|here is|here's|summary|ho gaya|ho gayi|kar diya|kar di|complete ho)\b""", RegexOption.IGNORE_CASE)
    /** it waits for the user, or offers more */
    private val theirs = Regex("""\b(let me know|if you|whenever you|when you|once you|after you|feel free|happy to|glad to|i'll be here|batao|bata do|bata dena|bataiye|bolo|bol do|bolna|kaho|agar|chaho|chahiye|chahte|kaise madad|madad kar)\b|अगर|बताओ|बताइए|बता दो|बता दें|बोलो|बोल दो|चाहिए|चाहो|चाहें""", RegexOption.IGNORE_CASE)
    private val trimEnd = Regex("[\\s*_`~>\u200d\ufe0f\u2600-\u27bf\\x{1f000}-\\x{1faff}]+$")
    const val STALL_STOP = "The model stopped several times without doing the next step, so the work is not finished. Send \"continue\" to go on, or pick another model."

    /**
     * Some models cannot use the tool interface and write the call as text instead: {"tool":"web_search","query":"..."} or {"name":"read_lines","arguments":{...}},
     * one per line or in a code block. When every such object names a tool Zauric really has, they are returned as calls so the work goes on instead of stopping on the JSON.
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
        val t = if (text.trimEnd().endsWith("```")) "" else trimEnd.replace(text, "")
        if (t.isEmpty() || t.last() in "?\uff1f") return false
        val last = t.split(Regex("(?<=[.!?\u0964\u2026])\\s+|\n+")).last { it.isNotBlank() }.trim().lowercase().replace('\u2019', '\'')
        if (last.length > 300 || theirs.containsMatchIn(last)) return false
        if (t.last() in ":\uff1a") return ranTools || t.length <= 700
        if ((t.endsWith("...") || t.endsWith("\u2026")) && (ranTools || t.length < 120)) return true
        // before any tool ran only a short announcement counts ("I'll create the file"), so ordinary chat replies are not pushed
        fun at(r: Regex) = r.findAll(last).lastOrNull()?.range?.first ?: -1   // "downloaded it, now I build it" is not an end, "I will ... done" is
        return at(intent) > at(closing) && (ranTools || (t.length < 280 && action.containsMatchIn(last)))
    }
}
