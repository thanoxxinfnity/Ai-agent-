package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.Ask
import com.aura.agent.agent.Tools
import com.aura.agent.agent.ToolCtx
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Zauric chooses by itself and finishes; only what the user alone can answer becomes a question card (ask_menu.json, phone and sandbox). */
class AskTest {
    private val file = File(javaClass.classLoader!!.getResource("ask_menu.json")!!.toURI())
    private val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
    private fun JsonObject.n(k: String) = this[k]?.jsonPrimitive?.intOrNull ?: 0
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    @Test fun a_menu_is_told_from_quizzes_steps_and_lists() {
        for (c in cases) {
            val m = Ask.menu(c.s("text")); assertEquals(c.s("why"), c.n("options"), m?.options?.size ?: 0)
            if (m != null) { assertEquals(c.s("why"), c.n("best"), m.options.indexOfFirst { it.best }); assertEquals(c.s("why"), c["own"]!!.jsonPrimitive.boolean, m.own); assertFalse(m.before.contains("B)")) }
        }
        val m = Ask.menu(cases[0].s("text"))!!
        assertEquals("Blender me khud airliner banau.", m.options[1].label); assertTrue(Ask.goOn(m).contains("B) Blender me khud"))
    }

    @Test fun the_question_tool_refuses_what_the_ai_can_decide() {
        fun run(s: String) = Ask.run(Json.parseToJsonElement(s).jsonObject)
        assertEquals(Ask.SHOWN, run("""{"question":"Which account?","options":["Home","Work"],"why":"personal"}"""))
        assertTrue(run("""{"question":"Deploy first or test first?","options":["Deploy","Test"]}""").contains("yours to decide"))
        assertTrue(run("""{"question":"Which?","options":["One"],"why":"goal"}""").startsWith("ERROR: question and 2"))
    }

    @Test fun the_sandbox_does_the_same_and_finishes_the_job() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("ask").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val errors = File(dir, "err.txt")
            val pb = ProcessBuilder("python3", File(javaClass.classLoader!!.getResource("ask_menu_check.py")!!.toURI()).absolutePath, dir.absolutePath, file.absolutePath).directory(dir).redirectError(errors)
            pb.environment()["HOME"] = dir.absolutePath
            val p = pb.start(); val out = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(90, TimeUnit.SECONDS)); assertEquals(errors.readText(), 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            cases.zip(o["cases"]!!.jsonArray.map { it.jsonObject }).forEach { (c, r) ->
                assertEquals(c.s("why"), c.n("options"), r.n("options"))
                if (c.n("options") > 0) { assertEquals(c.s("why"), c["best"], r["best"]); assertEquals(c.s("why"), c["own"], r["own"]); assertEquals(Ask.menu(c.s("text"))!!.before, r.s("before")) }
            }
            fun ev(k: String) = o[k]!!.jsonObject["events"]!!.jsonArray.map { it.jsonObject }
            fun said(k: String) = ev(k).filter { it.s("t") == "text" }.map { it.s("d") }
            assertEquals(listOf("The page is up.\n\nWhich one next?", "Checked and finished."), said("goes_on"))
            assertEquals("it did the next step itself", 2, ev("goes_on").count { it.s("t") == "result" })
            assertEquals("never pushed on forever", 3, said("twice_at_most").size); assertTrue(said("twice_at_most").last().contains("B) Stop here"))
            assertEquals("a plain question of the user is just answered", 1, o["no_work"]!!.jsonObject["asked"]!!.jsonArray.size)
            assertEquals("their data stays their choice", 2, o["theirs"]!!.jsonObject["asked"]!!.jsonArray.size)
            assertEquals(2, o["card"]!!.jsonObject["asked"]!!.jsonArray.size); assertTrue(ev("card").first { it.s("t") == "result" }.s("d").contains("yours to decide"))
            for (k in listOf("goes_on", "twice_at_most", "no_work", "theirs", "card")) assertTrue(k, o[k]!!.jsonObject["done"]!!.jsonPrimitive.boolean)
        } finally { dir.deleteRecursively() }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class AskUiTest : UiBase() {
    private fun chat(id: String, vararg m: MessageEntity) {
        val app = vm().appRef; app.store.setGithub("gho_x", "octo"); app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        runBlocking { app.db.dao().upsertChat(ChatEntity(id, "Ask", Ids.now(), Ids.now(), titled = true)); m.forEach { app.db.dao().upsertMessage(it) } }
        rule.runOnUiThread { vm().openChat(id) }; repeat(10) { Thread.sleep(30); rule.waitForIdle() }
    }
    private fun options() = rule.onAllNodesWithTag("ask-option").fetchSemanticsNodes().size
    private fun shot(n: String) { System.getenv("AURA_SHOTS")?.let { screenAll("$it/$n.png") } }

    @Test fun a_question_is_a_card_and_a_tap_answers_it() {
        val t = Ids.now()
        chat("ask1", MessageEntity("a1", "ask1", "user", "Make the invoice", t), MessageEntity("a2", "ask1", "assistant", "The invoice is ready.", t + 1, toolCalls = """[{"id":"q","name":"ask_user","args":"{}"}]"""),
            MessageEntity("a3", "ask1", "tool", Ask.SHOWN, t + 2, toolCallId = "q", toolName = Ask.TOOL, toolArgs = """{"question":"Which address goes on it?","options":["The office (recommended)","Home"],"why":"personal"}"""))
        assertTrue(text("Which address goes on it?")); assertEquals(2, options()); shot("ask-card")
        rule.onAllNodesWithTag("ask-option")[1].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end && runBlocking { vm().appRef.db.dao().messagesOnce("ask1") }.none { it.role == "user" && it.content == "Home" }) { Thread.sleep(50); rule.waitForIdle() }
        assertTrue(runBlocking { vm().appRef.db.dao().messagesOnce("ask1") }.any { it.role == "user" && it.content == "Home" })
        rule.waitForIdle(); assertEquals("an answered question has no buttons", 0, options())
    }

    @Test fun a_menu_written_as_text_becomes_the_same_card() {
        val t = Ids.now()
        chat("ask2", MessageEntity("b1", "ask2", "user", "Which colours?", t), MessageEntity("b2", "ask2", "assistant", "Both work.\n\nWhich one do you like?\nA) Blue\nB) Green (recommended)", t + 1))
        assertEquals(2, options()); assertTrue(text("Which one do you like?")); shot("ask-menu")
    }
}
