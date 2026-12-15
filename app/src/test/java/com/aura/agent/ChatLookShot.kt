package com.aura.agent

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders a worked chat and saves a picture of it (build/chat-look.png) so the look can be checked by eye. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatLookShot : UiBase() {
    @Test fun the_steps_fold_into_quiet_lines() {
        rule.mainClock.autoAdvance = false
        fun settle() { repeat(20) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
        settle()
        rule.onNodeWithText("Skip for now").performClick(); settle()
        val app = rule.activity.application as App
        val dao = app.db.dao(); val id = Ids.id(); var t = Ids.now()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "Fix the build", t, t))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "Fix the failing build and run the tests", ++t))
            val edit = """{"path":"app/Main.kt","search":"import app.Missing\nfun main() {\n    run()\n}","replace":"import app.Runner\nfun main() {\n    Runner.start()\n    println(\"ready\")\n}"}"""
            val created = """{"path":"app/src/test/MainTest.kt","content":"package app\n\nimport org.junit.Test\n\nclass MainTest {\n    @Test fun starts() {\n        main()\n    }\n}\n"}"""
            for ((n, a) in listOf("cloud_exec" to """{"command":"./gradlew build"}""", "github_read_file" to """{"path":"app/Main.kt"}""",
                    "edit_file_diff" to edit, "write_file" to created, "cloud_exec" to """{"command":"./gradlew test"}""", "cloud_exec" to """{"command":"git push"}"""))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", if (n == "cloud_exec") "BUILD SUCCESSFUL in 41s\n12 tests completed\n[exit 0]" else "ok", ++t, toolName = n, toolArgs = a))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "The build failed because `Main.kt` imported a missing class. I fixed the import and ran `./gradlew test`: all tests pass.", ++t))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", "ok", ++t, toolName = "web_search", toolArgs = """{"query":"kotlin 2.1 release notes"}"""))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "Kotlin 2.1 is the newest release; see the [release notes](https://kotlinlang.org).", ++t))
        }
        rule.runOnUiThread { vm().openChat(id) }
        settle(); Thread.sleep(500); settle()
        assertTrue(rule.onRoot(useUnmergedTree = true).printToString(), rule.onAllNodesWithText("Ran 3 commands", substring = true).fetchSemanticsNodes().isNotEmpty())
        var bmp: android.graphics.Bitmap? = null
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
        }
        java.io.File("build/chat-look.png").outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        // the line opens its own steps on a timeline, the files with their diffs
        rule.onAllNodesWithText("Ran 3 commands", substring = true)[0].performClick(); settle(); Thread.sleep(300); settle()
        assertTrue("summary sheet", rule.onAllNodesWithTag("summary-sheet", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        val titles = rule.onAllNodesWithTag("summary-step-title", useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString("") }
        assertTrue(titles.toString(), "Ran ./gradlew build" in titles && "Edited Main.kt" in titles && "Created MainTest.kt" in titles)
        assertTrue("the diffs are shown", rule.onAllNodesWithTag("summary-diff", useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
        // the sheet holds only the run that was tapped, titled like its line: not the later search, not the whole chat
        org.junit.Assert.assertEquals(6, titles.size)
        assertTrue(titles.toString(), titles.none { "kotlin 2.1" in it })
        val head = rule.onNodeWithTag("summary-close-title", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")
        assertTrue(head, head.startsWith("Ran 3 commands"))
        screenAll("build/summary-sheet.png")
        // a step opens on its own page: the whole diff, and back
        rule.onAllNodesWithText("Created MainTest.kt", useUnmergedTree = true)[0].performClick(); settle(); Thread.sleep(300); settle()
        assertTrue("detail page", rule.onAllNodesWithTag("summary-detail", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("@Test fun starts() {", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        screenAll("build/summary-detail.png")
        rule.onNodeWithTag("summary-back", useUnmergedTree = true).performClick(); settle()
        assertTrue("back to the list", rule.onAllNodesWithTag("summary-list", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodesWithText("Ran ./gradlew test", useUnmergedTree = true)[0].performClick(); settle(); Thread.sleep(300); settle()
        assertTrue("a command's output", rule.onAllNodesWithText("BUILD SUCCESSFUL", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        screenAll("build/summary-command.png")
    }
}

/** The look of a sandbox task at work, saved to build/sandbox-look.png. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SandboxLookShot : UiBase() {
    /** A sandbox task at work: the compacted-context card, a step, the live line with Stop, and a message queued for the running task. */
    @Test fun a_sandbox_task_shows_what_it_is_doing() {
        rule.mainClock.autoAdvance = false
        fun settle() { repeat(20) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
        settle()
        rule.onNodeWithText("Skip for now").performClick(); settle()
        val app = rule.activity.application as App
        // the sandbox: still working, and says what it is doing
        val sandbox = okhttp3.mockwebserver.MockWebServer().apply {
            dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(r: okhttp3.mockwebserver.RecordedRequest) = okhttp3.mockwebserver.MockResponse().setBody(
                    if (r.path!!.startsWith("/bg/list")) "{\"jobs\":[{\"id\":\"bg1\",\"cmd\":\"npm run dev -- --port 5173\",\"running\":true,\"exit\":null,\"started\":${System.currentTimeMillis() - 95_000},\"ended\":0,\"tail\":\"VITE v5.4 ready in 412 ms\\n  Local: http://localhost:5173/\"}," +
                        "{\"id\":\"bg2\",\"cmd\":\"tail -f logs/server.log\",\"running\":true,\"exit\":null,\"started\":${System.currentTimeMillis() - 30_000},\"ended\":0,\"tail\":\"GET / 200 3ms\"}]}"
                    else "{\"events\":[],\"done\":false,\"next\":3,\"live\":\"Designing the tab bar layout\"}")
            }
            start()
        }
        app.extras.setSandboxUrl(sandbox.url("/").toString().trimEnd('/'))
        app.extras.setWindowMode(true)
        app.window.online = { true }; app.window.schedule = {}
        val dao = app.db.dao(); val id = Ids.id(); var t = Ids.now()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "Opera-style browser", t, t, titled = true))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "Build a complete, ultra-fast browser", ++t, compacted = true))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "summary", "**Active files**: app/index.html, app/main.js\n**Pending**: tabs, dark mode", ++t, toolArgs = "{\"count\":38,\"before\":182000,\"after\":21000}"))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "continue", ++t))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "Let me check what survived.", ++t, thinking = "The sandbox restarted, so I should look at the folder first."))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", "index.html main.js\n[exit 0]", ++t, toolName = "bash", toolArgs = """{"command":"ls ~/aura-work/browser"}"""))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "also add a dark mode", ++t, toolName = com.aura.agent.agent.SandboxWindow.GIVEN))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "switch", "Designing the tab bar layout", ++t - 42_000, toolName = "window", toolCallId = "t1", toolArgs = "3"))
        }
        rule.runOnUiThread { vm().openChat(id) }
        settle(); Thread.sleep(500); settle()
        assertTrue(rule.onRoot(useUnmergedTree = true).printToString(), rule.onAllNodesWithTag("live-work").fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Context compacted").fetchSemanticsNodes().isNotEmpty())
        // the waiting message sits in the message box, not in the chat, and the jobs the agent left running are counted
        assertTrue("queued message in the box", rule.onAllNodesWithTag("queue-strip", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("2 running tasks", rule.onAllNodesWithText("2 running tasks").fetchSemanticsNodes().isNotEmpty())
        var bmp: android.graphics.Bitmap? = null
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
        }
        java.io.File("build/sandbox-look.png").outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        // the list of running tasks, with their last lines and Stop
        rule.onNodeWithText("2 running tasks").performClick(); settle(); Thread.sleep(300); settle()
        assertTrue("sheet", rule.onAllNodesWithTag("bg-job", useUnmergedTree = true).fetchSemanticsNodes().size == 2)
        assertTrue("with Stop", rule.onAllNodesWithTag("bg-stop", useUnmergedTree = true).fetchSemanticsNodes().size == 2)
        assertTrue("heading counts", text("2 of 2 commands running"))
        screenAll("build/running-sheet.png")
        sandbox.shutdown()
    }
}

/** Window mode: the five commands of a sandbox task read as one line (build/chat-window-steps.png). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WindowStepsShot : UiBase() {
    /** a sandbox task stores an empty turn with the tool call before every step: the five commands still read as one line */
    @Test fun sandbox_commands_fold_into_one_line() {
        rule.mainClock.autoAdvance = false
        fun settle() { repeat(20) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
        settle()
        rule.onNodeWithText("Skip for now").performClick(); settle()
        val app = rule.activity.application as App
        val dao = app.db.dao(); val id = Ids.id(); var t = Ids.now()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "Isle of beasts", t, t, titled = true))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "continue", ++t))
            for ((i, c) in listOf("cd ~/aura-work/isle-of-beasts && git status", "cd ~/aura-work/isle-of-beasts/app && ./gradlew assembleDebug",
                    "cd ~/aura-work/isle-of-beasts/app && ls build/outputs/apk", "cd ~/aura-work/isle-of-beasts && git add -A && git commit -m build",
                    "cd ~/aura-work/isle-of-beasts/app && ./gradlew test").withIndex()) {
                dao.upsertMessage(MessageEntity("w-t-$i", id, "assistant", "", ++t, toolCalls = "[{\"id\":\"c$i\",\"name\":\"bash\",\"args\":\"{}\"}]"))
                dao.upsertMessage(MessageEntity("w-t-$i-r", id, "tool", "ok\n[exit 0]", ++t, toolCallId = "c$i", toolName = "bash", toolArgs = """{"command":"$c"}"""))
            }
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "The game builds and its tests pass.", ++t))
        }
        rule.runOnUiThread { vm().openChat(id) }
        settle(); Thread.sleep(500); settle()
        screenAll("build/chat-window-steps.png")
        assertTrue(rule.onRoot(useUnmergedTree = true).printToString(), rule.onAllNodesWithText("Ran 5 commands", substring = true).fetchSemanticsNodes().isNotEmpty())
        org.junit.Assert.assertEquals(1, rule.onAllNodesWithTag("step-group").fetchSemanticsNodes().size)
        screenAll("build/chat-window-steps.png")
    }
}
