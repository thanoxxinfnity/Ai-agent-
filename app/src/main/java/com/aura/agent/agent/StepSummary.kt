package com.aura.agent.agent

/**
 * The one-line title of a folded run of tool steps, written the way a person would say it:
 * "Ran 3 commands, read 2 files", or for a single step what it did ("Searching the web: kotlin flow").
 */
object StepSummary {
    private enum class Kind(val one: String, val many: String, val verb: String) {
        RUN("command", "commands", "ran"),
        READ("file", "files", "read"),
        EDIT("file", "files", "edited"),
        SEARCH("search", "searches", "made"),
        PAGE("page", "pages", "opened"),
        OTHER("tool", "tools", "used"),
    }

    private fun kind(name: String): Kind = when {
        name in setOf("cloud_exec", "termux_run", "bash", "exec", "verify_project", "run_command", "shell") -> Kind.RUN
        name in setOf("github_read_file", "read_lines", "folder_read", "cloud_download", "read_file", "read_panel", "github_list_files", "folder_list", "list_dir") -> Kind.READ
        name in setOf("edit_file_diff", "cloud_edit_file", "folder_write", "folder_edit", "github_write_files", "write_file", "edit_file",
            "attachment_to_cloud", "attachment_to_repo", "cloud_upload", "push_folder_to_repo", "update_panel", "create_panel") -> Kind.EDIT
        name in setOf("web_search", "research", "search_code", "find_files", "folder_search", "search_memory", "mcp_search", "search_files") -> Kind.SEARCH
        name in setOf("web_fetch", "fetch_url", "open_url", "playwright_call", "agent_browser", "browse_page") -> Kind.PAGE
        else -> Kind.OTHER
    }

    private val PAST = mapOf(
        "Searching" to "Searched", "Reading" to "Read", "Running" to "Ran", "Editing" to "Edited", "Checking" to "Checked",
        "Opening" to "Opened", "Writing" to "Wrote", "Listing" to "Listed", "Finding" to "Found", "Creating" to "Created",
        "Pushing" to "Pushed", "Starting" to "Started", "Waiting" to "Waited", "Cloning" to "Cloned", "Sending" to "Sent",
        "Adding" to "Added", "Uploading" to "Uploaded", "Fetching" to "Fetched", "Browsing" to "Browsed", "Deploying" to "Deployed",
        "Saving" to "Saved", "Generating" to "Generated", "Downloading" to "Downloaded", "Building" to "Built", "Loading" to "Loaded",
        "Calling" to "Called", "Connecting" to "Connected", "Looking" to "Looked", "Deleting" to "Deleted", "Copying" to "Copied",
        "Packing" to "Packed", "Backing" to "Backed", "Getting" to "Got", "Preparing" to "Prepared", "Collecting" to "Collected",
        "Typing" to "Typed", "Tapping" to "Tapped", "Scrolling" to "Scrolled", "Pressing" to "Pressed", "Updating" to "Updated",
        "Setting" to "Set", "Asking" to "Asked", "Noting" to "Noted", "Scheduling" to "Scheduled", "Researching" to "Researched", "Forgetting" to "Forgot",
    )

    /** "Searching the web" -> "Searched the web": a finished step says what it did */
    fun past(label: String): String {
        val first = label.substringBefore(' ')
        return PAST[first]?.let { it + label.removePrefix(first) } ?: label
    }

    /** [steps] = tool name and its arguments, oldest first. */
    fun title(steps: List<Pair<String, String?>>): String {
        if (steps.isEmpty()) return ""
        if (steps.size == 1) {
            val (name, args) = steps[0]
            val d = Tools.detail(name, args)
            return past(Tools.label(name)) + if (d.isNotBlank()) ": $d" else ""
        }
        val counts = steps.groupingBy { kind(it.first) }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<Kind, Int>> { it.value }.thenBy { it.key.ordinal })
        val parts = counts.take(3).map { (k, n) ->
            if (k == Kind.SEARCH) (if (n == 1) "searched once" else "searched $n times")
            else "${k.verb} $n ${if (n == 1) k.one else k.many}"
        }.toMutableList()
        if (counts.size > 3) parts += "and more"
        return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
    }
}

/** The live "what it is doing" line, the way Gemini shows its thinking: a few words taken from what the model is writing right now. */
object LiveStatus {
    private val bold = Regex("""\*\*([^*\n]{3,90}?)\*\*""")
    private val split = Regex("""(?<=[.!?])\s+|\n+""")

    /** the newest bold heading the model wrote while reasoning, else its newest finished sentence; "" when there is nothing yet */
    fun headline(text: String, max: Int = 70): String {
        val t = text.takeLast(5000).replace(Regex("""</?think(?:ing)?>"""), "\n")
        var h = bold.findAll(t).lastOrNull()?.groupValues?.get(1) ?: run {
            val parts = t.split(split).map { it.trim() }.filter { it.length > 3 }
            if (parts.isEmpty()) return ""
            val done = if (parts.size > 1 && !Regex("""[.!?:]$""").containsMatchIn(parts.last())) parts.dropLast(1) else parts
            done.lastOrNull { it.length >= 12 } ?: return ""   // "Good." says nothing about the work
        }
        h = h.replace(Regex("""[`*_#>]+"""), "").trim().trimEnd('.', ':', ',', ';')
        if (h.length > max) h = h.take(max).substringBeforeLast(' ') + "..."
        return h.replaceFirstChar { it.uppercaseChar() }
    }
}
