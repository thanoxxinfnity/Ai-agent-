package com.aura.agent

import com.aura.agent.agent.SandboxWindow
import com.aura.agent.data.MessageEntity
import com.aura.agent.net.ModelGuard
import com.aura.agent.net.StepEcho
import com.aura.agent.net.ThinkSplit
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A model that writes a step log ("Steps I already took: - bash {...}") instead of calling the tool: the user never sees it, and the work goes on. */
class StepEchoTest {
    private val file = File(javaClass.classLoader!!.getResource("step_echo.json")!!.toURI())
    private val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun it_never_shows_in_the_app() = cases.forEach { c ->
        assertEquals(c.s("in"), c.s("out"), StepEcho.strip(c.s("in")))
        assertEquals(c.s("in"), c.s("out"), ThinkSplit.whole(c.s("in")).first)
    }

    @Test fun it_does_not_show_while_it_is_written() {
        val t = cases[1].s("in")
        for (n in "Steps I already took".length..t.length) ThinkSplit.whole(t.take(n)).first.let { assertFalse("$n: $it", "Steps I already" in it || "{\"" in it) }
    }

    @Test fun the_model_never_gets_the_steps_as_its_own_words() {
        var t = 0L
        fun m(role: String, text: String, tool: String? = null) = MessageEntity("m${++t}", "c", role, text, t, toolName = tool, toolArgs = tool?.let { "{\"command\":\"ls\"}" })
        fun text(o: JsonElement) = o.jsonObject.let { it.s("role") to it.s("content") }
        val old = listOf(m("user", "make a game"), m("tool", "main.gd", "bash"), m("assistant", cases[0].s("in")), m("assistant", "Your game is ready."), m("user", "add sounds"))
        val h = SandboxWindow.history(old, false).map(::text)
        assertEquals(listOf("user", "assistant", "user"), h.map { it.first })
        assertEquals("the copied log of an old answer is gone too", "Your game is ready.", h[1].second)
        assertTrue(h[2].second, h[2].second.startsWith("add sounds\n\n" + StepEcho.HEAD) && "- bash {\"command\":\"ls\"} -> main.gd" in h[2].second)
        // cut off in the middle of the work: the steps go with the message that asks to go on
        val cut = SandboxWindow.history(listOf(m("user", "go"), m("tool", "ok", "bash")), false).map(::text)
        assertEquals(listOf("user", "user"), cut.map { it.first }); assertTrue(cut[1].second.startsWith("Continue.\n\n" + StepEcho.HEAD))
        assertTrue(SandboxWindow.history(listOf(m("user", "go"), m("tool", "ok", "bash")), true).map(::text).last().second.let { it.startsWith("The sandbox restarted") && "-> ok" in it })
    }

    @Test fun a_code_completer_is_not_a_chat_model() {
        for (x in listOf("bigcode/starcoder2-15b", "mistral-7b-base", "nv-rerank-qa")) assertNotNull(x, ModelGuard.heuristic(x))
        for (x in listOf("gemini-2.5-flash", "deepseek-coder-v2", "qwen3-coder", "database-helper", "kilo-auto/free")) assertNull(x, ModelGuard.heuristic(x))
    }

    @Test fun on_the_sandbox_the_task_goes_on() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("echo").toFile()
        try {
            val server = File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py")); val err = File(dir, "err.txt")
            val p = ProcessBuilder("python3", File(javaClass.classLoader!!.getResource("step_echo_check.py")!!.toURI()).absolutePath, server.absolutePath, file.absolutePath)
                .directory(dir).redirectError(err).apply { environment()["HOME"] = dir.absolutePath; environment()["AURA_RETRY_SCALE"] = "0.01" }.start()
            val out = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(100, TimeUnit.SECONDS)); assertEquals(err.readText(), 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun l(t: String, k: String) = o[t]!!.jsonObject[k]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals("the same cases", 0, o["bad"]!!.jsonArray.size)
            // two copied logs and the next model takes over; the chat only gets the answer
            assertEquals(listOf("copycat", "copycat", "good"), l("copycat", "asked")); assertEquals(listOf("All fine."), l("copycat", "texts"))
            assertTrue(l("alone", "texts").single().startsWith("The model kept writing its tool calls as text"))
            // one short line for the user, no raw errors; a model that is gone is not asked first again
            assertEquals(listOf("Switched to good because limited is rate limited right now; gone is not offered there any more."), l("chain", "switch"))
            assertFalse("gone" in l("again", "asked"))
            // an old picture does not cost the model; a new one goes to a model that sees it; with none left it is answered in words
            assertEquals(emptyList<String>(), l("old_picture", "switch")); assertEquals(listOf("words", "words"), l("old_picture", "asked"))
            assertEquals(listOf("words", "good"), l("new_picture", "asked")); assertEquals(listOf("All fine."), l("blind", "texts")); assertEquals(emptyList<String>(), l("blind", "errors"))
        } finally { dir.deleteRecursively() }
    }
}
