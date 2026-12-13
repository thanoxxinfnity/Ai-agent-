package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.ThinkMode
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The chat's 3-dots menu in groups with an icon of its own per item, and the model sheet with the effort and plan mode in it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuUiTest : UiBase() {
    private fun open(): App {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        app.store.setTheme("dark")
        runBlocking {
            app.db.dao().upsertChat(ChatEntity("menu-chat", "GitHub Repo Setup and Build", Ids.now(), Ids.now(), titled = true))
            app.db.dao().upsertMessage(MessageEntity("mu1", "menu-chat", "user", "set up the build", Ids.now()))
            app.db.dao().upsertMessage(MessageEntity("ma1", "menu-chat", "assistant", "Done: the workflow builds the APK on every push.", Ids.now()))
        }
        rule.runOnUiThread { vm().openChat("menu-chat") }; rule.waitForIdle()
        return app
    }

    @Test fun the_chat_menu_is_grouped_with_its_own_icons() {
        open()
        rule.onNodeWithTag("chat-menu").performClick(); rule.waitForIdle()
        for (t in listOf("menu-add-repo", "menu-new-repo", "menu-folders", "menu-project", "menu-branch", "menu-voice", "menu-worklog", "menu-notes", "menu-context", "menu-usage"))
            rule.onNodeWithTag(t).assertExists()
        screenAll("build/chat-menu.png")
        rule.onNodeWithTag("menu-usage").performClick(); rule.waitForIdle()
        assertTrue("the item still opens its page", text("Usage"))
    }

    @Test fun the_model_sheet_holds_the_effort_and_plan_first() {
        val app = open()
        app.store.setThinkMode(ThinkMode.HIGH)
        rule.onNodeWithTag("model-chip").performClick(); rule.waitForIdle()
        assertTrue(text("EFFORT")); assertTrue(text("Plan first"))
        screenAll("build/model-sheet.png")
        rule.onNodeWithTag("plan-toggle").performClick(); rule.waitForIdle()
        assertTrue(vm().extras.planOn("menu-chat"))
        rule.onNodeWithTag("plan-chip").assertExists()
        rule.onNodeWithTag("plan-chip").performClick(); rule.waitForIdle()
        assertFalse("tapping the Plan chip turns plan mode off", vm().extras.planOn("menu-chat"))
        rule.onNodeWithTag("chat-menu").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("menu-usage").assertExists()
        screenAll("build/chat-menu-dark.png")
        app.store.setTheme("system")
    }
}
