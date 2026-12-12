package com.aura.agent

import com.aura.agent.agent.StepView
import org.junit.Assert.*
import org.junit.Test

/** The Summary sheet's titles and the diffs it shows for files the AI wrote or changed. */
class StepViewTest {
    @Test fun a_new_file_is_all_added_lines() {
        val d = StepView.diffs("write_file", """{"path":"app/src/Keys.kt","content":"package a\n\nobject Keys\n"}""").single()
        assertTrue(d.created); assertEquals("Keys.kt", d.name); assertEquals(3, d.added); assertEquals(0, d.removed)
        assertEquals(listOf('+', '+', '+'), d.lines.map { it.kind }); assertEquals(listOf(1, 2, 3), d.lines.map { it.no })
        assertEquals("Created Keys.kt", StepView.title("write_file", """{"path":"app/src/Keys.kt","content":"x"}""", false))
    }

    @Test fun an_edit_keeps_the_shared_lines_as_context() {
        val args = """{"path":"Main.kt","search":"fun a() {\n    old()\n}","replace":"fun a() {\n    new()\n    more()\n}"}"""
        val d = StepView.diffs("edit_file_diff", args).single()
        assertFalse(d.created); assertEquals(2, d.added); assertEquals(1, d.removed)
        assertEquals(listOf(' ' to "fun a() {", '-' to "    old()", '+' to "    new()", '+' to "    more()", ' ' to "}"), d.lines.map { it.kind to it.text })
        assertEquals("Edited Main.kt", StepView.title("edit_file_diff", args, false))
    }

    @Test fun many_files_and_other_steps() {
        val many = """{"files":[{"path":"a.txt","content":"1"},{"path":"b/c.txt","content":"2\n3"}]}"""
        assertEquals(listOf("a.txt" to 1, "c.txt" to 2), StepView.diffs("github_write_files", many).map { it.name to it.added })
        assertEquals("Wrote 2 files", StepView.title("github_write_files", many, false))
        assertEquals("Ran ./gradlew test", StepView.title("cloud_exec", """{"command":"./gradlew test"}""", false))
        assertEquals("Running npm i", StepView.title("bash", """{"command":"npm i"}""", true))
        assertTrue(StepView.diffs("cloud_exec", """{"command":"ls"}""").isEmpty())
        assertTrue(StepView.diffs("write_file", "not json").isEmpty())
        assertEquals(StepView.Mark.TERMINAL, StepView.mark("cloud_exec")); assertEquals(StepView.Mark.SEARCH, StepView.mark("web_search"))
        assertEquals(StepView.Mark.GITHUB, StepView.mark("github_create_pr")); assertEquals(StepView.Mark.OTHER, StepView.mark("weird_tool"))
    }
}
