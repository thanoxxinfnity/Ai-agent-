package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxPool
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Extras
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.SandboxConn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings > Cloud services: "Add sandbox" opens the same form (address, optional login), and more than one shows the free-one switch. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SandboxSettingsUiTest : UiBase() {
    private fun scrollTo(tag: String) { settingsList().performScrollToNode(hasTestTag(tag)); rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun a_second_sandbox_is_added_edited_and_removed() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val ex = vm().extras
        (rule.activity.application as App).store.setTheme("dark")
        ex.setSandboxUrl("https://one.example.com")
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        scrollTo("sandbox-add")
        assertTrue("one sandbox: nothing to choose yet", rule.onAllNodesWithTag("sandbox-pick-free").fetchSemanticsNodes().isEmpty())
        click("sandbox-add")
        scrollTo("sandbox-new-url")
        rule.onNodeWithTag("sandbox-new-url").performTextInput("ftp://two.example.com")
        scrollTo("sandbox-new-save"); click("sandbox-new-save")
        assertTrue(text("does not look like an address"))
        rule.onNodeWithTag("sandbox-new-url").performTextReplacement("one.example.com/")
        click("sandbox-new-save")
        assertTrue(text("already connected"))
        // any form is fine: no https:// is added for the user
        rule.onNodeWithTag("sandbox-new-url").performTextReplacement("two.example.com/")
        scrollTo("sandbox-new-name")
        rule.onNodeWithTag("sandbox-new-name").performTextInput("Build box")
        scrollTo("sandbox-form")
        screenAll("build/sandbox-add.png")
        // no login: username and password stay empty, which is fine
        scrollTo("sandbox-new-save"); click("sandbox-new-save")
        val added = ex.extraSandboxes.value.single()
        assertEquals("Build box", added.name); assertEquals("https://two.example.com", added.url); assertNull(added.auth())
        assertEquals(listOf("Sandbox 1", "Build box"), ex.allSandboxes().map { it.name })
        // with two, the first can be named and "a free one without asking" appears
        scrollTo("sandbox-name")
        scrollTo("sandbox-pick-free")
        click("sandbox-pick-free")
        assertEquals("free", ex.sandboxPick.value)
        scrollTo("sandbox-item")
        screenAll("build/sandbox-list.png")
        // edit: a login is added
        click("sandbox-edit")
        scrollTo("sandbox-new-user"); rule.onNodeWithTag("sandbox-new-user").performTextInput("me")
        scrollTo("sandbox-new-pass"); rule.onNodeWithTag("sandbox-new-pass").performTextInput("pw-123456")
        scrollTo("sandbox-new-save"); click("sandbox-new-save")
        assertEquals("me" to "pw-123456", ex.extraSandboxes.value.single().auth())
        // remove asks once more
        scrollTo("sandbox-remove"); click("sandbox-remove")
        assertTrue(ex.extraSandboxes.value.isNotEmpty())
        scrollTo("sandbox-remove-confirm"); click("sandbox-remove-confirm")
        assertTrue(ex.extraSandboxes.value.isEmpty())
        assertTrue(rule.onAllNodesWithTag("sandbox-pick-free").fetchSemanticsNodes().isEmpty())
    }
}

/** The question in the chat: each sandbox with free / busy, a tap or a typed answer picks one. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SandboxAskUiTest : UiBase() {
    @Test fun the_user_picks_a_sandbox_by_tap_or_by_typing() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        app.store.setTheme("dark")
        app.extras.setSandboxUrl("https://one.example.com")
        app.extras.saveSandbox(SandboxConn("b", "Build box", "https://two.example.com"))
        app.extras.setSandboxPick("ask")
        val busy = mutableMapOf(Extras.MAIN_SANDBOX to 2, "b" to 0)
        app.sandboxes.probe = { sb -> (busy[sb.id] ?: 0) to null }
        runBlocking {
            app.db.dao().upsertChat(ChatEntity("sb-chat", "Ship the app", Ids.now(), Ids.now(), titled = true))
            app.db.dao().upsertMessage(MessageEntity("sb1", "sb-chat", "user", "ship it", Ids.now()))
            app.db.dao().upsertChat(ChatEntity("other-chat", "Other work", Ids.now() - 5000, Ids.now() - 5000, titled = true))
        }
        rule.runOnUiThread { vm().openChat("sb-chat") }; rule.waitForIdle()

        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        val first = GlobalScope.async(Dispatchers.IO) { app.sandboxes.forChat("sb-chat") }
        assertTrue(text("Which sandbox should this task use?"))
        assertTrue(text("Busy with 2 tasks")); assertTrue(text("Free")); assertTrue(text("two.example.com"))
        screenAll("build/sandbox-ask.png")
        // in another chat, a line leads back to the question
        rule.runOnUiThread { vm().openChat("other-chat") }; rule.waitForIdle()
        assertTrue(text("is waiting: which sandbox?"))
        rule.onNodeWithTag("sandbox-ask-elsewhere").performClick(); rule.waitForIdle()
        assertTrue(text("Which sandbox should this task use?"))
        rule.onAllNodesWithTag("sandbox-option").filterToOne(hasText("Sandbox 1", substring = true)).performClick(); rule.waitForIdle()
        assertEquals("the busy one, because the user chose it", Extras.MAIN_SANDBOX, runBlocking { first.await() }!!.id)
        assertFalse(text("Which sandbox should this task use?"))

        // typed in the message box: "jo khali hai" picks the free one and is not sent as a message
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        val second = GlobalScope.async(Dispatchers.IO) { app.sandboxes.forChat("sb-chat") }
        assertTrue(text("Which sandbox should this task use?"))
        rule.onNodeWithTag("input").performTextInput("jo khali hai")
        rule.onNodeWithTag("send").performClick(); rule.waitForIdle()
        assertEquals("b", runBlocking { second.await() }!!.id)
        val msgs = runBlocking { app.db.dao().messagesOnce("sb-chat") }
        assertFalse("the answer is not a chat message", msgs.any { it.content == "jo khali hai" })
        assertNull(app.sandboxes.ask.value)
        app.sandboxes.probe = SandboxPool(app).probe
    }
}
