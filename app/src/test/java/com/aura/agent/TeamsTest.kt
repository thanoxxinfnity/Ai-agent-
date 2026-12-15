package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.Teams
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * AI teams: the Auto team takes the strongest models (spread over providers); a team of the user's is only a name and members on
 * their models, and in each chat the lead picks the members the work needs, gives each a role and says who may change things.
 * On the phone the members run on their own models and report back in one merged answer.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TeamsTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    private fun reset() {
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.extras.teams.value.forEach { app.extras.removeTeam(it.id) }
        app.extras.setActiveTeam("")
    }

    @Test fun the_auto_team_takes_the_strongest_models_from_different_providers() {
        reset()
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("gpt-4o-mini", "claude-opus-4"), defaultModel = "gpt-4o-mini"))
        app.store.upsertProvider(Provider("pb", "Beta", "https://b.example/v1", "k", models = listOf("llama-3-8b", "deepseek-r1"), defaultModel = "llama-3-8b"))
        app.store.select("pa", "gpt-4o-mini")
        val t = Teams.autoTeam(app.store)
        assertEquals(listOf("Builder", "Reviewer", "Researcher"), t.members.map { it.name })
        assertEquals("the builder gets the strongest model", "claude-opus-4", t.members[0].model)
        assertEquals("the reviewer gets the best of another provider", "pb" to "deepseek-r1", t.members[1].providerId to t.members[1].model)
        assertTrue("only the builder changes things", t.members[0].canChange && !t.members[1].canChange && !t.members[2].canChange)
        app.extras.setActiveTeam(Teams.AUTO)
        assertEquals("Auto team", Teams.active(app)?.name)
        assertEquals(listOf("team_assign"), Teams.defs(app).map { it.name })
        app.extras.setActiveTeam("")
        assertNull(Teams.active(app)); assertTrue(Teams.defs(app).isEmpty())
    }

    @Test fun the_lead_decides_who_works_and_uses_only_the_members_the_work_needs() {
        reset()
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("m-large"), defaultModel = "m-large"))
        val team = AiTeam("t1", "App builders", members = listOf(
            TeamMember("1", "Planner"),
            TeamMember("2", "m-large", providerId = "pa", model = "m-large", canChange = true),
        ))
        val lead = Teams.leadPrompt(team, app.store)
        assertTrue(lead, lead.contains("YOUR TEAM") && lead.contains("\"App builders\"") && lead.contains("team_assign"))
        assertTrue(lead, lead.contains("- Planner [model: the lead's model]") && lead.contains("- m-large [model: m-large]"))
        assertTrue("no fixed roles: the lead decides in this chat", lead.contains("The team has no fixed roles: in this chat you decide who works"))
        assertTrue("only as many members as the work needs", lead.contains("pick only the members the work really needs") && lead.contains("Members the work does not need stay idle"))
        assertTrue("it says who may change things", lead.contains("\"can_change\" true only for"))
        assertTrue("a new chat starts fresh", lead.contains("nothing about them is saved, and a new chat starts fresh"))
        assertFalse("never everyone by default", lead.contains("give every member a part"))
        val p = Teams.memberPrompt(team, team.members[1], app.store, "octo/app")
        assertTrue(p, p.startsWith("You are m-large, a member of the AI team \"App builders\"") && p.contains("The lead gives you your role with each task"))
        assertTrue("a member sees the whole roster", p.contains("- Planner [model: the lead's model]"))
        assertTrue(p.contains("Do only your part") && p.contains("octo/app"))
        assertFalse("whether it may change things comes with each task", p.contains("You may change files") || p.contains("You can read and research only"))
        assertTrue(Teams.memberPrompt(team, team.members[0], app.store, writes = true, given = "Coder").let { it.contains("given by the lead: Coder") && it.contains("You may change files") })
        assertTrue(Teams.memberPrompt(team, team.members[0], app.store, writes = false).contains("You can read and research only"))
        // the Auto team keeps its own roles
        val auto = Teams.leadPrompt(Teams.autoTeam(app.store), app.store)
        assertTrue(auto, auto.contains("- Builder (Developer): Writes and changes code") && auto.contains("can change files and run commands") && auto.contains("This is the Auto team"))
    }

    @Test fun teams_are_kept_tidy_and_a_removed_team_is_no_longer_used() {
        reset()
        val members = (1..14).map { TeamMember("m$it", " Member $it ", "role", "do this always") } + TeamMember("x", "   ", "nameless") + TeamMember("d", "member 1", "duplicate")
        app.extras.saveTeam(AiTeam("tt", "  ", "a goal", members, leadProviderId = "pa", leadModel = "m", leadNote = "lead like this"))
        val t = app.extras.teams.value.single()
        assertEquals("My team", t.name)
        assertEquals(12, Teams.MAX_MEMBERS)
        assertEquals(Teams.MAX_MEMBERS, t.members.size)
        assertEquals("Member 1", t.members[0].name)
        assertTrue("no blank or repeated names", t.members.none { it.name.isBlank() } && t.members.map { it.name.lowercase() }.distinct().size == t.members.size)
        // a team is its name, its lead and its members: no saved roles; the lead the user picked is kept
        assertTrue("no member keeps a role or instructions", t.members.all { it.role.isEmpty() && it.instructions.isEmpty() && it.canChange })
        assertTrue(t.goal.isEmpty() && t.leadNote.isEmpty() && t.leadAssigns)
        assertEquals("pa" to "m", t.leadProviderId to t.leadModel)
        app.extras.saveTeam(t.copy(name = "N".repeat(50)))
        assertEquals("a name is 35 characters at most", 35, app.extras.teams.value.single().name.length)
        app.extras.setActiveTeam("tt")
        assertEquals("tt", Teams.active(app)?.id)
        assertNull("a lead whose provider is gone leaves the chat on its own model", Teams.leadModel(app))
        app.extras.saveTeam(t.copy(members = emptyList()))
        assertNull("a team with nobody on it is no team", Teams.active(app))
        app.extras.removeTeam("tt")
        assertEquals("", app.extras.activeTeam.value)
    }

    @Test fun picked_models_become_members_named_after_the_model() {
        reset()
        val pa = Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("accounts/x/models/glm-4p6", "kimi-k2"))
        val pb = Provider("pb", "Beta", "https://b.example/v1", "k", models = listOf("glm-4p6"))
        val first = Teams.membersFrom(listOf(pa to "accounts/x/models/glm-4p6", pa to "kimi-k2", pb to "glm-4p6"), emptyList())
        assertEquals(listOf("glm-4p6", "kimi-k2", "glm-4p6 (2)"), first.map { it.name })
        assertEquals(listOf("pa", "pa", "pb"), first.map { it.providerId })
        assertTrue(first.all { it.role.isEmpty() && it.canChange })
        val again = Teams.membersFrom(listOf(pa to "kimi-k2", pa to "accounts/x/models/glm-4p6"), first)
        assertTrue("a model already on the team is not added twice", again.isEmpty())
        val full = (1..20).map { pa to "model-$it" }
        assertEquals("the team stops at its limit", Teams.MAX_MEMBERS - first.size, Teams.membersFrom(full, first).size)
        assertEquals("glm-4p6", Teams.shortName("accounts/x/models/glm-4p6/"))
    }

    @Test fun a_specialist_joins_the_auto_team_only_with_a_role() {
        reset()
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("a-pro", "a-mini"), defaultModel = "a-pro"))
        val auto = Teams.autoTeam(app.store)
        val extra = ArrayList<TeamMember>()
        assertEquals("Builder", Teams.memberFor(auto, Teams.Assignment("builder", "x"), app.store, extra)?.name)
        assertNull("a misspelled name with no role is not a new member", Teams.memberFor(auto, Teams.Assignment("Nobody", "x"), app.store, extra))
        val s = Teams.memberFor(auto, Teams.Assignment("Security expert", "x", role = "checks auth"), app.store, extra)!!
        assertEquals("checks auth", s.role); assertFalse(s.canChange)
        assertSame(s, Teams.memberFor(auto, Teams.Assignment("Security expert", "y"), app.store, extra))
        val mine = AiTeam("t", "Mine", members = listOf(TeamMember("1", "Coder")))
        assertNull("own teams never grow by themselves", Teams.memberFor(mine, Teams.Assignment("Designer", "x", role = "ui"), app.store, ArrayList()))
    }

    @Test fun the_lead_hands_work_to_members_who_run_on_their_own_models() {
        reset()
        val lead = CopyOnWriteArrayList<String>()
        val member = CopyOnWriteArrayList<String>()
        val leadSide = CopyOnWriteArrayList<String>()
        var leadTurns = 0
        val server = MockWebServer()
        fun text(t: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":${org.json.JSONObject.quote(t)}}}]}\n\ndata: [DONE]\n\n")
        fun tool(name: String, args: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c${System.nanoTime()}\",\"function\":{\"name\":\"$name\",\"arguments\":${org.json.JSONObject.quote(args)}}}]}}]}\n\ndata: [DONE]\n\n")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                val sys = runCatching { Json.parseToJsonElement(body).jsonObject["messages"].toString() }.getOrDefault(body)
                return when {
                    r.path.orEmpty().startsWith("/m/") -> { member += body; text("Planner report: three steps, files in app/src") }
                    sys.contains("You are Coder") -> { leadSide += body; text("Coder report: wrote MainActivity.kt") }
                    sys.contains("You write chat titles") || !body.contains("\"tools\"") -> text("Team title")
                    else -> {
                        lead += body
                        if (leadTurns++ == 0) tool("team_assign", "{\"assignments\":[{\"member\":\"Planner\",\"task\":\"plan the app\"},{\"member\":\"Coder\",\"role\":\"Developer\",\"task\":\"write MainActivity\",\"can_change\":true}]}")
                        else text("Done. The Planner planned it and the Coder wrote it.")
                    }
                }
            }
        }
        server.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("lead", "Lead", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("lead-model"), defaultModel = "lead-model"))
            app.store.upsertProvider(Provider("mem", "Member", server.url("/m/v1").toString().trimEnd('/'), "k", models = listOf("member-big"), defaultModel = "member-big"))
            app.store.select("lead", "lead-model")
            app.extras.saveTeam(AiTeam("tm", "App builders", "", listOf(
                TeamMember("1", "Planner", providerId = "mem", model = "member-big"),
                TeamMember("2", "Coder"),
            )))
            app.extras.setActiveTeam("tm")
            val chat = Ids.id()
            runBlocking {
                app.db.dao().upsertChat(ChatEntity(chat, "New chat", Ids.now(), Ids.now()))
                app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "build me an app", Ids.now()))
            }
            app.runner.start(chat)
            val end = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
            Thread.sleep(300)
            val msgs = runBlocking { app.db.dao().messagesOnce(chat) }
            val r = msgs.first { it.role == "tool" && it.toolName == "team_assign" }.content
            assertTrue(r, r.startsWith("Team \"App builders\": 2 of 2 assignments done"))
            assertTrue(r, r.contains("### Planner (member-big): plan the app") && r.contains("Planner report: three steps"))
            assertTrue(r, r.contains("### Coder as Developer (the lead's model): write MainActivity") && r.contains("Coder report: wrote MainActivity.kt"))
            assertTrue("the lead knew its team and had the tool", lead.first().contains("YOUR TEAM") && lead.first().contains("\"name\":\"team_assign\""))
            assertTrue("the planner ran on its own model with the roster", member.single().contains("member-big") && member.single().contains("You are Planner") && member.single().contains("- Coder [model: the lead's model]"))
            assertFalse("a member cannot hand out work itself", member.single().contains("\"name\":\"team_assign\""))
            assertTrue("a read-only member gets no tool that writes", !member.single().contains("\"name\":\"github_write_files\""))
            assertTrue("the lead let the coder change things for this task", leadSide.single().contains("\"name\":\"github_write_files\"") && leadSide.single().contains("You may change files"))
            assertEquals("Done. The Planner planned it and the Coder wrote it.", msgs.last { it.role == "assistant" }.content)
            app.extras.setActiveTeam("")
        } finally { server.shutdown() }
    }

    @Test fun members_added_blank_get_their_roles_from_the_lead() {
        reset()
        val onLead = CopyOnWriteArrayList<String>()
        val member1 = CopyOnWriteArrayList<String>()
        val member2 = CopyOnWriteArrayList<String>()
        val idle = CopyOnWriteArrayList<String>()
        var turns = 0
        val server = MockWebServer()
        fun text(t: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":${org.json.JSONObject.quote(t)}}}]}\n\ndata: [DONE]\n\n")
        fun tool(name: String, args: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c${System.nanoTime()}\",\"function\":{\"name\":\"$name\",\"arguments\":${org.json.JSONObject.quote(args)}}}]}}]}\n\ndata: [DONE]\n\n")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                val sys = runCatching { Json.parseToJsonElement(body).jsonObject["messages"].toString() }.getOrDefault(body)
                return when {
                    sys.contains("You are Member 1") -> { member1 += sys; text("Member 1 report: the code is written") }
                    sys.contains("You are Member 2") -> { member2 += sys; text("Member 2 report: all tests pass") }
                    sys.contains("You are Member 3") -> { idle += sys; text("Member 3 should not have worked") }
                    !body.contains("\"tools\"") -> text("Team title")
                    else -> {
                        onLead += sys
                        if (turns++ == 0) tool("team_assign", "{\"assignments\":[{\"member\":\"Member 1\",\"role\":\"Coder\",\"task\":\"write MainActivity\"},{\"member\":\"Member 2\",\"role\":\"Tester\",\"task\":\"test it\"}]}")
                        else text("Done by the team.")
                    }
                }
            }
        }
        server.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("chatp", "Chat", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("chat-model"), defaultModel = "chat-model"))
            app.store.select("chatp", "chat-model")
            // the user only added three members: no names, no roles
            app.extras.saveTeam(AiTeam("lb", "Quick team", "", listOf(TeamMember("m1", ""), TeamMember("m2", "  "), TeamMember("m3", ""))))
            val saved = app.extras.teams.value.first { it.id == "lb" }
            assertEquals("a member without a name is numbered", listOf("Member 1", "Member 2", "Member 3"), saved.members.map { it.name })
            app.extras.setActiveTeam("lb")
            val prompt = Teams.leadPrompt(saved, app.store)
            assertTrue(prompt, prompt.contains("- Member 1 [model: the lead's model]") && prompt.contains("pick only the members the work really needs"))
            val chat = Ids.id()
            runBlocking {
                app.db.dao().upsertChat(ChatEntity(chat, "New chat", Ids.now(), Ids.now()))
                app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "build me an app", Ids.now()))
            }
            app.runner.start(chat)
            val end = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
            Thread.sleep(300)
            val msgs = runBlocking { app.db.dao().messagesOnce(chat) }
            assertEquals("Done by the team.", msgs.last { it.role == "assistant" }.content)
            assertTrue("Member 1 works as the coder the lead made it: $member1", member1.single().contains("Your role for this task, given by the lead: Coder"))
            assertTrue("Member 2 works as the tester: $member2", member2.single().contains("Your role for this task, given by the lead: Tester"))
            val report = msgs.first { it.role == "tool" && it.toolName == Teams.TOOL }.content
            assertTrue(report, report.contains("Member 1 as Coder") && report.contains("Member 2 as Tester") && report.contains("all tests pass"))
            assertTrue("the lead saw the report", onLead.last().contains("Member 2 as Tester"))
            assertTrue("the member the work did not need stayed idle", idle.isEmpty())
            app.extras.setActiveTeam("")
        } finally { server.shutdown() }
    }

    @Test fun window_mode_gets_the_role_and_the_right_to_change_things_with_each_task() {
        reset()
        val mine = AiTeam("w", "Mine", members = listOf(TeamMember("1", "Coder", "Developer", "Writes the code."), TeamMember("2", "Helper")))
        val w = Teams.forWindow(mine, app.store).toString()
        assertTrue(w, w.contains("\"flex\":true") && !w.contains("\"role\":\"Developer\"") && !w.contains("Writes the code."))
        assertFalse("the sandbox adds whether it may change things", w.contains("You may change files") || w.contains("You can read and research only"))
        val auto = Teams.forWindow(Teams.autoTeam(app.store), app.store).toString()
        assertTrue(auto, !auto.contains("\"flex\":true") && auto.contains("\"role\":\"Developer\"") && auto.contains("\"auto\":true"))
    }

}
