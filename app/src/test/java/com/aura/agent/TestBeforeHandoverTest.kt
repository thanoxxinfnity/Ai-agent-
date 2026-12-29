package com.aura.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Nothing reaches the user untested: the real exec_server.py plays a page before it hands it over, and asks for a test of changed code. */
class TestBeforeHandoverTest {
    private fun run(vararg cmd: String, dir: File, env: Map<String, String> = emptyMap()): String {
        val err = File(dir, "stderr.txt")
        val p = ProcessBuilder(*cmd).directory(dir).redirectError(err).apply { environment().putAll(env) }.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(200, TimeUnit.SECONDS)); assertEquals(err.readText(), 0, p.exitValue())
        return out
    }

    @Test fun a_page_is_played_and_changed_code_is_tested_before_the_user_gets_it() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val dir = Files.createTempDirectory("gate").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("web_gate_check.py")!!.toURI())
            val o = Json.parseToJsonElement(run("python3", script.absolutePath, dir.absolutePath, dir = dir).trim().lines().last()).jsonObject
            fun list(t: String, k: String) = o[t]!!.jsonObject[k]!!.jsonArray.map { it.jsonPrimitive.content }
            for (t in listOf("GAME", "STUCK", "ART", "CODE", "RAN", "TALK")) assertEquals(t, emptyList<String>(), list(t, "errors"))

            // code nobody ran: the "done" is not shown, the AI runs it and answers again; code that ran, and text, are left alone
            assertEquals(listOf("Done, I ran it: it prints 2."), list("CODE", "texts"))
            assertTrue(list("CODE", "asked").single().let { "sum.py" in it && "Test it now" in it })
            assertEquals(listOf("It prints 3."), list("RAN", "texts")); assertEquals(emptyList<String>(), list("RAN", "asked"))
            assertEquals(listOf("I wrote your notes."), list("TALK", "texts")); assertEquals(emptyList<String>(), list("TALK", "asked"))

            Assume.assumeTrue("no browser here", o["browser"]!!.jsonPrimitive.boolean)
            // every bug comes back in one list, and only the repaired game reaches the user
            val refused = list("GAME", "refused").single()
            assertTrue(refused, "shop is not defined" in refused && "\"Settings\" does nothing" in refused)
            assertTrue(list("GAME", "sent").single().let { "found no error" in it })
            assertEquals(listOf("Your game is ready."), list("GAME", "texts")); assertEquals(emptyList<String>(), list("GAME", "asked"))
            // it never goes round forever: the third time it is handed over with the truth
            assertEquals(2, list("STUCK", "refused").size)
            assertEquals("no call more than needed", emptyList<String>(), list("STUCK", "asked")); assertEquals(listOf("It still has bugs."), list("STUCK", "texts"))
            assertTrue(list("STUCK", "sent").single().let { "still has these bugs" in it && "shop is not defined" in it })
            // a page written into the answer
            assertEquals(1, list("ART", "texts").size); assertTrue(list("ART", "texts").single().startsWith("Here."))
            assertTrue(list("ART", "asked").single().contains("shop is not defined"))
        } finally { dir.deleteRecursively() }
    }
}
