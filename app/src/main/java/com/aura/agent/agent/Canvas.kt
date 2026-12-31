package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Attachments
import com.aura.agent.data.MessageEntity
import java.util.Locale

/**
 * Canvas: a design is made by talking about it. Each design is a chat of its own; the pages in its answers are its versions, the newest
 * one is shown live, and the user points at a part of it, changes its colours and sizes by hand, or says what should be different.
 */
object Canvas {
    class Kind(val id: String, val title: String, val hint: String, val skill: String, val how: String)

    val KINDS = listOf(
        Kind("screen", "App screen", "A phone screen or a small set", "frontend-design-direction", "Phone screens at 390 px wide that also fit 360 and 430. Several screens go below each other, each with its name."),
        Kind("web", "Web page", "Landing page, portfolio, shop", "frontend-design-direction", "A page that works from 360 px to 1440 px wide."),
        Kind("options", "Options", "Three different looks to choose from", "design-options", "Three clearly different directions on one page, each finished to the same level and named A, B and C."),
        Kind("wireframe", "Wireframe", "What goes where, before the look", "wireframe", "Grey boxes with real labels, screens in the order they are used."),
        Kind("prototype", "Prototype", "Tap through the whole idea", "clickable-prototype", "Everything on the main path works when tapped. Nothing is really sent or paid."),
        Kind("deck", "Slides", "A talk, pitch or lesson", "slide-deck", "1920 x 1080 slides scaled to the width, below each other on a phone, one per page when printed."),
        Kind("print", "Print and PDF", "Flyer, poster, resume, certificate", "print-document", "Real paper size with @page, one box per page."),
        Kind("email", "Email", "Newsletter, invitation, receipt", "html-email", "Tables and inline styles, 600 px wide at most."),
        Kind("system", "Design system", "Colours, type and components", "design-system-kit", "One page that shows all tokens and components in light and dark."),
    )
    val LOOKS = listOf("Your choice", "Calm", "Bold", "Editorial", "Playful", "Technical", "Luxury")

    /** a design that began from one of the ready templates */
    val TEMPLATE = Kind("template", "Template", "", "frontend-design-direction", "It began from a ready template, whose page is the first version. Keep its look, layout, motion and effects unless the user wants them changed, and make it theirs. " +
        "Its web fonts, its 3D library and its picture stay loaded from their addresses; that is allowed here. Everything it says about people, prices, dates, numbers and awards is an example: put the user's own facts in, " +
        "ask for the ones that matter, take out claims they did not confirm, and swap the picture when it does not fit. Its buttons only pretend to sell or book until they are connected; say so before it goes online.")

    @kotlinx.serialization.Serializable data class Template(val id: String, val name: String, val about: String)
    fun templates(app: App): List<Template> = runCatching { com.aura.agent.data.AppJson.decodeFromString<List<Template>>(app.assets.open("templates/index.json").bufferedReader().readText()) }.getOrDefault(emptyList())
    fun templatePage(app: App, id: String): String = app.assets.open("templates/$id.html").bufferedReader().readText()
    /** the template as the first version of a design */
    fun templateMessage(t: Template, html: String) = "This is the ${t.name} template. Say what your page is for and I will make it yours, or tap a part to change it.\n\n<artifact title=\"${t.name}\" type=\"html\" language=\"html\">\n" + html.trim() + "\n</artifact>"

    fun kind(id: String?): Kind? = if (id == TEMPLATE.id) TEMPLATE else KINDS.firstOrNull { it.id == id }

    /** what the AI is told in a design chat, or "" in any other */
    fun prompt(app: App, chatId: String): String {
        val k = kind(app.extras.designs.value[chatId]) ?: return ""
        return "CANVAS: this chat makes one design, a ${if (k === TEMPLATE) "web page" else k.title.lowercase()}. You are the designer and the user leads. They look at the newest version live on a phone and can tap a part of it to talk about that part.\n" +
            "- Before the first version load the skill ${k.skill} with use_skill. ${k.how}\n" +
            "- Start from what exists: files, screenshots, a repository or a brand the user gave decide colours, type and components. Without any, choose one clear direction that fits the subject and say it in one sentence.\n" +
            "- Ask first only when the answer would change the whole design, at most three questions in one message. Otherwise begin and name what you assumed.\n" +
            "- Every version is one complete page in <artifact type=\"html\" language=\"html\" title=\"...\">, also after a small change: never only the changed part. Keep the same title. CSS and JavaScript stay inside the page and nothing is loaded from other sites, except pictures the user gave.\n" +
            "- Put the values worth adjusting by hand first in the CSS, as variables in one :root block with clear names (--accent, --surface, --text, --radius, --gap, --title-size), 6 to 14 of them, plain hex colours and px sizes, and use them everywhere. If they come back changed, keep the user's values.\n" +
            "- Only real content. No invented quotes, customers, numbers or logos; mark what is missing with a label the user can replace. A picture you do not have is a quiet box that says what belongs there.\n" +
            "- Avoid the look of a template: purple gradients, a card around everything, an icon beside each heading, emoji, three equal columns without a reason.\n" +
            "- Contrast of 4.5:1 for text, 44 px for anything to tap, no sideways scrolling, visible focus, and calmer motion with prefers-reduced-motion.\n" +
            "- A message that begins with [Selected part: ...] is about that part. Change it, and leave the rest as it was unless it has to follow.\n" +
            "- Around the page write one or two sentences: what you decided or changed and what is still open. Do not describe the page; they see it.\n" +
            "- When they want it built, handed to a developer or packed, load the skill design-handoff."
    }

