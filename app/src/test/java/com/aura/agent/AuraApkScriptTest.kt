package com.aura.agent

import org.junit.After
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * aura-apk (assets/cloud/aura_apk.sh), the one-step APK builder put on the 3D studio, run against stand-ins for Godot, the Android
 * SDK and Java on a studio of its own. The real one was run on a real studio (Godot 4.8): Coin Runner, debug and release.
 */
class AuraApkScriptTest {
    private lateinit var home: File
    private val s get() = File(home, "aura-studio")

    private fun exe(f: File, text: String) { f.parentFile.mkdirs(); f.writeText(text); f.setExecutable(true) }

    @Before fun studio() {
        Assume.assumeTrue(listOf("bash", "python3", "flock", "timeout").all { c -> runCatching { ProcessBuilder("which", c).start().waitFor() == 0 }.getOrDefault(false) })
        home = Files.createTempDirectory("apkstudio").toFile()
        // Godot: imports, runs the game (with an error when asked to), and exports only once the build tools it wants are there
        exe(File(s, "bin/godot"), """
            #!/usr/bin/env bash
            echo "godot ${'$'}*" >>"${'$'}HOME/godot.log"
            for a in "${'$'}@"; do out="${'$'}a"; done
            case "${'$'}*" in
              *--import*) [ -f "${'$'}HOME/parse_error" ] && echo 'SCRIPT ERROR: Parse Error: Expected parameter name.'; exit 0;;
              *--write-movie*) for a in "${'$'}@"; do case "${'$'}a" in *look.png) o="${'$'}{a%.png}";; esac; done; [ -f "${'$'}HOME/look.png" ] && for i in 1 2; do cp "${'$'}HOME/look.png" "${'$'}o${'$'}i.png"; done; exit 0;;
              *--quit-after*) [ -f "${'$'}HOME/run_error" ] && echo 'SCRIPT ERROR: Invalid call. Nonexistent function "jump".'; exit 0;;
              *--export-*)
                if [ ! -f "${'$'}HOME/aura-studio/android-sdk/added" ]; then
                  printf "ERROR: Cannot export project with preset \"Android\" due to configuration errors:\nUnable to find Android SDK package 'build-tools/36.1.0'.\n"; exit 1
                fi
                [ -n "${'$'}{GODOT_ANDROID_KEYSTORE_RELEASE_PATH:-}" ] && echo "release key ${'$'}GODOT_ANDROID_KEYSTORE_RELEASE_PATH user=${'$'}GODOT_ANDROID_KEYSTORE_RELEASE_USER pass=${'$'}{#GODOT_ANDROID_KEYSTORE_RELEASE_PASSWORD}" >>"${'$'}HOME/godot.log"
                python3 -c "import sys, zipfile; z = zipfile.ZipFile(sys.argv[1], 'w'); [z.writestr(n, 'x') for n in ('AndroidManifest.xml', 'classes.dex', 'lib/arm64-v8a/libgodot_android.so', 'assets/project.binary')]; z.close()" "${'$'}out"
                echo sig >"${'$'}out.idsig"; exit 0;;
            esac
            """.trimIndent() + "\n")
        exe(File(s, "android-sdk/cmdline-tools/latest/bin/sdkmanager"), "#!/usr/bin/env bash\necho \"\$*\" >>\"\$HOME/sdk-args\"; touch \"\$HOME/aura-studio/android-sdk/added\"\n")
        exe(File(s, "android-sdk/build-tools/36.1.0/apksigner"), "#!/usr/bin/env bash\necho 'Signer #1 certificate DN: CN=Android Debug, O=Android, C=US'\n")
        exe(File(s, "android-sdk/build-tools/36.1.0/aapt2"), "#!/usr/bin/env bash\nprintf \"package: name='com.aura.my_game' versionCode='3' versionName='1.2' platformBuildVersionName='16'\\nminSdkVersion:'24'\\ntargetSdkVersion:'36'\\n\"\n")
        exe(File(s, "jdk17/bin/java"), "#!/bin/sh\necho java\n")
        exe(File(s, "jdk17/bin/keytool"), "#!/usr/bin/env bash\nwhile [ \$# -gt 0 ]; do [ \"\$1\" = -keystore ] && ks=\"\$2\"; shift; done\necho keystore >\"\$ks\"\n")
        File(s, ".android-ready").writeText("4.8-stable")
        File(s, "projects/my-game").mkdirs()
        File(s, "projects/my-game/project.godot").writeText("config_version=5\n\n[application]\nconfig/name=\"My Game\"\nrun/main_scene=\"res://main.tscn\"\n\n[rendering]\nrenderer/rendering_method=\"mobile\"\ntextures/vram_compression/import_etc2_astc=false\n")
    }

    @After fun clean() { if (::home.isInitialized) home.deleteRecursively() }

