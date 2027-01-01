package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import com.aura.agent.data.SandboxConn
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
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * The 3D studio driven by the sandbox itself (the real exec_server.py, a scripted model, stand-ins for Blender and Godot): Blender,
 * a shell command and Godot run on the studio, the files come to the chat, and the phone is never asked, so the work goes on when
 * the phone is offline. Only a studio the sandbox cannot reach at all is handed to the phone.
 */
class StudioSandboxServerTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    private fun run(mode: String, ttyd: String? = null): JsonObject {
        val dir = Files.createTempDirectory("studio").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            File("src/main/assets/cloud/aura_relay.py").copyTo(File(dir, "aura_relay.py"))
            val script = File(javaClass.classLoader!!.getResource("window_studio_check.py")!!.toURI())
            val p = ProcessBuilder(listOfNotNull("python3", script.absolutePath, dir.absolutePath, mode, ttyd)).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(240, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            return Json.parseToJsonElement(out.trim().lines().last()).jsonObject
        } finally { dir.deleteRecursively() }
    }

    private fun JsonObject.strings(k: String) = this[k]!!.jsonArray.map { it.jsonPrimitive.content }

    /** what a run on the studio machine gives, whichever way the sandbox reached it */
    private fun ranOnTheStudio(o: JsonObject, machine: String) {
        assertTrue(o["done"]!!.jsonPrimitive.boolean)
        assertEquals("the phone is never asked", 0, o["asks"]!!.jsonArray.size)
        val r = o.strings("results")
        assertTrue(r[0], r[0].startsWith("exit 0\nBlender 4.2.0 (stand-in) on $machine"))
        assertTrue("the model comes to the chat", r[0].endsWith("Sent robot.glb (64 bytes) to the user's chat: it shows as a card they can download, share or open."))
        assertTrue(r[1], r[1].contains("studio says hi from $machine"))
        assertTrue("the app's aura-apk was put on the studio and runs there: " + r[1], r[1].contains("AURA_APK_STANDIN coin-runner on $machine"))
        assertFalse("only aura-* helpers are put there", o["bad_helper"]!!.jsonPrimitive.boolean)
        assertTrue("an APK export lists one line for its files", r[2].contains("(packed 8 files)") && !r[2].contains("ADDING:"))
        assertTrue(r[2].contains("Sent game.apk (204 bytes)"))
        assertTrue("a tool script gets a frame limit", r[3].contains("--script res://tool.gd --quit-after 10000"))
        assertTrue("Godot's script errors fail the step", r[3].startsWith("exit 0, but with script errors") && r[3].contains("Fix the file and line it names"))
        assertEquals(listOf(false, false, false, true, false), o["errs"]!!.jsonArray.map { it.jsonPrimitive.boolean })
        val files = o["files"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("robot.glb", "game.apk", "robot.glb"), files.map { it["name"]!!.jsonPrimitive.content })
        assertEquals(listOf("glTF", "PK\u0003\u0004", "glTF"), files.map { it["head"]!!.jsonPrimitive.content })
        assertTrue("kept on the sandbox for the phone to fetch", files.all { it["kept"]!!.jsonPrimitive.boolean })
        assertTrue("the studio's login never shows", r.none { "studio-pass-123" in it })
        assertTrue(o.strings("lives").containsAll(listOf("Running Blender in your 3D studio", "Exporting with Godot in your 3D studio")))
    }

    @Test fun the_sandbox_runs_blender_and_godot_on_a_studio_with_aura_server() {
        Assume.assumeTrue(has("python3"))
        val o = run("http")
        ranOnTheStudio(o, "studio-box")
        assertEquals(listOf("game.apk", "robot.glb"), o.strings("studio_out"))
        assertEquals("nothing runs on the sandbox itself", emptyList<String>(), o.strings("sandbox_out"))
    }

    @Test fun the_sandbox_opens_a_web_terminal_studio_itself() {
        Assume.assumeTrue(has("python3"))
        // a ttyd binary (the one Daytona serves): AURA_TTYD, or ttyd on the PATH
        val ttyd = System.getenv("AURA_TTYD")?.takeIf { File(it).canExecute() } ?: listOf("/usr/bin/ttyd", "/usr/local/bin/ttyd").firstOrNull { File(it).canExecute() }
        Assume.assumeTrue("no ttyd here", ttyd != null)
        val o = run("ttyd", ttyd)
        ranOnTheStudio(o, "studio-box")
        assertTrue("the relay was typed into the terminal", o["relay_typed"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("game.apk", "robot.glb"), o.strings("studio_out"))
    }

    @Test fun a_studio_on_the_sandbox_machine_runs_right_there() {
        Assume.assumeTrue(has("python3"))
        val o = run("same")
        ranOnTheStudio(o, "sandbox-box")
        assertEquals(listOf("game.apk", "robot.glb"), o.strings("sandbox_out"))
    }

    @Test fun only_a_studio_the_sandbox_cannot_reach_is_handed_to_the_phone() {
        Assume.assumeTrue(has("python3"))
        val o = run("down")
        assertEquals(listOf("tool", "studio_shell"), o["asks"]!!.jsonArray.single().jsonArray.map { it.jsonPrimitive.content })
        val r = o.strings("results").single()
        assertTrue(r, r.startsWith("(This machine could not reach your 3D studio") && r.endsWith("phone did it"))
    }
}

