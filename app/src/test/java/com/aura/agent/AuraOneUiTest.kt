package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import com.aura.agent.net.AuraOne
import com.aura.agent.net.AuraRouter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A new user without any key: the chat is ready, the picker and Settings show the built-in model, and used up means no sending. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuraOneUiTest : UiBase() {
    private fun settle() = repeat(20) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun without_a_key_the_built_in_model_is_ready() {
        rule.mainClock.autoAdvance = false; settle()
        rule.onNodeWithText("Skip for now").performClick(); settle()
        val app = rule.activity.application as App; val store = app.store
        assertFalse(has("Connect a model first")); assertTrue(has(AuraOne.MODEL)); assertEquals(AuraOne.pair, store.current())
        rule.onNodeWithTag("model-chip", useUnmergedTree = true).performClick(); settle(); Thread.sleep(300); settle()
        assertTrue(has("Auto")); assertTrue(has("No account or key needed")); screenAll("build/aura-picker.png")
        rule.onNodeWithTag("aura-one", useUnmergedTree = true).performClick(); settle()
        // with a provider of your own it is still there, and yours is used when you pick it
        store.upsertProvider(Provider("p", "Mine", "https://x.example/v1", "k", models = listOf("m"), defaultModel = "m"))
        store.select("p", "m"); assertEquals("p", store.current()!!.first.id); assertFalse(store.candidates().any { it.first.id == AuraOne.ID })
        store.select(AuraOne.ID, AuraOne.MODEL); assertEquals(AuraOne.pair, store.current()); assertTrue(store.onAura())
        store.deleteProvider("p"); settle(); assertEquals(AuraOne.pair, store.current())
        rule.runOnUiThread { vm().go(Route.Settings) }; settle(); Thread.sleep(300); settle()
        screenAll("build/aura-settings.png")
        rule.runOnUiThread { vm().go(Route.Chat) }; settle()
        // used up: the message, and the button does nothing
        rule.runOnUiThread { repeat(3) { AuraRouter.shared!!.count() } }
        app.getSharedPreferences("aura_router", 0).edit().putInt("used", 28_800).commit(); AuraRouter.shared!!.refresh(); settle()
        assertTrue(has("Your quota has been exhausted. Please wait until"))
        rule.onNodeWithTag("input").performTextInput("hello"); settle()
        rule.onNodeWithTag("send").assertIsNotEnabled()
        screenAll("build/aura-spent.png")
    }
}
