package com.aura.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Window mode on the sandbox, end to end against a fake model and a fake GitHub (window_jobs_check.py): background jobs, waiting
 * for a line, git with the token and no setup, waiting for an Actions run and reading why it failed, the APK release link, a skill,
 * a scheduled check that the user's message wakes early, and the nudge when the model invents a tool result. No key ever shows.
 */
class WindowJobsTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun background_jobs_github_builds_skills_and_wake_ups() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("jobs").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_jobs_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(150, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            val r = o["results"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue("finished", o["done"]!!.jsonPrimitive.boolean)
            assertTrue(r[0], r[0].startsWith("Started background job bg1") && r[0].contains("tick 1"))
            assertTrue(r[1], r[1].contains("pattern was found: READY") && r[1].contains("READY-[hidden]"))
            assertTrue("git asks the helper for the token: ${r[2]}", r[2].contains("!f()") && r[2].contains("user=o"))
            assertTrue(r[3], r[3].contains("finished: failure") && r[3].contains("What went wrong") && r[3].contains("Namespace not specified"))
            assertTrue(r[4], r[4].contains("https://github.com/o/r/releases/download/build-3/app-debug.apk"))
            assertEquals("SKILL BODY", r[5])
            assertTrue(r[6], r[6].startsWith("Scheduled"))
            val lives = o["lives"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(lives.toString(), lives.any { it.startsWith("Next check in 1 min") } && lives.any { it.startsWith("Waiting for the build") } && "Watching job bg1" in lives)
            assertEquals("after the invented result the model was told, then answered", "All good, the site is up.", o["texts"]!!.jsonArray.last().jsonPrimitive.content)
            assertFalse("no key in any event", o["leak"]!!.jsonPrimitive.boolean)
            val bg = o["bg"]!!.jsonArray.single().jsonObject
            assertTrue(bg["running"]!!.jsonPrimitive.boolean); assertTrue(bg["tail"]!!.jsonPrimitive.content.contains("READY-[hidden]"))
            assertTrue("jobs of another chat are not listed", o["other_chat"]!!.jsonArray.isEmpty())
            assertFalse("stopped from the phone", o["stopped"]!!.jsonPrimitive.boolean)
        } finally { dir.deleteRecursively() }
    }
}
