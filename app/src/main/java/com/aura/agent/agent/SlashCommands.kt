package com.aura.agent.agent

/**
 * Slash commands typed at the start of a message ("/fix the login crash") load an instruction profile for that turn.
 * The text after the command is the user's request; the profile is added in front of it for the model only.
 */
object SlashCommands {
    class Profile(val name: String, val title: String, val hint: String, val instructions: String)

    val ALL = listOf(
        Profile("plan", "Plan", "Plan first, then wait for a go",
            "Do not change anything yet. Investigate with read-only tools, then reply with a numbered plan: the steps, the files or services involved, the risks and how you will verify the result. Ask the user to confirm before you execute."),
        Profile("code", "Code", "Write complete, working code",
            "Write complete, production-quality code for the request: every file whole, no placeholders or TODOs. Run or build it with the tools you have, fix every error you see, and deliver standalone files as artifacts."),
        Profile("fix", "Fix", "Find the root cause and fix it",
            "Debug mode. Reproduce the problem first, read the real error and the code around it, find the root cause (not the symptom), make the smallest correct fix, then run it again to prove it is fixed. Report the cause and the fix in two or three lines."),
        Profile("research", "Research", "Search widely, cite sources",
            "Research mode. Search the web and read several primary sources before answering; for a wide question split it across parallel research workers (spawn_subagents or swarm). Compare what they say, note disagreements, and give a concise answer with the source links."),
        Profile("deep", "Deep", "Think hard before answering",
            "Deep mode. Take your time: reason step by step inside the think block, consider at least two approaches and their trade-offs, check edge cases, and verify your result before you answer."),
    )

    /** the user's own commands (Settings > My commands), read when a message is typed or sent */
    @Volatile var custom: () -> List<com.aura.agent.data.MyCommand> = { emptyList() }

    /** the built-in commands and then the user's own */
    fun all(): List<Profile> = ALL + custom().filter { c -> ALL.none { it.name == c.name } }.map { Profile(it.name, "/" + it.name, it.hint.ifBlank { "Your command" }, it.prompt) }

    private val head = Regex("^/([a-z0-9][a-z0-9-]*)(?![a-z0-9-])\\s*", RegexOption.IGNORE_CASE)

    /** The profile a message starts with, and the rest of the message; null profile when it does not start with a known command. */
    fun parse(text: String): Pair<Profile?, String> {
        val m = head.find(text.trimStart()) ?: return null to text
        val p = all().firstOrNull { it.name.equals(m.groupValues[1], true) } ?: return null to text
        return p to text.trimStart().substring(m.range.last + 1).trim()
    }

    /** The message as the model sees it: the profile's instructions, then the request. */
    fun expand(text: String): String {
        val (p, rest) = parse(text)
        p ?: return text
        return "[Profile: ${p.title}] ${p.instructions}\n\n" + rest.ifBlank { "(no request text: ask what to work on)" }
    }

    /** Commands matching what the user is typing ("/" or "/fi"), for the suggestion list. */
    fun suggest(input: String): List<Profile> {
        val m = Regex("^/([a-z0-9-]*)$", RegexOption.IGNORE_CASE).find(input.trimStart()) ?: return emptyList()
        return all().filter { it.name.startsWith(m.groupValues[1], true) }
    }
}
