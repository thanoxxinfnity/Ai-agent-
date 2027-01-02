package com.aura.agent

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.CoreCode
import com.aura.agent.agent.CoreGuard
import com.aura.agent.agent.Lessons
import com.aura.agent.agent.RunState
import com.aura.agent.agent.ThinkMode
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * CoreCode, the most precise way to write code: only with the strongest models, no step limit but hard brakes against loops, the
 * strictest rules, never "done" before a real check passed, and a review of its own changes before the final answer.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CoreCodeTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    private fun reset() {
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.extras.teams.value.forEach { app.extras.removeTeam(it.id) }
        app.extras.setActiveTeam("")
        app.store.setAuto(false); app.store.setCoreCode(false); app.store.setThinkMode(ThinkMode.DEFAULT)
    }

    private fun text(t: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(t)}}}]}\n\ndata: [DONE]\n\n")

    private fun tool(name: String, args: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c${System.nanoTime()}\",\"function\":{\"name\":\"$name\",\"arguments\":${JsonPrimitive(args)}}}]}}]}\n\ndata: [DONE]\n\n")

    @Test fun only_the_strongest_models_run_corecode() {
        reset()
        for (m in listOf("claude-fable-5-2", "claude-opus-5-5", "gpt-6.3-ultra", "gemini-2.5-pro", "deepseek-r1")) assertTrue(m, CoreCode.supports(m))
        for (m in listOf("gpt-4o-mini", "llama-3-8b", "gemini-flash-lite", "")) assertFalse(m, CoreCode.supports(m))
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("claude-fable-5-2", "small-mini"), defaultModel = "small-mini"))
        app.store.select("pa", "small-mini")
        app.store.setCoreCode(true)
        assertFalse("a quick model cannot run it", CoreCode.available(app.store, null))
        assertEquals("the chat keeps its own effort", ThinkMode.DEFAULT, CoreCode.mode(app))
        assertTrue("no CoreCode tools without it", CoreCode.defs(app).isEmpty())
        app.store.select("pa", "claude-fable-5-2")
        assertTrue(CoreCode.on(app)); assertEquals(ThinkMode.CORE, CoreCode.mode(app))
        assertEquals(listOf("restore_file", "lesson_save"), CoreCode.defs(app).map { it.name })
        // a team whose lead has its own model: that model decides
        val team = AiTeam("t", "Builders", members = listOf(TeamMember("1", "Coder")), leadProviderId = "pa", leadModel = "small-mini")
        assertFalse(CoreCode.available(app.store, team))
        // Auto mode: heavy work goes to the strongest model there is
        app.store.select("pa", "small-mini"); app.store.setAuto(true)
        assertTrue(CoreCode.available(app.store, null))
        app.store.setAuto(false)
        // it is a switch of its own, not one of the levels in the row
        app.store.setCoreCode(false); app.store.setThinkMode(ThinkMode.ULTRA); app.store.setThinkMode(ThinkMode.CORE)
        assertTrue(app.store.coreCode.value); assertEquals(ThinkMode.ULTRA, app.store.thinkMode.value)
        assertEquals(listOf(ThinkMode.OFF, ThinkMode.MEDIUM, ThinkMode.HIGH, ThinkMode.ULTRA, ThinkMode.KILLER), ThinkMode.PICKER)
        assertEquals("old saved levels still read", ThinkMode.ULTRA, ThinkMode.fromId("forge"))
        assertEquals(ThinkMode.ULTRA, ThinkMode.fromId("corecode"))
        reset()
    }

    @Test fun core_killer_is_a_level_that_works_with_any_model_and_wins_over_corecode() {
        reset()
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("claude-fable-5-2", "small-mini"), defaultModel = "small-mini"))
        app.store.select("pa", "small-mini")
        app.store.setThinkMode(ThinkMode.KILLER)
        assertEquals("saved under its own id", ThinkMode.KILLER, ThinkMode.fromId(ThinkMode.KILLER.id))
        assertEquals("a weak model still runs it", ThinkMode.KILLER, CoreCode.mode(app))
        assertEquals(listOf("restore_file", "lesson_save"), CoreCode.defs(app).map { it.name })
        val g = CoreCode.guard(ThinkMode.KILLER, null)!!
        assertEquals(2, g.strike); assertEquals("Core Killer", g.name)
        assertEquals("CoreCode has no strike rule", 0, CoreCode.guard(ThinkMode.CORE, null)!!.strike)
        assertNull(CoreCode.guard(ThinkMode.ULTRA, null))
        // with CoreCode switched on and a strong model, the stricter Core Killer is still the one used
        app.store.select("pa", "claude-fable-5-2"); app.store.setCoreCode(true)
        assertEquals(ThinkMode.KILLER, CoreCode.mode(app)); assertEquals(ThinkMode.KILLER, CoreCode.mode(app.store, null))
        // its rules are in the prompt, on the phone and on the sandbox, and the sandbox gets its tools
        val p = ThinkMode.KILLER.prompt
        for (w in listOf("three layers", "Dry run", "4 GB", "Line-by-line", "2-strike", "Zero assumptions", "restore_file")) assertTrue(w, p.contains(w))
        val wp = app.runner.windowPrompt()
        assertTrue(wp.contains("CORE KILLER is on") && wp.contains("restore_file, lesson_save"))
        // the window prompt follows the level the user picked (it used to fall back to the default)
        app.store.setCoreCode(false); app.store.setThinkMode(ThinkMode.OFF)
        assertTrue(app.runner.windowPrompt().contains(ThinkMode.OFF.prompt))
        reset()
    }

    @Test fun a_switch_saved_under_the_old_name_still_counts() {
        reset()
        val plain = app.getSharedPreferences("aura_plain", Context.MODE_PRIVATE)
        app.store.setCoreCode(true)
        Assume.assumeTrue("this test needs the plain store Robolectric uses", plain.getBoolean("coreCode", false))
        // a phone from before saved it as "codeForge"
        plain.edit().remove("coreCode").putBoolean("codeForge", true).commit()
        val old = Store(app)
        assertTrue("the old choice counts", old.coreCode.value)
        old.setCoreCode(false)
        assertFalse("moved to the new name", plain.contains("codeForge"))
        assertFalse(Store(app).coreCode.value)
        plain.edit().remove("coreCode").putBoolean("codeForge", false).commit()
        assertFalse(Store(app).coreCode.value)
        plain.edit().remove("codeForge").commit()
        reset()
    }

    @Test fun corecode_has_no_step_limit_but_hard_brakes_and_the_strictest_rules() {
        reset()
        val f = ThinkMode.CORE
        assertEquals("no step limit: the work decides", Int.MAX_VALUE, f.steps)
        assertEquals("5 failed checks per task", 5, f.verify)
        assertTrue(f.budget >= ThinkMode.ULTRA.budget && f.autoVerify)
        for (rule in listOf("Plan and edge cases first", "null and empty values", "no dummy data, placeholders, TODOs", "real compiler, build, tests or linter",
                "hard timeout", "at most 3 tries on the same error and 5 failed checks", "change the approach", "Rollback safety", "restore_file",
                "Never say it is done until a real, clean build or test run passed", "the real error log, the files involved, what you tried",
                "LESSONS.md", "lesson_save", "Review before you finish")) assertTrue(rule, f.prompt.contains(rule))
        assertEquals("CoreCode", f.label)
        // the user never sees the name of another tool or model in it
        for (s in listOf(f.label, f.blurb, f.prompt, CoreCode.REVIEW, CoreCode.RESTORE.description, CoreCode.LESSON.description)) {
            for (n in listOf("fable", "opus", "sonnet", "gpt", "gemini", "claude", "llama", "deepseek", "forge", "cursor", "copilot")) assertFalse("$n in $s", s.lowercase().contains(n))
        }
        app.store.upsertProvider(Provider("pa", "Alpha", "https://a.example/v1", "k", models = listOf("claude-fable-5-2", "small-mini"), defaultModel = "claude-fable-5-2"))
        app.store.select("pa", "claude-fable-5-2")
        assertFalse("off until switched on", app.runner.windowPrompt().contains("CORECODE is on"))
        app.store.setCoreCode(true)
        val w = app.runner.windowPrompt()
        assertTrue("the sandbox gets the rules too", w.contains("CORECODE is on")); assertTrue(w.contains("restore_file, lesson_save"))
        app.store.select("pa", "small-mini")
        assertFalse(app.runner.windowPrompt().contains("CORECODE is on"))
        // the review comes once after changes, a second time only when the review led to more changes; never over a failed check
        val s = RunState()
        assertFalse("nothing changed: nothing to review", app.runner.needsReview(s, f))
        s.markModified(); assertTrue(app.runner.needsReview(s, f)); assertFalse("only in CoreCode", app.runner.needsReview(s, ThinkMode.ULTRA))
        s.reviews++; s.reviewedChanges = s.changes; assertFalse(app.runner.needsReview(s, f))
        s.changes++; assertTrue(app.runner.needsReview(s, f))
        s.core = CoreGuard(null)
        runBlocking { s.core!!.onCheck("./gradlew build", "e: Main.kt:1:1 Unresolved reference: x\nBUILD FAILED\n[exit 1]", true) }
        assertFalse("no review over a failed check", app.runner.needsReview(s, f))
        runBlocking { s.core!!.onCheck("./gradlew build", "BUILD SUCCESSFUL\n[exit 0]", false) }
        assertTrue(app.runner.needsReview(s, f))
        s.reviews++; s.reviewedChanges = s.changes; s.changes++; assertFalse("two reviews at most", app.runner.needsReview(s, f))
        reset()
    }

    private fun runOnce(chatText: String, script: (body: String, turn: Int) -> MockResponse): Pair<List<MessageEntity>, List<String>> {
        val seen = CopyOnWriteArrayList<String>()
        var turns = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                if (!body.contains("\"tools\"")) return text("Core title")
                seen += body
                return script(body, turns++)
            }
        }
        server.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("pf", "Core host", server.url("/v1").toString().trimEnd('/'), "k", models = listOf("claude-fable-5-2"), defaultModel = "claude-fable-5-2"))
            app.store.select("pf", "claude-fable-5-2")
            val chat = Ids.id()
            runBlocking {
                app.db.dao().upsertChat(ChatEntity(chat, "New chat", Ids.now(), Ids.now()))
                app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", chatText, Ids.now()))
            }
            app.runner.start(chat)
            val end = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
            Thread.sleep(300)
            return runBlocking { app.db.dao().messagesOnce(chat) } to seen.toList()
        } finally { server.shutdown() }
    }

    @Test fun it_never_calls_unchecked_code_done_and_reviews_its_changes() {
        reset()
        app.extras.folders.value.forEach { app.extras.removeFolder(it.id) }
        val dir = File(app.cacheDir, "core-" + System.nanoTime()).also { it.mkdirs() }
        app.extras.addFolder("Docs", Uri.fromFile(dir).toString())
        app.store.setCoreCode(true)
        try {
            val (msgs, seen) = runOnce("write hello.kt in Docs") { body, turn ->
                when {
                    body.contains("[CoreCode review]") -> text("Reviewed every change: the logic is right. Not verified by a build: this folder has none.")
                    body.contains("[CoreCode] You changed code") -> text("This folder has no build or tests, so the change is not verified.")
                    turn == 0 -> tool("folder_write", "{\"folder\":\"Docs\",\"path\":\"hello.kt\",\"content\":\"fun main() = println(\\\"hi\\\")\"}")
                    else -> text("Done: wrote hello.kt.")
                }
            }
            assertEquals("fun main() = println(\"hi\")", File(dir, "hello.kt").readText())
            assertTrue("the rules were in the system prompt", seen.first().contains("CORECODE is on"))
            assertTrue("its tools were offered", seen.first().contains("\"restore_file\"") && seen.first().contains("\"lesson_save\""))
            assertEquals("write, say done, asked for a real check, honest answer, review", 4, seen.size)
            assertEquals("asked once: an honest 'not verified' is an answer", 1, msgs.count { it.role == "note" && it.content.startsWith("[CoreCode] You changed code") })
            assertEquals("one review", 1, msgs.count { it.role == "note" && it.content.startsWith("[CoreCode review]") })
            assertTrue(msgs.last { it.role == "assistant" }.content.startsWith("Reviewed every change"))
            // a plain answer changes nothing: no note, no review
            val (quiet, seen2) = runOnce("what is a coroutine?") { _, _ -> text("A coroutine is a function that can pause.") }
            assertEquals(1, seen2.size); assertTrue(quiet.none { it.role == "note" && it.content.startsWith("[CoreCode") })
            // switched off: done means done
            app.store.setCoreCode(false)
            val (_, seen3) = runOnce("write bye.kt in Docs") { _, turn ->
                if (turn == 0) tool("folder_write", "{\"folder\":\"Docs\",\"path\":\"bye.kt\",\"content\":\"fun bye() = Unit\"}") else text("Done: wrote bye.kt.")
            }
            assertEquals(2, seen3.size); assertFalse(seen3.first().contains("CORECODE is on")); assertFalse(seen3.first().contains("\"restore_file\""))
        } finally { app.extras.folders.value.forEach { app.extras.removeFolder(it.id) }; reset() }
    }

    @Test fun a_change_that_makes_it_worse_is_rolled_back_and_restore_file_works() {
        reset()
        app.extras.folders.value.forEach { app.extras.removeFolder(it.id) }
        val dir = File(app.cacheDir, "core-rb-" + System.nanoTime()).also { it.mkdirs() }
        File(dir, "app.kt").writeText("val x = 1\n")
        app.extras.addFolder("Proj", Uri.fromFile(dir).toString())
        app.store.setCoreCode(true)
        try {
            // two edits, then back one change, then back to the start (edits: replacing a whole file would ask the user first)
            val (msgs, _) = runOnce("change app.kt in Proj") { body, turn ->
                when {
                    body.contains("[CoreCode review]") -> text("Reviewed: app.kt is back to how it was.")
                    turn == 0 -> tool("folder_edit", "{\"folder\":\"Proj\",\"path\":\"app.kt\",\"old_string\":\"val x = 1\",\"new_string\":\"val x = (\"}")
                    turn == 1 -> tool("folder_edit", "{\"folder\":\"Proj\",\"path\":\"app.kt\",\"old_string\":\"val x = (\",\"new_string\":\"val x = ((\"}")
                    turn == 2 -> tool("restore_file", "{\"path\":\"app.kt\",\"to\":\"previous\"}")
                    turn == 3 -> tool("restore_file", "{\"path\":\"app.kt\",\"to\":\"start\"}")
                    turn == 4 -> tool("restore_file", "{\"path\":\"nope.kt\"}")
                    else -> text("app.kt is back to how it was; nothing else changed, not verified by a build.")
                }
            }
            assertEquals("back to how it was before the task", "val x = 1\n", File(dir, "app.kt").readText())
            val results = msgs.filter { it.role == "tool" }.map { it.content }
            assertTrue(msgs.joinToString("\n") { it.role + ": " + it.toolName + " " + it.content.take(200) }, results.any { it.startsWith("Restored app.kt to its version before the last change") })
            assertTrue(results.any { it.startsWith("Restored app.kt to how it was before this run") })
            assertTrue(results.any { it.startsWith("ERROR: there is no backup of nope.kt") })
        } finally { app.extras.folders.value.forEach { app.extras.removeFolder(it.id) }; reset() }
    }
}

