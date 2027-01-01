package com.aura.agent

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GameDevTest {
    private val app: App get() = ApplicationProvider.getApplicationContext()

    @Test fun games_have_an_effort_of_their_own() {
        app.store.setThinkMode(ThinkMode.MEDIUM)
        assertEquals(ThinkMode.MEDIUM, CoreCode.mode(app))
        assertFalse(app.runner.windowPrompt().contains("GAME DEV is on"))
        app.store.setGameDev(true)
        assertEquals("Core Killer until the user picks another", ThinkMode.KILLER, CoreCode.mode(app))
        assertEquals("the chat's own level is kept", ThinkMode.MEDIUM, app.store.thinkMode.value)
        val p = app.runner.windowPrompt()
        assertTrue(p.contains("GAME DEV is on") && p.contains("view_image") && p.contains("game_lesson"))
        app.store.setGameEffort(ThinkMode.HIGH)
        assertEquals(ThinkMode.HIGH, CoreCode.mode(app)); assertEquals(ThinkMode.HIGH, CoreCode.mode(app.store, null))
        app.store.setGameDev(false)
        assertEquals(ThinkMode.MEDIUM, CoreCode.mode(app))
        assertEquals("only this chat makes a game", ThinkMode.HIGH, CoreCode.mode(app, true))
        app.store.setThinkMode(ThinkMode.KILLER)
        assertEquals("a level picked for games wins there", ThinkMode.HIGH, CoreCode.mode(app, true))
    }

    @Test fun asking_for_a_game_is_heard_in_three_languages() {
        for (s in listOf("ek racing game bana do", "Mujhe 3D game banana hai", "Make me a zombie game", "build a small platformer game for android", "गेम बनाना है", "एक अच्छा सा गेम बना दो ना",
            "Godot me game banao", "please improve my game", "Hello bro. Ek mast game banwa do")) assertTrue(s, GameDev.wants(s))
        for (s in listOf("hi", "what is the best game", "make a website for game developers", "game website bana do", "गेम की वेबसाइट बना दो", "game mat banao", "don't make a game", "make a poster", "the game was good. Now make a list of cities",
            "I am going to play a game")) assertFalse(s, GameDev.wants(s))
    }

    @Test fun a_chat_that_asks_for_a_game_turns_it_on_for_itself_only() = runBlocking {
        val dao = app.db.dao(); val a = Ids.id(); val b = Ids.id()
        for ((id, text) in listOf(a to "ek racing game bana do", b to "hello")) { dao.upsertChat(ChatEntity(id, "c", 1, 1)); dao.upsertMessage(MessageEntity(Ids.id(), id, "user", text, 2)) }
        assertTrue(GameDev.active(app, a)); assertFalse(GameDev.active(app, b)); assertFalse(app.store.gameDev.value)
    }

    @Test fun what_the_user_says_about_games_is_kept_for_the_next_one() {
        assertFalse(GameDev.prompt(app.store).contains("earlier games"))
        app.store.addGameLesson("The camera must stay\n behind the hero"); app.store.addGameLesson("the camera must stay behind the hero"); app.store.addGameLesson("short")
        assertEquals(listOf("the camera must stay behind the hero"), app.store.gameLessons.value)
        assertTrue(GameDev.prompt(app.store).contains("- the camera must stay behind the hero"))
        assertEquals("kept after a restart", app.store.gameLessons.value, Store(app).gameLessons.value)
        repeat(50) { app.store.addGameLesson("Lesson number $it is long enough") }
        assertEquals(40, app.store.gameLessons.value.size)
        app.store.removeGameLesson("Lesson number 49 is long enough")
        assertFalse(app.store.gameLessons.value.any { "49" in it })
    }
}

