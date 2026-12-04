package com.aura.agent

import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Bundle
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TermuxToolTest {
    private lateinit var app: com.aura.agent.App
    private val sent = ArrayList<Intent>()

    private fun installTermux(grant: Boolean) {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = TermuxBridge.PACKAGE })
        if (grant) shadowOf(app).grantPermissions(TermuxBridge.PERMISSION) else shadowOf(app).denyPermissions(TermuxBridge.PERMISSION)
    }
    private fun ctx(approve: Boolean = true, asked: MutableList<Pair<String, String>>? = null) =
        ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), approve = { t, d -> asked?.add(t to d); approve })
    private fun call(args: String, c: ToolCtx = ctx()) = runBlocking { Tools.execute(c, "termux_run", args) }

    /** a fake Termux: answers every command at once, as the real service does through the PendingIntent */
    private fun answerWith(stdout: String = "", stderr: String = "", exit: Int = 0, extra: Bundle.() -> Unit = {}) {
        TermuxBridge.launcher = { _, i ->
            sent += i
            val id = (i.getParcelableExtra<android.app.PendingIntent>("com.termux.RUN_COMMAND_PENDING_INTENT"))!!.let { _ -> sent.size }
            // the request id travels inside the pending intent; the receiver reads it from the fill-in intent
            val reqId = shadowOf(i.getParcelableExtra<android.app.PendingIntent>("com.termux.RUN_COMMAND_PENDING_INTENT")!!).savedIntent.getIntExtra(TermuxBridge.EXTRA_ID, -1)
            TermuxBridge.deliver(reqId, Bundle().apply { putString("stdout", stdout); putString("stderr", stderr); putInt("exitCode", exit); extra() })
        }
    }

    @Before fun setUp() { val m = Mock().start(); app = Env.setup(m); sent.clear(); app.store.setGuardrails(true) }
    @After fun restore() { TermuxBridge.launcher = { c, i -> androidx.core.content.ContextCompat.startForegroundService(c, i) } }

    @Test fun without_termux_or_its_permission_the_tool_says_exactly_what_to_do() {
        shadowOf(app).denyPermissions(TermuxBridge.PERMISSION)
        assertTrue(call("""{"code":"echo hi"}""").contains("Termux is not installed") && call("""{"code":"echo hi"}""").contains("F-Droid"))
        installTermux(grant = false)
        val r = call("""{"code":"echo hi"}""")
        assertTrue(r, r.startsWith("ERROR") && r.contains("Run commands in Termux environment"))
        assertTrue("nothing was sent", sent.isEmpty())
    }

    @Test fun a_bash_command_is_approved_sent_with_the_right_intent_and_its_output_comes_back() {
        installTermux(grant = true); answerWith(stdout = "hello from termux\n")
        val asked = ArrayList<Pair<String, String>>()
        val r = call("""{"code":"echo hello from termux","timeout_seconds":30}""", ctx(asked = asked))
        assertEquals("exit code: 0\noutput:\nhello from termux", r)
        assertEquals("Run in Termux (bash)" to "echo hello from termux", asked.single())
        val i = sent.single()
        assertEquals(TermuxBridge.ACTION_RUN, i.action); assertEquals("com.termux.app.RunCommandService", i.component!!.className)
        assertEquals("${TermuxBridge.BIN}/bash", i.getStringExtra("com.termux.RUN_COMMAND_PATH"))
        assertArrayEquals(arrayOf("-c", "echo hello from termux"), i.getStringArrayExtra("com.termux.RUN_COMMAND_ARGUMENTS"))
        assertEquals(TermuxBridge.HOME, i.getStringExtra("com.termux.RUN_COMMAND_WORKDIR")); assertTrue(i.getBooleanExtra("com.termux.RUN_COMMAND_BACKGROUND", false))
    }

    @Test fun python_runs_through_the_python_binary_and_failures_are_reported_as_errors() {
        installTermux(grant = true); answerWith(stderr = "Traceback: boom", exit = 1)
        val r = call("""{"code":"print(1/0)","language":"python","workdir":"/data/data/com.termux/files/home/proj"}""")
        assertTrue(r, r.startsWith("ERROR: command failed.") && r.contains("exit code: 1") && r.contains("Traceback: boom"))
        val i = sent.single()
        assertEquals("${TermuxBridge.BIN}/python", i.getStringExtra("com.termux.RUN_COMMAND_PATH")); assertArrayEquals(arrayOf("-c", "print(1/0)"), i.getStringArrayExtra("com.termux.RUN_COMMAND_ARGUMENTS"))
        assertEquals("/data/data/com.termux/files/home/proj", i.getStringExtra("com.termux.RUN_COMMAND_WORKDIR"))
    }

    @Test fun a_denied_dangerous_or_secret_command_never_reaches_termux() {
        installTermux(grant = true); answerWith(stdout = "should not run")
        assertTrue(call("""{"code":"ls"}""", ctx(approve = false)).startsWith("DENIED"))
        val asked = ArrayList<Pair<String, String>>()
        app.store.setGuardrails(false)
        assertTrue("with guardrails off a normal command runs without a question", call("""{"code":"ls"}""", ctx(asked = asked)).contains("should not run") && asked.isEmpty())
        val d = call("""{"code":"rm -rf /"}""", ctx(approve = false, asked = asked))
        assertTrue(d, d.startsWith("DENIED") && asked.last().first.startsWith("Dangerous command in Termux"))
        val s = call("""{"code":"curl -H 'Authorization: Bearer ${"gh" + "p_" + "a".repeat(36)}' https://api.github.com/user"}""")
        assertTrue(s, s.startsWith("BLOCKED") && s.contains("Secrets are never put into commands"))
        assertEquals("only the one approved command was sent", 1, sent.size)
        assertTrue(call("""{"code":""}""").startsWith("ERROR"))
        val worker = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), readOnly = true)
        assertTrue(runBlocking { Tools.execute(worker, "termux_run", """{"code":"ls"}""") }.startsWith("ERROR"))
    }

    @Test fun long_output_is_cut_in_the_middle_and_a_timeout_is_reported_instead_of_hanging() {
        installTermux(grant = true); app.store.setGuardrails(false)
        answerWith(stdout = "A".repeat(20_000) + "END") { putInt("stdout_original_length", 90_000) }
        val r = call("""{"code":"yes | head -c 90000"}""")
        assertTrue(r, r.contains("characters cut") && r.endsWith("(Termux cut the output; print less, or write it to a file and read parts of it.)") && r.length < TermuxBridge.MAX_OUTPUT + 400)
        TermuxBridge.launcher = { _, i -> sent += i }   // Termux never answers
        val t0 = System.currentTimeMillis()
        val slow = call("""{"code":"sleep 100","timeout_seconds":5}""")
        assertTrue(slow, slow.startsWith("ERROR") && slow.contains("Timed out after 5 seconds"))
        assertTrue("it waited for the timeout, not forever", System.currentTimeMillis() - t0 in 4_500..15_000)
    }

    @Test fun plan_mode_blocks_it_and_a_security_exception_becomes_a_clear_message() {
        installTermux(grant = true)
        val plan = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), plan = true)
        assertTrue(runBlocking { Tools.execute(plan, "termux_run", """{"code":"ls"}""") }.startsWith("ERROR: PLAN MODE"))
        app.store.setGuardrails(false)
        TermuxBridge.launcher = { _, _ -> throw SecurityException("denied") }
        val r = call("""{"code":"ls"}""")
        assertTrue(r, r.startsWith("ERROR") && r.contains("does not have the Termux permission"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TermuxUiTest : UiBase() {
    @Test fun settings_shows_what_is_missing_for_termux() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        settingsList().performScrollToNode(hasTestTag("termux-status")); rule.waitForIdle()
        assertTrue(text("Termux installed: no")); assertTrue(text("Permission: not granted"))
        rule.onNodeWithTag("termux-test").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle()
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end && rule.onAllNodesWithTag("termux-result").fetchSemanticsNodes().isEmpty()) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(50); rule.waitForIdle() }
        assertTrue(text("Termux is not installed"))
    }
}
