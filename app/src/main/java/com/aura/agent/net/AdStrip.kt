package com.aura.agent.net

/**
 * Some providers put a paid advert into the answer of a model ("Sponsored", a link, then a question that pushes it). It is not part of
 * the answer, so it never reaches the chat or the next request. The sandbox does the same (exec_server.py, _strip_ads) and so does
 * the gateway (aura_gateway.js, stripAds).
 */
object AdStrip {
    private val HEAD = Regex("^[^A-Za-z0-9\\u0900-\\u097F\\n`]{0,12}(?:sponsored|advertisement|promoted|\\u0938\\u094D\\u092A\\u0949\\u0928\\u094D\\u0938\\u0930\\u094D\\u0921|\\u092A\\u094D\\u0930\\u093E\\u092F\\u094B\\u091C\\u093F\\u0924)" +
        "(?: +(?:content|message|links?|results?|ads?|by[^\\n:]{0,60}))?[ \\t*_~|]*(:[^\\n]*)?$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val LINK = Regex("https?://|\\]\\(")
    /** the address an advert network counts clicks with: such a line is an advert even without a label */
    private val TRACKED = Regex("^[^\\n]*https?://[\\w.-]*\\btrygravity\\.(?:com|ai)/go/[^\\n]*$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val PARAGRAPH = Regex("\\s*\\S[\\s\\S]*?(?=\\n[ \\t]*\\n|(?![\\s\\S]))")
    private val PUSH = Regex("option|skip|sponsor|\\u0935\\u093F\\u0915\\u0932\\u094D\\u092A|\\u0938\\u094D\\u0915\\u093F\\u092A", RegexOption.IGNORE_CASE)
    private val RULE = Regex("(?:^|\\n)[ \\t]*(?:-{3,}|\\*{3,}|_{3,})(?![\\s\\S])")

    fun has(s: String): Boolean = strip(s) != s

    fun strip(s: String): String {
        val head = HEAD.findAll(s).firstOrNull { !CallMarkup.quoted(s, it.range.first) && end(s, it) >= 0 }
        if (head != null) {
            var rest = s.substring(end(s, head)).trim()
            // the question that pushes the advert, when it is all that is left
            if (rest.length <= 400 && '<' !in rest && !Regex("\\n[ \\t]*\\n").containsMatchIn(rest) && PUSH.containsMatchIn(rest) && !LINK.containsMatchIn(rest)) rest = ""
            val before = RULE.replace(s.substring(0, head.range.first).trimEnd(), "").trimEnd()
            return (before + if (rest.isEmpty()) "" else "\n\n" + strip(rest)).trim()
        }
        val out = TRACKED.replace(s) { if (CallMarkup.quoted(s, it.range.first)) it.value else "" }
        return if (out == s) s else out.replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** where the advert under [head] ends, or -1 when it is no advert: a heading with no link below it. While it is still being written it is one */
    private fun end(s: String, head: MatchResult): Int {
        val inline = head.groupValues[1].trim(':', ' ', '\t', '*', '_').isNotEmpty()
        var pos = if (inline) head.range.first else head.range.last + 1
        for (i in 0 until 3) {
            val p = PARAGRAPH.matchAt(s, pos) ?: return if (inline) -1 else s.length
            pos = p.range.last + 1
            if (LINK.containsMatchIn(p.value)) return pos
        }
        return if (!inline && s.substring(pos).isBlank()) s.length else -1
    }
}