/** The brakes of one CoreCode run on the phone, with files kept in memory. */
class CoreGuardTest {
    private val files = HashMap<String, String?>()
    private fun target(name: String) = CoreGuard.Target("mem:$name", name, read = { files[name]?.toByteArray() }, write = { b -> files[name] = b?.let { String(it) } })

    /** what a file tool does: back up, change, count */
    private fun change(g: CoreGuard, name: String, content: String) = runBlocking {
        val t = target(name)
        val kept = g.backup(listOf(t))
        files[name] = content
        g.after(kept, true, "$name: rewritten")
    }

    private val ok = "BUILD SUCCESSFUL in 3s\n[exit 0]"
    private fun bad(n: Int, what: String = "foo") = (1..n).joinToString("\n") { "e: file:///w/app/src/Main.kt:${it + 10}:5 Unresolved reference: $what${'a' + it}" } + "\nBUILD FAILED\n[exit 1]"

    @Test fun a_change_that_breaks_a_passing_check_is_rolled_back() = runBlocking {
        val g = CoreGuard(null)
        files["Main.kt"] = "fun a() = 1"
        change(g, "Main.kt", "fun a() = 2")
        assertTrue(g.onCheck("./gradlew build", ok, false).contains("Check passed"))
        change(g, "Main.kt", "fun a() = ")
        change(g, "New.kt", "class New")
        val note = g.onCheck("./gradlew build", bad(1), true)
        assertTrue(note, note.contains("Rolled back") && note.contains("it passed before and now fails"))
        assertEquals("the last checked version is back", "fun a() = 2", files["Main.kt"])
        assertNull("a file made after the last check is removed", files["New.kt"])
        assertEquals(1, g.rollbacks)
        // more errors than before is worse too
        val g2 = CoreGuard(null)
        change(g2, "Main.kt", "fun a() = x1")
        assertTrue(g2.onCheck("./gradlew build", bad(1), true).contains("Check failed"))
        change(g2, "Main.kt", "fun a() = x1 + x2 + x3")
        val n2 = g2.onCheck("./gradlew build", bad(3), true)
        assertTrue(n2, n2.contains("Rolled back") && n2.contains("errors went from 2 to 4"))
        assertEquals("fun a() = x1", files["Main.kt"])
    }