/** A real exec_server with a scripted model (game_dev_check.py). */
class GameDevServerTest {
    @Test fun the_sandbox_shows_pictures_and_holds_an_unplayed_game_back() {
        org.junit.Assume.assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("gamedev").toFile()
        val o = try {
            java.io.File("src/main/assets/cloud/exec_server.py").copyTo(java.io.File(dir, "exec_server.py"))
            val script = java.io.File(javaClass.classLoader!!.getResource("game_dev_check.py")!!.toURI())
            val err = java.io.File(dir, "err.txt")
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).redirectError(err).start()
            val out = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(err.readText(), 0, p.exitValue())
            Json.parseToJsonElement(out.trim().lines().last()).jsonObject
        } finally { dir.deleteRecursively() }
        fun l(k: String, f: String) = o[k]!!.jsonObject[f]!!.jsonArray
        fun s(k: String, f: String) = l(k, f).map { it.jsonPrimitive.content }
        assertEquals("the model sees the picture, and only the newest two stay", listOf(0, 1, 2, 2, 2, 2), l("eyes", "pics").map { it.jsonPrimitive.int }.take(6))
        assertTrue(s("eyes", "results").last().startsWith("ERROR: this is not a PNG"))
        assertTrue("a model without eyes is told what another one sees", "A blue square." in s("helped", "results").last())
        assertTrue("and never left to guess", s("alone", "results").last().startsWith("ERROR: you cannot see pictures"))
        // finished means: played and looked at, three rounds, then the player's last check
        assertEquals(listOf("Finished 5"), s("game", "texts"))
        val notes = s("game", "notes"); assertEquals(4, notes.size)
        assertTrue("play it after your last change" in notes[0] && "round 1 of 3" in notes[0] && "round 3 of 3" in notes[2] && "The last check" in notes[3])
        assertTrue(s("held", "results")[1].startsWith("ERROR: not sent")); assertTrue(s("held", "results")[3].startsWith("Sent g.apk"))
        // no grey boxes: the know-how is read before the first line of a game is written
        val first = s("first", "results")
        assertTrue(first.toString(), first[0].startsWith("ERROR: not written yet") && "game-maker, godot-games, realistic-graphics" in first[0])
        assertTrue("game-maker" !in first[2].substringBefore("(all") && first[2].startsWith("ERROR: not written yet") && first[5].startsWith("Wrote"))
        assertFalse("an engine that ends with 0 but reports errors did not pass", "Check passed" in s("godot", "results")[0])
        assertTrue("a black game is not sent", "mostly black" in s("dark", "results")[3] && s("dark", "results")[3].startsWith("ERROR: not sent") && s("dark", "results")[5].startsWith("Sent"))
        assertTrue("a bare mark does not end an unplayed game", s("mark", "notes").isNotEmpty() && s("mark", "results").size == 3)
        assertEquals("without Game Dev files go out as always", 1, l("plain", "texts").size)
        assertEquals("a model that will not work is let go", listOf("Finished"), s("lazy", "texts"))
        assertTrue("questions and talk are not held", l("question", "notes").isEmpty() && l("chat", "notes").isEmpty())
        assertEquals(listOf("The camera must stay behind the hero."), o["lessons"]!!.jsonArray.map { it.jsonPrimitive.content })
        val sent = o["effort"]!!.jsonObject
        assertEquals("the level reaches the provider", "high", sent["first"]!!.jsonPrimitive.content)
        assertTrue("one that refuses it is asked without, once", sent["refused"]!!.jsonPrimitive.int == 1)
        assertEquals(listOf("I plan.", "Here it is."), o["thoughts"]!!.jsonArray.map { it.jsonPrimitive.content })
        val limits = o["limits"]!!.jsonArray.map { it.jsonPrimitive.contentOrNull }
        assertTrue(limits[0], "today's requests for this model (20 a day)" in limits[0]!! && "about 20 hours" in limits[0]!!)
        assertEquals("a limit per minute is waited for", null, limits[1]); assertEquals("23.5", limits[2])
        assertTrue("does not include this model" in limits[3]!!)
        assertEquals("a silent model is left for the next one", "504 True", o["deaf"]!!.jsonPrimitive.content)
        assertEquals("and is not asked first at every step", "true", o["rests"]!!.jsonPrimitive.content)
        assertEquals("old request files go, new and other files stay", listOf(false, true, true), o["cleared"]!!.jsonArray.map { it.jsonPrimitive.boolean })
    }
}

