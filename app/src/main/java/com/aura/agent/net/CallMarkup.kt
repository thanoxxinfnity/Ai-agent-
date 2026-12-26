package com.aura.agent.net

import kotlinx.serialization.json.*

/**
 * Some models, or the servers in front of them, now and then write a tool call into the answer in their own markup instead of sending
 * it as a call. Such a call is run like a real one when it is complete, ends the answer and names a tool that exists; the markup
 * itself never reaches the chat. The sandbox does the same (exec_server.py, _calls_from_text).
 */
object CallMarkup {
    private const val BAR = "[\\uff5c|]"
    private const val P = "(?:$BAR\\s*DSML\\s*$BAR\\s*|antml:)?"
    private const val SEP = "[\\u2581_ ]"
    private const val END = "(?![\\s\\S])"
    private val START = Regex("<\\s*/?\\s*$BAR\\s*DSML|<(?:antml:)?invoke\\s+name\\s*=|<(?:antml:)?function_calls>|<tool_calls?>|<function=[\\w.-]" +
        "|<\\s*$BAR\\s*tool${SEP}calls?${SEP}begin|<\\s*/?\\s*$BAR\\s*(?:D(?:S(?:ML?)?)?)?$END|<(?:antml:)?(?:invoke|function_c|tool_c)[^<>\\n]*$END")
    private val INVOKE = Regex("<\\s*${P}invoke\\s+name\\s*=\\s*[\"']([^\"']+)[\"'][^<>]*>")
    private val INVOKE_END = Regex("<\\s*/\\s*${P}invoke\\s*>")
    private val PARAM = Regex("<\\s*${P}parameter\\s+name\\s*=\\s*[\"']([^\"']+)[\"']([^<>]*)>")
    private val PARAM_END = Regex("<\\s*/\\s*${P}parameter\\s*>")
    private val FUNC = Regex("<function=([\\w.-]+)\\s*>")
    private val FUNC_PARAM = Regex("<parameter=([\\w.-]+)\\s*>")
    private val FUNC_END = Regex("</function>")
    private val JSON_CALL = Regex("<tool_call>\\s*(\\{[\\s\\S]*?\\})\\s*</tool_call>")
    private val TOKEN = Regex("<\\s*$BAR\\s*tool${SEP}call${SEP}begin\\s*$BAR\\s*>([\\s\\S]*?)<\\s*$BAR\\s*tool${SEP}sep\\s*$BAR\\s*>([\\s\\S]*?)<\\s*$BAR\\s*tool${SEP}call${SEP}end\\s*$BAR\\s*>")
    private const val WRAP = "(?:<\\s*/?\\s*(?:$BAR\\s*DSML\\s*$BAR\\s*\\w+|(?:antml:)?function_calls|tool_calls?|/?function)\\s*>" +
        "|<\\s*$BAR\\s*(?:tool${SEP}calls?${SEP}(?:begin|end)|end${SEP}of${SEP}sentence)\\s*$BAR\\s*>)"
    private val WRAPS = Regex(WRAP)
    private val NEXT_WRAP = Regex("\\s*$WRAP")
    private val RESULT = Regex("^<(function_results|tool_results?|tool_response)>", RegexOption.IGNORE_CASE)
    private val SAID = Regex("string\\s*=\\s*[\"'](true|false)")

    private class Arg(val name: String, val value: String, val attrs: String)
    private class Found(val name: String?, val args: List<Arg>?, val json: String = "")
    private class Read(val calls: List<Found>, val end: Int, val whole: Boolean)

    /** inside a ``` block or `code` on its line */
    internal fun quoted(s: String, at: Int): Boolean = s.substring(0, at).let { b -> b.split("```").size % 2 == 0 || b.substringAfterLast('\n').count { it == '`' } % 2 == 1 }

    /** where call markup begins, or -1; inside `code` or a ``` block it is only shown, never a call */
    private fun start(s: String): Int {
        for (m in START.findAll(s)) if (!quoted(s, m.range.first)) return m.range.first
        return -1
    }

    fun has(s: String): Boolean = s.indexOf('<') >= 0 && start(s) >= 0

