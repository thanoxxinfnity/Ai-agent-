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
 * AI teams: the Auto team takes the strongest models (spread over providers), every member and the lead see who does what, teams
 * are kept tidy, and on the phone the lead hands work to members who run on their own models and report back in one merged answer.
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

    @Test fun everyone_on_the_team_knows_who_does_what() {
        reset()
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("m-large"), defaultModel = "m-large"))
        val team = AiTeam("t1", "App builders", "Ship Android apps", listOf(
            TeamMember("1", "Planner", "Architect", "Splits the work into steps."),
            TeamMember("2", "Coder", "Developer", "Writes the Kotlin code.", "pa", "m-large", canChange = true),
            TeamMember("3", "Tester", "QA", "Runs the tests."),
        ))
        val lead = Teams.leadPrompt(team, app.store)
        assertTrue(lead, lead.contains("YOUR TEAM") && lead.contains("\"App builders\"") && lead.contains("Ship Android apps") && lead.contains("team_assign"))
        for (n in listOf("Planner (Architect): Splits the work", "Coder (Developer): Writes the Kotlin code", "Tester (QA): Runs the tests")) assertTrue(n, lead.contains(n))
        assertTrue(lead.contains("model: m-large; can change files") && lead.contains("model: the lead's model; reads and researches only"))
        val coder = Teams.memberPrompt(team, team.members[1], app.store, "octo/app")
        assertTrue(coder, coder.startsWith("You are Coder, a member of the AI team \"App builders\"") && coder.contains("Your role: Developer"))
        assertTrue("a member sees the whole roster", coder.contains("- Planner (Architect)") && coder.contains("- Tester (QA)"))
        assertTrue(coder.contains("Do only your part") && coder.contains("You may change files") && coder.contains("octo/app"))
        assertTrue(Teams.memberPrompt(team, team.members[0], app.store).contains("You can read and research only"))
    }

    @Test fun teams_are_kept_tidy_and_a_removed_team_is_no_longer_used() {
        reset()
        val members = (1..10).map { TeamMember("m$it", " Member $it ", "role") } + TeamMember("x", "   ", "nameless") + TeamMember("d", "member 1", "duplicate")
        app.extras.saveTeam(AiTeam("tt", "  ", "", members))
        val t = app.extras.teams.value.single()
        assertEquals("My team", t.name)
        assertEquals(Teams.MAX_MEMBERS, t.members.size)
        assertEquals("Member 1", t.members[0].name)
        assertTrue("no blank or repeated names", t.members.none { it.name.isBlank() } && t.members.map { it.name.lowercase() }.distinct().size == t.members.size)
        app.extras.setActiveTeam("tt")
        assertEquals("tt", Teams.active(app)?.id)
        app.extras.saveTeam(t.copy(members = emptyList()))
        assertNull("a team with nobody on it is no team", Teams.active(app))
        app.extras.removeTeam("tt")
        assertEquals("", app.extras.activeTeam.value)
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
                        if (leadTurns++ == 0) tool("team_assign", "{\"assignments\":[{\"member\":\"Planner\",\"task\":\"plan the app\"},{\"member\":\"Coder\",\"task\":\"write MainActivity\"}]}")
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
                TeamMember("1", "Planner", "Architect", "Plans the work.", "mem", "member-big"),
                TeamMember("2", "Coder", "Developer", "Writes the code.", canChange = true),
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
            assertTrue(r, r.contains("### Coder (the lead's model): write MainActivity") && r.contains("Coder report: wrote MainActivity.kt"))
            assertTrue("the lead knew its team and had the tool", lead.first().contains("YOUR TEAM") && lead.first().contains("\"name\":\"team_assign\""))
            assertTrue("the planner ran on its own model with the roster", member.single().contains("member-big") && member.single().contains("You are Planner") && member.single().contains("- Coder (Developer)"))
            assertFalse("a member cannot hand out work itself", member.single().contains("\"name\":\"team_assign\""))
            assertTrue("a read-only member gets no tool that writes", !member.single().contains("\"name\":\"github_write_files\""))
            assertTrue("the coder may change things", leadSide.single().contains("\"name\":\"github_write_files\""))
            assertEquals("Done. The Planner planned it and the Coder wrote it.", msgs.last { it.role == "assistant" }.content)
            app.extras.setActiveTeam("")
        } finally { server.shutdown() }
    }

    /** a team whose lead has its own model: the chat runs on it while the team is in use, and members without a model use it too */
    @Test fun the_lead_runs_on_its_own_model() {
        reset()
        val onLead = CopyOnWriteArrayList<String>()
        val coder = CopyOnWriteArrayList<String>()
        val onChatModel = CopyOnWriteArrayList<String>()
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
                    !r.path.orEmpty().startsWith("/b/") -> { if (body.contains("\"tools\"")) onChatModel += body; text("Team title") }
                    sys.contains("You are Coder") -> { coder += body; text("Coder report: wrote it") }
                    !body.contains("\"tools\"") -> text("Team title")
                    else -> { onLead += body; if (turns++ == 0) tool("team_assign", "{\"assignments\":[{\"member\":\"Coder\",\"task\":\"write MainActivity\"}]}") else text("Done by the team.") }
                }
            }
        }
        server.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("chatp", "Chat", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("chat-model"), defaultModel = "chat-model"))
            app.store.upsertProvider(Provider("boss", "Boss", server.url("/b/v1").toString().trimEnd('/'), "k", models = listOf("boss-model"), defaultModel = "boss-model"))
            app.store.select("chatp", "chat-model")
            app.extras.saveTeam(AiTeam("tl", "Led team", "", listOf(TeamMember("1", "Coder", "Developer", "Writes the code.")),
                leadProviderId = "boss", leadModel = "boss-model", leadNote = "Always plan first."))
            app.extras.setActiveTeam("tl")
            assertEquals("boss-model", Teams.leadModel(app)?.second)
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
            assertTrue("the lead ran on its own model", onLead.size == 2 && onLead.all { it.contains("\"boss-model\"") })
            assertTrue("with the user's note on how to lead", onLead.first().contains("How the user wants you to lead: Always plan first."))
            assertTrue("the chat's own model did no team work: $onChatModel", onChatModel.isEmpty())
            assertTrue("a member without a model works on the lead's", coder.single().contains("\"boss-model\"") && coder.single().contains("on boss-model"))
            app.extras.setActiveTeam("")
        } finally { server.shutdown() }
    }

    @Test fun members_added_blank_get_their_roles_from_the_lead() {
        reset()
        val onLead = CopyOnWriteArrayList<String>()
        val member1 = CopyOnWriteArrayList<String>()
        val member2 = CopyOnWriteArrayList<String>()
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
            // the user only added two members: no names, no roles
            app.extras.saveTeam(AiTeam("lb", "Quick team", "", listOf(TeamMember("m1", "", "", canChange = true), TeamMember("m2", "  ", "")), leadAssigns = true))
            val saved = app.extras.teams.value.first { it.id == "lb" }
            assertEquals("a member without a name is numbered", listOf("Member 1", "Member 2"), saved.members.map { it.name })
            app.extras.setActiveTeam("lb")
            val prompt = Teams.leadPrompt(saved, app.store)
            assertTrue(prompt, prompt.contains("the user left the roles to you") && prompt.contains("Member 1: no fixed role"))
            assertTrue("the lead hands work to every member", prompt.contains("give every member a part that fits them"))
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
            app.extras.setActiveTeam("")
        } finally { server.shutdown() }
    }

    @Test fun a_role_the_user_typed_stays_and_the_lead_decides_the_rest() {
        reset()
        val typed = AiTeam("rt", "Typed", "", listOf(TeamMember("1", "Coder", "Developer", "Writes the code."), TeamMember("2", "Helper", "")))
        val r = Teams.roster(typed, app.store)
        assertTrue(r, r.contains("Coder (Developer): Writes the code.") && r.contains("Helper: no fixed role"))
        assertEquals("only the member without a role is the lead's to place", listOf("Helper"), Teams.flexible(typed).map { it.name })
        assertTrue(Teams.leadPrompt(typed, app.store).contains("Helper have no fixed role"))
        assertFalse("without the switch the lead is not told to use everyone", Teams.leadPrompt(typed, app.store).contains("give every member a part"))
        val byLead = typed.copy(leadAssigns = true)
        assertTrue(Teams.leadPrompt(byLead, app.store).contains("give every member a part"))
        assertEquals("a role the user typed is kept while the lead hands out the work", listOf("Helper"), Teams.flexible(byLead).map { it.name })
        assertTrue(Teams.memberPrompt(byLead, byLead.members[0], app.store).contains("Your role: Developer"))
        assertTrue(Teams.memberPrompt(byLead, byLead.members[1], app.store, given = "Reviewer").contains("given by the lead: Reviewer"))
        assertTrue(Teams.memberPrompt(byLead, byLead.members[1], app.store).contains("The lead gives you your role with each task"))
        val w = Teams.forWindow(byLead, app.store).toString()
        assertTrue(w, w.contains("\"flex\":true") && w.contains("\"role\":\"Developer\""))
    }
}
