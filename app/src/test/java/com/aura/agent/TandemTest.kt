package com.aura.agent

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import com.aura.agent.net.McpFeatured
import com.aura.agent.net.McpPay
import com.aura.agent.net.McpRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Work handed over to Tandem: how it starts, how it reports, and what the user decides. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TandemTest {
    private val started = java.util.Collections.synchronizedList(ArrayList<String>())
    private fun fresh(app: App): App {
        app.extras.tandem.value.forEach { app.extras.removeTandem(it.id) }
        app.extras.scheduled.value.forEach { app.extras.removeScheduled(it.id) }
        app.extras.setTandemOn(true); started.clear()
        Tandem.runs = { _, id -> started += id }
        return app
    }
    @After fun off() { Tandem.runs = null }
    private fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!ok()) { if (System.currentTimeMillis() > end) fail(what); Thread.sleep(20) } }
    private fun args(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun the_ai_hands_work_over_and_the_other_chat_reports_back() {
        val m = Mock().start(); val app = fresh(Env.setup(m))
        m.script += m.tool("hand_off", """{"title":"Compare three laptops","brief":"Find three laptops under 60000 rupees for video editing. Bring back one pick."}""")
        m.script += m.text("I have handed it over.")
        val r = Env.run(app, "which laptop should I buy, look into it", repo = "o/r")
        assertTrue(r.tools.single().content, !r.tools.single().isError && "Handed over as" in r.tools.single().content)
        val t = app.extras.tandem.value.single()
        assertEquals("Compare three laptops" to Tandem.WORKING, t.title to t.status); assertEquals(r.chatId, t.fromChat)
        until("it starts") { started == listOf(t.chatId) }
        val first = runBlocking { app.db.dao().messagesOnce(t.chatId) }.single()
        assertTrue("the user's own words go along", "> which laptop should I buy" in first.content && "one pick" in first.content)
        assertEquals("o/r", runBlocking { app.db.dao().chat(t.chatId) }!!.repo)
        // each chat has only the tool it needs, and the main chat knows how the work stands
        assertEquals(listOf("hand_off"), Tandem.defs(app, r.chatId).map { it.name }); assertEquals(listOf("report_back"), Tandem.defs(app, t.chatId).map { it.name })
        assertTrue("[${t.id}] Compare three laptops: working" in Tandem.prompt(app, r.chatId)); assertTrue("not watching this chat" in Tandem.prompt(app, t.chatId))

        // the run of the handed-over chat asks the user something
        m.script += m.tool("report_back", """{"state":"needs_you","summary":"Two good ones.","question":"Is 2 kg too heavy?","options":["Yes","No"]}""")
        m.script += m.text("Waiting for your answer.")
        fun go() { app.runner.start(t.chatId); until("run ends") { app.runner.active.value.isEmpty() }; Thread.sleep(200) }
        go()
        var now = app.extras.tandem.value.single()
        assertEquals(Tandem.NEEDS, now.status); assertEquals("Is 2 kg too heavy?", now.question); assertEquals(listOf("Yes", "No"), now.options)
        // the answer from the card goes into its chat and the work goes on
        started.clear(); runBlocking { Tandem.tell(app, now, "No") }
        until("goes on") { started == listOf(t.chatId) }
        assertEquals(Tandem.WORKING, app.extras.tandem.value.single().status)
        // no report this time: the last answer is the result
        m.script += m.text("Take the **Acer Swift**. It is the lightest.")
        go()
        now = app.extras.tandem.value.single()
        assertEquals(Tandem.READY to "Take the Acer Swift. It is the lightest.", now.status to now.note); assertEquals("", now.question)
    }

    @Test fun how_a_run_ended_says_how_the_work_stands() {
        val app = fresh(ApplicationProvider.getApplicationContext())
        runBlocking {
            suspend fun item(answer: String): TandemItem { val t = Tandem.create(app, "Job " + Ids.id().take(5), "do it"); if (answer.isNotBlank()) app.db.dao().upsertMessage(MessageEntity(Ids.id(), t.chatId, "assistant", answer, Ids.now() + 5)); return t }
            fun of(t: TandemItem) = app.extras.tandem.value.first { it.id == t.id }
            val asks = item("I found two dates. Which one do you want?"); Tandem.ended(app, asks.chatId)
            assertEquals(Tandem.NEEDS to "Which one do you want?", of(asks).status to of(asks).question)
            val broke = item(""); Tandem.ended(app, broke.chatId, "The key was refused")
            assertEquals(Tandem.NEEDS, of(broke).status); assertTrue("The key was refused" in of(broke).note); assertEquals(listOf("Try again"), of(broke).options)
            val halted = item(""); Tandem.ended(app, halted.chatId, stopped = true); assertEquals(listOf("Go on"), of(halted).options)
            // it asked to be woken up later: still working
            val sleeps = item("I look again in ten minutes."); app.extras.addScheduled(ScheduledCheck("s1", sleeps.chatId, System.currentTimeMillis() + 600_000, "look"))
            Tandem.ended(app, sleeps.chatId); assertEquals(Tandem.WORKING, of(sleeps).status)
            // what the user marked done stays done
            app.extras.editTandem(asks.id) { it.copy(status = Tandem.DONE) }; Tandem.ended(app, asks.chatId); assertEquals(Tandem.DONE, of(asks).status)
        }
    }

    @Test fun only_three_work_at_once_nothing_is_doubled_and_wrong_calls_are_refused() {
        val app = fresh(ApplicationProvider.getApplicationContext())
        runBlocking {
            val chat = Ids.id(); app.db.dao().upsertChat(ChatEntity(chat, "Main", Ids.now(), Ids.now())); app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "five jobs", Ids.now()))
            for (i in 1..5) assertTrue(Tandem.run(app, chat, "hand_off", args("""{"title":"Job $i","brief":"do job number $i"}"""), "k$i").startsWith("Handed over"))
            assertEquals(3, app.extras.tandem.value.count { it.status == Tandem.WORKING }); assertEquals(2, app.extras.tandem.value.count { it.status == Tandem.WAITING })
            // the same event read twice, and the same title again
            assertEquals("Already handed over.", Tandem.run(app, chat, "hand_off", args("""{"title":"Job 1","brief":"do job number 1"}"""), "k1"))
            assertTrue(Tandem.run(app, chat, "hand_off", args("""{"title":"job 2","brief":"also check prices"}""")).startsWith("Passed on"))
            assertEquals(5, app.extras.tandem.value.size)
            // one ends, the oldest waiting one starts
            val one = app.extras.tandem.value.first { it.title == "Job 1" }
            Tandem.run(app, one.chatId, "report_back", args("""{"state":"ready","summary":"All good"}""")); Tandem.ended(app, one.chatId)
            assertEquals(Tandem.WORKING, app.extras.tandem.value.first { it.title == "Job 4" }.status); assertEquals(Tandem.WAITING, app.extras.tandem.value.first { it.title == "Job 5" }.status)
            until("four chats ran") { one.chatId in started && app.extras.tandem.value.first { it.title == "Job 4" }.chatId in started }
            // each tool only where it belongs
            assertTrue(Tandem.run(app, one.chatId, "hand_off", args("""{"title":"x","brief":"more work"}""")).startsWith("ERROR"))
            assertTrue(Tandem.run(app, chat, "report_back", args("""{"state":"ready","summary":"x"}""")).startsWith("ERROR"))
            assertTrue(Tandem.run(app, one.chatId, "report_back", args("""{"state":"needs_you","summary":"x"}""")).startsWith("ERROR: question"))
            app.extras.setTandemOn(false); assertTrue(Tandem.run(app, chat, "hand_off", args("""{"title":"x","brief":"more work"}""")).startsWith("ERROR")); assertEquals("", Tandem.prompt(app, chat))
            // what needs a yes: the card gets the exact lines; half a line, too many or one too long to read are refused
            Tandem.began(app, one.chatId)
            assertTrue(Tandem.run(app, one.chatId, "report_back", args("""{"state":"needs_you","summary":"x","changes":[{"what":"Price"}]}""")).startsWith("ERROR: every change"))
            assertTrue(Tandem.run(app, one.chatId, "report_back", args("""{"state":"needs_you","summary":"x","changes":[{"what":"Text","after":"${"a".repeat(701)}"}]}""")).startsWith("ERROR: a text"))
            assertTrue(Tandem.run(app, one.chatId, "report_back", args("""{"state":"needs_you","summary":"x","changes":[${List(9) { """{"what":"a","after":"b"}""" }.joinToString(",")}]}""")).startsWith("ERROR: at most"))
            assertFalse(Tandem.run(app, one.chatId, "report_back", args("""{"state":"needs_you","summary":"x","options":["Yes"],"changes":[{"what":"Price of tea","before":"40","after":"45"},{"what":"Old offer","before":"10% off"}]}""")).startsWith("ERROR"))
            val asks = app.extras.tandem.value.first { it.id == one.id }
            assertEquals(Triple(Tandem.NEEDS, "May I do this?", 2), Triple(asks.status, asks.question, asks.changes.size)); assertTrue(asks.options.isEmpty())
            assertEquals("Approved. Do exactly this and nothing more:\n- Price of tea: 40 -> 45\n- Old offer: remove: 10% off", Tandem.verdict(asks.changes, true))
            Tandem.began(app, one.chatId); assertTrue(app.extras.tandem.value.first { it.id == one.id }.changes.isEmpty())
            Tandem.run(app, one.chatId, "report_back", args("""{"state":"ready","summary":"All good"}"""))
            assertTrue("work already handed over still reports", Tandem.toolFor(app, one.chatId) == "report_back")
        }
        assertEquals("Find the cheapest flight from Delhi to Goa in the...", Tandem.titleOf("Find the cheapest flight from Delhi to Goa in the first week of March\nand tell me"))
    }

    @Test fun other_chats_hand_over_only_when_allowed_and_there_is_one_chat_and_one_per_project() {
        val app = fresh(ApplicationProvider.getApplicationContext()); val dao = app.db.dao()
        app.extras.projects.value.forEach { app.extras.removeProject(it.id) }
        runBlocking {
            assertFalse("off for a new user", com.aura.agent.data.Extras(object : android.content.ContextWrapper(app) {
                override fun getSharedPreferences(n: String?, m: Int) = super.getSharedPreferences("empty-$n", m)
                override fun getApplicationContext() = this
            }).tandemOn.value)
            app.extras.setTandemOn(false)
            val chat = Ids.id(); assertEquals("", Tandem.toolFor(app, chat)); assertEquals("", Tandem.prompt(app, chat));
            app.extras.setTandemOn(true); assertEquals("hand_off", Tandem.toolFor(app, chat))
            val main = Tandem.home(app); assertEquals(main, Tandem.home(app)); assertEquals("Tandem", dao.chat(main)!!.title)
            val p = app.extras.addProject("Tea shop", "Keep it short")!!; val home = Tandem.home(app, p.id)
            assertNotEquals(main, home); assertEquals(p.id, app.extras.projectOf(home)!!.id); assertEquals("Tea shop", dao.chat(home)!!.title)
            // both always hand work over, also when the other chats may not; what is handed over stays in its place
            app.extras.setTandemOn(false); assertEquals("", Tandem.toolFor(app, chat))
            for (h in listOf(main, home)) assertEquals("hand_off", Tandem.toolFor(app, h))
            Tandem.run(app, main, "hand_off", args("""{"title":"Find a bag","brief":"A school bag"}""")); Tandem.run(app, home, "hand_off", args("""{"title":"New menu","brief":"Write the menu"}"""))
            assertTrue("Find a bag" in Tandem.prompt(app, main) && "New menu" !in Tandem.prompt(app, main)); assertTrue("New menu" in Tandem.prompt(app, home) && "Find a bag" !in Tandem.prompt(app, home))
            assertEquals(p.id, app.extras.projectOf(app.extras.tandem.value.first { it.title == "New menu" }.chatId)!!.id)
            until("both started") { app.extras.tandem.value.all { it.chatId in started } }
            app.extras.updateProject(p.id, "Tea house", ""); Tandem.home(app, p.id); assertEquals("Tea house", dao.chat(home)!!.title)
            // a removed project leaves an ordinary chat, and the work stays
            app.extras.removeProject(p.id); assertFalse(Tandem.isHome(app, home))
            assertEquals(2, app.extras.tandem.value.size)
        }
    }

    @Test fun the_daily_brief_keeps_its_time_and_sets_the_next_day_itself() {
        val app = fresh(ApplicationProvider.getApplicationContext())
        runBlocking {
            Tandem.setBrief(app, 7 * 60 + 45)
            val c = Tandem.briefAt(app)!!
            assertTrue(c.atMillis > System.currentTimeMillis()); assertEquals(465, Tandem.minutesOf(c.atMillis))
            Tandem.create(app, "Open job", "do it"); until("the job starts") { started.size == 1 }; started.clear()   // it starts beside this test
            assertEquals(1, Scheduler.fireDue(app, c.atMillis + 60_000))
            until("brief runs") { started == listOf(Tandem.BRIEF) }
            val msg = app.db.dao().messagesOnce(Tandem.BRIEF).last()
            assertTrue(msg.content, msg.content.startsWith("[Daily brief]") && "Open job: working" in msg.content)
            val next = Tandem.briefAt(app)!!
            assertEquals(465, Tandem.minutesOf(next.atMillis)); assertTrue(next.atMillis - c.atMillis in 22 * 3600_000L..26 * 3600_000L)
            assertEquals("the brief only looks", "", Tandem.toolFor(app, Tandem.BRIEF))
            Tandem.setBrief(app, null); assertNull(Tandem.briefAt(app))
        }
    }

    @Test fun a_sandbox_task_hands_over_and_reports_through_its_events() {
        val app = fresh(ApplicationProvider.getApplicationContext())
        val starts = java.util.Collections.synchronizedList(ArrayList<String>()); var events = ""
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                fun json(b: String, c: Int = 200) = MockResponse().setResponseCode(c).setHeader("Content-Type", "application/json").setBody(b)
                return when {
                    p == "/health" -> json("{\"ok\":true,\"v\":\"38\"}")
                    p == "/agent/start" -> { starts += r.body.readUtf8(); json("{\"task\":\"t${starts.size}\"}") }
                    p.startsWith("/agent/events") -> json(events)
                    p.startsWith("/v1/chat/completions") -> json("{}", 500)
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", s.url("/v1").toString(), "sk-1", models = listOf("m"), defaultModel = "m")); app.store.select("p", "m")
            app.extras.setSandboxUrl(s.url("/").toString().trimEnd('/')); app.extras.setWindowMode(true); app.window.online = { true }; app.window.schedule = {}
            val dao = app.db.dao(); val id = Ids.id()
            fun ev(name: String, tandem: String) = """{"events":[{"i":0,"t":"tool","id":"c1","name":"$name","args":"{\"title\":\"Plan a trip\"}"},{"i":1,"t":"result","id":"c1","d":"ok","err":false,"tandem":$tandem},{"i":2,"t":"text","d":"Done."}],"next":3,"done":true,"live":""}"""
            events = ev("hand_off", """{"title":"Plan a trip","brief":"Three days in Jaipur, cheap"}""")
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now())); dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "plan my trip", Ids.now()))
                app.window.submit(id); app.window.poll(id)
            }
            val body = Json.parseToJsonElement(starts[0]).jsonObject
            assertEquals("hand_off", body["tandem"]!!.jsonPrimitive.content); assertTrue("TANDEM:" in body["system"]!!.jsonPrimitive.content && ", hand_off" in body["system"]!!.jsonPrimitive.content)
            val t = app.extras.tandem.value.single(); assertEquals("Plan a trip" to id, t.title to t.fromChat)
            until("starts") { t.chatId in started }
            events = ev("report_back", """{"state":"ready","summary":"Go by train, stay two nights.","question":"","options":[]}""")
            runBlocking { app.window.submit(t.chatId); app.window.poll(t.chatId) }
            assertEquals("report_back", Json.parseToJsonElement(starts[1]).jsonObject["tandem"]!!.jsonPrimitive.content)
            assertEquals(Tandem.READY to "Go by train, stay two nights.", app.extras.tandem.value.single().let { it.status to it.note })
        } finally { app.extras.setSandboxUrl(""); s.shutdown() }
    }

    @Test fun the_sandbox_server_offers_the_one_tool_a_chat_has_and_checks_it() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("wtandem").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val p = ProcessBuilder("python3", File(javaClass.classLoader!!.getResource("window_tandem_check.py")!!.toURI()).absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun run(k: String) = o[k]!!.jsonObject
            fun tools(k: String) = run(k)["tools"]!!.jsonArray.map { it.jsonPrimitive.content }
            fun res(k: String) = run(k)["results"]!!.jsonArray.map { it.jsonObject }
            assertTrue("hand_off" in tools("hand") && "report_back" !in tools("hand"))
            assertTrue("report_back" in tools("report") && "hand_off" !in tools("report"))
            assertTrue("hand_off" !in tools("none") && "report_back" !in tools("none"))
            assertEquals(listOf(true, false), res("hand").map { it["err"]!!.jsonPrimitive.boolean })
            assertEquals("Find a flight", res("hand")[1]["tandem"]!!.jsonObject["title"]!!.jsonPrimitive.content); assertEquals(JsonNull, res("hand")[0]["tandem"])
            assertEquals(listOf(true, false), res("report").map { it["err"]!!.jsonPrimitive.boolean })
            assertEquals("45", res("change")[1]["tandem"]!!.jsonObject["changes"]!!.jsonArray.single().jsonObject["after"]!!.jsonPrimitive.content)
            assertEquals(listOf(true, false), res("change").map { it["err"]!!.jsonPrimitive.boolean })
            assertEquals("Morning or evening?", res("report")[1]["tandem"]!!.jsonObject["question"]!!.jsonPrimitive.content)
        } finally { dir.deleteRecursively() }
    }

    @Test fun payment_services_are_nowhere_in_mcp() {
        assertTrue(McpFeatured.all.none { McpPay.blocked(it.title, it.url, it.description) }); assertTrue(McpFeatured.matching("stripe", "All").isEmpty())
        for ((n, u) in listOf("Stripe" to "https://mcp.stripe.com", "x" to "https://mcp.paypal.com/mcp", "com.razorpay/mcp" to "https://mcp.razorpay.com/mcp", "shop payments" to "https://a.example/mcp")) assertTrue(n, McpPay.blocked(n, u))
        for ((n, u) in listOf("DeepWiki" to "https://mcp.deepwiki.com/mcp", "GitHub" to "https://api.githubcopilot.com/mcp/", "Squarespace docs" to "https://docs.example/mcp", "Hugging Face" to "https://huggingface.co/mcp", "Otherwise" to "https://otherwise.example/mcp")) assertFalse(n, McpPay.blocked(n, u))
        fun srv(n: String, d: String) = """{"server":{"name":"$n","description":"$d","version":"1","remotes":[{"type":"streamable-http","url":"https://${n.substringAfter('/')}.example/mcp"}]}}"""
        val hits = McpRegistry.parse("""{"servers":[${srv("a/notes", "Keeps notes")},${srv("a/shop", "Accept payments online")},${srv("a/stripe", "x")}]}""")
        assertEquals(listOf("a/notes"), hits.map { it.name })
        // a server added by hand, or saved by an older version, is not connected either
        val app = ApplicationProvider.getApplicationContext<App>()
        val r = runBlocking { app.mcp.connect(com.aura.agent.net.McpServer("pay1", "Stripe", "https://mcp.stripe.com")) }
        assertEquals(McpPay.MSG, r.exceptionOrNull()!!.message)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")   // a phone: the list lies under the drawing
class TandemUiTest : UiBase() {
    private fun tap(tag: String, i: Int = 0) { rule.onAllNodesWithTag(tag)[i].performSemanticsAction(SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun until(ok: () -> Boolean) { val end = System.currentTimeMillis() + 8000; while (!ok()) { rule.waitForIdle(); if (System.currentTimeMillis() >= end) fail("in time: " + vm().extras.tandem.value + " chat " + vm().currentId.value + " nodes " + rule.onAllNodesWithTag("tandem-hand").fetchSemanticsNodes().size); Thread.sleep(20) }; rule.waitForIdle() }

    @Test fun work_is_handed_over_answered_and_closed_on_the_tandem_screen() {
        val vm = vm(); val ex = vm.extras; val started = java.util.Collections.synchronizedList(ArrayList<String>())
        Tandem.runs = { _, id -> started += id }
        ex.tandem.value.forEach { ex.removeTandem(it.id) }
        try {
            rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
            rule.runOnUiThread { vm.go(Route.Tandem) }; rule.waitForIdle()
            assertTrue(text("Nothing handed over yet"))
            rule.onNodeWithTag("tandem-text").performTextInput("Find a good school bag"); tap("tandem-hand")
            until { ex.tandem.value.size == 1 && ex.tandem.value.single().chatId in started }; started.retainAll { it == ex.tandem.value.single().chatId }   // another test's late start does not count
            val t = ex.tandem.value.single(); assertTrue(text("Find a good school bag"))
            ex.editTandem(t.id) { it.copy(status = Tandem.NEEDS, question = "Which colour?", options = listOf("Blue", "Black")) }
            assertTrue(text("Which colour?")); tap("tandem-option", 1)
            until { started.size == 2 }
            assertEquals("Black", runBlocking { vm.appRef.db.dao().messagesOnce(t.chatId) }.last().content); assertEquals(Tandem.WORKING, ex.tandem.value.single().status)
            // a change is shown whole, before and after, and nothing goes on without a tap
            val ch = listOf(com.aura.agent.data.TandemChange("Price on the page", "40", "45"))
            for ((n, tag) in listOf("tandem-approve", "tandem-reject").withIndex()) {
                ex.editTandem(t.id) { it.copy(status = Tandem.NEEDS, question = "May I do this?", options = emptyList(), changes = ch) }
                assertTrue(text("Price on the page") && text("40") && text("45")); assertEquals(2 + n, started.size); tap(tag)
                until { started.size == 3 + n }
                assertEquals(Tandem.verdict(ch, n == 0), runBlocking { vm.appRef.db.dao().messagesOnce(t.chatId) }.last().content); assertTrue(ex.tandem.value.single().changes.isEmpty())
            }
            ex.editTandem(t.id) { it.copy(status = Tandem.READY, note = "The black one with two pockets.") }
            assertTrue(text("The black one with two pockets.")); tap("tandem-done"); assertEquals(Tandem.DONE, ex.tandem.value.single().status)
            tap("tandem-menu"); tap("tandem-remove"); tap("tandem-remove-confirm"); until { ex.tandem.value.isEmpty() }
            assertNotNull("its chat stays", runBlocking { vm.appRef.db.dao().chat(t.chatId) })
            // in the chat it came from the card shows the state as it is now, and opens the work
            val main = Ids.id(); val other = Ids.id()
            ex.addTandem(TandemItem("abc123", "Plan a trip", other, main, Tandem.NEEDS, question = "Train or bus?"))
            runBlocking {
                vm.appRef.db.dao().upsertChat(ChatEntity(main, "Main", Ids.now(), Ids.now())); vm.appRef.db.dao().upsertChat(ChatEntity(other, "Plan a trip", Ids.now(), Ids.now()))
                vm.appRef.db.dao().upsertMessage(MessageEntity(Ids.id(), main, "tool", "Handed over as \"Plan a trip\" [abc123].", Ids.now(), toolCallId = "c", toolName = "hand_off", toolArgs = "{\"title\":\"Plan a trip\"}"))
            }
            rule.runOnUiThread { vm.openChat(main) }; rule.waitForIdle()
            assertTrue(text("Train or bus?")); tap("tandem-chat-card"); assertEquals(other, vm.currentId.value)
        } finally { Tandem.runs = null; ex.tandem.value.forEach { ex.removeTandem(it.id) } }
    }
}

// the project dialog never settles in a test window of phone size (it does so without Tandem too), so this one has the small default
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TandemHomeUiTest : UiBase() {
    private fun tap(tag: String, i: Int = 0) { rule.onAllNodesWithTag(tag)[i].performSemanticsAction(SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun until(ok: () -> Boolean) { val end = System.currentTimeMillis() + 8000; while (!ok()) { rule.waitForIdle(); if (System.currentTimeMillis() >= end) fail("in time: " + vm().extras.tandem.value + " chat " + vm().currentId.value + " nodes " + rule.onAllNodesWithTag("tandem-hand").fetchSemanticsNodes().size); Thread.sleep(20) }; rule.waitForIdle() }

    @Test fun it_has_one_chat_for_everything_and_one_per_project() {
        val vm = vm(); val ex = vm.extras; ex.projects.value.forEach { ex.removeProject(it.id) }
        Tandem.runs = { _, _ -> }; ex.tandem.value.forEach { ex.removeTandem(it.id) }
        try {
            rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
            rule.runOnUiThread { vm.openTandem() }; until { vm.currentId.value == Tandem.homeId() }
            assertTrue(text("What can I take off your hands?"))
            tap("tandem-new-project"); rule.onNodeWithTag("project-name").performTextInput("Tea shop"); tap("project-art-shop"); tap("project-save")
            until { ex.projects.value.size == 1 }; val p = ex.projects.value.single(); assertEquals("shop", p.art)
            until { vm.currentId.value == Tandem.homeId(p.id) }; until { text("Everything for this project happens here.") }
            // its work is answered right in this chat
            val work = Ids.id()
            runBlocking {
                val dao = vm.appRef.db.dao(); dao.upsertChat(ChatEntity(work, "Prices", Ids.now(), Ids.now()))
                ex.addTandem(TandemItem("abc123", "New prices", work, Tandem.homeId(p.id), Tandem.NEEDS, question = "May I do this?", changes = listOf(com.aura.agent.data.TandemChange("Chai", "40", "45"))))
                dao.upsertMessage(MessageEntity(Ids.id(), Tandem.homeId(p.id), "tool", "Handed over as \"New prices\" [abc123].", Ids.now(), toolCallId = "c", toolName = "hand_off", toolArgs = "{\"title\":\"New prices\"}"))
            }
            until { rule.waitForIdle(); rule.onAllNodesWithTag("tandem-approve").fetchSemanticsNodes().isNotEmpty() }
            tap("tandem-approve"); until { ex.tandem.value.single().status == Tandem.WORKING }
            assertEquals(Tandem.homeId(p.id), vm.currentId.value)
            tap("tandem-place-home"); until { vm.currentId.value == Tandem.homeId() }
        } finally { Tandem.runs = null; ex.tandem.value.forEach { ex.removeTandem(it.id) }; ex.projects.value.forEach { ex.removeProject(it.id) } }
    }
}

// a class of its own: a second test in one class would get the view model's app of the first one
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TandemPageUiTest : UiBase() {
    private fun tap(tag: String, i: Int = 0) { rule.onAllNodesWithTag(tag)[i].performSemanticsAction(SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun until(ok: () -> Boolean) { val end = System.currentTimeMillis() + 8000; while (!ok()) { rule.waitForIdle(); if (System.currentTimeMillis() >= end) fail("in time: " + vm().extras.tandem.value + " chat " + vm().currentId.value + " nodes " + rule.onAllNodesWithTag("tandem-hand").fetchSemanticsNodes().size); Thread.sleep(20) }; rule.waitForIdle() }

    @Test fun tandem_opens_as_a_page_of_its_own_from_the_menu_in_its_own_look() {
        val vm = vm(); val ex = vm.extras; ex.tandem.value.forEach { ex.removeTandem(it.id) }; vm.appRef.store.setBgMode("beautiful")
        fun paper() = rule.onAllNodesWithTag("sketch-paper").fetchSemanticsNodes().isNotEmpty()
        try {
            rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle(); assertFalse(paper())
            tap("open-menu"); assertEquals(0, rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
            assertTrue(rule.onNodeWithTag("drawer-tandem").fetchSemanticsNode().positionInRoot.y < rule.onNodeWithTag("drawer-canvas").fetchSemanticsNode().positionInRoot.y)
            tap("drawer-tandem"); until { vm.route.value == Route.Tandem && paper() }
            // an idea starts the sentence, and the chats of Tandem keep its look
            rule.onNodeWithTag("tandem-list").performScrollToNode(hasTestTag("tandem-idea")); tap("tandem-idea")
            until { rule.onAllNodesWithText("Compare the best options for me: ").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("tandem-list").performScrollToNode(hasTestTag("tandem-open-home")); tap("tandem-open-home"); until { vm.currentId.value == Tandem.homeId() }; assertTrue(paper())
            // away from it the app looks as the user chose
            rule.runOnUiThread { vm.openChat(null) }; until { !paper() }; assertEquals("beautiful", vm.appRef.store.bgMode.value)
            // and the look can be had everywhere, like the other two
            rule.runOnUiThread { vm.go(Route.Settings) }; rule.waitForIdle(); rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("bg-drawn"))
            tap("bg-drawn"); until { paper() }; rule.onNodeWithTag("bg-beautiful").assertIsNotSelected()
            for (r in listOf(Route.Canvas, Route.Panels, Route.Memory, Route.Chat)) { rule.runOnUiThread { vm.go(r) }; rule.waitForIdle(); assertTrue(paper()) }
        } finally { vm.appRef.store.setBgMode("default") }
    }

    @Test fun every_drawn_icon_stands_for_an_icon_of_the_app() {
        val names = com.aura.agent.R.drawable::class.java.fields.map { it.name }.filter { it.startsWith("ink_") && !it.endsWith("_fill") }
        assertTrue(names.size >= 50)
        for (n in names) { val icon = com.aura.agent.R.drawable::class.java.getField(n.replaceFirst("ink_", "ic_")).getInt(null); assertNotNull(n, com.aura.agent.ui.drawnIcon(icon)) }
    }
}