/** The phone sends the sandbox where the studio is, so the sandbox can drive it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StudioSandboxAppTest {
    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun the_task_carries_the_studio_and_knows_when_it_is_the_sandbox_itself() {
        val app = ApplicationProvider.getApplicationContext<App>()
        try {
            app.extras.setStudio("https://studio.example.com", "studio-user", "pw-studio-1")
            val other = app.studio.forSandbox(SandboxConn("s", "Sandbox", "https://sandbox.example.com"))!!
            assertEquals("https://studio.example.com", other["base"]!!.jsonPrimitive.content)
            assertEquals(okhttp3.Credentials.basic("studio-user", "pw-studio-1"), other["auth"]!!.jsonPrimitive.content)
            assertFalse(other["same"]!!.jsonPrimitive.boolean)
            assertTrue("safe mode by default", other["safe"]!!.jsonPrimitive.boolean)
            assertTrue("the relay goes along for a web terminal", other["relay"]!!.jsonPrimitive.content.contains("Zauric relay"))
            assertTrue("the APK builder goes along, for the sandbox to put on the studio",
                other["helpers"]!!.jsonObject["aura-apk"]!!.jsonPrimitive.content.contains("AURA_APK_OK"))
            // the same address in another form is the sandbox's own machine
            assertTrue(app.studio.forSandbox(SandboxConn("s", "Sandbox", "studio.example.com/"))!!["same"]!!.jsonPrimitive.boolean)
            // a login written into the address is used when the fields are empty
            app.extras.setStudio("https://me:pw-in-url@studio.example.com", "", "")
            assertEquals(okhttp3.Credentials.basic("me", "pw-in-url"), app.studio.forSandbox(null)!!["auth"]!!.jsonPrimitive.content)
            app.extras.setStudio("", "", "")
            assertNull("no studio, nothing sent", app.studio.forSandbox(null))
        } finally { app.extras.setStudio("", "", "") }
    }

    @Test fun a_sandbox_task_is_sent_with_the_studio() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val starts = CopyOnWriteArrayList<String>()
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p == "/agent/start" -> { starts += r.body.readUtf8(); json("{\"task\":\"t1\"}") }
                    p.startsWith("/agent/events") -> json("{\"events\":[{\"i\":0,\"t\":\"text\",\"d\":\"Done.\"}],\"done\":true,\"next\":1,\"live\":\"\"}")
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", s.url("/v1").toString(), "sk-1", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.extras.setSandboxUrl(s.url("/").toString().trimEnd('/'))
            app.extras.setWindowMode(true)
            app.extras.setStudio("https://studio.example.com", "studio-user", "pw-studio-1")
            app.window.online = { true }; app.window.schedule = {}
            val dao = app.db.dao(); val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "make me a robot model", Ids.now()))
                app.window.submit(id)
                app.window.poll(id)
            }
            val body = Json.parseToJsonElement(starts.single()).jsonObject
            val st = body["studio"]!!.jsonObject
            assertEquals("https://studio.example.com", st["base"]!!.jsonPrimitive.content)
            assertFalse(st["same"]!!.jsonPrimitive.boolean)
            // the tools still go along: the model needs them, and the phone runs one only when the sandbox cannot reach the studio
            assertEquals(listOf("studio_blender", "studio_godot", "studio_shell", "studio_send_file", "make_game_apk", "model_search", "model_get", "model_make"),
                body["phone_tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content })
        } finally {
            s.shutdown(); app.extras.setStudio("", "", ""); app.extras.setWindowMode(true)
        }
    }
}
