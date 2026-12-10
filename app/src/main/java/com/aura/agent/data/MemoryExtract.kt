package com.aura.agent.data

/**
 * Automatic long-term memory, without an extra AI call: from each message the user sends, lasting facts are picked out by pattern
 * (stated preferences, project paths, API endpoints, names) and kept in the local full-text memory as kind "auto". Only the facts that match
 * a later message are put into the prompt. Messages that contain a secret are never mined, and URL query strings (often keys) are dropped.
 */
object MemoryExtract {
    const val KIND = "auto"
    const val KEEP = 300

    class Fact(val key: String, val text: String)

    private val pref = Regex(
        "(?i)\\b(i (?:prefer|like|love|hate|always|never|usually|use|want)\\b[^.!?\\n]{3,140}|(?:always|never) use [^.!?\\n]{2,120}|my (?:name|project|app|repo|server|website|domain|email|stack|language|timezone|city) is [^.!?\\n]{2,100}|call me [^.!?\\n]{2,40}|" +
            "mujhe [^.!?\\n]{3,120} (?:pasand|chahiye) [^.!?\\n]{0,40}|mera (?:naam|project|app|server|domain) [^.!?\\n]{2,100}|main hamesha [^.!?\\n]{3,120}|hamesha [^.!?\\n]{3,120} (?:use|karo|karna)[^.!?\\n]{0,40})")
    private val path = Regex("(?<![\\w:/])((?:/sdcard|/storage|/data/data|/home|/root|/opt|/var/www|/srv|~)(?:/[\\w.@+-]+)+/?|[A-Za-z]:\\\\(?:[\\w .-]+\\\\?)+)")
    private val url = Regex("https?://[\\w.-]+(?::\\d+)?(?:/[\\w./%~+-]*)?")
    private val apiLike = Regex("(?i)(api|/v\\d|graphql|webhook|endpoint|/rpc|/chat/completions|/messages)")

    fun facts(message: String, hasSecret: (String) -> Boolean = { false }): List<Fact> {
        val t = message.trim()
        if (t.length < 8 || t.startsWith("[Profile:") || hasSecret(t)) return emptyList()
        val out = LinkedHashMap<String, String>()
        pref.findAll(t).forEach { m -> m.value.trim().trimEnd(',', ';', ':').takeIf { it.length >= 8 }?.let { out["pref:" + norm(it)] = "User said: \"$it\"" } }
        path.findAll(t).forEach { m -> m.groupValues[1].trimEnd('/', '.', ',').takeIf { it.count { c -> c == '/' || c == '\\' } >= 2 }?.let { out["path:" + it.lowercase()] = "Path the user works with: $it" } }
        url.findAll(t).forEach { m ->
            val u = m.value.trimEnd('.', ',', ')')
            if (apiLike.containsMatchIn(u)) out["api:" + u.lowercase()] = "API endpoint the user uses: $u"
        }
        return out.entries.take(8).map { Fact(MemoryExtract.KIND + ":" + it.key.hashCode().toUInt().toString(16), it.value) }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").replace(Regex("\\s+"), " ").trim()

    /** Saves what [message] says that is worth keeping; returns how many facts were stored or refreshed. */
    fun remember(store: MemoryStore, message: String, hasSecret: (String) -> Boolean): Int {
        val f = facts(message, hasSecret)
        if (f.isEmpty()) return 0
        f.forEach { store.upsert(it.key, KIND, it.text) }
        store.trimKind(KIND, KEEP)
        return f.size
    }
}
