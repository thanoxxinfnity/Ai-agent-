package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.Teams
import com.aura.agent.data.*
import com.aura.agent.net.Cooldowns
import com.aura.agent.net.LlmMsg
import com.aura.agent.net.LlmRouter
import com.aura.agent.net.ModelIdentity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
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
 * Which model is answering, and which models a team works on: the AI is told the model that really answers (the team lead's own, the
 * one Auto mode picked, or a backup that took over), the Auto team's lead puts members on the user's models by name, and team and
 * member names are each used once.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TeamModelsTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    private fun reset() {
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.extras.teams.value.forEach { app.extras.removeTeam(it.id) }
        app.extras.setActiveTeam("")
        app.store.setAuto(false)
        Cooldowns.reset()
    }

    private fun systemOf(body: String) = runCatching {
        Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonPrimitive.content
    }.getOrDefault(body)

    private fun text(t: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(t)}}}]}\n\ndata: [DONE]\n\n")

    private fun tool(name: String, args: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c${System.nanoTime()}\",\"function\":{\"name\":\"$name\",\"arguments\":${JsonPrimitive(args)}}}]}}]}\n\ndata: [DONE]\n\n")

    @Test fun the_model_in_use_line_names_the_model_that_answers() {
        val line = ModelIdentity.line("claude-fable-5-2", "Gate")
        assertTrue(line, line.contains("Model in use: claude-fable-5-2 (through Gate)") && line.contains("made by Anthropic"))
        val other = ModelIdentity.line("gpt-6.3-ultra", "")
        assertTrue(other, other.contains("Model in use: gpt-6.3-ultra.") && other.contains("if it shows nothing, say you do not know") && !other.contains("Anthropic"))
        assertEquals("", ModelIdentity.line("", "Gate"))
        val sys = "You are Zauric." + line + "\n\nThe user's selected app language is English."
        val swapped = ModelIdentity.swap(sys, "Backup", "gemini-4-carbon")
        assertTrue(swapped, swapped.contains("Model in use: gemini-4-carbon (through Backup)") && !swapped.contains("claude-fable") && !swapped.contains("Anthropic"))
        assertTrue("the rest of the prompt stays", swapped.startsWith("You are Zauric.") && swapped.endsWith("The user's selected app language is English."))
        assertEquals("a prompt without the line is left alone", "You are a member.", ModelIdentity.swap("You are a member.", "Backup", "x"))
        assertEquals("the old helper says the same", line, com.aura.agent.agent.AgentRunner.identityLine("claude-fable-5-2", "Gate"))
    }

    @Test fun a_team_whose_lead_has_its_own_model_tells_the_ai_that_model() {
        reset()
        app.store.upsertProvider(Provider("pc", "ChatHost", "https://c.example/v1", "k", models = listOf("claude-fable-5-2"), defaultModel = "claude-fable-5-2"))
        app.store.upsertProvider(Provider("pl", "LeadHost", "https://l.example/v1", "k", models = listOf("gemini-4-carbon"), defaultModel = "gemini-4-carbon"))
        app.store.select("pc", "claude-fable-5-2")
        val team = AiTeam("tl", "Builders", members = listOf(TeamMember("1", "Coder")), leadProviderId = "pl", leadModel = "gemini-4-carbon")
        val p = app.runner.windowPrompt(team = team)
        assertTrue(p.substringBefore("\n\nThe user's selected"), p.contains("Model in use: gemini-4-carbon (through LeadHost)"))
        assertFalse("the chat's model is not the one answering", p.contains("Model in use: claude-fable-5-2"))
        val alone = app.runner.windowPrompt()
        assertTrue("without the team the chat's model answers", alone.contains("Model in use: claude-fable-5-2 (through ChatHost)") && alone.contains("made by Anthropic"))
    }

    @Test fun a_backup_that_takes_over_is_told_its_own_name() {
        reset()
        val primary = CopyOnWriteArrayList<String>()
        val backup = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                return if (r.path.orEmpty().startsWith("/b/")) { backup += body; text("from the backup") }
                else { primary += body; MockResponse().setResponseCode(401).setBody("{\"error\":{\"message\":\"bad key\"}}") }
            }
        }
        server.start()
        try {
            app.store.upsertProvider(Provider("pa", "Main", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("claude-fable-5-2"), defaultModel = "claude-fable-5-2", fallbackId = "pb"))
            app.store.upsertProvider(Provider("pb", "Spare", server.url("/b/v1").toString().trimEnd('/'), "k", models = listOf("gemini-4-carbon"), defaultModel = "gemini-4-carbon"))
            app.store.select("pa", "claude-fable-5-2")
            val system = "You are Zauric." + ModelIdentity.line("claude-fable-5-2", "Main") + "\n\nReply briefly."
            val out = StringBuilder()
            runBlocking { LlmRouter.stream(app.store, system, listOf(LlmMsg("user", "who are you?")), emptyList()) { out.append(it) } }
            assertEquals("from the backup", out.toString())
            assertTrue("the chat's model was told its own name", systemOf(primary.single()).contains("Model in use: claude-fable-5-2 (through Main)"))
            val s = systemOf(backup.single())
            assertTrue(s, s.contains("Model in use: gemini-4-carbon (through Spare)") && !s.contains("claude-fable-5-2") && s.endsWith("Reply briefly."))
        } finally { server.shutdown(); Cooldowns.reset() }
    }

    @Test fun auto_mode_tells_the_model_it_picked_its_own_name() {
        reset()
        val seen = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse { seen += r.body.readUtf8(); return text("ok") }
        }
        server.start()
        try {
            app.store.upsertProvider(Provider("pa", "Only", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("small-mini", "big-ultra-pro"), defaultModel = "small-mini"))
            app.store.select("pa", "small-mini")
            app.store.setAuto(true)
            val system = "You are Zauric." + ModelIdentity.line("small-mini", "Only")
            runBlocking { LlmRouter.stream(app.store, system, listOf(LlmMsg("user", "debug this crash in my kotlin app and refactor the module")), emptyList()) { } }
            val b = Json.parseToJsonElement(seen.single()).jsonObject
            val model = b["model"]!!.jsonPrimitive.content
            assertTrue("the system prompt names the model the request went to ($model)", systemOf(seen.single()).contains("Model in use: $model (through Only)"))
        } finally { server.shutdown(); app.store.setAuto(false) }
    }

    @Test fun the_auto_lead_finds_the_users_models_by_the_name_they_give() {
        reset()
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("gpt-6.3-ultra", "accounts/x/models/glm-4p6", "small-mini"), defaultModel = "small-mini", free = listOf("small-mini")))
        app.store.upsertProvider(Provider("pb", "Beta", "https://b.example/v1", "k", models = listOf("claude-fable-5-2"), defaultModel = "claude-fable-5-2"))
        app.store.select("pa", "small-mini")
        assertEquals("pa" to "gpt-6.3-ultra", Teams.findModel(app.store, "GPT 6.3 Ultra")?.let { it.first.id to it.second })
        assertEquals("gpt-6.3-ultra", Teams.findModel(app.store, "gpt-6.3-ultra (Alpha)")?.second)
        assertEquals("by its short name", "accounts/x/models/glm-4p6", Teams.findModel(app.store, "glm-4p6")?.second)
        assertEquals("by part of its name", "claude-fable-5-2", Teams.findModel(app.store, "fable")?.second)
        assertNull(Teams.findModel(app.store, "Imaginary 9"))
        assertNull(Teams.findModel(app.store, "  "))
        val choices = Teams.modelChoices(app.store)
        assertTrue(choices, choices.contains("- gpt-6.3-ultra (Alpha)") && choices.contains("- glm-4p6 (Alpha)") && choices.contains("- small-mini (Alpha, free)") && choices.contains("- claude-fable-5-2 (Beta)"))
        val lead = Teams.leadPrompt(Teams.autoTeam(app.store), app.store)
        assertTrue(lead, lead.contains("You choose the models in the Auto team") && lead.contains("use exactly that model and say so") && lead.contains("THE USER'S MODELS (strongest first):\n- "))
        assertTrue("the lead cannot switch its own model", lead.contains("you cannot change it"))
        val schema = Teams.defs(app).toString() + Json.encodeToString(JsonObject.serializer(), Teams.forWindow(Teams.autoTeam(app.store), app.store))
        assertTrue("the sandbox gets the models to choose from", schema.contains("\"models\":[{\"name\":\"gpt-6.3-ultra\"") || schema.contains("\"models\":[{\"name\":\"claude-fable-5-2\""))
        val mine = Teams.leadPrompt(AiTeam("m", "Mine", members = listOf(TeamMember("1", "Coder"))), app.store)
        assertFalse("a team of the user's keeps the models the user gave it", mine.contains("THE USER'S MODELS"))
        assertFalse(Json.encodeToString(JsonObject.serializer(), Teams.forWindow(AiTeam("m", "Mine", members = listOf(TeamMember("1", "Coder"))), app.store)).contains("\"models\""))
        val parsed = Teams.parse(buildJsonObject { putJsonArray("assignments") { add(buildJsonObject { put("member", "Builder"); put("task", "x"); put("model", " GPT 6.3 Ultra ") }) } })
        assertEquals("GPT 6.3 Ultra", parsed.single().model)
    }

    @Test fun the_auto_lead_puts_a_member_on_the_model_it_names() {
        reset()
        val onLead = CopyOnWriteArrayList<String>()
        val reviewer = CopyOnWriteArrayList<String>()
        val builder = CopyOnWriteArrayList<String>()
        var turns = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                val sys = systemOf(body)
                return when {
                    sys.startsWith("You are Reviewer") -> { reviewer += r.path + " " + body; text("Reviewer report: looks right") }
                    sys.startsWith("You are Builder") -> { builder += r.path + " " + body; text("Builder report: built it") }
                    !body.contains("\"tools\"") -> text("Team title")
                    else -> {
                        onLead += body
                        if (turns++ == 0) tool(Teams.TOOL, "{\"assignments\":[{\"member\":\"Builder\",\"task\":\"build it\",\"model\":\"Imaginary 9\"},{\"member\":\"Reviewer\",\"task\":\"check it\",\"model\":\"GPT 6.3 Ultra\"}]}")
                        else text("Done by the team.")
                    }
                }
            }
        }
        server.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("lead", "Lead", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("lead-model"), defaultModel = "lead-model"))
            app.store.upsertProvider(Provider("mem", "Member", server.url("/m/v1").toString().trimEnd('/'), "k", models = listOf("gpt-6.3-ultra", "claude-fable-5-2"), defaultModel = "claude-fable-5-2"))
            app.store.select("lead", "lead-model")
            val before = Teams.autoTeam(app.store).members.associate { it.name to it.model }
            assertNotEquals("the reviewer is on another model until the lead says so", "gpt-6.3-ultra", before["Reviewer"])
            app.extras.setActiveTeam(Teams.AUTO)
            val chat = Ids.id()
            runBlocking {
                app.db.dao().upsertChat(ChatEntity(chat, "New chat", Ids.now(), Ids.now()))
                app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "build it, and use GPT 6.3 Ultra to check it", Ids.now()))
            }
            app.runner.start(chat)
            val end = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
            Thread.sleep(300)
            val msgs = runBlocking { app.db.dao().messagesOnce(chat) }
            assertEquals("Done by the team.", msgs.last { it.role == "assistant" }.content)
            val r = msgs.first { it.role == "tool" && it.toolName == Teams.TOOL }.content
            assertTrue(r, r.contains("### Reviewer (gpt-6.3-ultra): check it") && r.contains("Reviewer report: looks right"))
            assertTrue(r, r.contains("### Builder (${Teams.modelLabel(Teams.autoTeam(app.store).members.first { it.name == "Builder" }, app.store)}; no model named \"Imaginary 9\", so it kept its own): build it"))
            val rv = reviewer.single()
            assertTrue("the reviewer ran on the model the lead named: $rv", rv.startsWith("/m/") && rv.contains("\"model\":\"gpt-6.3-ultra\""))
            assertTrue("the lead was shown the user's models", systemOf(onLead.first()).contains("THE USER'S MODELS") && systemOf(onLead.first()).contains("- gpt-6.3-ultra (Member)"))
            assertTrue("the lead knows it is on its own model", systemOf(onLead.first()).contains("Model in use: lead-model (through Lead)"))
            assertEquals(1, builder.size)
            app.extras.setActiveTeam("")
        } finally { server.shutdown() }
    }

    @Test fun a_name_is_used_once() {
        reset()
        val teams = listOf(AiTeam("a", "Coders", members = listOf(TeamMember("1", "X"))))
        assertNull(Teams.nameProblem("Writers", "b", teams))
        assertNull("its own name is fine", Teams.nameProblem("Coders", "a", teams))
        assertEquals("You already have a team named \"coders\". Pick another name.", Teams.nameProblem(" coders ", "b", teams))
        assertEquals("\"Auto team\" is the name of the built-in team. Pick another name.", Teams.nameProblem("Auto team", "b", teams))
        assertNotNull(Teams.nameProblem("", "b", teams))
        assertNotNull(Teams.nameProblem("N".repeat(Teams.NAME_MAX + 1), "b", teams))
        val members = listOf(TeamMember("1", "Builder"), TeamMember("2", "Tester"))
        assertEquals("Another member is already called \"builder\".", Teams.memberNameProblem("builder", "2", members))
        assertNull(Teams.memberNameProblem("Builder", "1", members))
        assertNull(Teams.memberNameProblem("Designer", "2", members))
        assertNotNull(Teams.memberNameProblem(" ", "2", members))
        // a name that slips through anyway gets a number
        app.extras.saveTeam(AiTeam("a", "Coders", members = listOf(TeamMember("1", "X"))))
        app.extras.saveTeam(AiTeam("b", "coders", members = listOf(TeamMember("1", "X"))))
        app.extras.saveTeam(AiTeam("c", "Coders", members = listOf(TeamMember("1", "X"))))
        app.extras.saveTeam(AiTeam("d", "Auto team", members = listOf(TeamMember("1", "X"))))
        assertEquals(listOf("Coders", "coders (2)", "Coders (3)", "Auto team (2)"), app.extras.teams.value.map { it.name })
        app.extras.saveTeam(app.extras.teams.value.first { it.id == "a" }.copy(name = "Coders"))
        assertEquals("saving a team under its own name keeps it", "Coders", app.extras.teams.value.first { it.id == "a" }.name)
        app.extras.saveTeam(AiTeam("e", "N".repeat(Teams.NAME_MAX), members = listOf(TeamMember("1", "X"))))
        app.extras.saveTeam(AiTeam("f", "N".repeat(Teams.NAME_MAX), members = listOf(TeamMember("1", "X"))))
        val long = app.extras.teams.value.first { it.id == "f" }.name
        assertTrue(long, long.endsWith(" (2)") && long.length <= Teams.NAME_MAX)
    }
}
