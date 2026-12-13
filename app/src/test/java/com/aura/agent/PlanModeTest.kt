package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlanModeTest {
    private fun ctx(app: com.aura.agent.App, plan: Boolean) = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), approve = { _, _ -> true }, plan = plan)

    @Test fun in_plan_mode_only_looking_tools_work_and_the_rest_explain_why() {
        val m = Mock().start(); val app = Env.setup(m)
        val c = ctx(app, true)
        for (t in listOf("edit_file_diff", "cloud_exec", "github_create_repo", "folder_write", "vercel_deploy", "save_memory", "schedule_check", "generate_image")) {
            val r = runBlocking { Tools.execute(c, t, "{}") }
            assertTrue("$t -> $r", r.startsWith("ERROR: PLAN MODE is on"))
        }
        assertFalse(runBlocking { Tools.execute(c, "github_whoami", "{}") }.contains("PLAN MODE"))
        assertFalse(runBlocking { Tools.execute(ctx(app, false), "cloud_exec", "{}") }.contains("PLAN MODE"))
        assertTrue(Tools.PLAN_ALLOWED.containsAll(listOf("read_lines", "search_code", "web_search", "folder_read", "delegate")))
        assertTrue(Tools.PLAN_ALLOWED.none { it.contains("write") || it.contains("edit") || it == "cloud_exec" })
    }

    @Test fun a_planning_run_gets_the_plan_instructions_and_a_normal_run_does_not() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += m.text("Plan: 1. read the files 2. change them. Approve?")
        val chat = "plan-chat-1"
        // the chat id is chosen by Env.run, so switch plan mode on for every new chat through the seed message
        val r = runBlocking {
            val dao = app.db.dao()
            dao.upsertChat(ChatEntity(chat, "Plan", Ids.now(), Ids.now()))
            dao.upsertMessage(MessageEntity(Ids.id(), chat, "user", "build me a thing", Ids.now()))
            app.extras.setPlan(chat, true)
            app.runner.start(chat)
            val end = System.currentTimeMillis() + 20000
            while (System.currentTimeMillis() < end && (app.runner.active.value.isNotEmpty() || m.mainRequests.isEmpty())) kotlinx.coroutines.delay(50)
            kotlinx.coroutines.delay(300)
            m.mainRequests.first { it.contains("\"messages\"") }
        }
        assertTrue(r, r.contains("PLAN MODE is on for this chat") && r.contains("Do not start the work yourself"))
        app.extras.setPlan(chat, false)
        val m2 = Mock().start(); val app2 = Env.setup(m2)
        m2.script += m2.text("ok")
        Env.run(app2, "hi")
        assertFalse(m2.mainRequests.first { it.contains("\"messages\"") }.contains("PLAN MODE is on"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlanModeUiTest : UiBase() {
    private fun click(n: SemanticsNodeInteraction) { n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun plan_first_is_switched_on_in_the_model_sheet_and_approving_ends_it_and_starts_the_work() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = rule.activity.application as App
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        runBlocking {
            val dao = app.db.dao()
            dao.upsertChat(ChatEntity("pl1", "Plan chat", Ids.now(), Ids.now(), titled = true))
            dao.upsertMessage(MessageEntity("pu1", "pl1", "user", "make it", Ids.now()))
            dao.upsertMessage(MessageEntity("pa1", "pl1", "assistant", "Plan: step one, step two. Approve?", Ids.now()))
        }
        rule.runOnUiThread { vm().openChat("pl1") }; rule.waitForIdle()
        assertFalse(vm().extras.planOn("pl1"))
        click(rule.onNodeWithTag("model-chip")); click(rule.onNodeWithTag("plan-toggle"))
        assertTrue(vm().extras.planOn("pl1"))
        rule.onNodeWithTag("plan-chip").assertExists()   // it stays in sight in the message box
        assertTrue("approve button under the plan", text("Approve and start"))
        click(rule.onNodeWithTag("plan-approve"))
        assertFalse("plan mode ended", vm().extras.planOn("pl1"))
        val end = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < end && runBlocking { app.db.dao().messagesOnce("pl1") }.none { it.role == "user" && it.content.startsWith("Plan approved.") }) Thread.sleep(50)
        assertTrue(runBlocking { app.db.dao().messagesOnce("pl1") }.any { it.role == "user" && it.content.startsWith("Plan approved.") })
    }
}
