package com.aura.agent

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Long-press on a message you sent: its time, copy, select, edit, improve prompt (same request written clearer), retry, share. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageMenuTest : UiBase() {
    private fun sse(t: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${org.json.JSONObject.quote(t)}}}]}\n\ndata: [DONE]\n\n")

    /** the screen with every window on it (the menu is a popup window of its own), saved for a look by eye */
    private fun shot(path: String) = runCatching<Unit> {
        rule.runOnUiThread {
            val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST")
            val views = wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(wmg) as List<android.view.View>
            val root = rule.activity.window.decorView
            val bmp = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            for (v in views) {
                val at = IntArray(2); v.getLocationOnScreen(at)
                val lp = v.layoutParams as? android.view.WindowManager.LayoutParams
                if (v !== root && lp != null && lp.dimAmount > 0f && (lp.flags and android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) c.drawColor(android.graphics.Color.argb((lp.dimAmount * 255).toInt(), 0, 0, 0))
                c.save(); c.translate(at[0].toFloat(), at[1].toFloat()); v.draw(c); c.restore()
            }
            java.io.File(path).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }.onFailure { java.io.File("$path.txt").writeText(it.stackTraceToString()) }

    @Test fun long_press_menu_edit_and_improve_prompt() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = rule.activity.application as App
        val improvedText = "Build a to-do app in Kotlin with:\n1. Add, edit and delete tasks\n2. A dark mode"
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(r: RecordedRequest): MockResponse {
                    val b = r.body.readUtf8(); asked += b
                    return when {
                        "clearer prompt for an AI assistant" in b -> sse(improvedText)
                        "chat title" in b.lowercase() || "write chat titles" in b.lowercase() -> sse("To-do app")
                        else -> sse("Sure, here is the plan.")
                    }
                }
            }
            start()
        }
        app.store.providers.value.forEach { app.store.deleteProvider(it.id) }
        app.store.upsertProvider(Provider("p", "T", server.url("/v1").toString().trimEnd('/'), "fake-test-key-not-real-0101", models = listOf("m"), defaultModel = "m"))
        app.store.select("p", "m")
        val dao = app.db.dao(); val id = Ids.id(); var t = Ids.now() - 60_000
        runBlocking {
            dao.upsertChat(ChatEntity(id, "To-do app", t, t, titled = true))
            dao.upsertMessage(MessageEntity("u1", id, "user", "todo app bana do aur dark mode bhi pls", ++t))
            dao.upsertMessage(MessageEntity("a1", id, "assistant", "OLD ANSWER", ++t))
        }
        rule.runOnUiThread { vm().openChat(id) }
        assertTrue(text("OLD ANSWER"))

        // long-press: the menu with the time and every action
        rule.onNodeWithTag("user-bubble").performTouchInput { longClick() }; rule.waitForIdle()
        for (label in listOf("Sent today", "Copy message", "Select text", "Edit", "Improve prompt", "Retry from here", "Share")) assertTrue(label, text(label))
        shot("build/message-menu.png")

        // select text opens the whole message, free to select
        rule.onNodeWithTag("menu-select").performClick(); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("select-dialog").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("Select text").assertExists()
        rule.onNodeWithTag("select-close").performClick(); rule.waitForIdle()
        assertTrue("closed", rule.onAllNodesWithTag("select-dialog").fetchSemanticsNodes().isEmpty())

        // improve prompt: the same request written clearer, in the box to check, with the original one tap away
        rule.onNodeWithTag("user-bubble").performTouchInput { longClick() }; rule.waitForIdle()
        rule.onNodeWithTag("menu-improve").performClick()
        assertTrue("improved text in the box", text("1. Add, edit and delete tasks"))
        assertTrue(text("Show original") && text("Editing your message"))
        shot("build/improve-prompt.png")
        assertTrue("the rewrite keeps the user's message", asked.any { "clearer prompt for an AI assistant" in it && "todo app bana do aur dark mode bhi pls" in it })

        // sending replaces the old message and the replies after it
        rule.onNodeWithTag("send").performClick()
        assertTrue(text("Sure, here is the plan."))
        val msgs = runBlocking { dao.messagesOnce(id) }
        assertEquals(improvedText, msgs.first { it.role == "user" }.content)
        assertTrue("old message and reply are gone", msgs.none { it.id == "u1" || it.id == "a1" })
        assertTrue(rule.onAllNodesWithTag("editing-banner").fetchSemanticsNodes().isEmpty())
        server.shutdown()
    }
}