    @Test fun the_same_error_three_times_stops_and_nothing_more_may_change() = runBlocking {
        val g = CoreGuard(null)
        files["Main.kt"] = "a"
        change(g, "Main.kt", "b")
        val n1 = g.onCheck("./gradlew build", bad(1), true)
        assertTrue(n1, n1.contains("Tries: 1 of 5") && n1.contains("this error 1 of 3"))
        // run again with no change: it does not count
        assertTrue(g.onCheck("./gradlew build", bad(1), true).contains("does not count as a try")); assertEquals(1, g.fails)
        change(g, "Main.kt", "c")
        val n2 = g.onCheck("./gradlew build", bad(1).replace(":11:5", ":42:9"), true)
        assertTrue("the same error twice in a row: change the approach", n2.contains("Do not repeat that approach"))
        assertNull(g.stopped)
        change(g, "Main.kt", "d")
        val n3 = g.onCheck("./gradlew build", bad(1), true)
        assertNotNull(g.stopped); assertTrue(n3, n3.contains("STOP: the same error failed 3 times"))
        assertTrue("the real log comes with it", n3.contains("Unresolved reference: foob") && n3.contains("Files changed: Main.kt"))
        assertNotNull(g.refusal("folder_write")); assertNotNull(g.refusal("cloud_exec")); assertNull("reading is fine", g.refusal("folder_read"))
        assertEquals(2, g.refused)
        val r = g.report()
        assertTrue(r, r.startsWith("**Stopped by CoreCode: the same error failed 3 times") && r.contains("not verified"))
        assertTrue(r.contains("Real error log") && r.contains("Tried:\n- check 1 failed") && r.contains("Next:"))
        assertFalse("no end note after the stop", g.endDue()); assertFalse("no review after the stop", g.reviewOk())
    }

