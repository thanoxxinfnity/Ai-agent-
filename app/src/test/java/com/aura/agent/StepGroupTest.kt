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

    /** window mode stores an empty assistant turn (only the tool call) before every step; it shows nothing and must not split the run */
    @Test fun emptyTurnsBetweenStepsDoNotSplitTheRun() {
        fun call(id: String) = MessageEntity(id, "c", "assistant", "", 1L, toolCalls = "[]")
        fun bash(id: String) = MessageEntity(id, "c", "tool", "ok", 1L, toolName = "bash", toolArgs = "{\"command\":\"cd ~/app && ls\"}")
        val note = MessageEntity("n", "c", "note", "go on", 1L)
        val msgs = listOf(user("u1"), call("x1"), bash("a"), call("x2"), bash("b"), note, call("x3"), bash("c"), call("x4"), bash("d"), call("x5"), bash("e"),
            MessageEntity("t", "c", "assistant", "Done.", 1L))
        val rows = ChatRow.build(msgs, emptySet())
        assertEquals(listOf("u1", "steps-a", "t"), rows.map { it.key })
        val steps = (rows[1] as ChatRow.Steps).steps
        assertEquals(5, steps.size)
        assertEquals("Ran 5 commands", com.aura.agent.agent.StepSummary.title(steps.map { it.toolName.orEmpty() to it.toolArgs }))
        // an empty turn that is streaming or thinking right now is shown, and so splits the run
        assertEquals(listOf("u1", "steps-a", "x2", "steps-b", "t"), ChatRow.build(msgs, setOf("x2")).map { it.key })
        // reasoning between steps belongs to the run: one line in the chat, and the reasoning is read in its sheet
        val thought = msgs.map { if (it.id == "x3") it.copy(thinking = "checking the folder") else it }
        assertEquals(listOf("u1", "steps-a", "t"), ChatRow.build(thought, emptySet()).map { it.key })
        assertEquals(listOf("a", "b", "x3", "c", "d", "e"), (ChatRow.build(thought, emptySet())[1] as ChatRow.Steps).steps.map { it.id })
        // while it is being written it is on screen, and a turn that only reasoned, with no step, keeps its card
        assertEquals(listOf("u1", "steps-a", "x3", "steps-c", "t"), ChatRow.build(thought, setOf("x3")).map { it.key })
        assertEquals(listOf("u1", "x3"), ChatRow.build(listOf(user("u1"), thought.first { it.id == "x3" }), emptySet()).map { it.key })
        // every step with its reasoning: still one line, with the same key before and after the first step came
        val each = (1..4).flatMap { listOf(call("y$it").copy(thinking = "step $it"), bash("z$it")) }
        assertEquals(listOf("steps-z1"), ChatRow.build(each, emptySet()).map { it.key })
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
