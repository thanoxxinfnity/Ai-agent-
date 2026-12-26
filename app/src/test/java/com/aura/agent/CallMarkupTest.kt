package com.aura.agent

import com.aura.agent.net.CallMarkup
import com.aura.agent.net.ThinkSplit
import com.aura.agent.net.ToolDef
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A tool call the model wrote into its answer as text: the phone and the sandbox both run it, and the markup never shows (call_markup.json). */
class CallMarkupTest {
    private val file = File(javaClass.classLoader!!.getResource("call_markup.json")!!.toURI())
    private val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
    private fun tool(name: String, vararg p: Pair<String, String>) = ToolDef(name, "", buildJsonObject {
        put("type", "object"); putJsonObject("properties") { p.forEach { (k, t) -> putJsonObject(k) { put("type", t) } } }
    })
    private val tools = listOf(tool("bash", "command" to "string", "timeout" to "integer"), tool("write_file", "path" to "string", "content" to "string"))
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun phone() = cases.forEach { c ->
        assertEquals(c.s("why"), c.s("shown"), ThinkSplit.whole(c.s("text")).first)
        val got = CallMarkup.calls(c.s("text"), tools)
        assertEquals(c.s("why"), c["calls"]!!.jsonArray.map { it.jsonObject.s("name") to it.jsonObject["args"] }, got.map { it.name to Json.parseToJsonElement(it.args) })
        assertEquals("each call has its own id", got.size, got.map { it.id }.toSet().size)
    }

    @Test fun no_part_of_a_call_shows_while_it_is_written() {
        val t = cases[0].s("text")
        for (n in 1..t.length) { val shown = ThinkSplit.whole(t.take(n)).first; assertFalse("$n: $shown", "DSML" in shown || "｜" in shown || "npm" in shown) }
    }

    @Test fun sandbox() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("markup").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val pb = ProcessBuilder("python3", File(javaClass.classLoader!!.getResource("call_markup_check.py")!!.toURI()).absolutePath, dir.absolutePath, file.absolutePath).directory(dir)
            pb.environment()["HOME"] = dir.absolutePath
            val p = pb.start(); val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(90, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            cases.zip(o["cases"]!!.jsonArray.map { it.jsonObject }).forEach { (c, r) ->
                assertEquals(c.s("why"), c.s("shown"), r.s("shown")); assertEquals(c.s("why"), c["calls"], r["calls"])
            }
            val ev = o["events"]!!.jsonArray.map { it.jsonObject }
            assertTrue("the call ran: $ev", ev.any { it.s("t") == "result" && it.s("d").contains("made-42") })
            assertEquals(listOf("Starting.", "Next.", "All done."), ev.filter { it.s("t") == "text" }.map { it.s("d") })
            assertFalse("no markup on the phone", ev.toString().contains("DSML"))
            assertTrue("the cut-off call was sent back", o["asked"]!!.jsonArray.last().toString().contains("You wrote a tool call as text"))
            assertTrue(o["done"]!!.jsonPrimitive.boolean)
        } finally { dir.deleteRecursively() }
    }

    @Test fun gateway() {
        Assume.assumeTrue(runCatching { ProcessBuilder("node", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val js = """const g=require(process.argv[1]);const f=(n,p)=>({type:'function',function:{name:n,parameters:{type:'object',properties:p}}});
            const s={type:'string'},t=[f('bash',{command:s,timeout:{type:'integer'}}),f('write_file',{path:s,content:s})];
            console.log(JSON.stringify(JSON.parse(require('fs').readFileSync(process.argv[2],'utf8')).map(c=>({shown:g.splitThink(c.text).answer,
            calls:g.markupCalls(c.text,t).map(x=>({name:x.function.name,args:JSON.parse(x.function.arguments)}))}))))"""
        val p = ProcessBuilder("node", "-e", js, File("src/main/assets/cloud/aura_gateway.js").absolutePath, file.absolutePath).start()
        val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
        cases.zip(Json.parseToJsonElement(out.trim()).jsonArray.map { it.jsonObject }).forEach { (c, r) ->
            assertEquals(c.s("why"), c.s("shown"), r.s("shown")); assertEquals(c.s("why"), c["calls"], r["calls"])
        }
    }
}
