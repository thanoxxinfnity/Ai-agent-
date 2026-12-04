package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ScreenAskTest {
    private fun jpeg(): ByteArray {
        val bmp = android.graphics.Bitmap.createBitmap(60, 120, android.graphics.Bitmap.Config.ARGB_8888)
        return java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
    @After fun clean() { AndroidControl.backend = null }

    @Test fun a_tap_takes_a_screenshot_puts_it_in_a_chat_with_the_question_and_returns_the_models_answer() {
        val m = Mock().start(); val app = Env.setup(m)
        app.extras.setBubbleChat("")
        m.script += m.text("You have a message from Alice asking about lunch.")
        val (chat, problem) = runBlocking { ScreenAsk.start(app, backend = FakeScreen(shot = Result.success(jpeg()))) }
        assertNull(problem); assertNotNull(chat)
        val answer = runBlocking { ScreenAsk.answer(app, chat!!, 20_000) }
        assertEquals("You have a message from Alice asking about lunch.", answer)
        val msgs = runBlocking { app.db.dao().messagesOnce(chat!!) }
        val user = msgs.first { it.role == "user" }
        assertEquals(ScreenAsk.DEFAULT_QUESTION, user.content)
        val att = Attachments.parse(user.attachments).single(); assertEquals("image", att.kind); assertTrue(java.io.File(att.path).length() > 0)
        assertTrue("the picture really went to the model", m.mainRequests.first { it.contains("\"messages\"") }.contains("image_url"))
        // a second tap soon after continues the same chat instead of making a new one
        m.script += m.text("Now it is a different screen.")
        val (again, p2) = runBlocking { ScreenAsk.start(app, "and now?", FakeScreen(shot = Result.success(jpeg()))) }
        assertNull(p2); assertEquals(chat, again)
        runBlocking { ScreenAsk.answer(app, again!!, 20_000) }
        assertEquals(2, runBlocking { app.db.dao().messagesOnce(chat!!) }.count { it.role == "user" })
    }

    @Test fun without_the_service_or_with_a_protected_screen_the_user_is_told_why_and_no_chat_is_made() {
        val m = Mock().start(); val app = Env.setup(m); app.extras.setBubbleChat("")
        AndroidControl.backend = null
        val (c1, p1) = runBlocking { ScreenAsk.start(app) }; assertNull(c1); assertTrue(p1!!, p1.contains("accessibility service is off"))
        val (c2, p2) = runBlocking { ScreenAsk.start(app, backend = FakeScreen(shot = Result.failure(IllegalStateException("This screen is protected (a secure window), so it cannot be captured.")))) }
        assertNull(c2); assertTrue(p2!!, p2.contains("protected"))
        assertEquals("", app.extras.bubbleChat())
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ControlSettingsUiTest : UiBase() {
    @Test fun settings_shows_the_service_state_the_bubble_permission_and_the_idle_switch_off_choice() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        AndroidControl.backend = null
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        settingsList().performScrollToNode(hasTestTag("control-status")); rule.waitForIdle()
        assertTrue(text("Accessibility service: off")); assertTrue(text("Display over other apps: not allowed yet"))
        settingsList().performScrollToNode(hasText("10 min")); rule.waitForIdle()
        rule.onNodeWithText("10 min").performClick(); rule.waitForIdle()
        assertEquals(10, rule.activity.getSharedPreferences("aura_control", android.content.Context.MODE_PRIVATE).getInt("idleOffMinutes", 0))
        rule.onNodeWithText("Never").performClick(); rule.waitForIdle()
        assertEquals(0, rule.activity.getSharedPreferences("aura_control", android.content.Context.MODE_PRIVATE).getInt("idleOffMinutes", -1))
        assertFalse("the bubble is off by default", vm().extras.bubbleOn.value)
    }
}
