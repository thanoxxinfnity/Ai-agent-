package com.aura.agent

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.ArtifactParse
import com.aura.agent.agent.BackgroundWork
import com.aura.agent.agent.SelfHeal
import com.aura.agent.agent.SlashCommands
import com.aura.agent.data.MemoryExtract
import com.aura.agent.data.Provider
import com.aura.agent.net.IntentRouter
import com.aura.agent.ui.AnswerWithArtifacts
import com.aura.agent.ui.AuraTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

class ArtifactParseTest {
    @Test fun a_finished_artifact_is_split_from_the_text() {
        val p = ArtifactParse.split("Here it is.\n<artifact title=\"Todo app\" type=\"html\" language=\"html\">\n<!DOCTYPE html>\n<html></html>\n</artifact>\nOpen it.")
        assertEquals(3, p.size)
        val a = p[1] as ArtifactParse.Part.Art
        assertEquals("Todo app", a.title); assertEquals("html", a.language); assertTrue(a.complete); assertTrue(a.previewable)
        assertEquals("<!DOCTYPE html>\n<html></html>", a.body)
        assertEquals("Open it.", (p[2] as ArtifactParse.Part.Text).text.trim())
    }

    @Test fun while_streaming_the_artifact_is_open_and_a_half_tag_is_hidden() {
        val s = ArtifactParse.split("Writing:\n<artifact title='Calc' type='code' language='kotlin'>\nfun main() {\n")
        val a = s.last() as ArtifactParse.Part.Art
        assertFalse(a.complete); assertEquals("kotlin", a.language); assertFalse(a.previewable)
        val half = ArtifactParse.split("Sure, here:\n<artif")
        assertEquals(1, half.size); assertFalse((half[0] as ArtifactParse.Part.Text).text.contains("<artif"))
    }

    @Test fun fences_inside_an_artifact_are_dropped_and_plain_text_is_untouched() {
        val a = ArtifactParse.split("<artifact title=\"x\" language=\"python\">\n```python\nprint(1)\n```\n</artifact>")[0] as ArtifactParse.Part.Art
        assertEquals("print(1)", a.body)
        assertEquals("no artifact here", (ArtifactParse.split("no artifact here")[0] as ArtifactParse.Part.Text).text)
    }
}

class SlashCommandsTest {
    @Test fun a_command_loads_its_profile_and_keeps_the_request() {
        val (p, rest) = SlashCommands.parse("/fix the login crash")
        assertEquals("fix", p!!.name); assertEquals("the login crash", rest)
        val e = SlashCommands.expand("/deep why is the sky blue")
        assertTrue(e.startsWith("[Profile: Deep]") && e.endsWith("why is the sky blue"))
        assertEquals("an unknown command stays as typed", "/foo bar", SlashCommands.expand("/foo bar"))
        assertEquals("a path is not a command", "/sdcard/a.txt", SlashCommands.expand("/sdcard/a.txt"))
        assertEquals(listOf("plan", "code", "fix", "research", "deep"), SlashCommands.suggest("/").map { it.name })
        assertEquals(listOf("fix"), SlashCommands.suggest("/fi").map { it.name })
        assertTrue(SlashCommands.suggest("/fix now").isEmpty())
    }
}

class IntentRouterTest {
    private fun p(id: String) = Provider(id, id, "https://$id.example/v1", "k", models = listOf("m"), defaultModel = "m")

    @Test fun heavy_and_light_requests_are_told_apart() {
        assertEquals(IntentRouter.Intent.HEAVY, IntentRouter.classify("fix this kotlin build error in my app"))
        assertEquals(IntentRouter.Intent.HEAVY, IntentRouter.classify("/code a calculator"))
        assertEquals(IntentRouter.Intent.HEAVY, IntentRouter.classify("[Profile: Fix] Debug mode.\n\ncrash"))
        assertEquals(IntentRouter.Intent.LIGHT, IntentRouter.classify("hi baba ji kaise ho"))
    }

    @Test fun heavy_work_goes_to_the_strongest_model_and_chat_to_a_good_light_one() {
        assertTrue(IntentRouter.strength("claude-opus-5-5") > IntentRouter.strength("claude-haiku-5-5"))
        assertTrue(IntentRouter.strength("gemini-2.5-pro") > IntentRouter.strength("gemini-2.5-flash-lite"))
        val a = p("a"); val b = p("b")
        val cands = listOf(a to "llama-3.1-8b-instant", b to "gemini-2.5-flash")
        val pool = mapOf(a to listOf("llama-3.1-8b-instant", "llama-3.3-70b"), b to listOf("gemini-2.5-flash", "gemini-2.5-pro"))
        assertEquals("gemini-2.5-pro", IntentRouter.route(cands, pool, IntentRouter.Intent.HEAVY).first().second)
        assertEquals("gemini-2.5-flash", IntentRouter.route(cands, pool, IntentRouter.Intent.LIGHT).first().second)
        assertEquals("a neutral request starts with the user's choice", cands.first(), IntentRouter.route(cands, pool, IntentRouter.Intent.NORMAL).first())
    }