/** The opening, moment by moment, saved as pictures. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GameDevIntroShot {
    @get:org.junit.Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun the_opening_draws_every_moment() = shots("")
    @Test @Config(qualifiers = "w760dp-h360dp-land-xhdpi") fun and_on_its_side() = shots("-wide")
    private fun shots(more: String) {
        val p = androidx.compose.runtime.mutableFloatStateOf(0f)
        rule.setContent { com.aura.agent.ui.AuraTheme(true) { com.aura.agent.ui.GameDevFrame(p.floatValue, Modifier.fillMaxSize()) } }
        for (t in listOf(0f, 0.3f, 0.47f, 0.55f, 0.65f, 0.85f, 1f)) { p.floatValue = t; rule.waitForIdle()
            val v = rule.activity.window.decorView
            val pic = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
            val dir = java.io.File(System.getenv("AURA_SHOTS") ?: "build/shots").also { it.mkdirs() }
            java.io.File(dir, "intro$more-${(t * 100).toInt()}.png").outputStream().use { o -> pic.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o) }
            val seen = (0 until v.height step 40).map { pic.getPixel(v.width / 2, it) }.toSet().size
            if (t in 0.1f..0.9f) assertTrue("something is drawn at $t", seen > 5)
        }
    }
}

/** The box in the model sheet, in a chat that asked for a game. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GameDevUiTest : UiBase() {
    @Test fun the_box_shows_and_steers_the_effort_for_games() {
        rule.mainClock.autoAdvance = false
        fun settle() { repeat(20) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
        fun shot(n: String) = screenAll((System.getenv("AURA_SHOTS") ?: "build/shots").also { java.io.File(it).mkdirs() } + "/$n.png")
        settle(); rule.onNodeWithText("Skip for now").performClick(); settle()
        val app = rule.activity.application as App
        app.store.upsertProvider(Provider("p", "T", "http://127.0.0.1:9/v1", "sk-1", models = listOf("m-one", "m-two"), defaultModel = "m-one")); app.store.select("p", "m-one")
        app.store.setThinkMode(ThinkMode.MEDIUM); app.store.addGameLesson("The camera must stay behind the hero")
        val dao = app.db.dao(); val id = Ids.id(); var t = Ids.now()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "Game", t, t)); dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "Ek racing game bana do", ++t))
            for (n in 1..4) {
                dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "", ++t, thinking = "I plan step $n."))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", "[exit 0]", ++t, toolName = "cloud_exec", toolArgs = """{"command":"cd game && make $n"}"""))
            }
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "The track is ready. Next comes the car.", ++t))
        }
        rule.runOnUiThread { vm().openChat(id) }; settle(); Thread.sleep(400); settle()
        assertEquals("four steps and their thoughts are one line", 1, rule.onAllNodesWithText("Ran 4 commands", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Thought process", substring = true).fetchSemanticsNodes().size)
        shot("gamedev-chat")
        rule.onNodeWithTag("gamedev-chip", useUnmergedTree = true).performClick(); settle(); Thread.sleep(300); settle()
        rule.onNodeWithTag("gamedev-auto", useUnmergedTree = true).performScrollTo().assertExists(); settle()
        rule.onNodeWithText("EFFORT FOR GAMES", useUnmergedTree = true).assertExists()
        shot("gamedev-sheet")
        rule.onNodeWithTag("gamedev-lessons", useUnmergedTree = true).performScrollTo(); settle()
        shot("gamedev-sheet2")
        rule.onNodeWithTag("gamedev-lessons", useUnmergedTree = true).performClick(); settle(); Thread.sleep(300); settle()
        shot("gamedev-lessons0")
        rule.onNodeWithText("The camera must stay behind the hero", useUnmergedTree = true).assertExists()
        shot("gamedev-lessons")
        rule.onNodeWithText("Done").performClick(); settle()
        rule.onNodeWithTag("gamedev-toggle", useUnmergedTree = true).performScrollTo(); settle()
        rule.onNodeWithTag("gamedev-toggle", useUnmergedTree = true).performClick(); settle()
        assertTrue(app.store.gameDev.value); assertTrue("the opening plays", vm().gameIntro.value)
        assertEquals(ThinkMode.MEDIUM, app.store.thinkMode.value)
    }
}
