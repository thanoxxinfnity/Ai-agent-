package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Ids
import com.aura.agent.data.PanelMeta
import java.io.File

/**
 * Panels: small apps the AI builds from a description (a habit tracker, a splitter, a calculator). Each is one self-contained HTML file kept on the phone
 * and shown in a locked-down web view: no network, no files, no other pages. What a panel remembers it keeps in its own page storage.
 */
object Panels {
    const val MAX_BYTES = 150_000
    const val MAX_PANELS = 30

    fun dir(app: App) = File(app.filesDir, "panels").also { it.mkdirs() }
    fun file(app: App, id: String) = File(dir(app), "$id.html")

    /** a fake address of its own for each panel so what one stores in the page storage never reaches another */
    fun baseUrl(id: String) = "https://p-$id.panel.invalid/"

    fun read(app: App, id: String): String? = file(app, id).takeIf { it.isFile }?.readText()

    /** Turns what the AI wrote into a complete page that fits a phone: adds the document skeleton and the viewport when they are missing. */
    fun normalize(html: String): String {
        val t = html.trim()
        val hasDoc = Regex("(?i)<html[\\s>]").containsMatchIn(t)
        val body = if (hasDoc) t else "<!doctype html><html><head><meta charset=\"utf-8\"></head><body>$t</body></html>"
        return if (Regex("(?i)name=[\"']viewport").containsMatchIn(body)) body
        else if (Regex("(?i)<head[^>]*>").containsMatchIn(body)) body.replaceFirst(Regex("(?i)<head([^>]*)>"), "<head$1><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        else body.replaceFirst(Regex("(?i)<html([^>]*)>"), "<html$1><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"></head>")
    }

    /** Stores a new panel or replaces one. Returns the panel or an error text. */
    fun save(app: App, id: String?, title: String, html: String): Pair<PanelMeta?, String?> {
        val cleanTitle = title.trim().take(60)
        if (cleanTitle.length < 2) return null to "A title is required."
        val page = normalize(html)
        if (page.toByteArray().size > MAX_BYTES) return null to "The panel is too big (${page.toByteArray().size / 1024} KB, the limit is ${MAX_BYTES / 1024} KB). Make it smaller: shorter code, no big inline data."
        if (!Regex("(?i)<(script|body|div|main|canvas|form|button|section|table|input)").containsMatchIn(html)) return null to "That does not look like an app page. Write a complete HTML page with its own CSS and JavaScript."
        val existing = id?.let { i -> app.extras.panels.value.firstOrNull { it.id == i } }
        if (existing == null && app.extras.panels.value.size >= MAX_PANELS) return null to "There are already $MAX_PANELS panels. Delete one first."
        val now = System.currentTimeMillis()
        val meta = (existing ?: PanelMeta(Ids.id(), cleanTitle, now, now)).copy(title = cleanTitle, updatedAt = now)
        file(app, meta.id).writeText(page)
        app.extras.savePanelMeta(meta)
        return meta to null
    }

    fun delete(app: App, id: String) { runCatching { file(app, id).delete() }; app.extras.removePanelMeta(id) }

    fun find(app: App, idOrTitle: String): PanelMeta? =
        app.extras.panels.value.firstOrNull { it.id == idOrTitle } ?: app.extras.panels.value.firstOrNull { it.title.equals(idOrTitle.trim(), true) }
}
