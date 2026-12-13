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
        name in setOf("cloud_exec", "termux_run", "bash", "exec", "verify_project", "run_command", "shell", "studio_shell", "studio_blender", "studio_godot") -> Kind.RUN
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

/**
 * The live "what it is doing" line while the AI thinks: a short phrase taken from what the model is writing right
 * now ("Finding the anime villain known as the King of Curses"), never the user's own words read back to them.
 */
object LiveStatus {
    private val bold = Regex("""\*\*([^*\n]{3,90}?)\*\*""")
    private val split = Regex("""(?<=[.!?])\s+|\n+""")
    // "Okay, so now I'll ..." -> "I'll ...": words that open a sentence and say nothing ("First", "Next" only before a comma or "I ...")
    private val filler = Regex("""^(?:(?:okay|ok|alright|all right|so|hmm+|well|great|right|good|got it|perfect|yes|sure|wait|actually)\b[,.!:]?\s*|(?:now|first|firstly|next|then)(?:\s*,\s*|\s+(?=(?:I|I'll|I'm|I've|let|let's|we)\b)))+""", RegexOption.IGNORE_CASE)
    private val doing = Regex("""^(?:I'm|I am|We're|We are)\s+(?:now\s+|just\s+|also\s+|currently\s+)?([a-z]+ing)\b(.*)""", RegexOption.IGNORE_CASE)
    private val intent = Regex(
        """^(?:I need to|I have to|I should|I'll|I will|I'm going to|I am going to|Let me|Let's|I want to|I must|We need to|We should|I can|I'd better|Time to|I now need to|I plan to|I'm about to|My next step is to|The next step is to|Next step is to)\s+""" +
            """(?:(?:now|first|then|also|just|quickly|carefully|really|still|actually|next|again|probably)\s+)*([a-z]+)\b(.*)""",
        RegexOption.IGNORE_CASE,
    )
    private val asks = Regex("""^the user(?:'s question)?(?:\s+(?:is|has|was))?\s+(?:asking|asks|asked|wants to know|wondering|wonders|wants|requests|requested|needs|would like)\b\s*(?:about\s+|for\s+|me to\s+)?(.*)""", RegexOption.IGNORE_CASE)
    private val wh = Regex("""^(who|what|which|how|why|when|where|whether|if)\b""", RegexOption.IGNORE_CASE)
    private val notVerbs = setOf("the", "a", "an", "it", "this", "that", "not", "my", "your", "to", "be")
    private val double = setOf("run", "rerun", "get", "set", "reset", "put", "plan", "stop", "cut", "sit", "begin", "swap", "ship", "map", "scan", "drop", "log", "hit", "let", "dig", "chat", "skip", "wrap", "trim", "pin", "tap", "step", "grab", "prep", "debug", "commit", "submit", "admit", "refer", "prefer", "occur", "permit", "forget", "upset", "shop", "plot", "spot", "jot", "zip", "tag", "flag", "drag", "nod", "pat", "rob", "slip", "split", "strip", "sum", "tip", "top")

    /** "find" -> "finding", "write" -> "writing", "plan" -> "planning", "verify" -> "verifying" */
    fun ing(verb: String): String {
        val w = verb.lowercase()
        return when {
            w.endsWith("ing") -> w
            w == "be" || w == "see" -> w + "ing"
            w.endsWith("ie") -> w.dropLast(2) + "ying"
            w.endsWith("ee") || w.endsWith("ye") || w.endsWith("oe") -> w + "ing"
            w.endsWith("e") && w.length > 2 -> w.dropLast(1) + "ing"
            w in double -> w + w.last() + "ing"
            else -> w + "ing"
        }
    }

    /** One sentence of reasoning as a status: "Let me check the logs" -> "Checking the logs". Null when it says what the work is only by repeating the user. */
    fun gist(sentence: String): String? {
        var t = sentence.trim().replace(Regex("""[`*_#>]+"""), "").replace(Regex("""\s+"""), " ").trim().trimEnd('.', ':', ',', ';', '!')
        t = t.replace(filler, "").trim()
        if (t.isEmpty()) return null
        if (t.startsWith("Thinking about ", true)) return null   // the user's message read back: says nothing new
        doing.find(t)?.let { m -> return m.groupValues[1] + m.groupValues[2] }
        intent.find(t)?.let { m -> val v = m.groupValues[1]; if (v.lowercase() !in notVerbs) return ing(v) + m.groupValues[2] }
        asks.find(t)?.let { m -> val rest = m.groupValues[1].trim().trimEnd('?'); return if (wh.containsMatchIn(rest)) "Working out $rest" else "Understanding the request" }
        return t
    }

    private fun intentLike(s: String): Boolean { val t = s.trim().replace(filler, ""); return doing.containsMatchIn(t) || intent.containsMatchIn(t) }

    /**
     * The newest bold heading the model wrote while reasoning (the way reasoning models title each step), else its newest finished
     * sentence that says what it will do, else its newest finished sentence; "" when there is nothing yet.
     */
    fun headline(text: String, max: Int = 90): String {
        val t = text.takeLast(5000).replace(Regex("""</?think(?:ing)?>"""), "\n")
        var h = bold.findAll(t).lastOrNull()?.groupValues?.get(1) ?: run {
            val parts = t.split(split).map { it.trim() }.filter { it.length > 3 }
            if (parts.isEmpty()) return ""
            val done = (if (parts.size > 1 && !Regex("""[.!?:]$""").containsMatchIn(parts.last())) parts.dropLast(1) else parts).filter { it.length >= 12 }   // "Good." says nothing about the work
            if (done.isEmpty()) return ""
            done.takeLast(4).lastOrNull(::intentLike) ?: done.last()
        }
        h = gist(h) ?: return ""
        if (h.length > max) h = h.take(max).substringBeforeLast(' ') + "..."
        return h.replaceFirstChar { it.uppercaseChar() }
    }

    /** A status line the sandbox sent: an older sandbox reads the user's own words back ("Thinking about ..."), which is shown as "Thinking". */
    fun fromServer(line: String): String {
        val l = line.trim()
        if (l.startsWith("Thinking about ", true)) return "Thinking"
        val bare = l.replace(filler, "")
        return if (intentLike(l) || asks.containsMatchIn(bare)) gist(l)?.replaceFirstChar { it.uppercaseChar() } ?: l else l
    }
}
