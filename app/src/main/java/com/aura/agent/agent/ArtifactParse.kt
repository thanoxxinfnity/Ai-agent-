package com.aura.agent.agent

/**
 * Splits an answer into plain text and <artifact title=".." type=".." language="..">...</artifact> blocks, also while it is still streaming:
 * an artifact whose closing tag has not arrived yet comes back with [Part.Art.complete] false, and a half-written opening tag at the very end
 * is held back so the raw tag never flashes in the chat.
 */
object ArtifactParse {
    sealed class Part {
        class Text(val text: String) : Part()
        class Art(val title: String, val type: String, val language: String, val body: String, val complete: Boolean) : Part() {
            val lines get() = if (body.isEmpty()) 0 else body.count { it == '\n' } + 1
            /** opens in the live preview (web page or SVG) */
            val previewable get() = type == "html" || type == "svg" || language == "html" || language == "svg" || body.trimStart().startsWith("<!DOCTYPE", true) || body.trimStart().startsWith("<html", true)
        }
    }

    private val open = Regex("<artifact\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private const val CLOSE = "</artifact>"
    private val attr = Regex("(\\w+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')")

    /** true when the text holds an artifact, or ends in the first letters of one that is still arriving */
    fun has(text: String): Boolean {
        if (text.contains("<artifact", ignoreCase = true)) return true
        val cut = text.lastIndexOf('<')
        return cut >= 0 && text.length - cut in 2..9 && "<artifact".startsWith(text.substring(cut).lowercase())
    }

    fun split(text: String): List<Part> {
        if (!has(text)) return listOf(Part.Text(text))
        val out = ArrayList<Part>()
        var i = 0
        while (i < text.length) {
            val m = open.find(text, i)
            if (m == null) {
                var rest = text.substring(i)
                // a tag still arriving ("<artif" at the end) is not shown as text
                val cut = rest.lastIndexOf('<')
                if (cut >= 0 && "<artifact".startsWith(rest.substring(cut).lowercase().take(9)) && !rest.substring(cut).contains('>')) rest = rest.substring(0, cut)
                if (rest.isNotBlank()) out += Part.Text(rest)
                break
            }
            text.substring(i, m.range.first).takeIf { it.isNotBlank() }?.let { out += Part.Text(it) }
            val a = attr.findAll(m.groupValues[1]).associate { it.groupValues[1].lowercase() to (it.groupValues[3].ifEmpty { it.groupValues[4] }) }
            val start = m.range.last + 1
            val end = text.indexOf(CLOSE, start, ignoreCase = true)
            val body = (if (end < 0) text.substring(start) else text.substring(start, end)).let { stripFence(it) }
            val lang = (a["language"] ?: a["lang"] ?: "").lowercase()
            out += Part.Art(a["title"]?.ifBlank { null } ?: "Untitled", (a["type"] ?: if (lang == "html") "html" else "code").lowercase(), lang, body, end >= 0)
            if (end < 0) break
            i = end + CLOSE.length
        }
        return out
    }

    /** a body the model also wrapped in ``` fences is shown without them */
    private fun stripFence(s: String): String {
        val t = s.trim('\n', '\r')
        val first = t.lineSequence().firstOrNull().orEmpty()
        if (!first.trimStart().startsWith("```")) return t
        val inner = t.substringAfter('\n', "")
        return inner.trimEnd().removeSuffix("```").trimEnd('\n')
    }
}
