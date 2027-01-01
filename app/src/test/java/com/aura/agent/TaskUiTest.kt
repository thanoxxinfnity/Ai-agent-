package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.ChatTask
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.TaskList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The task list in the chat: a strip above the message box, the Tasks sheet with tick boxes, a task's own page and the agent's tools. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskUiTest : UiBase() {
    @Test fun the_ai_plans_in_tasks_and_the_user_ticks_adds_and_edits_them() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        app.store.setTheme("dark")
        runBlocking {
            app.db.dao().upsertChat(ChatEntity("task-chat", "Make a site", Ids.now(), Ids.now(), titled = true))
            app.db.dao().upsertMessage(MessageEntity("tk1", "task-chat", "user", "make me a site", Ids.now()))
        }
        app.tasks.forget("task-chat")
        rule.runOnUiThread { vm().openChat("task-chat") }; rule.waitForIdle()
        assertTrue("no strip without tasks", rule.onAllNodesWithTag("task-strip").fetchSemanticsNodes().isEmpty())
        // the agent writes its plan with its tools
        val ctx = com.aura.agent.agent.ToolCtx(app, "task-chat", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"))
        fun tool(name: String, json: String) = com.aura.agent.agent.ToolsTasks.run(ctx, name, kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject)
        assertEquals("Task #1 created: Write the page", tool("task_create", """{"subject":"Write the page","active_form":"Writing the page"}"""))
        tool("task_create", """{"subject":"Check it on a phone","description":"open it at 400px wide"}""")
        assertTrue(tool("task_update", """{"id":"1","status":"in_progress"}""").startsWith("Task #1 is in progress"))
        assertTrue(text("Writing the page"))
        rule.onNodeWithTag("task-strip-count", useUnmergedTree = true).assertTextEquals("0/2")
        screenAll("build/task-strip.png")
        // tapped, the strip opens into the checklist; "All tasks" opens the sheet
        rule.onNodeWithTag("task-strip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("task-strip-list").assertExists()
        assertTrue(text("Check it on a phone"))
        screenAll("build/task-strip-open.png")
        rule.onNodeWithTag("task-strip-open").performClick(); rule.waitForIdle()
        assertTrue(text("0 of 2 done"))
        screenAll("build/tasks-sheet.png")
        // the user ticks the first task and adds one of their own
        rule.onNodeWithTag("task-check-1").performClick(); rule.waitForIdle()
        assertTrue(text("1 of 2 done"))
        rule.onNodeWithTag("task-add-field").performTextInput("Buy a domain")
        rule.onNodeWithTag("task-add").performClick(); rule.waitForIdle()
        assertTrue(text("added by you"))
        val l = app.tasks.of("task-chat")
        assertEquals(listOf("Write the page" to ChatTask.DONE, "Check it on a phone" to ChatTask.PENDING, "Buy a domain" to ChatTask.PENDING), l.map { it.subject to it.status })
        assertTrue("the AI reads what the user did", tool("task_list", "{}").contains("#3 [ ] Buy a domain (added by the user)"))
        // a task's own page: status, description and history
        rule.onNodeWithTag("tasks-sheet").performScrollToNode(hasTestTag("task-2"))
        rule.onNodeWithTag("task-2").performClick(); rule.waitForIdle()
        assertTrue(text("Task #2") && text("ACTIVITY") && text("Created by Zauric"))
        rule.onNodeWithTag("task-status-in_progress").performClick(); rule.waitForIdle()
        assertTrue(text("Started by you"))
        screenAll("build/task-detail.png")
        rule.onNodeWithTag("task-desc").performTextClearance()
        rule.onNodeWithTag("task-desc").performTextInput("open it at 360px wide")
        rule.onNodeWithTag("task-detail").performScrollToNode(hasTestTag("task-save"))
        rule.onNodeWithTag("task-save").performClick(); rule.waitForIdle()
        assertEquals("open it at 360px wide", app.tasks.of("task-chat")[1].description)
        rule.onNodeWithTag("task-clear-done").performClick(); rule.waitForIdle()
        assertEquals(listOf("2", "3"), app.tasks.of("task-chat").map { it.id })
        assertTrue("open tasks go into the AI's instructions", TaskList.promptBlock(app.tasks.of("task-chat")).contains("#2 [>] Check it on a phone"))
        app.tasks.forget("task-chat")
        app.store.setTheme("system")
    }
}
