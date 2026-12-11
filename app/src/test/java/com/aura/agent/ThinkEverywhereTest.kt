package com.aura.agent

import com.aura.agent.net.ThinkSplit
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * A real reply a user saw: the model closed its reasoning many times without opening it, and wrote a tool result itself in the
 * middle. The phone, the Cloud Gateway (Node) and the sandbox (Python) must all show only the real answer, with no tag and no
 * invented result, and all must notice the invented result so the model is told to call the tool for real.
 */
class ThinkEverywhereTest {
    private val sample = File(javaClass.classLoader!!.getResource("think_paste.txt")!!.toURI())
    private val answer = "Here is your app: run `node server.js` and open the page."

    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)
    private fun run(dir: File, vararg cmd: String): JsonObject {
        val pb = ProcessBuilder(*cmd).directory(dir); pb.environment()["HOME"] = dir.absolutePath
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
        return Json.parseToJsonElement(out.trim().lines().last()).jsonObject
    }
    private fun check(answerGot: String, think: String, faked: Boolean, who: String) {
        assertEquals(who, answer, answerGot)
        assertTrue("$who keeps the reasoning", think.contains("I'll now read the correct index.html") && think.contains("Now I'll respond."))
        assertFalse("$who: no tag or invented result in the reasoning either: $think", think.contains("</think>") || think.contains("<function_results>") || think.contains("No such file"))
        assertTrue("$who notices the invented result", faked)
    }

    @Test fun phone() {
        val (a, t) = ThinkSplit.whole(sample.readText())
        check(a, t.orEmpty(), ThinkSplit.faked(sample.readText()), "phone")
        assertEquals("a tag shown in code stays", "Use the `</think>` tag." to null, ThinkSplit.whole("Use the `</think>` tag."))
        assertEquals("an invented result after a sentence is cut", "Let me read it.", ThinkSplit.whole("Let me read it.<function_results>fake</function_results>").first)
        assertEquals("x</think>y</think>z", "z", ThinkSplit.whole("x</think>y</think>z").first)
    }

    @Test fun gateway() {
        Assume.assumeTrue(has("node"))
        val dir = Files.createTempDirectory("think").toFile()
        try {
            val o = run(dir, "node", File(javaClass.classLoader!!.getResource("think_check.js")!!.toURI()).absolutePath,
                File("src/main/assets/cloud/aura_gateway.js").absolutePath, sample.absolutePath)
            check(o["answer"]!!.jsonPrimitive.content, o["think"]!!.jsonPrimitive.content, o["faked"]!!.jsonPrimitive.boolean, "gateway")
        } finally { dir.deleteRecursively() }
    }

    @Test fun sandbox() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("think").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val o = run(dir, "python3", File(javaClass.classLoader!!.getResource("think_check.py")!!.toURI()).absolutePath, dir.absolutePath, sample.absolutePath)
            check(o["answer"]!!.jsonPrimitive.content, o["think"]!!.jsonPrimitive.content, o["faked"]!!.jsonPrimitive.boolean, "sandbox")
        } finally { dir.deleteRecursively() }
    }
}