    @Test fun core_killer_rolls_back_to_the_last_good_version_after_two_strikes() = runBlocking {
        val g = CoreGuard(null, strike = 2, name = "Core Killer")
        files["Main.kt"] = "orig"; files.remove("New.kt")
        change(g, "Main.kt", "b")
        val n1 = g.onCheck("./gradlew build", bad(1), true)
        assertTrue(n1, n1.startsWith("[Core Killer] Check failed") && !n1.contains("2-strike"))
        change(g, "Main.kt", "c"); change(g, "New.kt", "class New")
        val n2 = g.onCheck("./gradlew build", bad(1).replace(":11:5", ":42:9"), true)
        assertTrue(n2, n2.contains("[Core Killer] 2-strike rule: this error failed 2 times") && n2.contains("Main.kt") && n2.contains("root cause"))
        assertEquals("back to the version before the run", "orig", files["Main.kt"])
        assertNull("a file made after the last good point is removed", files["New.kt"])
        assertNull("two strikes roll back, they do not stop", g.stopped)
        assertEquals(1, g.rollbacks)
        // the new logic fails with the same error a third time: now it stops, signed with its own name
        change(g, "Main.kt", "d")
        g.onCheck("./gradlew build", bad(1), true)
        assertNotNull(g.stopped)
        assertTrue(g.report().startsWith("**Stopped by Core Killer:"))
        assertTrue(g.refusal("folder_write")!!.startsWith("STOPPED by Core Killer"))
    }

