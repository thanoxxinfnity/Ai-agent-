package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.DictationState
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The voice bar, find in chat, branch from here, pins, sharing to Zauric and the Settings for commands, styles and text size. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeaturesUiTest : UiBase() {
    private fun skip() { if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() } }

    private fun chat(): App {
        skip()
        // the screen's model may still hold the app of an earlier test in this class: the chat goes where the screen reads
        val app = vm().appRef
        runBlocking {
            val dao = app.db.dao()
            dao.upsertChat(ChatEntity("f-chat", "Login screen", Ids.now(), Ids.now(), titled = true))
            dao.upsertMessage(MessageEntity("f1", "f-chat", "user", "make a login screen", Ids.now() - 4000))
            dao.upsertMessage(MessageEntity("f2", "f-chat", "assistant", "Here is the login screen with a password field.", Ids.now() - 3000))
            dao.upsertMessage(MessageEntity("f3", "f-chat", "user", "now add a signup screen", Ids.now() - 2000))
            dao.upsertMessage(MessageEntity("f4", "f-chat", "assistant", "Added the signup screen next to the login screen.", Ids.now() - 1000))
        }
        rule.runOnUiThread { vm().openChat("f-chat") }; rule.waitForIdle()
        val shown = text("Added the signup screen")
        if (!shown) screenAll("build/find-chat-missing.png")
        assertTrue("the chat is shown", shown)
        return app
    }

    @Test fun the_voice_bar_shows_while_listening_with_the_words_typed_out() {
        skip()
        val d = vm().dictation
        rule.runOnUiThread { d.state.value = DictationState.Listening; d.partial.value = "build me a"; d.level.value = 0.8f }
        rule.waitForIdle()
        rule.onNodeWithTag("voice-bar").assertExists()
        rule.onNodeWithTag("mic-cancel").assertExists(); rule.onNodeWithTag("mic-wave").assertExists(); rule.onNodeWithTag("mic-stop").assertExists()
        rule.onNodeWithTag("send").assertExists()
        assertTrue("the words appear as they are heard", text("build me a"))
        screenAll("build/voice-bar.png")
        rule.onNodeWithTag("mic-cancel").performClick(); rule.waitForIdle()
        assertEquals(DictationState.Idle, d.state.value)
        rule.onNodeWithTag("mic").assertExists()
        assertTrue(rule.onAllNodesWithTag("voice-bar").fetchSemanticsNodes().isEmpty())
    }

    @Test fun find_branch_pin_and_export_from_the_chat_menu() {
        val app = chat()
        rule.onNodeWithTag("chat-menu").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("menu-find").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("find-input").performTextInput("login screen")
        rule.waitForIdle()
        rule.onNodeWithTag("find-count", useUnmergedTree = true).assertTextEquals("1 of 3")
        rule.onNodeWithTag("find-next").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("find-count", useUnmergedTree = true).assertTextEquals("2 of 3")
        rule.onNodeWithTag("find-hit").assertExists()
        screenAll("build/find-in-chat.png")
        rule.onNodeWithTag("find-close").performClick(); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("find-bar").fetchSemanticsNodes().isEmpty())
        // pin from the chat menu
        rule.onNodeWithTag("chat-menu").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("menu-pin").performClick(); rule.waitForIdle()
        assertTrue("f-chat" in vm().extras.pinnedChats.value)
        vm().extras.setPinned("f-chat", false)
        // branch from the second message: a new chat with what came before it, the message back in the box
        rule.onAllNodesWithTag("user-bubble").filter(hasText("now add a signup screen", substring = true)).onFirst().performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithTag("menu-branch-here").performClick(); rule.waitForIdle()
        val end = System.currentTimeMillis() + 5000
        while (vm().currentId.value == "f-chat" && System.currentTimeMillis() < end) { Thread.sleep(50); rule.waitForIdle() }
        val branch = vm().currentId.value!!
        assertNotEquals("f-chat", branch)
        rule.onNodeWithTag("input").assertTextContains("now add a signup screen")
        val copied = runBlocking { app.db.dao().messagesOnce(branch) }
        assertEquals(listOf("make a login screen", "Here is the login screen with a password field."), copied.map { it.content })
        assertEquals("the original is kept", 4, runBlocking { app.db.dao().messagesOnce("f-chat") }.size)
    }

    @Test fun text_shared_from_another_app_waits_in_a_new_chat() {
        skip()
        rule.runOnUiThread { vm().shareIn("https://example.com/article worth reading", emptyList()) }
        rule.waitForIdle()
        assertNull(vm().currentId.value)
        rule.onNodeWithTag("input").assertTextContains("https://example.com/article worth reading")
        // the same through the share sheet's intent
        rule.runOnUiThread { vm().prefill.value = null }
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "shared words")
        rule.runOnUiThread { rule.activity.handle(i) }; rule.waitForIdle()
        rule.onNodeWithTag("input").assertTextContains("shared words")
    }

    @Test fun settings_have_my_commands_reply_style_and_text_size() {
        skip()
        val ex = vm().extras
        ex.myCommands.value.forEach { ex.removeCommand(it.name) }
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        settingsList().performScrollToNode(hasTestTag("cmd-new")); rule.waitForIdle()
        rule.onNodeWithTag("cmd-new").performClick(); rule.waitForIdle()
        settingsList().performScrollToNode(hasTestTag("cmd-name"))
        rule.onNodeWithTag("cmd-name").performTextInput("review")
        rule.onNodeWithTag("cmd-prompt").performTextInput("Review this like a senior engineer.")
        settingsList().performScrollToNode(hasTestTag("cmd-save"))
        rule.onNodeWithTag("cmd-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("review"), ex.myCommands.value.map { it.name })
        settingsList().performScrollToNode(hasTestTag("style-concise")); rule.waitForIdle()
        rule.onNodeWithTag("style-concise").performClick(); rule.waitForIdle()
        assertEquals("concise", ex.replyStyle.value)
        settingsList().performScrollToNode(hasTestTag("text-size-large")); rule.waitForIdle()
        rule.onNodeWithTag("text-size-large").performClick(); rule.waitForIdle()
        assertEquals(1.12f, ex.chatTextScale.value, 0.001f)
        screenAll("build/settings-answers.png")
        ex.setReplyStyle(""); ex.setChatTextScale(1f)
        // the command is offered when "/" is typed
        rule.runOnUiThread { vm().go(Route.Chat) }; rule.waitForIdle()
        rule.onNodeWithTag("input").performTextInput("/rev")
        rule.waitForIdle()
        // (the screen's model may hold an earlier test's app: the commands are read from the one the screen saved them in)
        com.aura.agent.agent.SlashCommands.custom = { ex.myCommands.value }
        rule.onNodeWithTag("input").performTextClearance()
        rule.onNodeWithTag("input").performTextInput("/rev")
        rule.waitForIdle()
        screenAll("build/slash-mine.png")
        rule.onNodeWithTag("slash-review").assertExists()
        ex.removeCommand("review")
    }
}
