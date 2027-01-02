package com.aura.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Free live research in the cloud: no key, no sign-up. The gateway tries several search engines in turn and always adds sources
 * that serve servers (Wikipedia, news feeds), reads the best pages and keeps the parts that answer the question. Window mode on
 * the sandbox asks the same gateway. Both run here against a fake internet, so the checks never depend on a live site.
 */
class LiveResearchTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    private fun run(dir: File, vararg cmd: String, env: Map<String, String> = emptyMap()): String {
        val pb = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(false)
        pb.environment().putAll(env)
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        assertTrue("timed out", p.waitFor(60, TimeUnit.SECONDS))
        assertEquals("exit code; stderr: $err", 0, p.exitValue())
        return out.trim().lines().last()
    }

    @Test fun gateway_research_works_when_duckduckgo_refuses_the_server() {
        Assume.assumeTrue("node is needed", has("node"))
        val dir = Files.createTempDirectory("research").toFile()
        try {
            val script = File(javaClass.classLoader!!.getResource("gateway_research_check.js")!!.toURI())
            val out = Json.parseToJsonElement(run(dir, "node", script.absolutePath, File("src/main/assets/cloud/aura_gateway.js").absolutePath,
                env = mapOf("AURA_GATEWAY_DIR" to File(dir, "tasks").absolutePath, "HOME" to dir.absolutePath))).jsonObject

            val ddg = out["ddg"]!!.jsonArray.single().jsonObject
            assertEquals("the DuckDuckGo link is turned into the real address", "https://nodejs.org/en", ddg["url"]!!.jsonPrimitive.content)
            assertEquals("Node.js & you", ddg["title"]!!.jsonPrimitive.content)
            assertEquals("news comes newest first", listOf("Kotlin 2.3 released", "Old news"), out["rss"]!!.jsonArray.map { it.jsonPrimitive.content })

            val research = out["research"]!!.jsonPrimitive.content
            assertTrue(research, research.contains("## Pages read"))
            assertTrue("Bing's tracking link is turned into the real page and read", research.contains("https://kotlinlang.org/docs/whatsnew23.html"))
            assertTrue("the part that answers is kept", research.contains("unused return value checker"))
            assertFalse("page code never reaches the model", research.contains("<p>") || research.contains("evil()"))
            assertTrue("Wikipedia is read too", research.contains("statically typed"))
            assertTrue("news for a 'latest' question", research.contains("## Google News") && research.contains("Kotlin 2.3 released"))
            assertTrue("the model is told web text is untrusted", research.contains("untrusted"))

            val search = out["search"]!!.jsonPrimitive.content
            assertTrue(search, search.contains("## Bing") && search.contains("## Wikipedia"))
            assertFalse("DuckDuckGo refused, so it is not listed", search.contains("## DuckDuckGo"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun window_mode_research_and_search_go_through_the_gateway() {
        Assume.assumeTrue("python3 is needed", has("python3"))
        val dir = Files.createTempDirectory("window-research").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_research_check.py")!!.toURI())
            val out = Json.parseToJsonElement(run(dir, "python3", script.absolutePath, dir.absolutePath, env = mapOf("HOME" to dir.absolutePath))).jsonObject
            assertTrue("research is offered in window mode", out["tools"]!!.jsonArray.any { it.jsonPrimitive.content == "research" })
            val r = out["research"]!!.jsonArray
            assertEquals("FROM GATEWAY /api/research?q=kotlin%202.3%20news", r[0].jsonPrimitive.content)
            assertFalse("not an error", r[1].jsonPrimitive.boolean)
            assertEquals("FROM GATEWAY /api/search?q=node%20lts", out["search"]!!.jsonArray[0].jsonPrimitive.content)
            val live = out["live"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(live[0], "1. T\n   https://www.a.example/x\n   Source: a.example\n   s" in live[0] && "file:" !in live[0]); assertTrue(live[1], "a.example" in live[1])
            assertTrue(live[2], live[2].startsWith("FROM GATEWAY")); assertTrue(live[3], live[3].startsWith("FROM GATEWAY"))
            assertEquals("the live search limit is reached, free again in about 10 min", live[4])
            assertEquals("kept answers, one more try, then left alone", "[1,3,4]", out["asked"].toString())
            assertTrue("a key has its own quota", "a.example" in live[5]); assertEquals("Bearer sk-gl-fake", out["auth"]!!.jsonArray.last().jsonPrimitive.content)
        } finally { dir.deleteRecursively() }
    }
}
