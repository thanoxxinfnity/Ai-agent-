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
 * aura-game (assets/cloud/aura_game.sh), which makes the frame of a new 3D game, brings real models and refuses copies, run with packs that are
 * already fetched and a stand-in for Godot. The frame and the scans were also run with the real Godot and Blender.
 */
class AuraGameScriptTest {
    private lateinit var home: File
    private val s get() = File(home, "aura-studio")
    private val script = File("src/main/assets/cloud/aura_game.sh")

    private fun put(f: File, text: String = "x") { f.parentFile.mkdirs(); f.writeText(text) }

    /** a pack as it lies in ~/aura-studio/kits, under the commit the script names */
    private fun pack(name: String, vararg files: String) {
        val sha = Regex("(?m)^(?:PACKS=\")?$name\\|[^|]+\\|([0-9a-f]{40})\\|").find(script.readText())!!.groupValues[1].take(8)
        files.forEach { put(File(s, "kits/$name-$sha/$it")) }; put(File(s, "kits/$name-$sha/.done"), "")
    }

    @Before fun studio() {
        Assume.assumeTrue(listOf("bash", "python3", "timeout").all { c -> runCatching { ProcessBuilder("which", c).start().waitFor() == 0 }.getOrDefault(false) })
        home = Files.createTempDirectory("gamestudio").toFile()
        val g = File(s, "bin/godot"); put(g, "#!/usr/bin/env bash\necho \"\$*\" >>\"\$HOME/godot.log\"\ncase \"\$*\" in *measure.gd*) echo 'MODEL car_taxi.gltf  size (0.42, 0.43, 0.94)';; esac\n"); g.setExecutable(true)
        pack("racing-kit", "audio/impact.ogg", "audio/engine.ogg", "models/track.glb", "LICENSE", "screenshots/a.png")
        put(File(s, "kits").listFiles()!!.single().resolve("project.godot"), "config_version=5\n\n[application]\n\nconfig/name=\"Starter Kit Racing\"\nboot_splash/image=\"res://splash-screen.png\"\n\n[rendering]\n\nenvironment/ssao/quality=3\n")
        pack("platformer-kit", "sounds/coin.ogg", "sounds/jump.ogg", "fonts/lilita_one_regular.ttf", "fonts/license.txt", "LICENSE.md")
        pack("city", "a/gltf/car_taxi.gltf", "a/gltf/car_taxi.bin", "a/gltf/citybits_texture.png", "a/gltf/road_straight.gltf", "a/LICENSE.txt")
        pack("heroes", "c/gltf/Rogue.glb", "c/gltf/Mage.glb", "c/gltf/Barbarian.glb")
    }

    @After fun clean() { if (::home.isInitialized) home.deleteRecursively() }

