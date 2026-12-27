package com.aura.agent

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** the test device cannot draw the magnifying glass that opens while a finger holds the text */
@Implements(android.widget.Magnifier::class)
class NoMagnifier {
    @Suppress("unused") @Implementation fun show(x: Float, y: Float) {}
    @Suppress("unused") @Implementation fun show(x: Float, y: Float, wx: Float, wy: Float) {}
    @Suppress("unused") @Implementation fun update() {}
    @Suppress("unused") @Implementation fun dismiss() {}
}

/** A selection in an answer goes away by a tap (on the text or anywhere else) and by Back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", shadows = [NoMagnifier::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectionTest : UiBase() {
    /** windows on the screen: an open selection adds its two handles */
    private fun windows(): Int {
        rule.waitForIdle()
        val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        return (wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(wmg) as List<*>).size
    }

    @Test fun a_tap_or_back_ends_a_selection() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = rule.activity.application as App
        val id = Ids.id(); val t = Ids.now() - 60_000
        runBlocking {
            app.db.dao().upsertChat(ChatEntity(id, "Words", t, t, titled = true))
            app.db.dao().upsertMessage(MessageEntity("u1", id, "user", "say something", t + 1))
            app.db.dao().upsertMessage(MessageEntity("a1", id, "assistant", "Wonderful selectable sentence", t + 2))
        }
        rule.runOnUiThread { vm().openChat(id) }
        assertTrue(text("Wonderful selectable sentence"))
        val none = windows()
        val answer = rule.onNodeWithText("Wonderful selectable sentence", useUnmergedTree = true)
        fun select() { answer.performTouchInput { longClick(Offset(40f, height / 2f)) }; assertTrue("nothing was selected", windows() > none) }
        select()
        rule.onAllNodes(isRoot())[0].performTouchInput { click(Offset(width / 2f, height * 0.6f)) }
        assertEquals("a tap beside the text", none, windows())
        select(); answer.performTouchInput { click(Offset(40f, height / 2f)) }
        assertEquals("a tap on the text", none, windows())
        select(); rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals("Back", none, windows()); assertFalse(rule.activity.isFinishing)
        assertTrue("Back only ended the selection", text("Wonderful selectable sentence"))
    }
}
