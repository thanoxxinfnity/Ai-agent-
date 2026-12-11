package com.aura.agent

import com.aura.agent.agent.Tools
import com.aura.agent.data.MessageEntity
import com.aura.agent.ui.ChatRow
import org.junit.Assert.*
import org.junit.Test

class StepGroupTest {
    private fun tool(id: String, err: Boolean = false) = MessageEntity(id, "c", "tool", "ok", 1L, toolName = "github_read_file", isError = err)
    private fun user(id: String) = MessageEntity(id, "c", "user", "hi", 1L)

    @Test fun everyRunOfFinishedStepsFoldsIntoOneLine() {
        val msgs = listOf(user("u1"), tool("a"), tool("b"), tool("c"), tool("d"), user("u2"), tool("e"), tool("f"), user("u3"), tool("g"))
        val rows = ChatRow.build(msgs, emptySet())
        assertEquals(listOf("u1", "steps-a", "u2", "steps-e", "u3", "steps-g"), rows.map { it.key })
        assertEquals(4, (rows[1] as ChatRow.Steps).steps.size)
    }

    @Test fun runningStepStaysOutsideTheGroup() {
        val msgs = listOf(tool("a"), tool("b"), tool("c"), tool("d"))
        val rows = ChatRow.build(msgs, setOf("d"))
        assertEquals(listOf("steps-a", "d"), rows.map { it.key })
    }

    @Test fun theLineSaysWhatWasDoneLikeAPerson() {
        val t = { n: String, a: String? -> n to a }
        assertEquals("Ran 3 commands, read 2 files", com.aura.agent.agent.StepSummary.title(listOf(
            t("cloud_exec", null), t("github_read_file", null), t("cloud_exec", null), t("read_lines", null), t("termux_run", null))))
        assertEquals("Searched the web: kotlin flow", com.aura.agent.agent.StepSummary.title(listOf(t("web_search", """{"query":"kotlin flow"}"""))))
        assertEquals("Edited 1 file, searched once", com.aura.agent.agent.StepSummary.title(listOf(t("edit_file_diff", null), t("web_search", null))))
    }

    @Test fun detailShowsTheFileOrCommand() {
        assertEquals("app/Main.kt", Tools.detail("github_read_file", """{"repo":"o/r","path":"app/Main.kt"}"""))
        assertEquals("./gradlew build", Tools.detail("cloud_exec", """{"command":"./gradlew build\nmore"}"""))
        assertEquals("", Tools.detail("x", "not json"))
        assertEquals("", Tools.detail("x", null))
    }
}
