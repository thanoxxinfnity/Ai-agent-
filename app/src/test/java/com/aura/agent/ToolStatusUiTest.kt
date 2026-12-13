package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The working row of the chat (the old thinking box) shows what the running tool works on, and how a slow network is retried. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ToolStatusUiTest : UiBase() {
    @Test fun the_working_row_shows_the_tool_and_the_retry_line() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val r = vm().runner
        val app = rule.activity.application as App
        kotlinx.coroutines.runBlocking {
            app.db.dao().upsertChat(com.aura.agent.data.ChatEntity("chat-status", "Video", com.aura.agent.data.Ids.now(), com.aura.agent.data.Ids.now()))
            app.db.dao().upsertMessage(com.aura.agent.data.MessageEntity(com.aura.agent.data.Ids.id(), "chat-status", "user", "what is in https://youtu.be/dQw4w9WgXcQ", com.aura.agent.data.Ids.now()))
        }
        rule.runOnUiThread { vm().openChat("chat-status") }; rule.waitForIdle()
        r.status.value = "Reading the YouTube video"; r.statusDetail.value = "youtu.be/dQw4w9WgXcQ"
        r.active.value = setOf("chat-status")
        assertTrue(text("Reading the YouTube video"))
        rule.onNodeWithTag("thinking-bubbles").assertExists()   // the moving bubbles, not a spark
        rule.onNodeWithTag("working-detail").assertTextEquals("youtu.be/dQw4w9WgXcQ")
        r.statusDetail.value = "Slow network: trying the video again (2 of 3)"
        assertTrue(text("Slow network: trying the video again (2 of 3)"))
        r.status.value = "Thinking"; r.statusDetail.value = ""
        rule.waitForIdle()
        assertTrue("a blank detail draws no line", rule.onAllNodesWithTag("working-detail").fetchSemanticsNodes().isEmpty())
        r.active.value = emptySet(); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("working").fetchSemanticsNodes().isEmpty())
    }
}
