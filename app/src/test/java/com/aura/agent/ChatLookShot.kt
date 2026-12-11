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
            for ((n, a) in listOf("cloud_exec" to """{"command":"./gradlew build"}""", "github_read_file" to """{"path":"app/Main.kt"}""",
                    "edit_file_diff" to """{"path":"app/Main.kt"}""", "cloud_exec" to """{"command":"./gradlew test"}""", "cloud_exec" to """{"command":"git push"}"""))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", "ok", ++t, toolName = n, toolArgs = a))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "The build failed because `Main.kt` imported a missing class. I fixed the import and ran `./gradlew test`: all tests pass.", ++t))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", "ok", ++t, toolName = "web_search", toolArgs = """{"query":"kotlin 2.1 release notes"}"""))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "Kotlin 2.1 is the newest release; see the [release notes](https://kotlinlang.org).", ++t))
        }
        rule.runOnUiThread { vm().openChat(id) }
        settle(); Thread.sleep(500); settle()
        assertTrue(rule.onAllNodesWithText("Ran 3 commands", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodesWithText("Ran 3 commands", substring = true)[0].performClick(); settle(); Thread.sleep(300); settle()
        var bmp: android.graphics.Bitmap? = null
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
        }
        java.io.File("build/chat-look.png").outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}