    @Test fun after_a_passing_check_two_strikes_go_back_to_that_version_not_the_start() = runBlocking {
        val g = CoreGuard(null, strike = 2, name = "Core Killer")
        files["Main.kt"] = "orig"
        change(g, "Main.kt", "good")
        assertTrue(g.onCheck("./gradlew build", ok, false).contains("Check passed"))
        // a change that breaks the passing check is rolled back at once (the CoreCode rule); then two failed fixes of a new error
        change(g, "Main.kt", "good + x1")
        g.onCheck("./gradlew build", bad(1), true)
        assertEquals("good", files["Main.kt"])
        change(g, "Main.kt", "good + y1")
        val n = g.onCheck("./gradlew build", bad(1, "bar"), true)
        assertFalse(n, n.contains("2-strike"))
        change(g, "Main.kt", "good + y2")
        val n2 = g.onCheck("./gradlew build", bad(1, "bar").replace(":11:5", ":30:1"), true)
        assertTrue(n2, n2.contains("2-strike rule"))
        assertEquals("the last good version, not the start", "good", files["Main.kt"])
    }

    @Test fun five_failed_checks_end_the_task() = runBlocking {
        val g = CoreGuard(null)
        for ((i, w) in listOf("alpha", "bravo", "charlie", "delta", "echo").withIndex()) {
            assertNull(g.stopped); change(g, "Main.kt", "v$i"); g.onCheck("npm test", bad(1, w), true)
        }
        assertEquals("5 checks failed in this run (the limit)", g.stopped)
    }

    @Test fun it_may_not_finish_before_a_real_check_passed() = runBlocking {
        val g = CoreGuard(null)
        assertNull("nothing changed: it may finish", g.endNote())
        change(g, "Main.kt", "a")
        assertTrue(g.endNote()!!.startsWith("[CoreCode] You changed code but no real build or test passed"))
        assertNull("an honest answer is not asked again", g.endNote())
        change(g, "Main.kt", "b")
        g.onCheck("./gradlew test", bad(1), true)
        assertTrue("after new changes it is asked again", g.endNote()!!.startsWith("[CoreCode] The last check failed and is not fixed"))
        change(g, "Main.kt", "c")
        assertNull("twice at most", g.endNote())
        g.onCheck("./gradlew test", ok, false)
        assertFalse(g.endDue()); assertTrue(g.reviewOk())
    }

    @Test fun restore_file_goes_back_one_change_or_to_the_start() = runBlocking {
        val g = CoreGuard(null)
        files["a.kt"] = "1"
        change(g, "a.kt", "2"); change(g, "a.kt", "3")
        assertTrue(g.restore("a.kt", null).startsWith("Restored a.kt to its version before the last change")); assertEquals("2", files["a.kt"])
        change(g, "a.kt", "4")
        assertTrue(g.restore("a.kt", "start").startsWith("Restored a.kt to how it was before this run")); assertEquals("1", files["a.kt"])
        change(g, "b.kt", "new")
        assertTrue(g.restore("b.kt", "start").contains("It did not exist then, so it was removed")); assertNull(files["b.kt"])
        assertTrue(g.restore("zzz.kt", null).startsWith("ERROR"))
        // a change that failed left nothing behind
        val kept = g.backup(listOf(target("c.kt"))); g.after(kept, false, "")
        assertTrue(g.restore("c.kt", null).startsWith("ERROR"))
    }

