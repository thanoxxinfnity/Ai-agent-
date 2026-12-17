package com.aura.agent

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.CodeForge
import com.aura.agent.agent.RunState
import com.aura.agent.agent.ThinkMode
import com.aura.agent.data.*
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

/**
 * Code Forge, the strongest way to write code: only with the top models, no step limit, the strictest rules, and a review of its own
 * changes before the final answer (on the phone and on the sandbox).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CodeForgeTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    private fun reset() {
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.extras.teams.value.forEach { app.extras.removeTeam(it.id) }
        app.extras.setActiveTeam("")
        app.store.setAuto(false); app.store.setCodeForge(false); app.store.setThinkMode(ThinkMode.DEFAULT)
    }

    private fun text(t: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(t)}}}]}\n\ndata: [DONE]\n\n")

    private fun tool(name: String, args: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c${System.nanoTime()}\",\"function\":{\"name\":\"$name\",\"arguments\":${JsonPrimitive(args)}}}]}}]}\n\ndata: [DONE]\n\n")

    @Test fun only_the_top_models_run_code_forge() {
        reset()
        for (m in listOf("claude-fable-5-2", "claude-opus-5-5", "gpt-6.3-ultra", "gemini-2.5-pro", "deepseek-r1")) assertTrue(m, CodeForge.supports(m))
        for (m in listOf("gpt-4o-mini", "llama-3-8b", "gemini-flash-lite", "")) assertFalse(m, CodeForge.supports(m))
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("claude-fable-5-2", "small-mini"), defaultModel = "small-mini"))
        app.store.select("pa", "small-mini")
        app.store.setCodeForge(true)
        assertFalse("a quick model cannot run it", CodeForge.available(app.store, null))
        assertEquals("the chat keeps its own effort", ThinkMode.DEFAULT, CodeForge.mode(app))
        app.store.select("pa", "claude-fable-5-2")
        assertTrue(CodeForge.on(app)); assertEquals(ThinkMode.FORGE, CodeForge.mode(app))
        // a team whose lead has its own model: that model decides
        val team = AiTeam("t", "Builders", members = listOf(TeamMember("1", "Coder")), leadProviderId = "pa", leadModel = "small-mini")
        assertFalse(CodeForge.available(app.store, team))
        // Auto mode: heavy work goes to the strongest model there is
        app.store.select("pa", "small-mini"); app.store.setAuto(true)
        assertTrue(CodeForge.available(app.store, null))
        app.store.setAuto(false)
        // it is a switch of its own, not one of the levels in the row
        app.store.setCodeForge(false); app.store.setThinkMode(ThinkMode.ULTRA); app.store.setThinkMode(ThinkMode.FORGE)
        assertTrue(app.store.codeForge.value); assertEquals(ThinkMode.ULTRA, app.store.thinkMode.value)
        assertEquals(listOf(ThinkMode.OFF, ThinkMode.MEDIUM, ThinkMode.HIGH, ThinkMode.ULTRA), ThinkMode.PICKER)
        assertEquals(ThinkMode.ULTRA, ThinkMode.fromId("forge"))
        reset()
    }

    @Test fun code_forge_has_no_step_limit_and_the_strictest_rules() {
        reset()
        val f = ThinkMode.FORGE
        assertEquals("no step limit: the work decides", Int.MAX_VALUE, f.steps)
        assertTrue(f.verify > ThinkMode.ULTRA.verify && f.budget >= ThinkMode.ULTRA.budget && f.autoVerify)
        for (rule in listOf("There is no step limit", "Read the code that is involved", "no placeholders, no TODOs", "build or compile and run the tests",
                "Never hide a failure", "Review before you finish", "Never say something works when you did not check it")) assertTrue(rule, f.prompt.contains(rule))
        assertEquals("Code Forge", f.label)
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("claude-fable-5-2", "small-mini"), defaultModel = "claude-fable-5-2"))
        app.store.select("pa", "claude-fable-5-2")
        assertFalse("off until switched on", app.runner.windowPrompt().contains("CODE FORGE is on"))
        app.store.setCodeForge(true)
        assertTrue("the sandbox gets the rules too", app.runner.windowPrompt().contains("CODE FORGE is on"))
        app.store.select("pa", "small-mini")
        assertFalse(app.runner.windowPrompt().contains("CODE FORGE is on"))
        // the review comes once after changes, a second time only when the review led to more changes
        val s = RunState()
        assertFalse("nothing changed: nothing to review", app.runner.needsReview(s, f))
        s.markModified(); assertTrue(app.runner.needsReview(s, f)); assertFalse("only in Code Forge", app.runner.needsReview(s, ThinkMode.ULTRA))
        s.reviews++; s.reviewedChanges = s.changes; assertFalse(app.runner.needsReview(s, f))
        s.changes++; assertTrue(app.runner.needsReview(s, f))
        s.reviews++; s.reviewedChanges = s.changes; s.changes++; assertFalse("two reviews at most", app.runner.needsReview(s, f))
        reset()
    }

    private fun runOnce(chatText: String, script: (body: String, turn: Int) -> MockResponse): Pair<List<MessageEntity>, List<String>> {
        val seen = CopyOnWriteArrayList<String>()
        var turns = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                if (!body.contains("\"tools\"")) return text("Forge title")
                seen += body
                return script(body, turns++)
            }
        }
        server.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("pf", "Forge host", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("claude-fable-5-2"), defaultModel = "claude-fable-5-2"))
            app.store.select("pf", "claude-fable-5-2")
            val chat = Ids.id()
            runBlocking {
                app.db.dao().upsertChat(ChatEntity(chat, "New chat", Ids.now(), Ids.now()))
                app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", chatText, Ids.now()))
            }
            app.runner.start(chat)
            val end = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
            Thread.sleep(300)
            return runBlocking { app.db.dao().messagesOnce(chat) } to seen.toList()
        } finally { server.shutdown() }
    }

    @Test fun it_reviews_its_own_changes_before_the_final_answer() {
        reset()
        app.extras.folders.value.forEach { app.extras.removeFolder(it.id) }
        val dir = File(app.cacheDir, "forge-" + System.nanoTime()).also { it.mkdirs() }
        app.extras.addFolder("Docs", Uri.fromFile(dir).toString())
        app.store.setCodeForge(true)
        try {
            val (msgs, seen) = runOnce("write hello.kt in Docs") { body, turn ->
                when {
                    body.contains("[Code Forge review]") -> text("Reviewed every change: it compiles and the logic is right.")
                    turn == 0 -> tool("folder_write", "{\"folder\":\"Docs\",\"path\":\"hello.kt\",\"content\":\"fun main() = println(\\\"hi\\\")\"}")
                    else -> text("Done: wrote hello.kt.")
                }
            }
            assertEquals("fun main() = println(\"hi\")", File(dir, "hello.kt").readText())
            assertTrue("the rules were in the system prompt", seen.first().contains("CODE FORGE is on"))
            assertEquals("write, say done, review", 3, seen.size)
            assertEquals("one review", 1, msgs.count { it.role == "note" && it.content.startsWith("[Code Forge review]") })
            assertEquals("Reviewed every change: it compiles and the logic is right.", msgs.last { it.role == "assistant" }.content)
            // a plain answer changes nothing: no review
            val (quiet, seen2) = runOnce("what is a coroutine?") { _, _ -> text("A coroutine is a function that can pause.") }
            assertEquals(1, seen2.size); assertTrue(quiet.none { it.role == "note" && it.content.startsWith("[Code Forge review]") })
            // switched off: done means done
            app.store.setCodeForge(false)
            val (_, seen3) = runOnce("write bye.kt in Docs") { body, turn ->
                if (turn == 0) tool("folder_write", "{\"folder\":\"Docs\",\"path\":\"bye.kt\",\"content\":\"fun bye() = Unit\"}") else text("Done: wrote bye.kt.")
            }
            assertEquals(2, seen3.size); assertFalse(seen3.first().contains("CODE FORGE is on"))
        } finally { app.extras.folders.value.forEach { app.extras.removeFolder(it.id) }; reset() }
    }
}

/** The sandbox side of Code Forge (forge_check.py): past the usual 60 steps, and one review of its own changes before the end. */
class CodeForgeSandboxTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun the_sandbox_runs_code_forge_without_a_step_limit_and_reviews_once() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("forge").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("forge_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(200, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            val forge = o["forge"]!!.jsonObject
            assertTrue(forge["done"]!!.jsonPrimitive.boolean)
            assertEquals("past the usual limit", 65, forge["tools"]!!.jsonPrimitive.int)
            assertTrue(forge["errors"].toString(), forge["errors"]!!.jsonArray.isEmpty())
            assertEquals("Reviewed every change: all good.", forge["texts"]!!.jsonArray.last().jsonPrimitive.content)
            assertEquals("made by the forge", o["file"]!!.jsonPrimitive.content)
            val reviews = o["seen"]!!.jsonObject["reviews"]!!.jsonObject
            assertEquals("one review", 1, reviews["forge-model"]!!.jsonPrimitive.int)
            val plain = o["plain"]!!.jsonObject
            assertEquals("without it the usual limit holds", 60, plain["tools"]!!.jsonPrimitive.int)
            assertTrue(plain["errors"]!!.jsonArray.single().jsonPrimitive.content.startsWith("Stopped after 60 steps"))
            assertEquals(0, reviews["plain-model"]!!.jsonPrimitive.int)
        } finally { dir.deleteRecursively() }
    }
}

