package com.aura.agent

import com.aura.agent.agent.Persist
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** "I am downloading it now:" and then nothing: a task goes on until the work is done, or ends with a reason the user can see. */
class NoSilentStopTest {
    private val file = File(javaClass.classLoader!!.getResource("unfinished.json")!!.toURI())

    @Test fun an_announcement_is_not_an_end() = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }.forEach { c ->
        val t = c["t"]!!.jsonPrimitive.content; val ran = c["ran"]!!.jsonPrimitive.boolean
        assertEquals("$t (tools: $ran)", c["u"]!!.jsonPrimitive.boolean, Persist.unfinished(t, ran))
    }

    @Test fun on_the_sandbox_no_task_ends_silently() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("stop").toFile()
        try {
            val server = File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py")); val err = File(dir, "err.txt")
            val p = ProcessBuilder("python3", File(javaClass.classLoader!!.getResource("no_silent_stop_check.py")!!.toURI()).absolutePath, server.absolutePath, file.absolutePath)
                .directory(dir).redirectError(err).apply { environment()["HOME"] = dir.absolutePath; environment()["AURA_RETRY_SCALE"] = "0.01" }.start()
            val out = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(100, TimeUnit.SECONDS)); assertEquals(err.readText(), 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            assertEquals("the same cases", "[]", o["bad"].toString())
            fun l(t: String, k: String) = o[t]!!.jsonObject[k]!!.jsonArray.map { it.jsonPrimitive.content }
            fun n(t: String, k: String) = o[t]!!.jsonObject[k]!!.jsonPrimitive.int
            for (k in o.keys - "bad") assertTrue("$k ended", o[k]!!.jsonObject["done"]!!.jsonPrimitive.boolean)
            // it said it would, was sent on, and did it; a model that only talks is replaced by the next one, and the last one ends with a reason
            assertEquals(1, n("says", "tools")); assertEquals("Download ho gaya. Done.", l("says", "texts").last())
            assertEquals(6, n("slow", "tools")); assertEquals("Sab ho gaya.", l("slow", "texts").last())
            assertEquals("All fine, done.", l("talker", "texts").last()); assertEquals("shown once", 2, l("talker", "texts").size)
            for (k in listOf("alone", "mute")) assertEquals(k, listOf(Persist.STALL_STOP), l(k, "errors"))
            assertEquals(listOf("Done, here is the result."), l("empty", "texts"))
            // background jobs: waited for, or their result is brought to the agent; a server just keeps running
            assertEquals("The build is done.", l("job", "texts").last()); assertEquals("Done, and the job said LATE-LINE.", l("early", "texts").last())
            assertEquals(listOf("Your site is up. Done."), l("server", "texts"))
            // the task list is finished; a question to the user is left alone
            assertEquals("Both are done.", l("todo", "texts").last()); assertEquals(2, n("asks", "calls"))
            // the network was away, and the conversation outgrew the model
            assertEquals(listOf("Back again, done."), l("offline", "texts")); assertEquals(listOf("It fits now, done."), l("long", "texts"))
            assertTrue(n("loop", "tools") == 10 && "repeated the same step" in l("loop", "errors").single())
            for (k in listOf("says", "slow", "talker", "empty", "job", "early", "server", "todo", "asks", "offline", "long")) assertEquals(k, emptyList<String>(), l(k, "errors"))
        } finally { dir.deleteRecursively() }
    }
}