    @Test fun checks_commands_and_errors_are_read_right() {
        for (c in listOf("./gradlew assembleDebug", "cd app && npm test", "python3 -m pytest -q", "cargo check", "go test ./...", "tsc --noEmit", "make", "godot --headless --quit"))
            assertTrue(c, CoreGuard.isCheck(c))
        for (c in listOf("ls -la", "cat build.gradle", "echo build", "git status")) assertFalse(c, CoreGuard.isCheck(c))
        for (c in listOf("sed -i s/a/b/ x.kt", "cat > x.kt <<E", "git checkout x", "rm -f out.txt")) assertTrue(c, CoreGuard.mutates(c))
        for (c in listOf("./gradlew build 2>&1 | tail", "ls > /dev/null", "grep -n x y")) assertFalse(c, CoreGuard.mutates(c))
        assertEquals(listOf("BUILD FAILED", "e: Main.kt:1:1 Unresolved reference: y", "SyntaxError: invalid syntax"),
            CoreGuard.errorLines("BUILD FAILED\n0 errors\nwarning: x\ne: Main.kt:1:1 Unresolved reference: y\nSyntaxError: invalid syntax\n[exit 1]"))
        assertEquals(CoreGuard.norm("e: file:///a/b/Main.kt:12:5 Unresolved reference: foo"), CoreGuard.norm("e: file:///c/Main.kt:14:9 Unresolved reference: foo"))
    }

    @Test fun a_fix_that_worked_is_saved_once_and_comes_back_with_the_same_error() = runBlocking {
        val dir = Files.createTempDirectory("lessons").toFile()
        try {
            val lf = File(dir, Lessons.FILE)
            val g = CoreGuard(lf)
            files["Main.kt"] = "a"
            change(g, "Main.kt", "b")
            g.onCheck("./gradlew build", "e: file:///w/app/Main.kt:3:1 Unresolved reference: binding\nBUILD FAILED\n[exit 1]", true)
            change(g, "Main.kt", "c")
            assertTrue(g.onCheck("./gradlew build", ok, false).contains("Saved what fixed"))
            assertTrue(lf.readText().contains("- err: e: Main.kt Unresolved reference: binding | file: Main.kt | fix: Main.kt: rewritten | seen: 1 | by: auto"))
            // next run: the same error in another place gets the old fix, not the whole file
            val g2 = CoreGuard(lf)
            change(g2, "Other.kt", "x")
            val note = g2.onCheck("./gradlew build", "e: file:///z/Other.kt:9:9 Unresolved reference: binding\nBUILD FAILED\n[exit 1]", true)
            assertTrue(note, note.contains("Lessons from before that match this error") && note.contains("fix: Main.kt: rewritten"))
            // the AI's own words replace the automatic line; the same bug is not added twice
            assertEquals("Saved to LESSONS.md.", g2.saveLesson("ImportError: cannot import name thing from lib", "import it from lib.core", "main.py"))
            assertTrue(g2.saveLesson("e: Unresolved reference: binding", "enable viewBinding in build.gradle", "Other.kt").startsWith("This bug is already in LESSONS.md"))
            val text = lf.readText()
            assertTrue(text, text.contains("file: Main.kt, Other.kt | fix: enable viewBinding in build.gradle | seen: 2\n"))
            assertEquals(2, text.lines().count { it.startsWith("- err:") })
            assertTrue(g2.lessonsFor("src/main.py").contains("import it from lib.core"))
            assertEquals("once per file in a run", "", g2.lessonsFor("main.py"))
        } finally { dir.deleteRecursively() }
    }
}

