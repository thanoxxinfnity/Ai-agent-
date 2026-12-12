package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp

/** Settings > Environment variables: every key the sandbox gets, by name only; the user's own are added, edited and deleted. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EnvVarsUiTest : UiBase() {
    private val value = "postgres://user:SECRETVALUE99@db.example.com/app"

    @Test fun variables_are_listed_by_name_added_edited_and_deleted() {
        fun settle() = rule.waitForIdle()
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); settle() }
        val ex = vm().extras
        ex.envVars.value.forEach { ex.removeEnv(it.id) }
        ex.setSandboxKeys(true)
        vm().store.setGithub("gho_APPTOKEN_123456", "octo")
        rule.runOnUiThread { vm().go(Route.Settings) }; settle()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("env-add")); settle()
        assertTrue(text("GITHUB_TOKEN")); assertTrue(text("never the values"))
        rule.onNodeWithTag("env-add").performClick(); settle()
        rule.onNodeWithTag("env-name").performTextInput("2bad")
        rule.onNodeWithTag("env-value").performTextInput(value)
        rule.onNodeWithTag("env-save").performClick(); settle()
        assertTrue("a bad name is refused", text("not starting with a digit")); assertTrue(ex.envVars.value.isEmpty())
        rule.onNodeWithTag("env-name").performTextClearance(); rule.onNodeWithTag("env-name").performTextInput("DATABASE_URL")
        rule.onNodeWithTag("env-save").performClick(); settle()
        assertEquals(listOf("DATABASE_URL" to value), ex.envVars.value.map { it.name to it.value })
        assertTrue(text("DATABASE_URL")); assertTrue(text("Your variable"))
        assertFalse("the value is never drawn on screen", text("SECRETVALUE99"))
        rule.onNodeWithTag("env-edit").performClick(); settle()
        assertTrue(text("leave empty to keep it"))
        rule.onNodeWithTag("env-save").performClick(); settle()
        assertEquals("editing without a new value keeps it", value, ex.envVars.value.single().value)
        rule.onNodeWithTag("env-delete").performClick(); settle()
        assertTrue(ex.envVars.value.isEmpty())
        vm().store.setGithub("", "")
    }
}

/** Pictures of the section and its dialog (build/env-vars.png, build/env-dialog.png), drawn on their own, for a look by eye. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EnvVarsShot : UiBase() {
    @Test fun the_section_and_its_dialog() {
        rule.mainClock.autoAdvance = false
        fun settle() { repeat(15) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
        settle()
        val ex = vm().extras
        ex.envVars.value.forEach { ex.removeEnv(it.id) }
        ex.setSandboxKeys(true)
        vm().store.setGithub("gho_APPTOKEN_123456", "octo")
        ex.upsertEnv(com.aura.agent.data.EnvVar("a", "DATABASE_URL", "postgres://x"))
        ex.upsertEnv(com.aura.agent.data.EnvVar("b", "STRIPE_SECRET_KEY", "sk_test_x"))
        rule.runOnUiThread {
            rule.activity.setContent {
                com.aura.agent.ui.AuraTheme(false) {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(com.aura.agent.ui.A.bg).padding(18.dp)) {
                        com.aura.agent.ui.Section("Environment variables") { com.aura.agent.ui.EnvSection(vm()) }
                    }
                }
            }
        }
        settle(); Thread.sleep(300); settle()
        assertEquals(4, rule.onAllNodesWithTag("env-row").fetchSemanticsNodes().size)
        screenAll("build/env-vars.png")
        rule.onAllNodesWithTag("env-add")[0].performClick(); settle()
        rule.onNodeWithTag("env-name").performTextInput("OPENAI_API_KEY"); settle()
        screenAll("build/env-dialog.png")
        vm().store.setGithub("", "")
    }
}
