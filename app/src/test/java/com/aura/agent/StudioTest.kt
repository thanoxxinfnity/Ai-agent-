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
 * The 3D studio on a real Aura server (with stand-ins for blender and godot): the status badge reads what is installed, the AI's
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