/** LESSONS.md stays small: only 1 to 3 matching lines go to an agent, no duplicates, similar old lines merged. */
class LessonsTest {
    @Test fun lessons_stay_light_and_only_the_matching_lines_are_sent() {
        val dir = Files.createTempDirectory("lessons").toFile()
        try {
            val f = File(dir, Lessons.FILE)
            f.writeText("# My notes\nKeep this line.\n")
            val word = { i: Int -> (0 until 6).map { k -> 'a' + (i * 7 + k * 3) % 26 }.joinToString("") }
            for (i in 0 until 70) Lessons.add(f, "e: file:///w/app/src/Main${i % 4}.kt:$i:5 Unresolved reference: binding", "enable viewBinding in app/build.gradle", "Main${i % 4}.kt")
            val names = listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india", "juliet")
            for (i in 0 until 70) Lessons.add(f, "NameError: name '${names[i % 10]}' is not defined in loader module ${word(i)}", "define ${names[i % 10]} before the loader runs", "f${word(i)}.py")
            val lines = f.readLines()
            val recs = lines.filter { it.startsWith("- err:") }
            assertTrue("140 adds, few lines: ${recs.size}", recs.size in 2..Lessons.MAX)
            assertEquals("the user's own lines stay", listOf("# My notes", "Keep this line."), lines.take(2))
            assertTrue("one line for the same bug in four files", recs.single { "binding" in it }.contains("seen: 70"))
            for (n in names) assertTrue("'$n' is its own bug, seen 7 times: $recs", recs.single { "'$n'" in it }.contains("seen: 7"))
            val hit = Lessons.find(f, "e: file:///other/Main1.kt:99:1 Unresolved reference: binding")
            assertEquals(listOf("- e: Main0.kt Unresolved reference: binding -> fix: enable viewBinding in app/build.gradle"), hit)
            val golf = Lessons.find(f, "NameError: name 'golf' is not defined in loader module zzzz")
            assertTrue(golf.toString(), golf.size in 1..3 && golf.all { "golf" in it })
            assertTrue("by file", Lessons.find(f, files = listOf("src/Main2.kt")).single().contains("viewBinding"))
            assertTrue("nothing that does not match", Lessons.find(f, "segmentation fault in the audio mixer").isEmpty())
            assertTrue("never the whole file", Lessons.find(f, "NameError name is not defined in loader module").size <= 3)
            assertEquals(false to "enable viewBinding in app/build.gradle", Lessons.add(f, "e: file:///zzz/Main1.kt:3:3 Unresolved reference: binding", "another fix", "Main1.kt"))
            assertEquals("no fix: nothing saved", false to null, Lessons.add(f, "some error", " ", ""))
        } finally { dir.deleteRecursively() }
    }

    @Test fun compact_merges_similar_lines_and_keeps_the_most_used() {
        val recs = (0 until 80).map { Lessons.Rec("TypeError: cannot read property of undefined in render loop at item $it", "view$it.js", "check the value before use", 1 + it % 3, "ai") } +
            (0 until 80).map { Lessons.Rec("OutOfMemoryError bitmap number$it too large for decode", "Img.kt", "decode with inSampleSize $it", 1, "ai") }
        val out = Lessons.compact(recs)
        assertTrue(out.size.toString(), out.size <= Lessons.KEEP && out.size < 20)
        assertTrue("files are kept together, short", out.all { it.file.length < 120 })
        assertEquals("nothing is lost from the counts of merged lines", recs.sumOf { it.n }, out.sumOf { it.n })
    }
}

/** The sandbox side of CoreCode (corecode_check.py): the same brakes and lessons in exec_server.py, end to end. */
class CoreCodeSandboxTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun the_sandbox_runs_corecode_with_its_brakes_rollback_and_lessons() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("corecode").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("corecode_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(280, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun run(k: String) = o[k]!!.jsonObject
            fun texts(k: String) = run(k)["texts"]!!.jsonArray.map { it.jsonPrimitive.content }
            for (k in listOf("long", "rollback", "limit", "lessons", "timeout", "old")) {
                assertTrue(k, run(k)["done"]!!.jsonPrimitive.boolean)
                assertTrue("$k: ${run(k)["errors"]}", run(k)["errors"]!!.jsonArray.isEmpty())
            }
            // no step limit; not done before a real check passed, then one review
            assertEquals("past the usual 60 steps", 66, run("long")["tools"]!!.jsonPrimitive.int)
            assertEquals(listOf("Done: wrote long.py", "Reviewed every change: all good."), texts("long"))
            // an edit broke a passing check: the file is back to the version that passed
            assertEquals("x = 1\n", o["rollback_file"]!!.jsonPrimitive.content)
            assertTrue(run("rollback")["results"].toString(), run("rollback")["results"].toString().contains("Rolled back"))
            // the same error 3 times: stop, refuse more changes, end with the honest report from the facts
            val limit = texts("limit").single()
            assertTrue(limit, limit.startsWith("**Stopped by CoreCode: the same error failed 3 times") && limit.contains("Real error log") && limit.contains("bad.py") && limit.contains("Tried:"))
            assertEquals(9, run("limit")["tools"]!!.jsonPrimitive.int)
            // lessons: the matching line came with the error, the fix was not saved twice
            val md = o["lessons_md"]!!.jsonPrimitive.content
            assertTrue(md, md.contains("fix: close the bracket of the def line: def f(): | seen: 2"))
            assertEquals(1, Regex("ImportError").findAll(md).count())
            val notes = o["seen"]!!.jsonObject["notes"]!!.jsonObject["lessons"]!!.jsonArray.joinToString { it.jsonPrimitive.content }
            assertTrue(notes, notes.contains("close the bracket of the def line") && !notes.contains("KeyError number"))
            // a check that runs too long is cut and counts as failed: no false done, no review
            assertEquals(listOf("The build hangs; not verified."), texts("timeout"))
            // a phone from before sends "forge": still CoreCode
            assertEquals(listOf("hello"), texts("old"))
            assertTrue(o["seen"]!!.jsonObject["prompts"]!!.jsonObject["old"]!!.jsonArray.map { it.jsonPrimitive.content }.contains("restore_file"))
            // the pure parts
            val u = o["units"]!!.jsonObject
            assertTrue(u["lesson_lines"]!!.jsonPrimitive.int <= 60)
            assertEquals(1, u["lesson_find"]!!.jsonArray.size)
            assertTrue(u["lesson_find_name"]!!.jsonArray.all { "golf" in it.jsonPrimitive.content })
            assertTrue("different names stay apart", u["lesson_merged"]!!.jsonArray.single().jsonPrimitive.content.endsWith("seen: 7"))
            assertTrue(u["lesson_find_file"]!!.jsonArray.single().jsonPrimitive.content.contains("viewBinding"))
            assertTrue(u["lesson_none"]!!.jsonArray.isEmpty())
            assertEquals("enable viewBinding in app/build.gradle", u["dup"]!!.jsonArray[1].jsonPrimitive.content)
            assertTrue(u["fp_same"]!!.jsonPrimitive.boolean)
            assertEquals(listOf(true, true, true, true, false, false, false), u["checks"]!!.jsonArray.map { it.jsonPrimitive.boolean })
            assertEquals(listOf(true, true, false, false, true), u["mutates"]!!.jsonArray.map { it.jsonPrimitive.boolean })
            // Core Killer on the sandbox: the second failure of one error rolls every changed file back, the third would stop
            val k = o["killer"]!!.jsonObject
            assertFalse(k["first"]!!.jsonPrimitive.content, k["first"]!!.jsonPrimitive.content.contains("2-strike"))
            val k2 = k["second"]!!.jsonPrimitive.content
            assertTrue(k2, k2.startsWith("[Core Killer]") && k2.contains("2-strike rule") && k2.contains("k.py") && k2.contains("new.py") && k2.contains("root cause"))
            assertEquals("x = 1\n", k["file"]!!.jsonPrimitive.content)
            assertFalse("a file made after the last good point is removed", k["new_exists"]!!.jsonPrimitive.boolean)
            assertTrue("not stopped yet", k["stopped"] is JsonNull)
            assertEquals(1, k["rollbacks"]!!.jsonPrimitive.int)
            assertEquals("CoreCode itself has no strike rule", 0, k["plain_strike"]!!.jsonPrimitive.int)
            assertFalse("backups are cleaned up", o["backups_left"]!!.jsonPrimitive.boolean)
        } finally { dir.deleteRecursively() }
    }
}

