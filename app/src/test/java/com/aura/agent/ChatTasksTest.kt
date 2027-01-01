package com.aura.agent

import com.aura.agent.data.ChatTask
import com.aura.agent.data.ChatTasks
import com.aura.agent.data.TaskList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** The chat's task list: its rules (numbers, one task in progress, history), the store on disk, and the sandbox's copy coming back. */
class ChatTasksTest {
    private fun ok(r: Result<Pair<List<ChatTask>, ChatTask?>>) = r.getOrThrow()

    @Test fun tasks_are_numbered_ticked_one_at_a_time_and_keep_a_history() {
        var l = emptyList<ChatTask>()
        l = TaskList.create(l, "  Write   the page ", "index.html", "Writing the page", now = 10).getOrThrow().first
        l = TaskList.create(l, "Check the page", byYou = true, now = 11).getOrThrow().first
        assertEquals(listOf("1", "2"), l.map { it.id })
        assertEquals("Write the page", l[0].subject)
        assertEquals("Created by you", l[1].notes.single().text)
        assertTrue("no title, no task", TaskList.create(l, "   ").isFailure)
        l = ok(TaskList.update(l, "#1", status = "working", now = 12)).first
        l = ok(TaskList.update(l, "2", status = "in progress", now = 13)).first
        assertEquals("only one in progress", listOf(ChatTask.PENDING, ChatTask.WORKING), l.map { it.status })
        assertEquals("Paused while #2 is worked on", l[0].notes.last().text)
        l = ok(TaskList.update(l, "2", status = "done", note = "looks right", byYou = true, now = 14)).first
        assertEquals(listOf("Created by you", "Started by Zauric", "Done (ticked by you)", "looks right"), l[1].notes.map { it.text })
        assertEquals("1 of 2 done", TaskList.progress(l))
        assertTrue(TaskList.update(l, "9", status = "done").exceptionOrNull()!!.message!!.contains("the tasks are #1, #2"))
        assertTrue(TaskList.update(l, "1", status = "maybe").isFailure)
        val (renamed, t) = ok(TaskList.update(l, "1", subject = "Write the home page", description = "with a title"))
        assertEquals("Write the home page", t!!.subject)
        assertTrue(renamed[0].notes.map { it.text }.containsAll(listOf("Renamed by Zauric", "Description changed by Zauric")))
        assertEquals("3", TaskList.nextId(renamed))
        assertEquals(listOf("1"), ok(TaskList.update(renamed, "2", status = "deleted")).first.map { it.id })
        assertEquals(listOf("1"), TaskList.clearDone(renamed).map { it.id })
        val model = TaskList.forModel(renamed)
        assertTrue(model, model.contains("#1 [ ] Write the home page - with a title") && model.contains("#2 [x] Check the page (added by the user)") && model.endsWith("(1 of 2 done)"))
        assertTrue(TaskList.promptBlock(renamed).startsWith("THIS CHAT'S TASK LIST"))
        assertEquals("nothing open, nothing to say", "", TaskList.promptBlock(TaskList.clearDone(renamed).map { it.copy(status = ChatTask.DONE) }))
        assertEquals(TaskList.MAX, (1..TaskList.MAX + 5).fold(emptyList<ChatTask>()) { a, i -> TaskList.create(a, "t$i").getOrNull()?.first ?: a }.size)
    }

    @Test fun the_list_is_kept_on_disk_and_the_sandbox_copy_merges_in() {
        val dir = Files.createTempDirectory("tasks").toFile()
        try {
            val s = ChatTasks(dir)
            s.edit("c1") { TaskList.create(it, "Buy a domain", byYou = true, now = 5).getOrThrow().first }
            assertEquals("read back from disk", "Buy a domain", ChatTasks(dir).of("c1").single().subject)
            // the sandbox made #2 and paused #1; meanwhile the user added a task of their own, which also became #2 on the phone
            s.edit("c1") { TaskList.create(it, "Pick a color", byYou = true, now = 7).getOrThrow().first }
            val fromBox = ChatTask("2", "Write the page", createdAt = 6, updatedAt = 6)
            s.fromSandbox("c1", fromBox)
            assertEquals("the user's task moved to the next number", listOf("1" to "Buy a domain", "2" to "Write the page", "3" to "Pick a color"), s.of("c1").map { it.id to it.subject })
            s.fromSandbox("c1", fromBox.copy(status = ChatTask.WORKING))
            assertEquals(ChatTask.WORKING, s.of("c1")[1].status)
            s.fromSandbox("c1", null, deletedId = "1")
            assertEquals(listOf("2", "3"), s.of("c1").map { it.id })
            s.forget("c1")
            assertTrue(ChatTasks(dir).of("c1").isEmpty())
            assertFalse("no file left for an empty list", File(dir, "c1.json").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun the_sandbox_keeps_the_task_list_and_sends_each_change_back() {
        Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = Files.createTempDirectory("wtasks").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_tasks_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            assertTrue(o["done"]!!.jsonPrimitive.boolean)
            val tools = o["tools"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(tools.containsAll(listOf("task_create", "task_update", "task_list")))
            val r = o["results"]!!.jsonArray.map { it.jsonObject }
            fun d(i: Int) = r[i]["d"]!!.jsonPrimitive.content
            assertEquals("numbers go on after the user's task", "Task #2 created: Write the page", d(0))
            val first = com.aura.agent.data.TaskList.fromServer(r[0]["tasks"]!!.jsonArray[0].jsonObject)!!
            assertEquals("Writing the page" to "index.html with a title", first.active to first.description)
            // starting #3 pauses #2, and both come back to the phone
            val both = r[3]["tasks"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["status"]!!.jsonPrimitive.content }
            assertEquals(listOf("3" to "in_progress", "2" to "pending"), both)
            assertTrue(d(4), d(4).startsWith("Task #2 is completed") && d(4).contains("Next pending: #1 Buy a domain"))
            assertTrue(d(5), r[5]["err"]!!.jsonPrimitive.boolean && d(5).contains("no task #9"))
            assertTrue(r[6]["err"]!!.jsonPrimitive.boolean)
            assertEquals("1", r[7]["gone"]!!.jsonPrimitive.content)
            assertTrue(d(8), d(8).contains("#2 [x] Write the page") && d(8).contains("#3 [>] Check the page") && d(8).contains("(1 of 2 done)"))
            assertTrue(o["lives"].toString(), o["lives"]!!.jsonArray.isNotEmpty())
        } finally { dir.deleteRecursively() }
    }
}
