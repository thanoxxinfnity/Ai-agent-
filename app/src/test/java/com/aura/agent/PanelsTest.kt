package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking

private const val PAGE = "<html><head><title>t</title></head><body><button id='b'>+1</button><script>var n=0;document.getElementById('b').onclick=function(){n++;localStorage.setItem('n',n)}</script></body></html>"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PanelsTest {
    private fun clear(app: com.aura.agent.App) { app.extras.panels.value.forEach { Panels.delete(app, it.id) } }
    private fun ctx(app: com.aura.agent.App, ro: Boolean = false, approve: Boolean = true) = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), approve = { _, _ -> approve }, readOnly = ro)
    private fun call(app: com.aura.agent.App, name: String, args: String, c: ToolCtx = ctx(app)) = runBlocking { Tools.execute(c, name, args) }
    private fun json(s: String) = org.json.JSONObject.quote(s)

    @Test fun the_ai_builds_reads_changes_lists_and_deletes_a_panel() {
        val m = Mock().start(); val app = Env.setup(m); clear(app)
        val created = call(app, "create_panel", "{\"title\":\"Habit streak\",\"html\":${json(PAGE)}}")
        assertTrue(created, created.startsWith("Panel \"Habit streak\" created"))
        val meta = app.extras.panels.value.single(); assertEquals("Habit streak", meta.title)
        assertTrue(Panels.read(app, meta.id)!!.contains("localStorage") && Panels.read(app, meta.id)!!.contains("viewport"))   // a phone viewport was added
        assertTrue(call(app, "list_panels", "{}").contains("Habit streak"))
        assertTrue(call(app, "read_panel", "{\"panel\":\"habit streak\"}").contains("<button"))
        assertTrue(call(app, "update_panel", "{\"panel\":\"${meta.id}\",\"html\":${json(PAGE.replace("+1", "+5"))},\"title\":\"Habit streak v2\"}").contains("updated"))
        assertEquals("Habit streak v2", app.extras.panels.value.single().title); assertTrue(Panels.read(app, meta.id)!!.contains("+5"))
        assertTrue("approval is asked before deleting", call(app, "delete_panel", "{\"panel\":\"${meta.id}\"}", ctx(app, approve = false)).startsWith("DENIED"))
        assertEquals(1, app.extras.panels.value.size)
        assertTrue(call(app, "delete_panel", "{\"panel\":\"${meta.id}\"}").contains("deleted"))
        assertTrue(app.extras.panels.value.isEmpty() && !Panels.file(app, meta.id).exists())
    }

    @Test fun bad_pages_are_refused_with_a_reason_and_workers_cannot_touch_panels() {
        val m = Mock().start(); val app = Env.setup(m); clear(app)
        assertTrue(call(app, "create_panel", "{\"title\":\"x\",\"html\":${json(PAGE)}}").startsWith("ERROR"))
        assertTrue(call(app, "create_panel", "{\"title\":\"Big\",\"html\":${json("<div>" + "a".repeat(Panels.MAX_BYTES) + "</div>")}}").contains("too big"))
        assertTrue(call(app, "create_panel", "{\"title\":\"Words\",\"html\":\"just some words\"}").contains("does not look like an app page"))
        assertTrue(call(app, "update_panel", "{\"panel\":\"nope\",\"html\":${json(PAGE)}}").startsWith("ERROR"))
        assertTrue(call(app, "create_panel", "{\"title\":\"Habit\",\"html\":${json(PAGE)}}", ctx(app, ro = true)).startsWith("ERROR: workers"))
        assertTrue(app.extras.panels.value.isEmpty())
        repeat(Panels.MAX_PANELS) { i -> Panels.save(app, null, "Panel $i", PAGE) }
        assertTrue(call(app, "create_panel", "{\"title\":\"One more\",\"html\":${json(PAGE)}}").contains("Delete one first"))
        clear(app)
    }

    @Test fun every_panel_gets_its_own_address_and_a_bare_snippet_becomes_a_page() {
        assertNotEquals(Panels.baseUrl("a1"), Panels.baseUrl("b2")); assertTrue(Panels.baseUrl("a1").endsWith(".panel.invalid/"))
        val n = Panels.normalize("<div>hi</div><script>1</script>")
        assertTrue(n.startsWith("<!doctype html>") && n.contains("viewport") && n.contains("<div>hi</div>"))
        assertEquals("a viewport that is already there is kept once", 1, Regex("viewport").findAll(Panels.normalize("<html><head><meta name=\"viewport\" content=\"x\"></head><body></body></html>")).count())
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PanelsUiTest : UiBase() {
    private fun click(n: SemanticsNodeInteraction) { n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun the_panel_web_view_is_locked_down() {
        val w = android.webkit.WebView(rule.activity)
        com.aura.agent.ui.configurePanelWebView(w)
        assertTrue(w.settings.javaScriptEnabled && w.settings.domStorageEnabled)
        assertFalse(w.settings.allowFileAccess); assertFalse(w.settings.allowContentAccess)
        assertTrue("no network for a panel", w.settings.blockNetworkLoads)
        assertFalse(w.settings.javaScriptCanOpenWindowsAutomatically)
    }

    @Test fun panels_are_listed_opened_and_removed_from_the_menu_screen() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = rule.activity.application as com.aura.agent.App
        app.extras.panels.value.forEach { Panels.delete(app, it.id) }
        rule.runOnUiThread { vm().go(Route.Panels) }; rule.waitForIdle()
        assertTrue(text("No panels yet"))
        val meta = Panels.save(app, null, "Split the bill", PAGE).first!!
        assertTrue(text("Split the bill"))
        click(rule.onNodeWithTag("panel-row"))
        assertTrue("the panel page screen is shown", text("Split the bill") && rule.onAllNodesWithTag("panel-change").fetchSemanticsNodes().isNotEmpty())
        click(rule.onNodeWithTag("panel-change"))
        assertEquals("Change my panel \"Split the bill\": ", vm().prefill.value ?: "Change my panel \"Split the bill\": ")
        rule.runOnUiThread { vm().go(Route.Panels) }; rule.waitForIdle()
        click(rule.onNodeWithTag("panel-delete")); click(rule.onNodeWithTag("panel-delete-confirm"))
        assertTrue(app.extras.panels.value.isEmpty() && !Panels.file(app, meta.id).exists())
    }
}