/** The switch in the model sheet: only with a strong model, and the chip says CoreCode while it works. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoreCodeUiTest : UiBase() {
    private fun label() = rule.onNodeWithTag("model-label", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()

    @Test fun the_switch_waits_for_a_strong_model_and_the_chip_shows_it() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val st = vm().store
        st.setThinkMode(ThinkMode.HIGH); st.setCoreCode(false); st.setAuto(false)
        st.upsertProvider(Provider("pt", "Test AI", "https://t.example/v1", "k", models = listOf("small-mini", "claude-fable-5-2"), defaultModel = "small-mini"))
        st.select("pt", "small-mini"); rule.waitForIdle()
        rule.onNodeWithTag("model-chip").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("effort-corecode").performClick(); rule.waitForIdle()
        assertTrue("not with a quick model", !st.coreCode.value && text("CoreCode needs one of the strongest models"))
        rule.runOnUiThread { st.select("pt", "claude-fable-5-2") }; rule.waitForIdle()
        // Core Killer is an ability now: on it decides, CoreCode takes its place, a level switches CoreCode off
        rule.onNodeWithTag("killer-toggle").assertIsOff(); rule.onNodeWithTag("killer-toggle").performClick(); rule.waitForIdle()
        assertEquals(ThinkMode.KILLER, st.thinkMode.value); assertTrue(text("Core Killer is on and decides"))
        rule.onNodeWithTag("effort-corecode").performClick(); rule.waitForIdle()
        assertTrue(st.coreCode.value); assertEquals(ThinkMode.HIGH, st.thinkMode.value); rule.onNodeWithTag("killer-toggle").assertIsOff()
        rule.onNodeWithTag("effort-ultra").performClick(); rule.waitForIdle(); assertTrue(!st.coreCode.value && st.thinkMode.value == ThinkMode.ULTRA)
        rule.onNodeWithTag("effort-high").performClick(); rule.onNodeWithTag("effort-corecode").performClick(); rule.waitForIdle()
        assertTrue(st.coreCode.value)
        assertTrue(text("Most precise way to write code"))
        screenAll("build/corecode.png")
        assertEquals("the level row keeps the user's level", ThinkMode.HIGH, st.thinkMode.value)
        assertTrue(label(), label().endsWith(" · CoreCode"))
        // a quick model again: the chat goes back to its own effort, the switch stays on for later
        rule.runOnUiThread { st.select("pt", "small-mini") }; rule.waitForIdle()
        assertTrue(label(), label().endsWith(" · High"))
        assertTrue(st.coreCode.value)
        st.setCoreCode(false)
    }
}
