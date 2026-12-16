package com.aura.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * AI teams in window mode, end to end on the sandbox server against a fake model (window_team_check.py): the Builder writes a file on
 * its own model, the Reviewer's own model refuses so the lead's model takes over and it cannot write, the lead adds a specialist by
 * giving a role, a name that is not on the team is reported, and no key shows anywhere.
 */
class WindowTeamTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    private fun seen0(o: kotlinx.serialization.json.JsonObject) = o["seen"]!!.jsonObject["helper_system"]!!.jsonPrimitive.content

    @Test fun the_lead_runs_its_team_on_the_sandbox() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("team").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_team_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            assertTrue("finished", o["done"]!!.jsonPrimitive.boolean)
            val r = o["result"]!!.jsonPrimitive.content
            assertTrue(r, r.startsWith("Team \"Auto team\": 5 of 6 assignments done"))
            assertTrue(r, r.contains("### Helper as Tester (the lead's model): test hello.txt") && r.contains("Helper report: tested hello.txt"))
            assertTrue("the role the lead gave reaches the member", seen0(o).contains("Your role for this task, given by the lead: Tester."))
            // in a team of the user's, a member changes things only when the lead says so for that task
            assertTrue("not allowed this time: reads only", seen0(o).contains("For this task you read and research only"))
            assertTrue(r, r.contains("### Maker as Coder (the lead's model): write maker.txt") && r.contains("Maker report: wrote maker.txt"))
            assertEquals("made by the maker", o["maker"]!!.jsonPrimitive.content)
            val seenM = o["seen"]!!.jsonObject
            assertTrue(seenM["maker_system"]!!.jsonPrimitive.content.contains("For this task you may change files"))
            assertTrue("write_file" in seenM["maker_tools"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertTrue(r, r.contains("### Builder (big-model): write hello.txt") && r.contains("Builder report: wrote hello.txt"))
            assertTrue(r, r.contains("Reviewer report: ERROR: Reviewer cannot use write_file (read and research only)"))
            // the lead put the specialist on one of the user's models by name; a model name the team does not have is reported
            assertTrue(r, r.contains("### Security expert (big-model)") && r.contains("Specialist report: no holes found"))
            assertTrue(r, r.contains("### Reviewer (other-model; no model named \"Imaginary 9\", so it kept its own)"))
            assertTrue(r, r.contains("There is no member named \"Nobody\"") && r.contains("Not done: Nobody"))
            assertEquals("hi from the builder", o["hello"]!!.jsonPrimitive.content)
            assertFalse("the reader wrote nothing", o["evil"]!!.jsonPrimitive.boolean)
            assertFalse("no key in any event", o["leak"]!!.jsonPrimitive.boolean)
            assertEquals("Done: the team finished.", o["texts"]!!.jsonArray.last().jsonPrimitive.content)
            val seen = o["seen"]!!.jsonObject
            assertTrue("the lead has the team tool", "team_assign" in seen["lead_tools"]!!.jsonArray.map { it.jsonPrimitive.content })
            val rt = seen["reviewer_tools"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(rt.toString(), "write_file" !in rt && "bash" !in rt && "team_assign" !in rt && "read_file" in rt)
            assertEquals("the reviewer's own model was tried once", 1, seen["busy_hits"]!!.jsonPrimitive.int)
            assertEquals(listOf("big-model", "big-model"), seen["builder_models"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertEquals("/member/v1/chat/completions", seen["specialist_path"]!!.jsonPrimitive.content)
            assertEquals("accounts/x/models/big-model", seen["specialist_model"]!!.jsonPrimitive.content)
            assertTrue(seen["specialist_system"]!!.jsonPrimitive.content.startsWith("You are Security expert") && seen["specialist_system"]!!.jsonPrimitive.content.contains("security reviewer"))
        } finally { dir.deleteRecursively() }
    }
}
