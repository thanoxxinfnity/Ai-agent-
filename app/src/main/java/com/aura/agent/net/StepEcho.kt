package com.aura.agent.net

/**
 * A weak model sometimes writes a step log ("Steps I already took: - bash {...}") as its answer instead of calling the tool. Such lines
 * never reach the chat or the next request, and the model is told to make a real call. The sandbox does the same (exec_server.py,
 * _strip_steps).
 */
object StepEcho {
    /** above the log of earlier steps that goes to the model with the user's message */
    const val HEAD = "[Zauric log: tools that already ran in this chat, results shortened. The user did not write this and does not see it. Never write such lines yourself: to do something, call the tool."
    private val head = Regex("^[^\\w\\n`]{0,6}(?:steps i already took\\b|\\[?(?:zauric|aura) log\\b)[^\\n]*", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private const val TOOLS = "bash|read_file|write_file|edit_file|list_dir|search_files|web_search|research|fetch_url|send_file|send_release_apk|generate_image|use_skill|find_skills|ask_user|schedule_check|watch(?:_stop)?|job_(?:output|stop|list)|task_(?:create|update|list)|team_assign|make_game_apk|read_lines|edit_file_diff|web_fetch|agent_browser|(?:cloud|folder|browser|studio|github)_\\w+|mcp__\\w+"
    private val line = Regex("^[ \\t]*(?:[-*\u2022][ \\t]*)?`?(?:$TOOLS)`?[ \\t]+\\{[ \\t]*\"[^\\n]*(?:\\n|(?![\\s\\S]))", RegexOption.MULTILINE)
    private val more = Regex("[ \\t]*(?:[-*\u2022]|\\(note\\)|\\.\\.\\.|->|\\])")

    fun has(s: String): Boolean = strip(s) != s

    fun strip(s: String): String {
        var out = s
        for (i in 0 until 20) {
            val h = head.findAll(out).firstOrNull { !CallMarkup.quoted(out, it.range.first) } ?: break
            val lines = out.substring(h.range.last + 1).split("\n").drop(1)
            val rest = lines.indexOfFirst { it.isNotBlank() && more.matchAt(it, 0) == null && line.matchAt(it, 0) == null }.let { if (it < 0) lines.size else it }
            out = out.substring(0, h.range.first).trimEnd() + "\n\n" + lines.drop(rest).joinToString("\n")
        }
        val now = out
        out = line.replace(now) { if (CallMarkup.quoted(now, it.range.first)) it.value else "" }
        return if (out == s) s else out.trim()
    }
}
