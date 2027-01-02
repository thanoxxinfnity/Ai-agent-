package com.aura.agent

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.Iris
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Iris in the model sheet: one tap switches it on, its two models are shown and can be changed, and the chat shows its checklist live. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IrisUiTest : UiBase() {
    private fun value(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("")
    private fun click(tag: String) { rule.onNodeWithTag(tag, useUnmergedTree = true).performClick(); rule.waitForIdle() }

    @Test fun iris_is_switched_on_in_the_model_sheet_and_shows_its_checklist() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        for (ex in listOf(app.extras, vm().extras)) { ex.setActiveTeam(""); ex.setIris(IrisSetup()) }
        for (st in listOf(app.store, vm().store)) { st.upsertProvider(Provider("pt", "Test AI", "https://t.example/v1", "k", models = listOf("big-pro", "small-mini", "deep-coder"), defaultModel = "big-pro")); st.select("pt", "big-pro") }
        runBlocking { app.db.dao().upsertChat(ChatEntity("ir", "Shop app", Ids.now(), Ids.now(), titled = true)); app.db.dao().upsertMessage(MessageEntity("i1", "ir", "user", "build me a shop app", Ids.now())) }
        rule.runOnUiThread { vm().openChat("ir") }; rule.waitForIdle()
        rule.runOnUiThread {
            Iris.update("ir", Json.parseToJsonElement("""{"state":"running","steps":[{"id":"1","title":"Read the project","role":"Scout","status":"done","model":"small-mini","quick":true},
                {"id":"2","title":"Write the cart screen","role":"Coder","status":"running","model":"deep-coder"},{"id":"3","title":"Try the app","role":"Tester","status":"todo","model":""}],"map":{"things":9,"linked":12,"links":["login() is in Auth.kt","CartScreen calls TokenStore"]}}""").jsonObject)
        }
        rule.waitForIdle()
        assertEquals("Iris · 1 of 3 done", value("iris-strip-text")); assertEquals("Coder: Write the cart screen", value("iris-strip-now"))
        rule.onNodeWithTag("iris-strip-text", useUnmergedTree = true).performClick(); rule.waitForIdle()
        assertEquals("Map: 9 found, 12 links", value("iris-map"))
        screenAll("build/iris-strip.png")
        click("model-chip")
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("iris")); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("iris-models").fetchSemanticsNodes().isEmpty())
        click("iris-toggle")
        assertEquals(Iris.ID, vm().extras.activeTeam.value)
        assertEquals("big-pro + small-mini", value("iris-pair"))
        assertTrue("slim", rule.onNodeWithTag("iris", useUnmergedTree = true).fetchSemanticsNode().size.height < 90 * 3)
        screenAll("build/iris-sheet.png")
        click("iris-models"); assertTrue(text("Iris models")); screenAll("build/iris-models.png")
        click("iris-pick-strong"); click("iris-strong-pick-deep-coder")
        assertEquals("deep-coder", vm().extras.iris.value.strongModel)
        vm().extras.setActiveTeam(""); vm().extras.setIris(IrisSetup()); Iris.dismiss("ir")
    }
}
