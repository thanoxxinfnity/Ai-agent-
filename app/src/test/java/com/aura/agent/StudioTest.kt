package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.StudioHub
import com.aura.agent.data.Attachment
import com.aura.agent.data.Attachments
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The 3D studio on a real Zauric server (with stand-ins for blender and godot): the status badge reads what is installed, the AI's
 * Blender script runs and its .glb comes back as a chat file, and in window mode the sandbox hands the studio tools to the phone.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StudioTest {
    private lateinit var rig: StudioRig
    private val base get() = rig.base
    private val home get() = rig.home

    @Before fun start() { Assume.assumeTrue(StudioRig.usable()); rig = StudioRig() }
    @After fun stop() { if (::rig.isInitialized) rig.stop() }

    @Test fun the_studio_connects_runs_blender_and_gives_the_model_file() {
        val app = ApplicationProvider.getApplicationContext<App>()
        app.extras.setStudio(base, "", ""); app.extras.setStudioSafe(true)
        runBlocking {
            assertEquals(StudioHub.Conn.CONNECTED, app.studio.check())
            val info = app.studio.info.value!!
            assertEquals("4.3.2", info.blender); assertTrue(info.godot!!.startsWith("4.8")); assertTrue(info.apk)
            assertTrue(app.studio.defs().map { it.name }.containsAll(StudioHub.NAMES))

            val files = ArrayList<Attachment>()
            val script = "import os\np = os.path.expanduser('~/aura-studio/out/cube.glb')\nopen(p, 'wb').write(b'glTF-test')\nprint('made the cube in', os.getcwd())"
            val (text, err) = app.studio.run("studio_blender", buildJsonObject { put("script", script); put("output", "~/aura-studio/out/cube.glb") }) { files += it }
            assertFalse(text, err)
            assertTrue(text, "made the cube in" in text && "aura-studio/projects" in text && "Gave the user cube.glb" in text)
            val f = files.single()
            assertEquals("cube.glb", f.name); assertEquals("model/gltf-binary", f.mime); assertEquals("glTF-test", File(f.path).readText())

            val (g, gErr) = app.studio.run("studio_godot", buildJsonObject { put("args", "--import"); put("project", "mygame") })
            assertFalse(g, gErr); assertTrue(g, "godot ran: --headless --path" in g && "projects/mygame --import" in g)
            // the app's one-step APK builder is put on the studio, ready to run
            val helper = File(home, "aura-studio/bin/aura-apk")
            assertTrue(helper.canExecute() && helper.readText().startsWith("#!/usr/bin/env bash\n# aura-apk"))
            assertTrue(File(home, "aura-studio/bin/aura-game").let { it.canExecute() && "AURA_GAME_VERSION" in it.readText() })

            // an APK export that needs other Android build tools: they are added, and the export runs again
            val (e, eErr) = app.studio.run("studio_godot", buildJsonObject { put("project", "mygame"); put("args", "--export-debug \"Android\" \$HOME/aura-studio/out/g.apk") })
            assertFalse(e, eErr)
            assertTrue(e, "godot ran: --headless --path" in e && "--export-debug Android" in e)
            val installed = File(home, "aura-studio/android-sdk/installed").readText()
            assertTrue(installed, "build-tools;36.1.0" in installed && "--sdk_root=" in installed && "jdk17" in installed)
            assertTrue("Godot's coloured lines reach the AI as plain text: $e", "[ DONE ]" in e && "\u001B" !in e && "[92m" !in e)

            // a failing script is an error the AI sees, with what it printed
            val (bad, badErr) = app.studio.run("studio_blender", buildJsonObject { put("script", "raise SystemExit('no mesh here')") })
            assertTrue(bad, badErr && "no mesh here" in bad)

            // Godot exits with 0 after a script error: the tool says it failed all the same
            val (broken, brokenErr) = app.studio.run("studio_godot", buildJsonObject { put("project", "mygame"); put("args", "--script res://broken.gd") })
            assertTrue(broken, brokenErr && "Parse Error" in broken && StudioHub.SCRIPT_NOTE in broken)
            // a tool script cannot keep Godot running until the timeout
            val (tool, toolErr) = app.studio.run("studio_godot", buildJsonObject { put("project", "mygame"); put("args", "--script res://build.gd") })
            assertFalse(tool, toolErr); assertTrue(tool, "--script res://build.gd --quit-after 10000" in tool)
        }
        // a studio that does not answer shows as disconnected, with the reason
        app.extras.setStudio("http://127.0.0.1:9", "", "")
        runBlocking { assertEquals(StudioHub.Conn.DISCONNECTED, app.studio.check()) }
        assertNotNull(app.studio.problem.value)
        app.extras.setStudio("", "", ""); app.studio.forget()
        assertTrue("no studio, no tools", app.studio.defs().isEmpty())
    }

    @Test fun the_setup_script_updates_safely() {
        val dir = java.nio.file.Files.createTempDirectory("studioupdate").toFile()
        try {
            val check = File(javaClass.classLoader!!.getResource("studio_update_check.sh")!!.toURI())
            val p = ProcessBuilder("bash", check.absolutePath, File("src/main/assets/cloud/studio_setup.sh").absolutePath, dir.absolutePath).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, java.util.concurrent.TimeUnit.SECONDS))
            val r = out.lines().filter { "=" in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim() }
            fun v(b: String, g: String) = "blender=$b godot=$g.stable.official.abc"
            assertEquals(out, v("4.9.0", "4.4"), r["first"])
            assertEquals("a setup without updates keeps what is there", v("4.9.0", "4.4"), r["plain"])
            assertEquals(out, v("4.10.1", "4.4.1"), r["update"])
            assertTrue(out, "Blender 4.9.0 to 4.10.1" in r["said"]!! && "Godot 4.4 to 4.4.1" in r["said"]!!)
            assertEquals("the version before stays", "AURA_BLENDER 4.9.0 4.4.stable.official.abc", r["previous"])
            assertEquals("nothing newer, nothing downloaded", "0", r["downloads"])
            assertEquals("a wrong checksum is not used", v("4.10.1", "4.4.1"), r["badsum"])
            assertEquals("a release that does not start is not used", v("4.10.1", "4.4.1"), r["broken"])
            assertEquals("and not downloaded again", "0", r["brokenagain"])
            assertEquals("a studio at work is left alone", "4", r["busy"])
            assertEquals(out, v("4.13.0", "4.7"), r["third"])
            assertEquals("two versions on the disk, no more", "blender-4.10.1-linux-x64 blender-4.13.0-linux-x64 godot-4.4.1-stable godot-4.7-stable", r["folders"])
            assertEquals("no download left behind", "0", r["left"])
            assertEquals("without the sites the tools stay as they are", v("4.13.0", "4.7"), r["offline"])
        } finally { dir.deleteRecursively() }
    }

    @Test fun the_app_updates_the_studio_once_a_day() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val real = StudioHub.SETUP_SCRIPT
        val log = File(home, "runs")
        app.extras.setStudio(base, "", ""); app.extras.setStudioUpdate(true)
        fun script(end: String) { StudioHub.SETUP_SCRIPT = { "echo \"\$1\" >> ~/runs\n$end\n" } }
        try {
            runBlocking {
                val now = 1_900_000_000_000L; val day = 24 * 3600_000L
                script("echo 'Busy'; exit 4")
                assertNull("a busy studio is asked again later", app.studio.autoUpdate(now))
                script("echo '[studio] UPDATED: Godot 4.8 to 4.8.1'\necho 'STUDIO_STATUS blender=5.3.1 godot=4.8.1.stable apk=yes ram_mb=8000 disk_free=20G'")
                assertEquals("Godot 4.8 to 4.8.1", app.studio.autoUpdate(now))
                assertEquals("4.8.1.stable", app.studio.info.value!!.godot)
                assertTrue(app.studio.note.value, "Godot 4.8 to 4.8.1" in app.studio.note.value)
                assertNull("not twice a day", app.studio.autoUpdate(now + day / 2))
                assertEquals(listOf("update", "update"), log.readLines())
                app.extras.setStudioUpdate(false)
                assertNull("not when it is switched off", app.studio.autoUpdate(now + 2 * day))
                app.extras.setStudioUpdate(true)
                assertNotNull(app.studio.autoUpdate(now + 2 * day))
                assertEquals(3, log.readLines().size)
            }
        } finally { StudioHub.SETUP_SCRIPT = real; app.extras.setStudioUpdate(true); app.extras.setStudio("", "", ""); app.studio.forget() }
    }

    @Test fun in_window_mode_the_sandbox_runs_studio_tools_itself() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val bodies = CopyOnWriteArrayList<String>()
        val n = AtomicInteger()
        val model = MockWebServer()
        model.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8(); bodies += body
                val call = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"studio_blender\"," +
                    "\"arguments\":${JsonPrimitive("{\"script\":\"import os\\nopen(os.path.expanduser('~/aura-studio/out/ship.glb'),'wb').write(b'glTF')\\nprint('ship ready')\",\"output\":\"~/aura-studio/out/ship.glb\"}")}}}]},\"finish_reason\":\"tool_calls\"}]}"
                val done = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Your ship model is ready.\"},\"finish_reason\":\"stop\"}]}"
                return MockResponse().setHeader("Content-Type", "application/json").setBody(if (body.contains("\"tools\"") && !body.contains("ship ready") && n.incrementAndGet() == 1) call else done)
            }
        }
        model.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("studio-p", "S", model.url("/v1").toString(), "sk-s", models = listOf("m"), defaultModel = "m"))
            app.store.select("studio-p", "m")
            app.extras.setSandboxUrl(base); app.extras.setStudio(base, "", "")
            app.extras.setWindowMode(true)
            app.window.online = { true }; app.window.schedule = {}; app.window.followMs = 200
            val dao = app.db.dao(); val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "make me a ship model", Ids.now()))
                app.window.submit(id)
                val end = System.currentTimeMillis() + 60_000
                while (app.window.pending(id) != null && System.currentTimeMillis() < end) { app.window.poll(id); Thread.sleep(200) }
            }
            val msgs = runBlocking { dao.messagesOnce(id) }
            val log = File(home, "server.log").readText()
            assertNull("the task ended: $msgs\n$log", runBlocking { app.window.pending(id) })
            // the sandbox was given the studio tools and ran the one the model chose itself (the studio is its own machine here):
            // the phone only shows the file it sent
            val agent = bodies.filter { it.contains("\"tools\"") }
            assertTrue(agent.first().contains("\"studio_blender\""))
            val step = msgs.single { it.role == "tool" && it.toolName == "studio_blender" }
            assertTrue(step.content, "ship ready" in step.content && "Sent ship.glb (4 bytes) to the user's chat" in step.content)
            assertEquals("ship.glb", Attachments.parse(step.attachments).single().name)
            assertTrue("the model read the result", agent[1].contains("ship ready"))
            assertEquals("Your ship model is ready.", msgs.last { it.role == "assistant" }.content)
            app.extras.setWindowMode(false); app.extras.setStudio("", "", ""); app.studio.forget()
        } finally { model.shutdown() }
    }
}