    @Test fun after_a_limit_the_next_model_suits_the_work_and_is_never_the_smallest() {
        val a = p("a"); val g = p("g"); val d = p("d")
        // the smallest one is the first in the provider's list, as it often is
        val google = listOf("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-4-helium", "gemini-4-hydrogen", "gemini-3.8-flash")
        val cands = listOf(a to "claude-fable-5-2", g to google[0], d to "deepseek-v4.1-flash-1214"); val pool = mapOf(a to listOf("claude-fable-5-2"), g to google, d to listOf("deepseek-v4.1-flash-1214"))
        val hard = IntentRouter.route(cands, pool, IntentRouter.Intent.HEAVY).map { it.second }
        assertEquals(listOf("claude-fable-5-2", "gemini-4-helium", "gemini-4-hydrogen"), hard.take(3))
        assertTrue(hard.toString(), "gemini-3.8-flash" in hard && "deepseek-v4.1-flash-1214" in hard && "gemini-2.5-flash-lite" !in hard)
        val chat = IntentRouter.route(cands, pool, IntentRouter.Intent.LIGHT).map { it.second }
        assertTrue(chat.toString(), chat.take(2).toSet() == setOf("gemini-3.8-flash", "deepseek-v4.1-flash-1214") && chat.last() == "claude-fable-5-2")
        val mid = IntentRouter.route(cands, pool, IntentRouter.Intent.NORMAL).map { it.second }
        assertTrue(mid.toString(), mid[0] == "claude-fable-5-2" && "gemini-2.5-flash-lite" !in mid.take(4))
        assertEquals("gemini-4-hydrogen", IntentRouter.nearest("gemini-4-helium", google - "gemini-4-helium").first())
        assertEquals("gemini-2.5-flash-lite", IntentRouter.nearest("gemini-3.8-flash", google - "gemini-3.8-flash").last())
    }

    @Test fun work_is_recognised_in_hinglish_and_from_the_chat_before() {
        val heavy = IntentRouter.Intent.HEAVY; val light = IntentRouter.Intent.LIGHT
        for (t in listOf("ek racing game bana do", "मेरे लिए एक गेम बनाओ", "website ka error theek karo")) assertEquals(t, heavy, IntentRouter.classify(t))
        assertEquals(heavy, IntentRouter.classify("isko aur accha karo", listOf("ek racing game bana do")))
        assertEquals(light, IntentRouter.classify("isko aur accha karo", listOf("kya hal hai")))
        assertEquals("a greeting stays a greeting", light, IntentRouter.classify("thanks bhai", listOf("ek racing game bana do"), hard = true))
        for ((m, v) in listOf("gemini-2.5-flash-preview-05-20" to "gemini-3-flash", "claude-opus-4-6-20260101" to "claude-opus-5-6", "gemma-3-27b" to "gemma-4-31b")) assertTrue(m, IntentRouter.rating(m, listOf(m, v)) < IntentRouter.rating(v, listOf(m, v)))
    }
}

class MemoryExtractTest {
    @Test fun preferences_paths_and_endpoints_are_picked_out() {
        val f = MemoryExtract.facts("I prefer Kotlin with Jetpack Compose. My project is at /sdcard/Projects/aura and the API is https://api.example.com/v1/chat?key=abc").map { it.text }
        assertTrue(f.toString(), f.any { it.contains("I prefer Kotlin with Jetpack Compose") })
        assertTrue(f.toString(), f.any { it.contains("/sdcard/Projects/aura") })
        assertTrue(f.toString(), f.any { it == "API endpoint the user uses: https://api.example.com/v1/chat" })
        assertFalse("query strings (often keys) are never kept", f.any { it.contains("key=abc") })
    }

    @Test fun small_talk_and_messages_with_secrets_are_not_mined() {
        assertTrue(MemoryExtract.facts("hi kaise ho").isEmpty())
        assertTrue(MemoryExtract.facts("I prefer this key sk-123", hasSecret = { true }).isEmpty())
        val again = MemoryExtract.facts("I prefer dark mode")
        assertEquals("the same fact gets the same key, so it is refreshed, not duplicated", again.single().key, MemoryExtract.facts("i prefer dark mode!").single().key)
    }
}

class SelfHealAndBackgroundTest {
    @Test fun a_failed_tool_gets_a_numbered_self_heal_note() {
        assertTrue(SelfHeal.note(1, 3).contains("[Self-heal 1/3]"))
        assertTrue(SelfHeal.note(3, 3).contains("last automatic retry"))
    }

    @Test fun background_workers_run_while_the_agent_continues_and_are_collected_once() = runBlocking {
        val job = BackgroundWork.start { kotlinx.coroutines.delay(50); "merged report" }
        assertTrue(job.startsWith("job"))
        assertEquals("merged report", BackgroundWork.collect(job))
        assertTrue(BackgroundWork.collect(job).startsWith("ERROR"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ArtifactCardUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun an_artifact_shows_as_a_card_that_opens_the_viewer() {
        rule.setContent { AuraTheme(true) { AnswerWithArtifacts("Done.\n<artifact title=\"Hello page\" type=\"html\" language=\"html\">\n<!DOCTYPE html>\n<h1>Hi</h1>\n</artifact>") } }
        rule.onNodeWithTag("artifact-title", useUnmergedTree = true).assertTextEquals("Hello page")
        rule.onNodeWithTag("artifact-status", useUnmergedTree = true).assertTextContains("2 lines")
        rule.onNodeWithText("Done.").assertExists()
        rule.onNodeWithTag("artifact-card").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("artifact-sheet", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("artifact-tab-code", useUnmergedTree = true).performClick(); rule.waitForIdle()
        rule.onNodeWithTag("artifact-code", useUnmergedTree = true).assertTextContains("<h1>Hi</h1>", substring = true)
    }

    @Test fun a_streaming_artifact_says_it_is_generating() {
        rule.setContent { AuraTheme(true) { AnswerWithArtifacts("<artifact title=\"App\" language=\"kotlin\">\nfun a() {}\nfun b() {") } }
        rule.onNodeWithTag("artifact-status", useUnmergedTree = true).assertTextContains("Generating", substring = true)
    }
}
