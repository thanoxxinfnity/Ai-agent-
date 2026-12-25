package com.aura.agent.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * How one step of the work reads in the Summary sheet: which mark it gets, a title a person would write ("Created Chat.kt",
 * "Ran ./gradlew test"), and for a file the AI wrote or changed, the lines it added and removed.
 */
object StepView {
    enum class Mark { TERMINAL, FILE, SEARCH, WEB, GITHUB, KEY, TASK, WATCH, OTHER }

    /** one diff line: '+' added, '-' removed, ' ' kept; [no] = its line number in the file it belongs to */
    data class Line(val kind: Char, val no: Int, val text: String)
    data class Diff(val path: String, val created: Boolean, val added: Int, val removed: Int, val lines: List<Line>) {
        val name get() = path.substringAfterLast('/').ifBlank { path }
    }

    private val RUN = setOf("cloud_exec", "termux_run", "bash", "exec", "verify_project", "run_command", "shell", "job_output", "job_stop", "job_list", "agent_browser")
    private val FILES = setOf("github_read_file", "read_lines", "folder_read", "cloud_download", "read_file", "github_list_files", "folder_list", "list_dir",
        "edit_file_diff", "cloud_edit_file", "folder_write", "folder_edit", "github_write_files", "write_file", "edit_file", "attachment_to_cloud",
        "attachment_to_repo", "cloud_upload", "push_folder_to_repo", "folder_delete", "folder_copy", "folder_zip", "send_file")
    private val SEARCH = setOf("web_search", "research", "search_code", "find_files", "folder_search", "search_memory", "mcp_search", "search_files", "grep")
    private val WEB = setOf("youtube_info", "web_fetch", "fetch_url", "open_url", "playwright_call", "browse_page", "playwright_tools", "vercel_deploy")
    private val KEYS = setOf("api_request", "api_list", "api_configure", "request_api_key")
    private val TASKS = setOf("schedule_check", "schedule_cancel", "update_plan", "todo_write", "task_create", "task_update", "task_list", "save_memory", "delete_memory", "use_skill", "hand_off", "report_back")

    fun mark(name: String): Mark = when {
        name == "watch" || name == "watch_stop" || name == "watch_event" -> Mark.WATCH
        name in RUN -> Mark.TERMINAL
        name in FILES -> Mark.FILE
        name in SEARCH -> Mark.SEARCH
        name in WEB -> Mark.WEB
        name in KEYS -> Mark.KEY
        name in TASKS -> Mark.TASK
        name.startsWith("github_") || name == "cloud_clone" -> Mark.GITHUB
        name.startsWith("folder_") -> Mark.FILE
        else -> Mark.OTHER
    }

    private fun obj(args: String?): JsonObject? = if (args.isNullOrBlank()) null else runCatching { Json.parseToJsonElement(args) as? JsonObject }.getOrNull()
    private fun JsonObject.s(vararg keys: String): String? = keys.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }

    /** The files a step wrote or changed, as diffs (empty for any other step). */
    fun diffs(name: String, args: String?): List<Diff> {
        val o = obj(args) ?: return emptyList()
        val path = o.s("path", "file", "filename").orEmpty()
        val old = o.s("search", "old_text", "old_str", "old_string")
        val new = o.s("replace", "new_text", "new_str", "new_string")
        return when {
            name == "github_write_files" -> (o["files"] as? JsonArray).orEmpty().mapNotNull { f ->
                val fo = f as? JsonObject ?: return@mapNotNull null
                val p = fo.s("path") ?: return@mapNotNull null
                created(p, fo.s("content").orEmpty())
            }
            old != null && new != null && path.isNotBlank() -> listOf(changed(path, old, new))
            path.isNotBlank() && name in setOf("write_file", "folder_write", "cloud_write_file", "create_file") -> o.s("content")?.let { listOf(created(path, it)) }.orEmpty()
            else -> emptyList()
        }
    }

    private fun lines(t: String) = t.removeSuffix("\n").split('\n')

    fun created(path: String, content: String): Diff {
        val ls = if (content.isEmpty()) emptyList() else lines(content)
        return Diff(path, true, ls.size, 0, ls.mapIndexed { i, s -> Line('+', i + 1, s) })
    }

    /** an exact replace: the shared start and end stay as context, the rest is removed and added */
    fun changed(path: String, old: String, new: String): Diff {
        val a = if (old.isEmpty()) emptyList() else lines(old)
        val b = if (new.isEmpty()) emptyList() else lines(new)
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val out = ArrayList<Line>()
        for (i in 0 until head) out += Line(' ', i + 1, a[i])
        for (i in head until a.size - tail) out += Line('-', i + 1, a[i])
        for (i in head until b.size - tail) out += Line('+', i + 1, b[i])
        for (i in b.size - tail until b.size) out += Line(' ', i + 1, b[i])
        return Diff(path, false, b.size - tail - head, a.size - tail - head, out)
    }

    /** "Created Chat.kt", "Edited Main.kt", or what the step did with its main argument ("Ran ./gradlew test"). */
    fun title(name: String, args: String?, running: Boolean): String {
        val d = diffs(name, args)
        if (d.size == 1) return (if (d[0].created) "Created " else "Edited ") + d[0].name
        if (d.size > 1) return "Wrote ${d.size} files"
        val label = Tools.label(name)
        val verb = if (running) label else StepSummary.past(label)
        val detail = Tools.detail(name, args)
        return when {
            mark(name) == Mark.TERMINAL && detail.isNotBlank() -> (if (running) "Running " else "Ran ") + detail
            detail.isNotBlank() -> "$verb: $detail"
            else -> verb
        }
    }
}
