package com.aura.agent

import com.aura.agent.net.AdStrip
import com.aura.agent.net.ThinkSplit
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A provider's advert inside an answer never shows, on the phone, the sandbox and the gateway alike (ad_strip.json). */
class AdStripTest {
    private val file = File(javaClass.classLoader!!.getResource("ad_strip.json")!!.toURI())
    private val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun phone() = cases.forEach { c ->
        assertEquals(c.s("why"), c.s("shown"), ThinkSplit.whole(c.s("text")).first)
        assertEquals("cleaning twice changes nothing", c.s("shown"), AdStrip.strip(c.s("shown")))
    }

    @Test fun the_advert_does_not_show_while_it_is_written() {
        val t = cases[0].s("text")
        for (n in 1..t.length) { val shown = ThinkSplit.whole(t.take(n)).first; assertFalse("$n: $shown", "EXAMPLE" in shown || "http" in shown || "ponsored" in shown.lowercase().substringAfter("**sponsored", "")) }
    }

    private fun run(vararg cmd: String): JsonArray {
        Assume.assumeTrue(runCatching { ProcessBuilder(cmd[0], "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val p = ProcessBuilder(*cmd).start(); val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
        return Json.parseToJsonElement(out.trim()).jsonArray
    }

    @Test fun gateway() = cases.zip(run("node", "-e", "const g=require(process.argv[1]);console.log(JSON.stringify(require(process.argv[2]).map(c=>g.splitThink(c.text).answer)))",
        File("src/main/assets/cloud/aura_gateway.js").absolutePath, file.absolutePath)).forEach { (c, r) -> assertEquals(c.s("why"), c.s("shown"), r.jsonPrimitive.content) }

    @Test fun sandbox() {
        val dir = Files.createTempDirectory("ads").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val js = "import sys,json;sys.path.insert(0,sys.argv[1]);import exec_server as e;" +
                "print(json.dumps([[e._split_think(c['text'])[0],e._without_ads({'choices':[{'message':{'content':c['text']},'finish_reason':'stop'}]})['choices'][0]['message']['content']] for c in json.load(open(sys.argv[2],encoding='utf-8'))]))"
            cases.zip(run("python3", "-c", js, dir.absolutePath, file.absolutePath)).forEach { (c, r) -> r.jsonArray.forEach { assertEquals(c.s("why"), c.s("shown"), it.jsonPrimitive.content) } }
        } finally { dir.deleteRecursively() }
    }
}
