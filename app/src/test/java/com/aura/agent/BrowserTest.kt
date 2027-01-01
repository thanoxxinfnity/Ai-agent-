package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxWindow
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** The real exec_server.py with a scripted model and a stand-in browser server: open, hand to the user, their taps and typing, hand back. */
class BrowserServerTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun the_agent_hands_the_browser_to_the_user_and_goes_on_when_it_comes_back() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("browser").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_browser_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(200, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun str(k: String) = o[k]!!.jsonPrimitive.content
            assertFalse("no browser before it is opened", o["before"]!!.jsonObject["on"]!!.jsonPrimitive.boolean)
            assertEquals("the user cannot touch the browser before it is handed to them", 409, o["early_input"]!!.jsonPrimitive.int)
            assertTrue(o["opened"]!!.jsonPrimitive.boolean)
            assertEquals("Please sign in to example.com", str("asked"))
            // the live view: the page, where it is, and that the user has it
            val sc = o["screen"]!!.jsonObject
            assertTrue(o["img"]!!.jsonPrimitive.boolean)
            assertEquals("https://example.com/login", sc["url"]!!.jsonPrimitive.content); assertEquals("Sign in", sc["title"]!!.jsonPrimitive.content)
            assertTrue(sc["user"]!!.jsonPrimitive.boolean)
            // tap, type, Enter, a key that is not allowed, scroll
            assertEquals(listOf(200, 200, 200, 400, 200), o["inputs"]!!.jsonArray.map { it.jsonPrimitive.int })
            val calls = o["calls"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(calls.toString(), calls.any { it.startsWith("browser_evaluate|() => { const x = 0.250000") })
            assertTrue(calls.toString(), calls.any { it.contains("tester@example.com") })
            assertTrue(calls.toString(), "browser_press_key|Enter" in calls)
            assertTrue("the agent waited while the user had the browser", o["waited"]!!.jsonPrimitive.boolean)
            // handed back: the agent is told, looks at the page and finishes
            assertTrue(str("after").startsWith("The user handed the browser back"))
            assertEquals("browser_snapshot", calls.last())
            assertTrue(o["done"]!!.jsonPrimitive.boolean)
            assertEquals(listOf("Signed in and done."), o["texts"]!!.jsonArray.map { it.jsonPrimitive.content })
            val tools = o["tools"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue("the browser's own tools are the agent's once it is open", "browser_click" in tools && "browser_open" in tools)
            assertTrue(o["lives"]!!.jsonArray.map { it.jsonPrimitive.content }.contains("Waiting for you in the browser"))
        } finally { dir.deleteRecursively() }
    }
}

/** The light browser (a stand-in for it): pages are read after their JavaScript ran, the live view works, and Chromium's server takes over and back. */
class LightBrowserTest {
    @Test fun the_light_browser_reads_opens_and_gives_way_to_the_full_one() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("light").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_light_browser_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun str(k: String) = o[k]!!.jsonPrimitive.content
            fun names(k: String) = o[k]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(o["done"]!!.jsonPrimitive.boolean)
            assertTrue("fetch_url reads what the page's JavaScript wrote: " + str("read"), "Made by JavaScript: 42 apples" in str("read"))
            assertTrue(str("opened"), "the light one" in str("opened"))
            assertTrue(o["img"]!!.jsonPrimitive.boolean); assertEquals("Shop", str("title"))
            assertEquals("the user's tap reached the page", "Clicked", str("after")); assertTrue("Clicked" in str("snapshot"))
            assertFalse("the light one" in str("full")); assertTrue("the light one" in str("again"))
            // the card in the chat: every step with the reason the AI gave, and a picture also of the page it only read
            val web = o["web"]!!.jsonObject
            val steps = web["steps"]!!.jsonArray.map { it.jsonObject["act"]!!.jsonPrimitive.content + "|" + it.jsonObject["why"]!!.jsonPrimitive.content }
            assertEquals(steps.toString(), 6, steps.size)
            assertTrue(steps.toString(), steps[0].startsWith("Reading 127.0.0.1") && steps[0].endsWith("|To see the price"))
            assertTrue(steps.toString(), steps[1].startsWith("Opening 127.0.0.1") && steps[3] == "Reading the page|To check the title")
            assertEquals("tap Go", str("asked"))
            assertTrue(o["read_img"]!!.jsonPrimitive.int > 10); assertTrue(str("read_url").startsWith("http://127.0.0.1"))
            // only the tools of the browser that is open are offered
            assertTrue("browser_markdown" in names("light_tools") && "browser_file_upload" !in names("light_tools"))
            assertTrue("browser_file_upload" in names("full_tools") && "browser_markdown" !in names("full_tools"))
            assertTrue("browser_markdown" in names("again_tools") && "browser_file_upload" !in names("again_tools"))
            assertTrue(names("full_tools").containsAll(listOf("browser_open", "browser_handoff")))
        } finally { dir.deleteRecursively() }
    }
}

