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
 * aura-game (assets/cloud/aura_game.sh), which puts a playable 3D game with real models on the studio, run with packs that are
 * already fetched and a stand-in for Godot. With the real packs and Godot 4.5 a test player won all five kinds of game.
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

    private fun game(vararg args: String): String {
        val pb = ProcessBuilder(listOf("bash", script.absolutePath) + args).directory(home).redirectErrorStream(true)
        pb.environment().apply { put("HOME", home.absolutePath); put("PATH", "/usr/local/bin:/usr/bin:/bin") }
        val p = pb.start(); val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS)); return out
    }

    @Test fun a_town_to_drive_in_is_put_together_with_models_rules_touch_and_sound() {
        val out = game("new", "royal-ride", "city", "Royal \"Ride\"")
        assertTrue(out, out.trim().lines().last().startsWith("AURA_GAME_OK "))
        val p = File(s, "projects/royal-ride"); val g = File(p, "project.godot").readText()
        for (f in listOf("models/car_taxi.gltf", "models/car_taxi.bin", "models/citybits_texture.png", "models/people/Rogue.glb", "sounds/coin.ogg", "sounds/win.wav", "sounds/engine.ogg", "game/font.ttf", "licenses/models.txt", "scenes/main.tscn"))
            assertTrue(f, File(p, f).length() > 0)
        assertTrue(g, "config/name=\"Royal Ride\"" in g && "Shell=\"*res://game/shell.gd\"" in g && "import_etc2_astc=true" in g && "renderer/rendering_method=\"mobile\"" in g)
        assertTrue("const PAD := {steer" in File(p, "game/rules.gd").readText() && "InputEventScreenTouch" in File(p, "game/shell.gd").readText() && File(p, "game/test.gd").length() > 0)
        assertTrue(game("new", "royal-ride", "city").contains("AURA_GAME_FAILED there is already a project"))
        // more models, with what they need
        val add = game("add", "royal-ride", "city", "car_taxi", "nothing_like_it")
        assertTrue(add, "there is no model 'nothing_like_it'" in add && "size (0.42, 0.43, 0.94)" in add && "AURA_GAME_OK added 1" in add)
        assertTrue(File(p, "models/city/car_taxi.bin").exists())
        assertTrue(game("models", "city", "car").startsWith("car_taxi\n"))
    }

    @Test fun a_starter_kit_keeps_its_settings_but_not_its_name_or_splash() {
        assertTrue(game("new", "kart", "racing", "Kart Cup").contains("AURA_GAME_OK"))
        val p = File(s, "projects/kart"); val g = File(p, "project.godot").readText()
        assertTrue(g, "config/name=\"Kart Cup\"" in g && "Starter Kit" !in g && "splash" !in g && "ssao" !in g)
        assertTrue(File(p, "models/track.glb").exists() && !File(p, "screenshots").exists())
        assertTrue("const LAPS" in File(p, "game/rules.gd").readText())
    }

    @Test fun the_test_player_names_the_bugs_and_only_a_clean_game_passes() {
        assertTrue(game("new", "ride", "city").contains("AURA_GAME_OK"))
        val g = File(s, "bin/godot"); fun plays(text: String) { g.writeText("#!/usr/bin/env bash\ncase \"\$*\" in *'-- test') printf '$text';; esac\n"); g.setExecutable(true) }
        plays("TEST ok a tap on Play starts the game\\nTEST ok played three levels, 2 times to an end\\nERROR: 3 resources still in use at exit\\n")
        game("test", "ride").let { assertTrue(it, it.trim().endsWith("AURA_GAME_OK the test player found no bug")) }
        plays("TEST ok played three levels, 2 times to an end\\nSCRIPT ERROR: Invalid call. Nonexistent function jump_high\\n   at: _bite (res://game/rules.gd:144)\\n")
        game("test", "ride").let { assertTrue(it, "jump_high" in it && "rules.gd:144" in it && "AURA_GAME_FAILED the test player found bugs" in it) }
        plays("TEST ok a tap on Play starts the game\\n")
        game("test", "ride").let { assertTrue(it, "did not get through three levels" in it && "AURA_GAME_FAILED" in it) }
    }

    @Test fun wrong_words_are_refused_with_the_reason() {
        assertTrue(game("new", "../x", "city").contains("AURA_GAME_FAILED a project name has"))
        assertTrue(game("new", "x", "chess").contains("AURA_GAME_FAILED the kind is one of: city racing platformer shooter adventure"))
        assertTrue(game("models", "nope").contains("AURA_GAME_FAILED no pack nope"))
        assertTrue(game().contains("aura-game new <project> <kind>"))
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
