package com.aura.agent

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.Canvas
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

private const val PAGE = "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width\"><style>:root { --accent: #d97757; --radius: 12px; --title-size: 1.5rem; --font: Georgia, serif }\n" +
    "@media (prefers-color-scheme: dark) { :root { --accent: #ffffff; } } h1 { color: var(--accent) }</style></head><body><main><h1>Tea house</h1><button>Book</button><button>Menu</button></main></body></html>"
private fun answer(html: String, title: String = "Tea house") = "Here it is.\n<artifact title=\"$title\" type=\"html\" language=\"html\">\n$html\n</artifact>"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CanvasTest {
    @Test fun values_of_the_page_are_found_changed_and_kept_as_a_version() {
        val k = Canvas.knobs(PAGE)
        assertEquals(listOf("--accent", "--radius", "--title-size"), k.map { it.name })
        assertEquals("Title size", k[2].label); assertTrue(k[0].color && !k[1].color); assertEquals("20px", k[1].of(20.4f)); assertEquals("1.75rem", k[2].of(1.75f))
        val changes = mapOf("--accent" to "#112233", "--radius" to "20px")
        val out = Canvas.adjusted(PAGE, changes)
        assertTrue("--accent: #112233; --radius: 20px; --title-size: 1.5rem; --font: Georgia, serif }" in out); assertTrue("the dark values stay", "--accent: #ffffff;" in out)
        assertEquals("<p>x</p>", Canvas.adjusted("<p>x</p>", changes)); assertTrue(Canvas.knobs("<p>x</p>").isEmpty())
        val msgs = listOf(MessageEntity("1", "c", "user", "make it", 1), MessageEntity("2", "c", "assistant", answer(PAGE), 2), MessageEntity("3", "c", "assistant", "<artifact title=\"half\" type=\"html\">\n<html>", 3),
            MessageEntity("4", "c", "assistant", Canvas.adjustedMessage("Tea \"house\"", out, changes), 4))
        val v = Canvas.versions(msgs)
        assertEquals("an unfinished page is no version", 2, v.size); assertEquals(out.trim(), v[1].html.trim()); assertTrue(v[1].byUser && !v[0].byUser)
        assertTrue("width=1280" in Canvas.wide(PAGE) && "device-width" !in Canvas.wide(PAGE)); assertTrue("width=1280" in Canvas.wide("<p>x</p>"))
    }

    @Test fun only_a_design_chat_gets_the_design_rules_and_every_kind_names_a_skill_that_exists() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val names = app.store.allSkills().map { it.name }
        Canvas.KINDS.forEach { assertTrue(it.skill, it.skill in names) }
        app.extras.setDesign("d1", "deck")
        assertTrue("slide-deck" in Canvas.prompt(app, "d1") && "design-handoff" in Canvas.prompt(app, "d1")); assertEquals("", Canvas.prompt(app, "other"))
        assertEquals("deck", Extras(app).designs.value["d1"]); app.extras.setDesign("d1", null); assertEquals("", Canvas.prompt(app, "d1"))
    }

    @Test fun every_template_opens_as_a_whole_page_with_values_to_adjust() {
        val app = ApplicationProvider.getApplicationContext<App>(); val all = Canvas.templates(app)
        assertEquals(12, all.size)
        for (t in all) {
            val page = Canvas.templatePage(app, t.id)
            val v = Canvas.versions(listOf(MessageEntity("a", "c", "assistant", Canvas.templateMessage(t, page), 1))).single()
            assertEquals(t.name, page.trim(), v.html.trim()); assertTrue(t.name, Canvas.knobs(page).size >= 3)
            assertTrue(t.name, "device-width" in page && "src=\"hero.webp\"" !in page && "Template Gallery" !in page)
            assertTrue(t.name, app.assets.open("templates/${t.id}.webp").use { it.readBytes().size } > 5000)
        }
        app.extras.setDesign("d2", "template"); assertTrue("ready template" in Canvas.prompt(app, "d2")); app.extras.setDesign("d2", null)
    }

    /** the scripts run in a real browser engine: Chromium when this machine has one */
    @Test fun pointing_at_a_part_names_it_and_marks_it() {
        val chrome = java.io.File("/opt/pw-browsers/chromium"); Assume.assumeTrue(chrome.exists())
        val dir = java.nio.file.Files.createTempDirectory("canvas").toFile()
        try {
            val page = java.io.File(dir, "p.html")
            val css = "<style>body{margin:0}h1{height:100px;margin:0}button{display:block;height:100px;width:100%}</style>"
            page.writeText(PAGE.replace("</head>", "$css</head>").replace("</body>", "<script>addEventListener('load',function(){var h=window.innerHeight;var a=" + Canvas.pickScript(0.5f, 0f).replace("0.0000*window.innerHeight", "250") + ";" +
                Canvas.setScript("--accent", "#010203") + ";document.title=a+'|'+document.querySelectorAll('[data-aura-pick]').length+'|'+getComputedStyle(document.querySelector('h1')).color;" + Canvas.UNPICK + ";document.title+='|'+document.querySelectorAll('[data-aura-pick]').length})</script></body>"))
            val p = ProcessBuilder(chrome.path, "--headless", "--no-sandbox", "--disable-gpu", "--dump-dom", "--user-data-dir=" + dir.path + "/u", "file://" + page.path).redirectError(java.io.File(dir, "err.txt")).start()
            val out = p.inputStream.bufferedReader().readText(); assertTrue(p.waitFor(60, TimeUnit.SECONDS))
            val title = Regex("<title>(.*?)</title>").find(out)?.groupValues?.get(1).orEmpty().replace("&gt;", ">")
            assertEquals("main > button:nth-of-type(2) \"Menu\"|1|rgb(1, 2, 3)|0", title)
        } finally { dir.deleteRecursively() }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class CanvasUiTest : UiBase() {
    private fun tap(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); step(); Thread.sleep(20) }; rule.waitForIdle() }

    @Test fun a_design_is_started_adjusted_and_talked_about_from_its_own_screen() {
        val vm = vm(); val dao = vm.appRef.db.dao()
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        org.junit.Assert.assertSame("one app, one database", rule.activity.application, vm.appRef)
        rule.runOnUiThread { vm.go(Route.Canvas) }; rule.waitForIdle()
        tap("canvas-kind-web"); rule.onNodeWithTag("canvas-text").performTextInput("A page for a tea house"); tap("canvas-create")
        until("opened") { vm.route.value is Route.CanvasView }
        val id = (vm.route.value as Route.CanvasView).chatId
        assertEquals("web", vm.extras.designs.value[id])
        until("sent") { runBlocking { dao.messagesOnce(id) }.any { it.role == "user" && it.content == "Web page: A page for a tea house" } }
        until("the run ended") { vm.runner.active.value.isEmpty() && runBlocking { dao.messagesOnce(id) }.any { it.role == "assistant" } }
        assertTrue("without a model it says why", rule.onAllNodesWithTag("canvas-note").fetchSemanticsNodes().isNotEmpty())
        runBlocking { dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", answer(PAGE), Ids.now())) }
        until("the page is shown") { rule.onAllNodesWithTag("canvas-page").fetchSemanticsNodes().isNotEmpty() }
        tap("canvas-adjust"); rule.onNodeWithTag("knob--accent").performTextReplacement("#123456"); rule.waitForIdle(); tap("canvas-keep")
        until("two versions") { Canvas.versions(runBlocking { dao.messagesOnce(id) }).size == 2 }
        assertTrue("--accent: #123456" in Canvas.versions(runBlocking { dao.messagesOnce(id) }).last().html)
        assertTrue(text("2 of 2")); tap("canvas-older"); assertTrue(text("1 of 2"))
        rule.onNodeWithTag("canvas-say").performTextInput("Make the title bigger"); tap("canvas-send")
        until("said") { runBlocking { dao.messagesOnce(id) }.any { it.content == "Make the title bigger" } }
        assertTrue("still on the design", vm.route.value is Route.CanvasView)
        tap("canvas-chat"); assertTrue(rule.onAllNodesWithTag("canvas-strip").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun a_template_opens_live_at_once_and_is_changed_by_talking() {
        val vm = vm(); val dao = vm.appRef.db.dao()
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        org.junit.Assert.assertSame("one app, one database", rule.activity.application, vm.appRef)
        rule.runOnUiThread { vm.go(Route.Canvas) }; rule.waitForIdle()
        until("templates") { rule.onAllNodesWithTag("template-01").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(400); rule.waitForIdle(); screenAll("build/templates.png")
        rule.onNodeWithTag("canvas-templates").performScrollToNode(hasTestTag("template-04")); tap("template-04")
        until("opened") { vm.route.value is Route.CanvasView }
        val id = (vm.route.value as Route.CanvasView).chatId
        until("live") { rule.onAllNodesWithTag("canvas-page").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("nothing was asked of the AI", 2, runBlocking { dao.messagesOnce(id) }.size)
        rule.onNodeWithTag("canvas-say").performTextInput("Make it for my tea house"); tap("canvas-send")
        until("said") { runBlocking { dao.messagesOnce(id) }.any { it.content == "Make it for my tea house" } }
        until("ended") { vm.runner.active.value.isEmpty() }
    }
}
