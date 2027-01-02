package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.Iris
import com.aura.agent.agent.IrisMap
import com.aura.agent.agent.IrisThing
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Iris: the boss only plans (the code refuses it every working tool), every step gets a fresh agent that sees only its task and the
 * notes it needs, simple steps run on the quick model and hard ones on the strong one, and the notes stay small and free of keys.
 * The same on the phone and on the sandbox (iris_check.py).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class IrisTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    private fun reset() {
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.extras.setActiveTeam(""); app.extras.setIris(IrisSetup()); app.store.setAuto(false); app.store.setSupabase("", "", false)
        Iris.live.value = emptyMap()
    }

    @Test fun simple_steps_get_a_quick_model_and_hard_ones_the_strong_one() {
        reset()
        fun p(id: String, models: List<String>, free: List<String> = emptyList(), prices: Map<String, List<Double>> = emptyMap()) =
            app.store.upsertProvider(Provider(id, id, "https://$id.example/v1", "k", models = models, defaultModel = models[0], free = free, prices = prices))
        p("pa", listOf("big-opus")); app.store.select("pa", "big-opus")
        val s = IrisSetup()
        assertEquals("one model does everything", "big-opus", Iris.quickLabel(app.store, s))
        p("pb", listOf("x-flash", "y-mini", "z-3b-mini"), prices = mapOf("x-flash" to listOf(1.0, 2.0), "y-mini" to listOf(0.1, 0.2)))
        assertEquals("the cheapest quick one, never a tiny one", "y-mini", Iris.quickLabel(app.store, s))
        p("pc", listOf("w-flash"), free = listOf("w-flash"))
        assertEquals("a free one before a paid one", "w-flash", Iris.quickLabel(app.store, s))
        p("pa", listOf("big-opus", "a-haiku"))
        assertEquals("first at the provider of the strong one", "a-haiku", Iris.quickLabel(app.store, s))
        assertEquals("big-opus", Iris.strongLabel(app.store, s))
        assertNull("the chat's model keeps its own backups", Iris.lead(app.store, s))
        val mine = IrisSetup("pb", "x-flash", "pc", "w-flash")
        assertEquals(listOf("x-flash", "w-flash"), listOf(Iris.strongLabel(app.store, mine), Iris.quickLabel(app.store, mine)))
        assertEquals("x-flash", Iris.lead(app.store, mine)!!.second)
        assertEquals("a model that is gone is no choice", "big-opus", Iris.strongLabel(app.store, IrisSetup("gone", "m")))
        app.extras.setIris(mine); assertEquals(mine, Extras(app).iris.value); app.extras.setIris(IrisSetup())
    }

    @Test fun the_checklist_is_checked_and_the_notes_stay_small() {
        fun steps(s: String) = Json.parseToJsonElement(s)
        val m = IrisMap(goal = "a shop")
        assertEquals(emptyList<String>(), Iris.add(m, steps("""[{"id":"look","title":"Look","role":"Scout","task":"find it"},{"id":"code","title":"Code","role":"developer","task":"write it","needs":["look"]}]""")))
        assertEquals(listOf("1", "2"), m.steps.map { it.id }); assertEquals(listOf("scout", "coder"), m.steps.map { it.role }); assertEquals(listOf("1"), m.steps[1].needs)
        m.steps[0].apply { status = "done"; result = "it is in a.kt"; notes = listOf("line 7"); files = listOf("a.kt") }
        // mistakes change nothing
        val bad = Iris.add(m, steps("""[{"title":"x","role":"pilot","task":""},{"title":"y","role":"coder","task":"t","needs":["nowhere"]}]"""))
        assertEquals(3, bad.size); assertEquals(2, m.steps.size)
        assertTrue(Iris.add(m, steps("[]")).isNotEmpty() && Iris.add(m, JsonPrimitive("x")).isNotEmpty())
        // a new list replaces what was not done and may use the earlier notes by number
        assertEquals(emptyList<String>(), Iris.add(m, steps("""[{"title":"Fix","role":"debugger","task":"fix it","needs":["1"]},{"title":"Judge","role":"reviewer","task":"judge it"}]""")))
        assertEquals(listOf("1", "3", "4"), m.steps.map { it.id })
        val brief = Iris.brief(m, m.steps[1])
        assertTrue(brief, "a shop" in brief && "it is in a.kt" in brief && "line 7" in brief && "fix it" in brief && "judge" !in brief)
        // many rounds: the map and what the boss reads stay short
        repeat(40) { Iris.add(m, steps("""[{"title":"S","role":"scout","task":"${"long ".repeat(500)}"}]""")); m.steps.last().apply { status = "done"; result = "r".repeat(700); notes = List(6) { "n$it".padEnd(200, 'x') } } }
        assertEquals(Iris.KEEP, m.steps.size)
        assertTrue("an agent's notes are capped", Iris.brief(m, m.steps.last().copy(needs = m.steps.take(8).map { it.id })).length < Iris.CONTEXT_MAX + Iris.MAP_MAX + 3500)
        assertEquals(m, Iris.decode(Iris.encode(m)))
        // reports: the JSON wherever it stands, plain words, and nothing
        val r = Iris.report("<think>hm</think>Ready. {\"status\":\"done\",\"result\":\"ok\",\"notes\":[\"a\",\"a\",\"b\"],\"files\":\"x.kt\"}")
        assertTrue(r.ok); assertEquals(listOf("a", "b"), r.notes); assertEquals(listOf("x.kt"), r.files)
        assertTrue(Iris.report("It works").ok); assertFalse(Iris.report("").ok); assertFalse(Iris.report("{\"status\":\"partial\",\"result\":\"half\"}").ok)
    }

    @Test fun findings_meet_on_the_map_and_the_boss_is_told_what_is_open() {
        val m = IrisMap(goal = "g")
        fun found(vararg t: IrisThing) = t.toList()
        Iris.learn(m, "1", found(IrisThing("login()", "function", "checks the password", listOf("is in -> src/Auth.kt", "calls -> TokenStore"))), emptyList())
        Iris.learn(m, "2", found(IrisThing("`login`", "", "line 40"), IrisThing("Session", "class", "is opened by login()")), listOf("Auth.kt"))
        assertEquals(listOf("login()", "src/Auth.kt", "TokenStore", "Session"), m.things.map { it.name })
        assertEquals("line 40; checks the password", m.things[0].about); assertEquals(listOf("1", "2"), m.things[0].steps)
        assertTrue("two agents, one link", m.links.any { it.from == "Session" && it.to == "login()" && it.how == "goes with" })
        val near = Iris.around(m, emptyList(), "change TokenStore", 3000)
        assertTrue(near, near.startsWith("- TokenStore") && "- login()" in near && "Session" !in near)
        repeat(300) { Iris.learn(m, "3", found(IrisThing("thing$it", "file", "x", listOf("uses -> other$it"))), emptyList()) }
        assertTrue(m.things.size <= Iris.THINGS && m.links.size <= Iris.LINKS && m.links.all { l -> m.things.any { it.name == l.from } && m.things.any { it.name == l.to } })
        val r = Iris.report("x {\"status\":\"done\",\"result\":\"a } b\",\"found\":[{\"name\":\"f()\",\"links\":[\"in -> a.kt\"]},{\"kind\":\"x\"}]} y")
        assertTrue(r.ok); assertEquals("a } b", r.result); assertEquals(listOf("f()"), r.found.map { it.name })
        // the loop: open while a step failed or nobody tried what was made
        val n = IrisMap(); assertNull(Iris.endNote(n))
        Iris.add(n, Json.parseToJsonElement("""[{"title":"Make","role":"coder","task":"t"}]""")); assertTrue("not done" in Iris.endNote(n)!!)
        n.steps[0].status = "failed"; assertTrue("failed" in Iris.endNote(n)!!)
        n.steps[0].status = "done"; assertTrue("Nobody has tried" in Iris.endNote(n)!!)
        Iris.add(n, Json.parseToJsonElement("""[{"title":"Try","role":"tester","task":"t"}]""")); n.steps[1].status = "done"; assertNull(Iris.endNote(n))
    }

    @Test fun on_the_phone_the_boss_only_plans_and_each_step_gets_a_fresh_agent() {
        reset()
        val boss = CopyOnWriteArrayList<JsonObject>(); val agents = CopyOnWriteArrayList<JsonObject>()
        val server = MockWebServer()
        fun sse(delta: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":$delta}]}\n\ndata: [DONE]\n\n")
        fun text(t: String) = sse("{\"content\":${org.json.JSONObject.quote(t)}}")
        fun tool(name: String, args: String) = sse("{\"tool_calls\":[{\"index\":0,\"id\":\"c${System.nanoTime()}\",\"function\":{\"name\":\"$name\",\"arguments\":${org.json.JSONObject.quote(args)}}}]}")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val b = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
                val ms = b["messages"]!!.jsonArray.map { it.jsonObject }
                val sys = ms.first()["content"].toString(); val n = ms.count { it["role"]!!.jsonPrimitive.content == "tool" }
                val brief = ms.first { it["role"]!!.jsonPrimitive.content == "user" }["content"].toString()
                if (b["tools"] == null) return text("Title")
                if ("of a small AI crew" in sys) {
                    agents += b
                    return when {
                        "find the notes" in brief -> if (n == 0) tool("find_skills", "{\"query\":\"notes\"}") else text("{\"status\":\"done\",\"result\":\"found\",\"notes\":[\"the colour is teal\",\"ghp_${"a1B2".repeat(9)}\"],\"files\":[]}")
                        else -> if (n == 0) tool("iris_run", "{}") else if (n == 1) tool("find_skills", "{\"query\":\"colour\"}") else text("{\"status\":\"done\",\"result\":\"painted\",\"notes\":[],\"files\":[\"a.txt\"]}")
                    }
                }
                boss += b
                return when (n) {
                    0 -> tool("run_command", "{\"command\":\"ls\"}")
                    1 -> tool("iris_run", """{"goal":"paint it","steps":[{"id":"a","title":"Find","role":"scout","task":"find the notes"},{"title":"Paint","role":"coder","task":"paint the wall","needs":["a"]}]}""")
                    else -> text("Painted in teal.")
                }
            }
        }
        server.start()
        try {
            val url = server.url("/v1").toString().trimEnd('/')
            app.store.upsertProvider(Provider("m", "M", url, "k", models = listOf("big-pro", "small-mini"), defaultModel = "big-pro"))
            app.store.select("m", "big-pro"); app.extras.setActiveTeam(Iris.ID)
            val chat = Ids.id()
            runBlocking {
                app.db.dao().upsertChat(ChatEntity(chat, "New chat", Ids.now(), Ids.now()))
                app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "paint it, PINEAPPLE", Ids.now()))
            }
            app.runner.start(chat)
            val end = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
            Thread.sleep(200)
            val msgs = runBlocking { app.db.dao().messagesOnce(chat) }
            assertTrue("sent back once: nobody tried it", msgs.count { it.role == "note" && "Nobody has tried" in it.content } == 1)
            assertEquals(msgs.joinToString("\n") { it.role + ": " + it.content.take(300) }, "Painted in teal.", msgs.last { it.role == "assistant" }.content)
            fun names(b: JsonObject) = b["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }.toSet()
            assertEquals(setOf(Iris.RUN, Iris.NOTES, "ask_user"), names(boss.first()))
            assertTrue("a tool of its own is refused", msgs.first { it.toolName == "run_command" && it.role == "tool" }.content.startsWith("ERROR: in Iris mode you only plan"))
            assertTrue(msgs.first { it.toolName == Iris.RUN && it.role == "tool" }.content.startsWith("2 of 2 steps done."))
            val scout = agents.filter { "find the notes" in it.toString() && "paint the wall" !in it.toString() }; val coder = agents.filter { "paint the wall" in it.toString() }
            assertEquals(setOf("small-mini"), scout.map { it["model"]!!.jsonPrimitive.content }.toSet()); assertEquals(setOf("big-pro"), coder.map { it["model"]!!.jsonPrimitive.content }.toSet())
            assertEquals("an empty memory: its instructions and its step", 2, coder.first()["messages"]!!.jsonArray.size)
            assertTrue("with the note it needs", "the colour is teal" in coder.first().toString())
            assertFalse("without the chat", agents.any { "PINEAPPLE" in it.toString() })
            assertFalse("an agent starts no agents", agents.any { Iris.RUN in names(it) || "ask_user" in names(it) })
            assertTrue("no tool named iris_run" in coder[1].toString())
            val saved = Iris.file(app, chat).readText()
            assertFalse("no key in the notes", "ghp_" in saved); assertTrue("teal" in saved)
            assertEquals(2, Iris.live.value[chat]!!.done); assertEquals("done", Iris.live.value[chat]!!.state)
            Iris.forget(app, chat); assertFalse(Iris.file(app, chat).exists())
        } finally { reset(); server.shutdown() }
    }

    @Test fun on_the_sandbox_the_same_rules_hold() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        reset(); app.extras.setActiveTeam(Iris.ID)
        val dir = Files.createTempDirectory("iris").toFile()
        try {
            val system = app.runner.windowPrompt()
            assertTrue("the boss's rules come last", system.trimEnd().endsWith("tell the user your plan in one short line."))
            assertFalse("it is not told of tools it does not have", "Your tools here are exactly" in system)
            File(dir, "iris.json").writeText(runBlocking { Iris.forWindow(app, "x", app.runner.irisPlace("", window = true), "") }.toString())
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("iris_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(200, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun run(k: String) = o[k]!!.jsonObject
            fun result(k: String) = run(k)["results"]!!.jsonArray.last().jsonPrimitive.content
            fun agents(k: String) = run(k)["agents"]!!.jsonArray.map { it.jsonObject }
            fun JsonObject.t(k: String) = this[k]!!.let { if (it is JsonPrimitive) it.content else it.toString() }
            for (k in listOf("build", "fail", "resume", "busy", "loop", "bad")) { assertTrue(k, run(k)["done"]!!.jsonPrimitive.boolean); assertEquals(k, "[]", run(k)["errors"].toString()) }
            // the boss has three tools, and the code refuses any other
            assertEquals("[\"ask_user\",\"iris_notes\",\"iris_run\"]", run("build")["boss"]!!.jsonArray[0].jsonObject["tools"].toString())
            assertTrue(run("build")["results"]!!.jsonArray[0].jsonPrimitive.content.startsWith("ERROR: in Iris mode you only plan, so bash did not run"))
            assertFalse(o["by_boss"]!!.jsonPrimitive.boolean); assertEquals("PORT = 8123\n", o.t("app"))
            assertTrue(result("build"), result("build").startsWith("3 of 3 steps done.")); assertEquals("Built and tested.", run("build")["texts"]!!.jsonArray.last().jsonPrimitive.content)
            // fresh memory, only the notes a step needs, the right model
            val a = agents("build"); val first = a.filter { it["roles"]!!.jsonArray.size == 1 }
            assertEquals("scout, coder, tester and the tester again on the strong model", listOf("quick-mini", "big-pro", "quick-mini", "big-pro"), first.map { it.t("model") })
            assertTrue("8123" in first[1].t("first") && "find the port" !in first[1].t("first"))
            assertTrue("the next one knows what was tried", "I do not understand the output" in first[3].t("first"))
            assertFalse(a.any { "PINEAPPLE" in it.toString() }); assertFalse(a.any { "iris_run" in it.t("tools") || "ask_user" in it.t("tools") })
            assertFalse("a scout cannot write", "write_file" in first[0].t("tools"))
            assertFalse("keys are blanked out", "sk-test-0123456789abcdef" in o.t("map")); assertTrue("[hidden]" in o.t("map"))
            val live = run("build")["live"]!!.jsonArray.map { it.jsonObject }
            assertTrue(live.size >= 6); Iris.update("c", live.last()); assertEquals(3, Iris.live.value["c"]!!.done)
            // words alone are not work; the run stops there, and goes on later from the same place
            assertTrue(result("fail"), result("fail").startsWith("0 of 2 steps done.") && "No tool was used" in result("fail") && "step 1 failed" in result("fail"))
            assertFalse(agents("fail").any { "after the lazy" in it.t("first") })
            assertTrue(result("resume"), result("resume").startsWith("2 of 2 steps done."))
            // the quick model is down: the strong one does the step; a scout's command that changes something is refused
            assertTrue(result("busy"), "seen by big-pro" in result("busy")); assertFalse(o["by_scout"]!!.jsonPrimitive.boolean)
            // the loop: "done" before anybody tried it sends the boss back to plan a test
            assertEquals("Done and tried.", run("loop")["texts"]!!.jsonArray.last().jsonPrimitive.content)
            assertEquals(listOf("who checks", "who stores", "fix the store", "try the fix"), agents("loop").filter { it["roles"]!!.jsonArray.size == 1 }.map { a -> listOf("who checks", "who stores", "fix the store", "try the fix").last { it in a.t("first").substringAfter("Your step") } })
            // the map: what two agents found meets, and the next agent gets that part of it
            val map = o["loop_map"]!!.jsonObject
            assertEquals("Auth.kt is one thing, not two", listOf("login()", "src/Auth.kt", "TokenStore", "fix.txt").take(3), map["things"]!!.jsonArray.map { it.jsonObject.t("name") })
            assertTrue(map["links"].toString(), "{\"from\":\"TokenStore\",\"how\":\"goes with\",\"to\":\"login()\"}" in map["links"].toString())
            val fixer = agents("loop").first { "fix the store" in it.t("first") }.t("first")
            assertTrue(fixer, "- TokenStore (class): filled by login" in fixer && "goes with -> login()" in fixer && "checks the password {twice}; is in -> src/Auth.kt" in fixer)
            Iris.update("m", run("loop")["live"]!!.jsonArray.last().jsonObject); assertEquals(3, Iris.live.value["m"]!!.things); assertEquals(2, Iris.live.value["m"]!!.linked)
            assertTrue(result("bad"), result("bad").startsWith("ERROR: nothing was run.") && "nowhere" in result("bad")); assertTrue(agents("bad").isEmpty())
        } finally { reset(); dir.deleteRecursively() }
    }
}
