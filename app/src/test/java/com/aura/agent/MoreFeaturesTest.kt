package com.aura.agent

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoutineAndActionsTest {
    private fun ctx(app: com.aura.agent.App, chat: String = "rc") = ToolCtx(app, chat, "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), approve = { _, _ -> true })
    private fun call(app: com.aura.agent.App, name: String, args: String, chat: String = "rc") = runBlocking { Tools.execute(ctx(app, chat), name, args) }
    private fun clear(app: com.aura.agent.App) { app.extras.scheduled.value.forEach { app.extras.removeScheduled(it.id) } }

    @Test fun suggest_actions_checks_and_cleans_its_buttons() {
        val m = Mock().start(); val app = Env.setup(m)
        assertTrue(call(app, "suggest_actions", """{"actions":[{"label":"Run the build","text":"run the build now"},{"label":"","text":"x"},{"label":"Dark mode","text":"make it dark"}]}""").contains("2 button"))
        assertTrue(call(app, "suggest_actions", """{"actions":[]}""").startsWith("ERROR"))
        val six = (1..6).joinToString(",") { """{"label":"L$it","text":"t$it"}""" }
        assertEquals(4, ToolsNotes.parseActions("""{"actions":[$six]}""").size)
        assertEquals("a".repeat(40), ToolsNotes.parseActions("""{"actions":[{"label":"${"a".repeat(80)}","text":"go"}]}""").single().first)
        assertTrue(ToolsNotes.parseActions("not json").isEmpty())
    }

    @Test fun a_routine_comes_back_by_itself_until_its_repeats_run_out_and_its_limits_hold() {
        val m = Mock().start(); val app = Env.setup(m); clear(app)
        val chat = "routine-chat"
        runBlocking { app.db.dao().upsertChat(ChatEntity(chat, "Briefing", Ids.now(), Ids.now())); app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "daily briefing please", Ids.now())) }
        assertTrue(call(app, "schedule_check", """{"minutes":5,"note":"daily briefing","repeat_every_minutes":30}""", chat).startsWith("ERROR"))          // too short a repeat
        assertTrue(call(app, "schedule_check", """{"minutes":5,"note":"daily briefing","repeat_every_minutes":1440}""", chat).startsWith("ERROR"))      // repeat_times missing
        assertTrue(call(app, "schedule_check", """{"minutes":5,"note":"daily briefing","repeat_every_minutes":1440,"repeat_times":99}""", chat).startsWith("ERROR"))
        assertTrue(call(app, "schedule_check", """{"minutes":5,"note":"daily briefing","repeat_every_minutes":1440,"repeat_times":2}""", chat).startsWith("Recurring: Scheduled"))
        val first = app.extras.scheduled.value.single(); assertEquals(1440, first.repeatMin); assertEquals(2, first.repeatsLeft)
        // it rings: the chat is woken and the next one is already set a day later
        app.extras.removeScheduled(first.id); app.extras.addScheduled(first.copy(atMillis = System.currentTimeMillis() - 1000))
        m.script += m.text("here is your briefing")
        assertEquals(1, runBlocking { Scheduler.fireDue(app) })
        val end = System.currentTimeMillis() + 15000
        while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(30)
        Thread.sleep(300)
        val wake = runBlocking { app.db.dao().messagesOnce(chat) }.last { it.role == "user" }
        assertTrue(wake.content, wake.content.startsWith("[Recurring check, 2 more after this one]"))
        val next = app.extras.scheduled.value.single()
        assertEquals(1, next.repeatsLeft); assertTrue(next.atMillis > System.currentTimeMillis() + 1439 * 60_000L)
        assertEquals("a routine does not use up the self-waking limit", 0, app.extras.chainOf(chat))
        clear(app)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatToolsUiTest : UiBase() {
    private fun click(n: SemanticsNodeInteraction) { n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun suggested_buttons_show_under_the_answer_and_a_tap_sends_their_text() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = vm().appRef
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        runBlocking {
            val dao = app.db.dao()
            dao.upsertChat(ChatEntity("sg1", "Suggest", Ids.now(), Ids.now(), titled = true))
            dao.upsertMessage(MessageEntity("sgu", "sg1", "user", "build it", Ids.now()))
            dao.upsertMessage(MessageEntity("sga", "sg1", "assistant", "Done. What next?", Ids.now(), toolCalls = "[{\"id\":\"s1\",\"name\":\"suggest_actions\",\"args\":\"{}\"}]"))
            dao.upsertMessage(MessageEntity("sgt", "sg1", "tool", "Shown to the user as 2 button(s).", Ids.now(), toolCallId = "s1", toolName = "suggest_actions", toolArgs = """{"actions":[{"label":"Run tests","text":"please run the tests"},{"label":"Add dark mode","text":"add dark mode"}]}"""))
        }
        rule.runOnUiThread { vm().openChat("sg1") }; rule.waitForIdle()
        assertTrue(text("Run tests")); assertTrue(text("Add dark mode"))
        click(rule.onAllNodesWithTag("suggested-action")[0])
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end && runBlocking { app.db.dao().messagesOnce("sg1") }.none { it.role == "user" && it.content == "please run the tests" }) Thread.sleep(50)
        assertTrue(runBlocking { app.db.dao().messagesOnce("sg1") }.any { it.role == "user" && it.content == "please run the tests" })
        // the message is saved first, the screen follows a moment later
        val gone = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < gone && rule.onAllNodesWithTag("suggested-action").fetchSemanticsNodes().isNotEmpty()) { step(); Thread.sleep(50) }
        assertTrue("once the user says something else the buttons go", rule.onAllNodesWithTag("suggested-action").fetchSemanticsNodes().isEmpty())
    }

    @Test fun the_context_dialog_shows_where_the_tokens_go_and_branching_copies_the_chat() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = vm().appRef
        runBlocking {
            val dao = app.db.dao()
            dao.upsertChat(ChatEntity("cx1", "Context chat", Ids.now(), Ids.now(), titled = true))
            dao.upsertMessage(MessageEntity("cxu", "cx1", "user", "hello there my friend", Ids.now()))
            dao.upsertMessage(MessageEntity("cxa", "cx1", "assistant", "hi, how can I help you today?", Ids.now() + 1))
        }
        rule.runOnUiThread { vm().openChat("cx1") }; rule.waitForIdle()
        click(rule.onNodeWithTag("chat-menu")); click(rule.onNodeWithTag("menu-context"))
        // the parts are counted off the main thread: under a busy full test run this can take a while
        val end = System.currentTimeMillis() + 25000
        while (System.currentTimeMillis() < end && (rule.onAllNodesWithTag("context-part").fetchSemanticsNodes().isEmpty() || !text("tokens used by the next request") || !text("AI replies"))) { step(); Thread.sleep(50) }
        // it once stayed at "Counting..." on a loaded machine: write down what everything was doing
        if (!text("AI replies")) { val b = StringBuilder(); val r = runBlocking { kotlinx.coroutines.withTimeoutOrNull(8000) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { vm().runner.inspectContext("cx1") } } }; b.append("direct: $r msgs=${vm().messages.value.size} cur=${vm().currentId.value}\n"); Thread.getAllStackTraces().forEach { (k, t) -> b.append(k.name + " " + k.state + "\n" + t.take(18).joinToString("\n") { "   $it" } + "\n") }; java.io.File("build/context-dump.txt").writeText(b.toString()) }
        assertTrue(text("Instructions (system prompt)")); assertTrue(text("Your messages")); assertTrue(text("AI replies")); assertTrue(text("tokens used by the next request"))
        // the header behind it and the page say the same number
        fun words(tag: String) = rule.onAllNodesWithTag(tag, true).fetchSemanticsNodes().flatMap { n -> (listOf(n) + n.children).flatMap { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty() } }.joinToString(" ") { it.text }
        val shown = Regex("([\\d.]+[kM]?) of").find(words("context-total"))!!.groupValues[1]
        assertTrue("header: " + words("context-meter") + ", page: " + words("context-total"), "\u2248$shown /" in words("context-meter"))
        click(rule.onNodeWithTag("context-done"))
        click(rule.onNodeWithTag("chat-menu")); click(rule.onNodeWithTag("menu-branch"))
        val end2 = System.currentTimeMillis() + 8000
        var copy: ChatEntity? = null
        while (System.currentTimeMillis() < end2 && copy == null) { copy = runBlocking { app.db.dao().chats().first() }.firstOrNull { it.title == "Branch of Context chat" }; Thread.sleep(50) }
        assertNotNull(copy)
        val msgs = runBlocking { app.db.dao().messagesOnce(copy!!.id) }
        assertEquals(listOf("hello there my friend", "hi, how can I help you today?"), msgs.map { it.content })
        assertEquals("the original is untouched", 2, runBlocking { app.db.dao().messagesOnce("cx1") }.size)
    }
}
