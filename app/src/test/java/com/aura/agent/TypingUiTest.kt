package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.ui.Typewriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A new answer is typed out letter by letter with a caret; an answer that was there already shows whole, and the setting turns it off. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class TypingUiTest : UiBase() {
    private val long = "NEW ANSWER " + (1..80).joinToString(" ") { "word$it" } + " THE END"

    private fun caret() = rule.onAllNodesWithText(Typewriter.CARET, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** moves the paused clock on until [ok] holds (Room's update reaches the screen between the steps) */
    private fun until(maxMs: Long, ok: () -> Boolean): Boolean {
        var spent = 0L
        while (spent < maxMs) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            rule.mainClock.advanceTimeBy(16); spent += 16
            if (ok()) return true
        }
        return false
    }

    private fun open(chat: String, typing: Boolean): App {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val app = rule.activity.application as App
        app.store.setTypingEffect(typing)
        runBlocking {
            app.db.dao().upsertChat(ChatEntity(chat, "Typing", Ids.now(), Ids.now(), titled = true))
            app.db.dao().upsertMessage(MessageEntity("$chat-u", chat, "user", "tell me a story", Ids.now()))
            app.db.dao().upsertMessage(MessageEntity("$chat-old", chat, "assistant", "OLD ANSWER shown whole", Ids.now()))
        }
        rule.runOnUiThread { vm().openChat(chat) }; rule.waitForIdle()
        return app
    }

    @Test fun a_new_answer_is_typed_out_and_an_old_one_is_not() {
        val app = open("type-1", true)
        screenAll("build/typing-open.png")
        assertTrue(text("OLD ANSWER shown whole")); assertFalse("nothing is being typed", caret())
        rule.mainClock.autoAdvance = false
        runBlocking { app.db.dao().upsertMessage(MessageEntity("type-1-new", "type-1", "assistant", long, Ids.now() + 50)) }
        assertTrue("typing starts", until(3000) { caret() && has("NEW ANSWER") })
        assertFalse("not all at once", has("THE END"))
        assertTrue("it finishes within a few seconds", until(8000) { has("THE END") && !caret() })
        assertTrue(Typewriter.isDone("type-1-new"))
        rule.mainClock.autoAdvance = true
    }
}