    private var env = emptyMap<String, String>()
    private fun game(vararg args: String): String {
        val pb = ProcessBuilder(listOf("bash", script.absolutePath) + args).directory(home).redirectErrorStream(true)
        pb.environment().apply { put("HOME", home.absolutePath); put("PATH", "/usr/local/bin:/usr/bin:/bin"); putAll(env) }
        val p = pb.start(); val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS)); return out
    }

    /** the game an AI would write: every line its own */
    private fun write(project: String, word: String) = put(File(s, "projects/$project/game/rules.gd"),
        "extends Node3D\nconst ABOUT := \"$word\"\nconst PAD := {steer = [\"left\", \"right\"]}\n" + (1..30).joinToString("\n") { "func ${word}_${('a' + it % 26)}${('a' + it / 26)}(${word}_way): return ${word}_way * $it" } + "\n")

    @Test fun a_new_project_is_an_empty_frame_and_no_game() {
        val out = game("new", "royal-ride", "Royal \"Ride\"")
        assertTrue(out, out.trim().lines().last().startsWith("AURA_GAME_OK ") && "EMPTY frame" in out)
        val p = File(s, "projects/royal-ride"); val g = File(p, "project.godot").readText()
        for (f in listOf("sounds/win.wav", "game/shell.gd", "game/test.gd", "game/real.gd", "scenes/main.tscn")) assertTrue(f, File(p, f).length() > 0)
        assertTrue(g, "config/name=\"Royal Ride\"" in g && "Shell=\"*res://game/shell.gd\"" in g && "import_etc2_astc=true" in g && "renderer/rendering_method=\"mobile\"" in g)
        val rules = File(p, "game/rules.gd").readText()
        assertTrue(rules, "const EMPTY_FRAME" in rules && "const PAD := {" in rules && "@" !in rules && !File(p, "models").exists())
        assertTrue(game("new", "royal-ride").contains("AURA_GAME_FAILED there is already a project"))
        // an older instruction that still names a kind gets the same empty frame
        assertTrue(game("new", "kart", "racing", "Kart Cup").let { "there is no ready-made game" in it && "AURA_GAME_OK" in it })
        val kart = File(s, "projects/kart"); assertTrue("Kart Cup" in File(kart, "project.godot").readText() && "LAPS" !in File(kart, "game/rules.gd").readText())
        val look = { d: File -> File(d, "game/rules.gd").readLines().first { it.startsWith("const LOOK") }.substringBefore("#  ") }
        assertNotEquals("each game starts with colours of its own", look(p), look(kart))
        for (c in listOf("test", "fresh")) assertTrue(game(c, "kart").contains("AURA_GAME_FAILED game/rules.gd is still the empty frame"))
        // more models, with what they need
        val add = game("add", "royal-ride", "city", "car_taxi", "nothing_like_it")
        assertTrue(add, "there is no model 'nothing_like_it'" in add && "size (0.42, 0.43, 0.94)" in add && "AURA_GAME_OK added 1" in add)
        assertTrue(File(p, "models/city/car_taxi.bin").exists())
        assertTrue(game("models", "city", "car").startsWith("car_taxi\n"))
    }

    /** the same game again under a new name is refused, whether it comes from an example or from the user's older game */
    @Test fun a_renamed_copy_is_refused_and_a_game_of_its_own_passes() {
        for (p in listOf("first", "copy", "mine", "again")) assertTrue(game("new", p).contains("AURA_GAME_OK"))
        for (kind in listOf("city", "racing", "platformer", "shooter", "adventure")) {
            val code = game("example", kind).lines().drop(1).takeWhile { !it.startsWith("AURA_GAME_OK") }.joinToString("\n")
            put(File(s, "projects/copy/game/rules.gd"), code.replace(Regex("const ABOUT := .*"), "const ABOUT := \"Swing over the town\"").replace("75.0", "90.0"))
            game("fresh", "copy").let { assertTrue(kind + it, "the example $kind" in it && "AURA_GAME_FAILED this is not a new game" in it) }
        }
        write("first", "lantern"); assertTrue(game("fresh", "first").contains("AURA_GAME_OK a game of its own"))
        write("mine", "harbour"); game("fresh", "mine").let { assertTrue(it, "AURA_GAME_OK" in it) }
        val old = File(s, "projects/first/game/rules.gd").readText()
        put(File(s, "projects/again/game/rules.gd"), old.replace("\"lantern\"", "\"Torch\"").replace("* 7", "* 9"))
        game("fresh", "again").let { assertTrue(it, "100 of 100 lines are the same as in your project first" in it && "AURA_GAME_FAILED" in it) }
        assertTrue("the older one stays as it is", game("fresh", "first").contains("AURA_GAME_OK"))
    }

    /** games from before this check go on, except those that are nothing but the example */
    @Test fun games_from_before_the_check_can_still_be_built() {
        for (p in listOf("old-a", "old-b")) { put(File(s, "projects/$p/project.godot"), "config_version=5\n"); write(p, "meadow") }
        for (p in listOf("old-a", "old-b")) game("fresh", p).let { assertTrue(it, "AURA_GAME_OK" in it) }
    }

    @Test fun scanned_models_are_found_and_put_into_the_project() {
        assertTrue(game("new", "hill").contains("AURA_GAME_OK"))
        val jpg = "picture".toByteArray(); val md5 = java.security.MessageDigest.getInstance("MD5").digest(jpg).joinToString("") { "%02x".format(it) }
        val web = okhttp3.mockwebserver.MockWebServer(); val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        web.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(q: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                seen += q.getHeader("User-Agent").orEmpty(); fun url(f: String, sum: String) = "{\"url\":\"${web.url("/$f")}\",\"size\":7,\"md5\":\"$sum\"}"
                return okhttp3.mockwebserver.MockResponse().setBody(when (q.path) {
                    "/assets" -> """{"rocky_ground":{"type":1,"name":"Rocky Ground","tags":["rock"],"categories":["terrain"]},"big_rock":{"type":2,"name":"Big Rock","polycount":9000,"tags":[],"categories":[]},"huge_rock":{"type":2,"name":"Huge Rock","polycount":9000000,"tags":[],"categories":[]}}"""
                    "/files/rocky_ground" -> "{\"Diffuse\":{\"1k\":{\"jpg\":${url("d.jpg", md5)}}},\"arm\":{\"1k\":{\"jpg\":${url("a.jpg", md5)}}}}"
                    "/files/big_rock" -> "{\"gltf\":{\"1k\":{\"gltf\":{\"url\":\"${web.url("/big.gltf")}\",\"include\":{\"../../evil.txt\":${url("d.jpg", md5)}}}}}}"
                    else -> "picture"
                })
            }
        }
        try {
            env = mapOf("AURA_REAL_API" to web.url("/").toString().removeSuffix("/"), "no_proxy" to "*", "NO_PROXY" to "*")
            game("real", "find", "rock").let { assertTrue(it, "rocky_ground  [textures]" in it && "big_rock  [models]  Big Rock  9000 triangles" in it && "huge_rock" !in it && "AURA_GAME_OK" in it) }
            game("real", "add", "hill", "rocky_ground", "nothing").let { assertTrue(it, "ADDED res://real/rocky_ground/: arm.jpg, color.jpg" in it && "there is no 'nothing'" in it && "AURA_GAME_OK" in it) }
            assertEquals("picture", File(s, "projects/hill/real/rocky_ground/color.jpg").readText()); assertTrue("Rocky Ground: Poly Haven" in File(s, "projects/hill/CREDITS.md").readText())
            game("real", "add", "hill", "big_rock").let { assertTrue(it, "a strange file name" in it && "AURA_GAME_FAILED" in it) }
            assertTrue(seen.toString(), seen.isNotEmpty() && seen.all { it.startsWith("AuraStudio/1.0") })
        } finally { env = emptyMap(); web.shutdown() }
    }

    @Test fun the_test_player_names_the_bugs_and_only_a_clean_game_passes() {
        assertTrue(game("new", "ride").contains("AURA_GAME_OK")); write("ride", "ferry")
        val g = File(s, "bin/godot"); fun plays(text: String) { g.writeText("#!/usr/bin/env bash\ncase \"\$*\" in *'-- test') printf '$text';; esac\n"); g.setExecutable(true) }
        plays("TEST ok a tap on Play starts the game\\nTEST ok played three levels, 2 times to an end\\nERROR: 3 resources still in use at exit\\n")
        game("test", "ride").let { assertTrue(it, it.trim().endsWith("AURA_GAME_OK the test player found no bug")) }
        plays("TEST ok played three levels, 2 times to an end\\nSCRIPT ERROR: Invalid call. Nonexistent function jump_high\\n   at: _bite (res://game/rules.gd:144)\\n")
        game("test", "ride").let { assertTrue(it, "jump_high" in it && "rules.gd:144" in it && "AURA_GAME_FAILED the test player found bugs" in it) }
        plays("TEST ok played three levels, 0 times to an end\\n")
        game("test", "ride").let { assertTrue(it, "the game never ends" in it && "AURA_GAME_FAILED" in it) }
        plays("TEST bad the hero is only a plain pill, a stand-in\\nTEST ok played three levels, 2 times to an end\\n")
        game("test", "ride").let { assertTrue(it, "plain pill" in it && "AURA_GAME_FAILED" in it) }
        plays("TEST ok a tap on Play starts the game\\n")
        game("test", "ride").let { assertTrue(it, "did not get through three levels" in it && "AURA_GAME_FAILED" in it) }
    }

    @Test fun wrong_words_are_refused_with_the_reason() {
        assertTrue(game("new", "../x", "city").contains("AURA_GAME_FAILED a project name has"))
        assertTrue(game("example", "chess").contains("AURA_GAME_FAILED the kind is one of: city racing platformer shooter adventure"))
        assertTrue(game("models", "nope").contains("AURA_GAME_FAILED no pack nope"))
        assertTrue(game().contains("aura-game new <project>"))
        assertFalse(File(s, "projects/x").exists())
    }

    /** a Godot project that did not start from aura-game is played too, by the general player */
    @Test fun any_other_godot_game_is_played_as_well() {
        val p = File(s, "projects/own"); put(File(p, "project.godot"), "config_version=5\n"); put(File(p, "main.gd"), "extends Node\n")
        val g = File(s, "bin/godot")
        fun godot(body: String) = g.writeText("#!/usr/bin/env bash\ncase \"$*\" in *play.gd*) $body;; esac\n")
        godot("echo 'TEST ok played a minute of game time'; echo 'ERROR: 2 RID allocations'; echo '   at: core.cpp:1'")
        game("test", "own").let { assertTrue(it, it.trim().endsWith("AURA_GAME_OK the test player found no bug")) }
        assertTrue(File(s, "work/play.gd").readText().let { it.startsWith("extends SceneTree") && "InputEventScreenTouch" in it })
        godot("echo 'SCRIPT ERROR: Nonexistent function buy'; echo '   at: x (res://main.gd:4)'; echo 'TEST ok played a minute of game time'")
        game("test", "own").let { assertTrue(it, "Nonexistent function buy" in it && "res://main.gd:4" in it && "AURA_GAME_FAILED" in it) }
        godot("echo 'ERROR: Invalid Task ID'; echo '   at: pool.cpp:4'; echo '  [0] show (res://main.gd:9)'; echo 'TEST ok played a minute of game time'")
        game("test", "own").let { assertTrue(it, "Invalid Task ID" in it && "AURA_GAME_FAILED" in it) }
        godot("exit 139")
        game("test", "own").let { assertTrue(it, "the game crashed (exit 139)" in it && "AURA_GAME_FAILED" in it) }
    }
}
