package com.aura.agent

import com.aura.agent.agent.AgentRunner
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A new request is a new project, not the last one again; and the sandbox tells how full the context really is. */
class NewWorkTest {
    @Test fun the_ai_is_told_how_to_start_new_work_and_how_to_repair_a_given_link() {
        assertTrue("New or old: a request for something new" in AgentRunner.SYSTEM); assertTrue("Fixing something that exists: when the user gives a link" in AgentRunner.SYSTEM)
    }

    @Test fun a_sandbox_task_knows_which_folders_are_old_and_counts_its_whole_request() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("newwork").toFile()
        try {
            val server = File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py")); val err = File(dir, "err.txt")
            val p = ProcessBuilder("python3", File(javaClass.classLoader!!.getResource("new_work_check.py")!!.toURI()).absolutePath, server.absolutePath)
                .directory(dir).redirectError(err).apply { environment()["HOME"] = dir.absolutePath }.start()
            val out = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(100, TimeUnit.SECONDS)); assertEquals(err.readText(), 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun n(t: String, k: String) = o[t]!!.jsonObject[k]!!.jsonPrimitive.int
            val system = o["silent"]!!.jsonObject["system"]!!.jsonPrimitive.content
            val note = system.substringAfter("ALREADY IN ~/aura-work")
            assertTrue(system, "car-racing-game" in note && "racing_3d.html" in note && "make a new folder" in note); assertFalse("uploads" in note.substringBefore("When the user asks")); assertFalse("notes.txt" in note)
            assertEquals("instructions", system.length / 3.5, n("silent", "prompt").toDouble(), 2.0); assertEquals("tools", n("silent", "sent") / 3.5, n("silent", "tools").toDouble(), 2.0); assertEquals(n("silent", "listed"), n("silent", "n"))
            assertEquals("all of it with the talk", n("silent", "prompt") + n("silent", "tools") + (17 + 356) / 3.5, n("silent", "used").toDouble(), 3.0); assertFalse(o["silent"]!!.jsonObject["exact"]!!.jsonPrimitive.boolean)
            assertEquals("the provider's count and the answer after it", 50_000 + 356 / 3.5, n("counts", "used").toDouble(), 3.0); assertTrue(o["counts"]!!.jsonObject["exact"]!!.jsonPrimitive.boolean)
        } finally { dir.deleteRecursively() }
    }
}