    private fun read(s: String, at: Int): Read {
        val found = ArrayList<Found>(); var pos = at
        while (true) {
            val m = listOfNotNull(INVOKE.find(s, pos), FUNC.find(s, pos), JSON_CALL.find(s, pos), TOKEN.find(s, pos)).minByOrNull { it.range.first } ?: break
            if (found.isNotEmpty() && WRAPS.replace(s.substring(pos, m.range.first), "").isNotBlank()) break
            pos = m.range.last + 1
            val invoke = INVOKE.matchesAt(s, m.range.first)
            if (!invoke && !FUNC.matchesAt(s, m.range.first)) {
                if (JSON_CALL.matchesAt(s, m.range.first)) { found += Found(null, null, m.groupValues[1]); continue }
                var name = m.groupValues[1].trim(); var body = m.groupValues[2].trim()
                if (name == "function") { name = body.substringBefore('\n'); body = body.substringAfter('\n', "") }
                body = body.trim()
                if (body.startsWith("```")) body = body.substringAfter('\n', "").substringBeforeLast("```")
                found += Found(name.trim(), null, body.trim()); continue
            }
            val args = ArrayList<Arg>()
            while (true) {
                val a = (if (invoke) PARAM else FUNC_PARAM).find(s, pos); val e = (if (invoke) INVOKE_END else FUNC_END).find(s, pos)
                if (e != null && (a == null || e.range.first < a.range.first)) { pos = e.range.last + 1; break }
                val z = a?.let { PARAM_END.find(s, it.range.last + 1) } ?: return Read(found, s.length, false)
                val v = s.substring(a.range.last + 1, z.range.first)
                args += Arg(a.groupValues[1], if (invoke) v else v.removePrefix("\n").removeSuffix("\n"), if (invoke) a.groupValues[2] else "")
                pos = z.range.last + 1
            }
            found += Found(m.groupValues[1], args)
        }
        if (found.isEmpty()) return Read(found, s.length, false)
        while (true) pos = (NEXT_WRAP.matchAt(s, pos) ?: break).range.last + 1
        return Read(found, pos, true)
    }

    /** the text without any call markup (also while it is still being written); what comes after a complete call stays */
    fun strip(s: String): String {
        if (s.indexOf('<') < 0) return s
        val at = start(s)
        if (at < 0) return s
        val after = s.substring(read(s, at).end).trim()
        return (s.substring(0, at).trimEnd() + if (after.isEmpty()) "" else "\n\n" + strip(after)).trim()
    }

    /** the calls a model wrote as text at the end of its answer; empty when there are none or not all of them can be used */
    fun calls(s: String, tools: List<ToolDef>): List<ToolCall> {
        if (tools.isEmpty() || s.indexOf('<') < 0) return emptyList()
        val at = start(s)
        if (at < 0) return emptyList()
        val r = read(s, at); val after = s.substring(r.end).trim()
        if (!r.whole || r.calls.size !in 1..8 || (after.isNotEmpty() && RESULT.find(after) == null)) return emptyList()
        fun obj(t: String) = runCatching { AppJsonLenient.parseToJsonElement(t.ifBlank { "{}" }) as? JsonObject }.getOrNull()
        return r.calls.map { f ->
            var name = f.name
            val args: JsonObject = if (f.args == null) {
                val o = obj(f.json) ?: return emptyList()
                if (name != null) o else {
                    name = (o["name"] as? JsonPrimitive)?.contentOrNull
                    when (val a = listOf("arguments", "parameters", "args").firstNotNullOfOrNull { o[it] }) {
                        null -> JsonObject(emptyMap()); is JsonObject -> a; is JsonPrimitive -> obj(a.content) ?: return emptyList(); else -> return emptyList()
                    }
                }
            } else {
                val props = tools.firstOrNull { it.name == name }?.params?.get("properties") as? JsonObject
                buildJsonObject {
                    f.args.forEach { a ->
                        val said = SAID.find(a.attrs)?.groupValues?.get(1)
                        val type = ((props?.get(a.name) as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull ?: "string"
                        val plain = if (said != null) said == "true" else type == "string"
                        put(a.name, (if (plain) null else runCatching { Json.parseToJsonElement(a.value.trim()) }.getOrNull()) ?: JsonPrimitive(a.value))
                    }
                }
            }
            if (name == null || tools.none { it.name == name }) return emptyList()
            ToolCall("txt_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12), name, args.toString())
        }
    }
}
