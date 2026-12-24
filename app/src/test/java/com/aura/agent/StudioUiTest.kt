package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A real Aura server in a temporary home, with stand-ins for blender and godot, for the studio tests. */
class StudioRig(env: Map<String, String> = emptyMap()) {
    val home: File = Files.createTempDirectory("studiohome").toFile()
    private val server: Process
    val base: String

    init {
        val bin = File(home, "aura-studio/bin").also { it.mkdirs() }
        // blender runs the script with plain python3 and answers the version check; godot prints its version or its arguments
        File(bin, "blender").apply {
            writeText("#!/usr/bin/env bash\nfile=\"\"; code=\"\"; while [ \$# -gt 0 ]; do case \"\$1\" in --python) file=\"\$2\"; shift;; --python-expr) code=\"\$2\"; shift;; esac; shift; done\n" +
                "if [ -n \"\$code\" ]; then echo 'AURA_BLENDER 4.3.2'; exit 0; fi\nexec python3 \"\$file\"\n")
            setExecutable(true)
        }
        // an export first asks for the build tools this Godot wants, as the real one does, until sdkmanager has added them
        File(bin, "godot").apply {
            writeText("#!/usr/bin/env bash\nif [ \"\$*\" = \"--headless --version\" ]; then echo 4.8.stable.official.test\n" +
                "elif [[ \"\$*\" == *broken.gd* ]]; then echo 'SCRIPT ERROR: Parse Error: Expected \":\" after \"if\" condition.'; echo '   at: GDScript::reload (res://broken.gd:4)'; exit 0\n" +
                "elif [[ \"\$*\" == *--export-debug* ]] && [ ! -f \"\$HOME/aura-studio/android-sdk/installed\" ]; then printf '\\033[91mERROR: Cannot export project with preset \"Android\" due to configuration errors:\\nUnable to find Android SDK package '\"'\"'build-tools/36.1.0'\"'\"'.\\033[0m\\n'; exit 1\n" +
                "else printf '\\033[92m[ DONE ]\\033[0m\\n'; echo \"godot ran: \$*\"; fi\n")
            setExecutable(true)
        }
        File(home, "aura-studio/android-sdk/cmdline-tools/latest/bin").mkdirs()
        File(home, "aura-studio/android-sdk/cmdline-tools/latest/bin/sdkmanager").apply { writeText("#!/usr/bin/env bash\necho \"JAVA_HOME=\$JAVA_HOME \$*\" > \"\$HOME/aura-studio/android-sdk/installed\"\necho done\n"); setExecutable(true) }
        File(home, "aura-studio/.android-ready").writeText("4.8-stable")
        val port = java.net.ServerSocket(0).use { it.localPort }
        val pb = ProcessBuilder("python3", File("src/main/assets/cloud/exec_server.py").absolutePath).directory(home).redirectErrorStream(true).redirectOutput(File(home, "server.log"))
        pb.environment().apply { put("HOME", home.absolutePath); put("AURA_PORT", port.toString()); put("AURA_HOST", "127.0.0.1"); remove("AURA_USER"); remove("AURA_PASS"); putAll(env) }
        server = pb.start()
        base = "http://127.0.0.1:$port"
        val up = (1..100).any { runCatching { java.net.URL("$base/health").openStream().use { it.readBytes() } }.isSuccess || run { Thread.sleep(100); false } }
        assertTrue("the server started: " + log(), up)
    }

    fun log() = runCatching { File(home, "server.log").readText() }.getOrDefault("")
    fun stop() { server.destroy(); server.waitFor(10, TimeUnit.SECONDS); home.deleteRecursively() }

    companion object {
        fun usable() = runCatching { ProcessBuilder("python3", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)
    }
}

/** Settings > Headless Blender & Godot Studio (3D Tools): address, optional login, Save & Connect with the live badge, the switches, Disconnect. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioUiTest : UiBase() {
    private var rig: StudioRig? = null
    @After fun stop() { rig?.stop() }

    private fun scrollTo(tag: String) { settingsList().performScrollToNode(hasTestTag(tag)); rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun stateIs(word: String, ms: Long = 30_000): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(); rule.waitForIdle()
            if (rule.onAllNodesWithTag("studio-state").filter(hasText(word)).fetchSemanticsNodes().isNotEmpty()) return true
            Thread.sleep(100)
        }
        return false
    }

    @Test fun the_studio_is_saved_connected_and_disconnected() {
        Assume.assumeTrue(StudioRig.usable())
        val r = StudioRig().also { rig = it }
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        val ex = vm().extras
        (rule.activity.application as App).store.setTheme("dark")
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        // the section sits right under Cloud services
        scrollTo("studio-url")
        assertTrue(text("Headless Blender & Godot Studio (3D Tools)"))
        assertTrue(stateIs("Disconnected", 3000)); assertTrue(text("No studio yet"))
        scrollTo("studio-setup"); rule.onNodeWithTag("studio-setup").assertIsNotEnabled()
        scrollTo("studio-url")

        rule.onNodeWithTag("studio-url").performTextInput("ftp://studio.example.com")
        scrollTo("studio-save"); click("studio-save")
        assertTrue(text("does not look like an address"))
        assertEquals("", ex.studioUrl.value)

        // with a login: both are kept, the password is not shown again
        scrollTo("studio-url"); rule.onNodeWithTag("studio-url").performTextReplacement(r.base)
        scrollTo("studio-user"); rule.onNodeWithTag("studio-user").performTextInput("demo")
        scrollTo("studio-pass"); rule.onNodeWithTag("studio-pass").performTextInput("pw-123456")
        scrollTo("studio-save"); click("studio-save")
        assertEquals("demo" to "pw-123456", ex.studio()!!.auth())
        scrollTo("studio-status")
        assertTrue("connected: " + vm().studio.problem.value + "\n" + r.log(), stateIs("Connected"))
        assertTrue(text("Saved and connected"))
        assertTrue(text("Blender 4.3.2")); assertTrue(text("Godot 4.8")); assertTrue(text("APK export ready"))
        assertTrue("the AI has the 3D tools", vm().studio.defs().isNotEmpty())
        screenAll("build/studio-connected.png")

        // no login: empty username clears both
        scrollTo("studio-user"); rule.onNodeWithTag("studio-user").performTextReplacement("")
        scrollTo("studio-save"); click("studio-save")
        assertNull(ex.studio()!!.auth())
        assertTrue(stateIs("Connected"))

        // safe mode is on by default, and can be turned off
        assertTrue(ex.studioSafe.value)
        scrollTo("studio-safe"); click("studio-safe")
        assertFalse(ex.studioSafe.value)
        click("studio-safe"); assertTrue(ex.studioSafe.value)
        // new versions of Blender and Godot are looked for by themselves until the user switches that off
        assertTrue(ex.studioUpdate.value)
        scrollTo("studio-update"); click("studio-update"); assertFalse(ex.studioUpdate.value)
        click("studio-update"); assertTrue(ex.studioUpdate.value)
        scrollTo("light-browser"); assertTrue(ex.lightBrowser.value)
        click("light-browser"); assertFalse(ex.lightBrowser.value); click("light-browser"); assertTrue(ex.lightBrowser.value)
        screenAll("build/light-browser.png")
        scrollTo("studio-setup")
        screenAll("build/studio-switches.png")

        scrollTo("studio-remove"); click("studio-remove")
        assertEquals("", ex.studioUrl.value)
        assertTrue(text("no longer has the 3D tools"))
        assertTrue(vm().studio.defs().isEmpty())
        scrollTo("studio-status"); assertTrue(stateIs("Disconnected", 3000))
    }
}