    class Version(val title: String, val html: String, val at: Long, val byUser: Boolean)

    /** the pages in this chat, oldest first */
    fun versions(msgs: List<MessageEntity>): List<Version> {
        val out = ArrayList<Version>()
        for (m in msgs) {
            if (m.role == "assistant" && !m.isError && ArtifactParse.has(m.content))
                ArtifactParse.split(m.content).filterIsInstance<ArtifactParse.Part.Art>().filter { it.complete && it.previewable && it.type != "svg" && it.language != "svg" }
                    .forEach { out += Version(it.title, it.body, m.createdAt, m.content.startsWith(ADJUSTED)) }
            if (m.role == "tool" && m.attachments != null) for (a in Attachments.parse(m.attachments)) {
                val f = java.io.File(a.path)
                if (a.name.endsWith(".html", true) && f.isFile && f.length() < 4_000_000) runCatching { out += Version(a.name.substringBeforeLast('.'), f.readText(), m.createdAt, false) }
            }
        }
        return out
    }

    // ------------------------------------------------------------ values changed by hand

    /** one value of the page's :root block; [size] is null for a colour */
    class Knob(val name: String, val value: String, val size: Float?, val unit: String) {
        val color get() = size == null
        val label get() = name.removePrefix("--").replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }
        val max get() = maxOf((size ?: 0f) * 2.5f, if (unit == "px") 24f else 2f)
        fun of(v: Float): String = (if (unit == "px") String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')) + unit
    }
    private val root = Regex(":root\\s*\\{([^}]*)\\}")
    private val variable = Regex("(--[\\w-]+)(\\s*:\\s*)([^;]+?)(\\s*(?:;|$))")
    private val hex = Regex("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})")
    private val number = Regex("(\\d*\\.?\\d+)(px|rem|em)")

    fun knobs(html: String): List<Knob> {
        val block = root.find(html)?.groupValues?.get(1) ?: return emptyList()
        return variable.findAll(block).mapNotNull { m ->
            val v = m.groupValues[3].trim()
            if (hex.matches(v)) Knob(m.groupValues[1], v, null, "")
            else number.matchEntire(v)?.let { n -> Knob(m.groupValues[1], v, n.groupValues[1].toFloat(), n.groupValues[2]) }
        }.distinctBy { it.name }.take(24).toList()
    }

    fun isHex(s: String) = hex.matches(s)

    /** the page with these values in its first :root block */
    fun adjusted(html: String, changes: Map<String, String>): String {
        val m = root.find(html) ?: return html
        val g = m.groups[1]!!
        val block = variable.replace(g.value) { v -> changes[v.groupValues[1]]?.let { v.groupValues[1] + v.groupValues[2] + it + v.groupValues[4] } ?: v.value }
        return html.replaceRange(g.range, block)
    }

    private const val ADJUSTED = "Adjusted by hand: "
    /** the values changed by hand as an answer of its own, so it is the newest version for the user and for the AI */
    fun adjustedMessage(title: String, html: String, changes: Map<String, String>) =
        ADJUSTED + changes.entries.joinToString(", ") { it.key + " " + it.value } + "\n\n<artifact title=\"${title.replace('"', '\'')}\" type=\"html\" language=\"html\">\n" + html + "\n</artifact>"

    // ------------------------------------------------------------ pointing at a part of the page

    private fun js(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString()

    /** marks what is at this place of the page (0 to 1 from its left and top edge) and answers with a short description of it */
    fun pickScript(x: Float, y: Float): String = "(function(){var o=document.querySelector('[data-aura-pick]');if(o){o.style.outline=o.getAttribute('data-aura-pick');o.removeAttribute('data-aura-pick')}" +
        "var e=document.elementFromPoint(${num(x)}*window.innerWidth,${num(y)}*window.innerHeight);if(!e||e===document.documentElement||e===document.body)return '';" +
        "var p=[],n=e;while(n&&n!==document.body&&p.length<5){var i=1,s=n;while(s=s.previousElementSibling)if(s.tagName===n.tagName)i++;" +
        "p.unshift(n.id?'#'+n.id:n.tagName.toLowerCase()+(i>1?':nth-of-type('+i+')':''));if(n.id)break;n=n.parentElement}" +
        "var t=(e.innerText||e.getAttribute('alt')||e.getAttribute('aria-label')||'').replace(/\\s+/g,' ').trim().slice(0,60);" +
        "e.setAttribute('data-aura-pick',e.style.outline);e.style.outline='2px solid #d97757';return p.join(' > ')+(t?' \"'+t+'\"':'')})()"
    const val UNPICK = "(function(){var o=document.querySelector('[data-aura-pick]');if(o){o.style.outline=o.getAttribute('data-aura-pick');o.removeAttribute('data-aura-pick')}})()"
    fun setScript(name: String, value: String) = "document.documentElement.style.setProperty(${js(name)},${js(value)})"
    private fun num(f: Float) = String.format(Locale.US, "%.4f", f.coerceIn(0f, 1f))

    fun about(part: String, text: String) = "[Selected part: " + part.replace('\n', ' ').replace("]", ")").take(300) + "]\n" + text

    private val viewport = Regex("<meta[^>]*name=[\"']viewport[\"'][^>]*>", RegexOption.IGNORE_CASE)
    /** the page as a wide window shows it */
    fun wide(html: String): String {
        val tag = "<meta name=\"viewport\" content=\"width=1280\">"
        return if (viewport.containsMatchIn(html)) viewport.replaceFirst(html, tag) else Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)?.let { html.replaceRange(it.range, it.value + tag) } ?: (tag + html)
    }
}
