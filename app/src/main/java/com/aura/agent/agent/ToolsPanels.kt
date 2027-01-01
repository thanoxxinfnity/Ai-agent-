package com.aura.agent.agent

import kotlinx.serialization.json.*

/** The AI builds, changes, lists and removes the user's panels (small apps shown in Zauric). */
object ToolsPanels {
    val NAMES = setOf("create_panel", "update_panel", "list_panels", "delete_panel", "read_panel")

    private fun obj(vararg props: Pair<String, String>, required: List<String>) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, d) -> putJsonObject(k) { put("type", "string"); put("description", d) } } }
        putJsonArray("required") { required.forEach { add(it) } }
    }

    val defs: List<com.aura.agent.net.ToolDef> = listOf(
        com.aura.agent.net.ToolDef(
            "create_panel",
            "Build a small app for the user from their description (a tracker, a calculator, a splitter, a timer, a checklist ...) and save it in Zauric as a Panel they can open any time. Write ONE complete, self-contained HTML page: its own CSS and JavaScript inline, a mobile layout (large tap targets, works at 360px wide), readable on a dark background, no external libraries, fonts or network calls (the panel has no internet). Keep what the user enters with localStorage so it is still there next time. Keep it under 150 KB and make it look clean and finished.",
            obj("title" to "Short name of the panel", "html" to "The complete HTML page", required = listOf("title", "html")),
        ),
        com.aura.agent.net.ToolDef("update_panel", "Replace the page of an existing panel (give its id or exact title) with a new complete HTML page, for example after the user asks for a change. Read it first with read_panel so you keep what already works.", obj("panel" to "Panel id or exact title", "html" to "The complete new HTML page", "title" to "New title (optional)", required = listOf("panel", "html"))),
        com.aura.agent.net.ToolDef("read_panel", "Read the HTML of one of the user's panels (id or exact title) so you can change it.", obj("panel" to "Panel id or exact title", required = listOf("panel"))),
        com.aura.agent.net.ToolDef("list_panels", "List the user's panels.", buildJsonObject { put("type", "object"); putJsonObject("properties") { } }),
        com.aura.agent.net.ToolDef("delete_panel", "Delete one of the user's panels. The user approves first.", obj("panel" to "Panel id or exact title", required = listOf("panel"))),
    )

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val app = ctx.app
        return when (name) {
            "create_panel" -> {
                val (meta, err) = Panels.save(app, null, a.s("title").orEmpty(), a.s("html").orEmpty())
                if (err != null) "ERROR: $err" else "Panel \"${meta!!.title}\" created (id ${meta.id}). The user opens it from Panels in the menu. Tell them it is ready and what it does."
            }
            "update_panel" -> {
                val p = Panels.find(app, a.s("panel").orEmpty()) ?: return "ERROR: no panel with that id or title. Use list_panels."
                val (meta, err) = Panels.save(app, p.id, a.s("title")?.takeIf { it.isNotBlank() } ?: p.title, a.s("html").orEmpty())
                if (err != null) "ERROR: $err" else "Panel \"${meta!!.title}\" updated."
            }
            "read_panel" -> {
                val p = Panels.find(app, a.s("panel").orEmpty()) ?: return "ERROR: no panel with that id or title. Use list_panels."
                Panels.read(app, p.id)?.take(60_000) ?: "ERROR: that panel has no page."
            }
            "list_panels" -> app.extras.panels.value.let { l -> if (l.isEmpty()) "No panels yet." else l.joinToString("\n") { "- ${it.title} (id ${it.id})" } }
            else -> {
                val p = Panels.find(app, a.s("panel").orEmpty()) ?: return "ERROR: no panel with that id or title."
                if (ctx.store.guardrails.value && !ctx.approve("Delete the panel \"${p.title}\"", "Its page and what it saved are removed from this phone.")) return "DENIED: the user did not approve deleting the panel."
                Panels.delete(app, p.id); "Panel \"${p.title}\" deleted."
            }
        }
    }
}
