package com.aura.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.ChatExport
import com.aura.agent.agent.DictationState
import com.aura.agent.agent.Dictation
import com.aura.agent.agent.SlashCommands
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.MyCommand
import com.aura.agent.data.ReplyStyles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The smaller features: export, the user's own commands, reply styles, pins, text size, find, offline sending and cancelling dictation. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FeaturesTest {
    private val m = Mock().start()
    private val app = Env.setup(m)

    @Test fun a_chat_exports_as_markdown_without_keys_or_tool_output() {
        val msgs = listOf(
            MessageEntity("1", "c", "user", "Build a notes app. My key is sk-ant-api03-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", 1),
            MessageEntity("2", "c", "assistant", "", 2, toolCalls = "[]"),
            MessageEntity("3", "c", "tool", "secret build output", 3, toolCallId = "a", toolName = "write_file", toolArgs = """{"path":"Notes.kt","content":"x"}"""),
            MessageEntity("4", "c", "tool", "ok", 4, toolCallId = "b", toolName = "bash", toolArgs = """{"command":"gradle build"}"""),
            MessageEntity("5", "c", "assistant", "Done: the app is in **Notes.kt**.", 5),
        )
        val md = ChatExport.markdown("Notes app", msgs, at = 0)
        assertTrue(md, md.startsWith("# Notes app\n") && md.contains("## You\n\nBuild a notes app.") && md.contains("## Zauric\n\nDone: the app is in **Notes.kt**."))
        assertFalse("keys are hidden", md.contains("sk-ant-api03"))
        assertFalse("tool output stays out", md.contains("secret build output"))
        assertTrue("one line for the run of steps", md.lines().count { it.startsWith("> ") } == 1)
        assertEquals("A b c.md", ChatExport.fileName("A/b:c"))
    }

    @Test fun the_users_own_commands_join_the_slash_list() {
        app.extras.myCommands.value.forEach { app.extras.removeCommand(it.name) }
        SlashCommands.custom = { app.extras.myCommands.value }
        assertEquals("/fix is built in", "/fix is already a built-in command", app.extras.saveCommand(MyCommand("fix", "x")))
        assertNotNull("a prompt is needed", app.extras.saveCommand(MyCommand("review", " ")))
        assertNull(app.extras.saveCommand(MyCommand("/Code Review", "Review like a senior engineer: bugs first.", "Careful review")))
        assertEquals("code-review", app.extras.myCommands.value.single().name)
        assertTrue(SlashCommands.suggest("/co").map { it.name }.containsAll(listOf("code", "code-review")))
        val (p, rest) = SlashCommands.parse("/code-review the login screen")
        assertEquals("code-review" to "the login screen", p!!.name to rest)
        assertTrue(SlashCommands.expand("/code-review the login screen").startsWith("[Profile: /code-review] Review like a senior engineer"))
        assertEquals("a built-in name is not taken by a longer one", "code", SlashCommands.parse("/code it").first!!.name)
        // renaming keeps one command
        assertNull(app.extras.saveCommand(MyCommand("review", "Review it."), oldName = "code-review"))
        assertEquals(listOf("review"), app.extras.myCommands.value.map { it.name })
        app.extras.removeCommand("review")
        assertTrue(app.extras.myCommands.value.isEmpty())
    }

    @Test fun styles_pins_text_size_and_find() {
        app.extras.setReplyStyle("concise")
        assertTrue("the style reaches the AI", app.runner.windowPrompt().contains(ReplyStyles.of("concise")!!.prompt))
        app.extras.setReplyStyle("nonsense")
        assertEquals("", app.extras.replyStyle.value)
        assertFalse(app.runner.windowPrompt().contains("Reply style:"))
        app.extras.setPinned("c1", true); app.extras.setPinned("c2", true); app.extras.setPinned("c1", false)
        assertEquals(setOf("c2"), app.extras.pinnedChats.value)
        app.extras.setPinned("c2", false)
        app.extras.setChatTextScale(3f)
        assertEquals(1.3f, app.extras.chatTextScale.value, 0.001f)
        app.extras.setChatTextScale(1f)
        val rows = listOf(MessageEntity("a", "c", "assistant", "The Login works now", 3), null, MessageEntity("t", "c", "tool", "login", 2), MessageEntity("u", "c", "user", "fix the login", 1))
        assertEquals("newest first, only what was said", listOf(0, 3), com.aura.agent.ui.findHits(rows, " LOGIN "))
        assertTrue(com.aura.agent.ui.findHits(rows, "  ").isEmpty())
        assertTrue(com.aura.agent.ui.findHits(rows, "nothing like it").isEmpty())
    }

    @Test fun a_message_without_network_waits_and_goes_out_later() {
        assertFalse("a phone with a network is not held back", com.aura.agent.agent.OfflineSend.noNetwork(app))
        app.extras.setOffline("gone-chat", true)
        assertEquals(setOf("gone-chat"), app.extras.offlineChats.value)
        assertEquals(1, com.aura.agent.agent.OfflineSend.flush(app))
        assertTrue("sent once, then forgotten", app.extras.offlineChats.value.isEmpty())
        app.runner.stop("gone-chat")
    }

    @Test fun the_x_on_the_voice_bar_takes_back_what_this_dictation_typed() {
        app.extras.setDictationEnhance(false); app.extras.setDictationContinuous(true)
        val e = FakeEngine()
        val d = Dictation(app, e, FakeStreams(), CoroutineScope(SupervisorJob() + Dispatchers.Default), { true }, 20)
        var box = "Make it blue."
        d.start({ o, n -> box = box.replace(o, n) }) { t -> box = (box.trimEnd() + " " + t).trim() }
        e.cb!!.onLevel(8f)
        assertTrue("the voice moves the bars", d.level.value > 0.7f)
        e.cb!!.onFinal("and add a dark mode")
        e.cb!!.onPartial("and also")
        assertTrue(box, box.startsWith("Make it blue.") && box.length > "Make it blue.".length)
        val gone = d.cancel()
        assertEquals(DictationState.Idle, d.state.value)
        assertEquals("", d.partial.value)
        assertEquals("only what was typed before the mic stays", "Make it blue.", com.aura.agent.ui.dropDictated(box, gone))
        assertEquals("nothing to take back", "keep", com.aura.agent.ui.dropDictated("keep", ""))
        app.extras.setDictationContinuous(false)
    }
}