    private fun apk(vararg args: String, env: Map<String, String> = emptyMap()): Pair<Int, String> {
        val pb = ProcessBuilder(listOf("bash", File("src/main/assets/cloud/aura_apk.sh").absolutePath) + args).directory(home).redirectErrorStream(true)
        pb.environment().apply { put("HOME", home.absolutePath); put("PATH", "/usr/local/bin:/usr/bin:/bin"); putAll(env) }
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    /** a picture as the game would write it: a plain box on plain ground, or a scene with something on every spot */
    private fun picture(full: Boolean) {
        val py = """
            import struct, sys, zlib
            full = sys.argv[2] == "true"
            def px(x, y):
                if full and (x // 18 + y // 14) % 3: return bytes(((x // 18 * 53) % 256, (y // 14 * 97) % 256, 90))
                return b"\xf0\x46\x32" if 280 <= x < 360 and 170 <= y < 260 else b"\xff\xb4\x78"
            raw = b"".join(b"\0" + b"".join(px(x, y) for x in range(640)) for y in range(360))
            part = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
            open(sys.argv[1], "wb").write(b"\x89PNG\r\n\x1a\n" + part(b"IHDR", struct.pack(">IIBBBBB", 640, 360, 8, 2, 0, 0, 0)) + part(b"IDAT", zlib.compress(raw)) + part(b"IEND", b""))
            """.trimIndent()
        assertEquals(0, ProcessBuilder("python3", "-c", py, File(home, "look.png").absolutePath, "$full").inheritIO().start().waitFor())
    }

    @Test fun no_apk_of_a_game_in_which_the_test_player_finds_bugs() {
        val g = File(s, "projects/my-game/game/test.gd"); g.parentFile.mkdirs(); g.writeText("extends Node\n")
        exe(File(s, "bin/aura-game"), "#!/usr/bin/env bash\necho 'TEST ok Play'; echo 'TEST bad the button Gas answers to a finger'; echo AURA_GAME_FAILED; exit 1\n")
        val (code, out) = apk("my-game")
        assertEquals(1, code); assertTrue(out, "TEST bad the button Gas" in out && "TEST ok" !in out && "AURA_APK_FAILED the test player found bugs" in out)
        exe(File(s, "bin/aura-game"), "#!/usr/bin/env bash\necho AURA_GAME_OK\n")
        apk("my-game", env = mapOf("AURA_APK_DRAFT" to "1")).let { (_, o) -> assertTrue(o, "no bug found" in o && "AURA_APK_OK" in o) }
    }

    @Test fun no_apk_of_an_older_game_under_a_new_name() {
        exe(File(s, "bin/aura-game"), "#!/usr/bin/env bash\n# aura-game fresh\n[ \"\$1\" = fresh ] && { echo '[game] 97 of 100 lines are the same as in your project first'; echo 'AURA_GAME_FAILED this is not a new game.'; exit 1; }\necho AURA_GAME_OK\n")
        val (code, out) = apk("my-game", env = mapOf("AURA_APK_CHECK" to "0"))
        assertEquals(1, code); assertTrue(out, "97 of 100 lines" in out && "AURA_APK_FAILED this is not a new game" in out)
    }

    @Test fun a_box_on_empty_ground_is_no_game_and_neither_is_one_without_touch() {
        Assume.assumeTrue(ProcessBuilder("which", "xvfb-run").start().waitFor() == 0)
        val main = File(s, "projects/my-game/main.gd"); main.writeText("extends Node3D\nfunc _process(d):\n\tif Input.is_key_pressed(KEY_W): pass\n")
        picture(full = true)
        apk("my-game").let { (code, out) -> assertEquals(out, 1, code); assertTrue(out, "nothing in it reacts to touch" in out) }
        main.writeText("extends Node3D\nfunc _input(e):\n\tif e is InputEventScreenTouch: pass\n")
        apk("my-game").let { (code, out) -> assertEquals(out, 0, code); assertTrue(out, "no sound at all" in out && Regex("detail in the picture: [1-9]\\d of 100").containsMatchIn(out)) }
        assertTrue(File(s, "out/my-game-look.png").delete()); File(s, "out/my-game.apk").delete(); picture(full = false)
        apk("my-game").let { (code, out) -> assertEquals(out, 1, code); assertTrue(out, out.trim().lines().last().startsWith("AURA_APK_FAILED the game is not finished")) }
        assertFalse("no APK of an unfinished game", File(s, "out/my-game.apk").exists())
        assertEquals("a draft the user asked for", 0, apk("my-game", env = mapOf("AURA_APK_DRAFT" to "1")).first)
    }

    @Test fun a_new_project_becomes_a_checked_apk_in_one_step() {
        val (code, out) = apk("my-game")
        assertEquals(out, 0, code)
        val last = out.trim().lines().last()
        assertTrue(last, Regex("AURA_APK_OK path=${Regex.escape(s.absolutePath)}/out/my-game\\.apk size=[0-9.]+K package=com\\.aura\\.my_game version=1\\.2\\(3\\) " +
            "mode=debug abis=arm64-v8a min_sdk=24 target_sdk=36 signer=CN=Android_Debug,_O=Android,_C=US").matches(last))
        assertTrue(out, "It installs on Android 7 or newer" in out)
        // Android's textures turned on, a preset added, the build tools Godot asked for added before the export ran again
        val g = File(s, "projects/my-game/project.godot").readText()
        assertTrue(g, "[rendering]\ntextures/vram_compression/import_etc2_astc=true\n" in g && "import_etc2_astc=false" !in g)
        val presets = File(s, "projects/my-game/export_presets.cfg").readText()
        assertTrue(presets, "name=\"Android\"\nplatform=\"Android\"" in presets && "package/unique_name=\"com.aura.my_game\"" in presets &&
            "package/name=\"My Game\"" in presets && "gradle_build/use_gradle_build=false" in presets)
        assertEquals("build-tools;36.1.0", File(home, "sdk-args").readText().trim().substringAfter("--sdk_root=${s.absolutePath}/android-sdk ").trim())
        val log = File(home, "godot.log").readText()
        assertTrue(log, "--headless --path ${s.absolutePath}/projects/my-game --import" in log && "--fixed-fps 60 --quit-after 300" in log && "--export-debug Android" in log)
        assertFalse("no .idsig left", File(s, "out/my-game.apk.idsig").exists())
        assertTrue(File(s, "out").listFiles()!!.map { it.name } == listOf("my-game.apk"))
        // a second run keeps the preset it added
        assertEquals(0, apk("my-game").first)
        assertEquals(1, Regex("\\[preset\\.\\d+]").findAll(File(s, "projects/my-game/export_presets.cfg").readText()).count())
    }

    @Test fun a_release_apk_is_signed_with_the_studios_own_key_made_once() {
        val (code, out) = apk("my-game", "release", "game-release.apk")
        assertEquals(out, 0, code)
        assertTrue(out, out.trim().lines().last().startsWith("AURA_APK_OK path=${s.absolutePath}/out/game-release.apk ") && "mode=release" in out)
        assertTrue(out, "made this studio's release key in ~/aura-studio/keys" in out)
        val pass = File(s, "keys/release.pass").readText()
        assertEquals(24, pass.length)
        assertFalse("the key's password is never printed", pass in out)
        assertTrue(File(s, "keys/release.keystore").exists())
        val perms = Files.getPosixFilePermissions(File(s, "keys/release.pass").toPath()).map { it.name }.toSet()
        assertEquals(setOf("OWNER_READ", "OWNER_WRITE"), perms)
        assertTrue(File(home, "godot.log").readText().contains("release key ${s.absolutePath}/keys/release.keystore user=release pass=24"))
        // made once: the next release build uses the same key
        val (code2, out2) = apk("my-game", "release", "game-release.apk")
        assertEquals(out2, 0, code2); assertFalse(out2, "made this studio's release key" in out2)
        assertEquals(pass, File(s, "keys/release.pass").readText())
    }

    @Test fun script_errors_and_a_missing_kit_stop_it_and_keep_the_last_good_apk() {
        assertEquals(0, apk("my-game").first)
        File(home, "run_error").writeText("")
        val (code, out) = apk("my-game")
        assertEquals(1, code)
        assertTrue(out, "SCRIPT ERROR: Invalid call" in out && out.trim().lines().last().startsWith("AURA_APK_FAILED the game printed errors when it ran"))
        // skipping the run check is the user's call
        assertEquals(0, apk("my-game", env = mapOf("AURA_APK_CHECK" to "0")).first)
        val good = File(s, "out/my-game.apk").readBytes()
        File(home, "run_error").delete(); File(home, "parse_error").writeText("")
        val (pc, po) = apk("my-game")
        assertEquals(1, pc); assertTrue(po, po.trim().lines().last().startsWith("AURA_APK_FAILED the project has script errors"))
        assertArrayEquals("the last good APK stays", good, File(s, "out/my-game.apk").readBytes())
        File(s, ".android-ready").delete()
        val (kc, ko) = apk("my-game")
        assertEquals(1, kc); assertTrue(ko, "AURA_APK_FAILED the APK kit is not set up" in ko && "turn on APK export and run the setup" in ko)
        assertTrue(apk("no-such-game").second.contains("AURA_APK_FAILED there is no project folder no-such-game"))
        assertTrue(apk("my-game", "fast").second.contains("AURA_APK_FAILED the second word is debug or release"))
    }
}