/** The switch in the model sheet: only with a top model, and the chip says Code Forge while it works. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CodeForgeUiTest : UiBase() {
    private fun label() = rule.onNodeWithTag("model-label", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()

    @Test fun the_switch_waits_for_a_top_model_and_the_chip_shows_it() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val st = vm().store
        st.setThinkMode(ThinkMode.HIGH); st.setCodeForge(false); st.setAuto(false)
        st.upsertProvider(Provider("pt", "Test AI", "https://t.example/v1", "k", models = listOf("small-mini", "claude-fable-5-2"), defaultModel = "small-mini"))
        st.select("pt", "small-mini"); rule.waitForIdle()
        rule.onNodeWithTag("model-chip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("code-forge")); rule.waitForIdle()
        assertTrue("no switch with a quick model", rule.onAllNodesWithTag("code-forge-toggle").fetchSemanticsNodes().isEmpty())
        assertTrue(text("It works with the top models, such as Fable: pick one to use it."))
        rule.runOnUiThread { st.select("pt", "claude-fable-5-2") }; rule.waitForIdle()
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("code-forge")); rule.waitForIdle()
        rule.onNodeWithTag("code-forge-toggle").assertIsOff()
        assertTrue(text("The most powerful mode for code. No step limit"))
        rule.onNodeWithTag("code-forge-toggle").performClick(); rule.waitForIdle()
        assertTrue(st.codeForge.value)
        assertTrue("the level row says Code Forge decides now", text("Code Forge is on, so the AI thinks as deeply as it can."))
        screenAll("build/code-forge.png")
        assertEquals("the level row keeps the user's level", ThinkMode.HIGH, st.thinkMode.value)
        assertTrue(label(), label().endsWith(" · Code Forge"))
        // a quick model again: the chat goes back to its own effort, the switch stays on for later
        rule.runOnUiThread { st.select("pt", "small-mini") }; rule.waitForIdle()
        assertTrue(label(), label().endsWith(" · High"))
        assertTrue(st.codeForge.value)
        st.setCodeForge(false)
    }
}