/** The chat shows the browser live, says when Zauric needs the user there, and the user taps, types and hands it back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserUiTest : UiBase() {
    private fun page(): String {
        val bmp = android.graphics.Bitmap.createBitmap(640, 400, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(android.graphics.Color.WHITE)
        val p = android.graphics.Paint().apply { color = android.graphics.Color.rgb(36, 41, 47) }
        c.drawRect(0f, 0f, 640f, 56f, p)
        p.color = android.graphics.Color.rgb(220, 220, 220); c.drawRect(170f, 150f, 470f, 190f, p); c.drawRect(170f, 210f, 470f, 250f, p)
        p.color = android.graphics.Color.rgb(31, 136, 61); c.drawRect(170f, 280f, 470f, 320f, p)
        val out = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    @Test fun the_card_says_what_aura_does_on_the_web_and_why_and_stays_when_it_is_done() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = vm().appRef
        runBlocking { app.db.dao().upsertChat(ChatEntity("w-chat", "Godot", Ids.now(), Ids.now(), titled = true)); app.db.dao().upsertMessage(MessageEntity("w1", "w-chat", "user", "which godot is new?", Ids.now())) }
        rule.runOnUiThread { vm().openChat("w-chat") }; rule.waitForIdle()
        fun web(kind: String, act: String, why: String) = Json.parseToJsonElement("""{"kind":"$kind","act":"$act","why":"$why","url":"https://www.godotengine.org/x?token=1","ask":"","steps":[
            {"act":"Searching the web: godot","why":"","kind":"search"},{"act":"$act","why":"$why","kind":"$kind"}]}""").jsonObject
        val b = SandboxWindow.LiveBrowser.of("t9", web("read", "Reading godotengine.org", "To find the newest stable version"))
        assertEquals(2, b.steps.size); assertEquals("read", b.kind)
        try {
            app.window.browsers.value = mapOf("w-chat" to b); rule.waitForIdle()
            assertTrue(text("Reading a page")); assertTrue(text("Reading godotengine.org")); assertTrue(text("To find the newest stable version"))
            rule.onNodeWithTag("browser-site", useUnmergedTree = true).assertTextEquals("godotengine.org")   // never the whole address with what is in it
            // where Zauric clicks a pointer shows; without a place there is none
            assertNull(b.at); val png = page()
            @Suppress("UNCHECKED_CAST") (app.window.javaClass.getDeclaredField("lastScreens").apply { isAccessible = true }.get(app.window) as MutableMap<String, com.aura.agent.net.LiveScreen>)["w-chat|t10"] = com.aura.agent.net.LiveScreen(true, png)
            val c = SandboxWindow.LiveBrowser.of("t10", kotlinx.serialization.json.JsonObject(web("browser", "Clicking Download", "") + ("at" to Json.parseToJsonElement("""{"x":0.5,"y":0.3,"k":"click","n":2}"""))))
            assertEquals(SandboxWindow.PagePoint(0.5f, 0.3f, "click", 2), c.at)
            app.window.browsers.value = mapOf("w-chat" to c); rule.waitForIdle()
            assertEquals(1, rule.onAllNodesWithTag("page-pointer", useUnmergedTree = true).fetchSemanticsNodes().size)
            app.window.browsers.value = mapOf("w-chat" to b); rule.waitForIdle()
            assertTrue(rule.onAllNodesWithTag("page-pointer", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            // folded to one line and back
            rule.onNodeWithTag("browser-fold").performClick(); rule.waitForIdle()
            assertFalse(text("To find the newest stable version")); assertTrue(text("Reading godotengine.org"))
            rule.onNodeWithTag("browser-fold").performClick(); rule.waitForIdle()
            // a search is one line
            app.window.browsers.value = mapOf("w-chat" to SandboxWindow.LiveBrowser.of("t9", web("search", "Searching the web: godot 4.9", ""))); rule.waitForIdle()
            assertTrue(text("Searching the web")); assertTrue(rule.onAllNodesWithTag("browser-fold").fetchSemanticsNodes().isEmpty())
            // done: the steps can still be read; a page that was only read has nothing to take over; the X closes the card
            app.window.browsers.value = mapOf("w-chat" to b.copy(done = true)); rule.waitForIdle()
            assertTrue(text("Browsing finished"))
            rule.onNodeWithTag("browser-strip").performClick(); rule.waitForIdle()
            assertEquals(2, rule.onAllNodesWithTag("browser-step", useUnmergedTree = true).fetchSemanticsNodes().size)
            assertTrue(rule.onAllNodesWithTag("browser-take").fetchSemanticsNodes().isEmpty())
            app.window.closeBrowser("w-chat"); rule.waitForIdle()
            assertTrue(app.window.browsers.value.isEmpty())
            app.window.browsers.value = mapOf("w-chat" to b); app.window.closeBrowser("w-chat")
            assertEquals("a card at work is not closed", 1, app.window.browsers.value.size)
        } finally { app.window.browsers.value = emptyMap() }
    }

    @Test fun the_user_watches_takes_over_and_hands_the_browser_back() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = vm().appRef   // the app the screen reads (it may be an earlier test's)
        val img = page()
        val inputs = CopyOnWriteArrayList<JsonObject>()
        val handoffs = CopyOnWriteArrayList<Boolean>()
        val haves = CopyOnWriteArrayList<String>()
        val mineRef = java.util.concurrent.atomic.AtomicBoolean(true)
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                fun json(b: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(b)
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p.startsWith("/agent/screen?") -> json(buildJsonObject {
                        // the picture is sent once; after that the app says it has it and gets only "same"
                        val has = p.contains("have=pic1"); if (has) haves += p
                        put("on", true); put("img", if (has) "" else img); put("sig", "pic1"); put("same", has); put("at", 1); put("url", "https://example.com/login"); put("title", "Sign in")
                        put("user", mineRef.get()); put("ask", if (mineRef.get()) "Please sign in to example.com" else ""); put("done", false)
                    }.toString())
                    p == "/agent/screen_input" -> { inputs += Json.parseToJsonElement(r.body.readUtf8()).jsonObject; json("{\"ok\":true}") }
                    p == "/agent/handoff" -> { val on = Json.parseToJsonElement(r.body.readUtf8()).jsonObject["on"]!!.jsonPrimitive.boolean; handoffs += on; mineRef.set(on); json("{\"ok\":true,\"user\":$on}") }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        s.start()
        try {
            app.extras.setSandboxUrl(s.url("/").toString().trimEnd('/'))
            runBlocking {
                app.db.dao().upsertChat(ChatEntity("b-chat", "Sign in", Ids.now(), Ids.now(), titled = true))
                app.db.dao().upsertMessage(MessageEntity("b1", "b-chat", "user", "sign in to example.com for me", Ids.now()))
            }
            rule.runOnUiThread { vm().openChat("b-chat") }; rule.waitForIdle()
            assertTrue(rule.onAllNodesWithTag("browser-strip").fetchSemanticsNodes().isEmpty())
            // the sandbox task opened a browser and asks the user to sign in
            app.window.browsers.value = mapOf("b-chat" to SandboxWindow.LiveBrowser("t1", "Please sign in to example.com"))
            assertTrue(text("Zauric needs you in the browser"))
            rule.onNodeWithTag("browser-strip").performClick(); rule.waitForIdle()
            val endShown = System.currentTimeMillis() + 15000   // the page is read over the network: slow while the whole suite runs
            while (!text("https://example.com/login") && System.currentTimeMillis() < endShown) step()
            assertTrue("the address shows", text("https://example.com/login"))
            rule.onNodeWithTag("browser-ask").assertExists()
            // an unchanged page is not downloaded again, and the picture stays on the screen
            val endHave = System.currentTimeMillis() + 12000
            while (haves.isEmpty() && System.currentTimeMillis() < endHave) { Thread.sleep(100); rule.mainClock.advanceTimeBy(300); rule.waitForIdle() }   // the wait between two looks runs on the test clock
            assertTrue("the app says which picture it has", haves.isNotEmpty())
            rule.waitForIdle()
            rule.onNodeWithTag("browser-shot").assertExists()
            screenAll("build/browser-sheet.png")
            // a tap on the page, typed text and Enter go to the browser
            rule.onNodeWithTag("browser-shot").performTouchInput { click(center) }
            rule.onNodeWithTag("browser-text").performTextInput("tester@example.com")
            rule.onNodeWithTag("browser-type").performClick()
            rule.onNodeWithTag("browser-key-Enter").performClick()
            val end = System.currentTimeMillis() + 5000
            while (inputs.size < 3 && System.currentTimeMillis() < end) { Thread.sleep(50); rule.waitForIdle() }
            val kinds = inputs.map { it["kind"]!!.jsonPrimitive.content }
            assertEquals(listOf("click", "type", "key"), kinds)
            val tap = inputs.first()
            assertEquals(0.5, tap["x"]!!.jsonPrimitive.double, 0.05); assertEquals("t1", tap["task"]!!.jsonPrimitive.content)
            assertEquals("tester@example.com", inputs[1]["text"]!!.jsonPrimitive.content)
            assertEquals("Enter", inputs[2]["key"]!!.jsonPrimitive.content)
            // handed back to Zauric: the view goes back to watching, and "Take over" is offered
            rule.onNodeWithTag("browser-give").performClick()
            val end2 = System.currentTimeMillis() + 5000
            while (handoffs.isEmpty() && System.currentTimeMillis() < end2) { Thread.sleep(50); rule.waitForIdle() }
            assertEquals(listOf(false), handoffs.toList())
            assertTrue(text("Take over"))
            assertEquals("", app.window.browsers.value["b-chat"]!!.ask)
            screenAll("build/browser-watch.png")
            rule.onNodeWithTag("browser-take").performClick()
            val end3 = System.currentTimeMillis() + 5000
            while (handoffs.size < 2 && System.currentTimeMillis() < end3) { Thread.sleep(50); rule.waitForIdle() }
            assertEquals(listOf(false, true), handoffs.toList())
        } finally {
            app.window.browsers.value = emptyMap()
            app.extras.setSandboxUrl("")
            s.shutdown()
        }
    }
}
