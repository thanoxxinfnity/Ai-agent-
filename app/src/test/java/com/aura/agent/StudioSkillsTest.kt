package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.StudioHub
import com.aura.agent.agent.Tools
import com.aura.agent.data.StudioSkills
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Blender and Godot skills come with the 3D studio: offered only while one is set, and loaded by use_skill. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StudioSkillsTest {
    private val names = listOf("godot-games", "godot-editor", "blender-models", "godot-ads", "godot-2d-platformer", "godot-pixel-25d")

    @Test fun the_studio_skills_show_only_while_a_studio_is_set() {
        val app = ApplicationProvider.getApplicationContext<App>()
        app.extras.setStudio("", "", "")
        assertTrue("no studio, no studio skills", app.store.allSkills().none { it.name in names })
        app.extras.setStudio("https://studio.example", "", "")
        val skills = app.store.enabledSkills().filter { it.name in names }
        assertEquals(names, skills.map { it.name })
        assertTrue(skills.all { it.builtin && it.description.isNotBlank() })
        // the AI sees them in its instructions and loads one with use_skill
        val text = kotlinx.coroutines.runBlocking { Tools.execute(com.aura.agent.agent.ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o")), "use_skill", "{\"name\":\"godot-games\"}") }
        assertTrue(text.take(200), text.startsWith("# Making games with Godot 4"))
        app.extras.setStudio("", "", "")
        assertTrue(app.store.allSkills().none { it.name in names })
        // the browser game skill needs no studio: always offered
        assertTrue(app.store.enabledSkills().any { it.name == "pixel-games-web" && it.builtin })
    }

    @Test fun the_pixel_game_skills_carry_the_tested_code_and_traps() {
        val web = StudioSkills.GENERAL.single { it.name == "pixel-games-web" }.instructions
        for (must in listOf("ply2d@0.1.1", "type=\"importmap\"", "createVolume(", ".mirrorX()", "createScene(", "createLoop(", "resolveOverlaps2D(",
                "createFxBuffer(", "splatFxDiscZ(", "compositeFxZ(", "shadows: false", "scene.stage.buf32", "setPointerCapture", "AudioContext", "localStorage", "npm pack ply2d@0.1.1", "make_game_apk", "No sandbox", "send_file"))
            assertTrue("pixel-games-web has $must", must in web)
        val godot = StudioSkills.ALL.single { it.name == "godot-pixel-25d" }.instructions
        for (must in listOf("class_name VoxelArt", "class_name StackSprite", "func mirror_x()", "ImageTexture.create_from_image", "y_sort_enabled = true",
                "const AROUND: Array[Vector2]", "STACK OK", "--import", "skill godot-games", "default_texture_filter=0"))
            assertTrue("godot-pixel-25d has $must", must in godot)
        // the tested GDScript uses tabs, never spaces, for indents
        val code = Regex("```gdscript\\n([\\s\\S]*?)```").findAll(godot).joinToString("\n") { it.groupValues[1] }
        assertTrue(code.lines().none { it.startsWith(" ") })
        val video = StudioSkills.GENERAL.single { it.name == "create-pixel-art-video" }.instructions
        for (must in listOf(".mp4", "ffmpeg-static@5.2.0", "ply2d@0.1.1", "flags=neighbor", "libx264", "yuv420p", "+faststart", "VIDEO OK", "send_file", "cloud_path", "soundtrack", "ease.outBack", "spring(", "Hit-stop", "sliceSpread", "POSE.crouch", "arc(", "make an original one"))
            assertTrue("create-pixel-art-video has $must", must in video)
        val reach = StudioSkills.GENERAL.single { it.name == "agent-reach" }.instructions
        for (must in listOf("releases/latest/download/agent-reach.zip", "never `pip install agent-reach`", "agent-reach setup", "agent-reach channels", "agent-reach read <url>",
                "NEED_LOGIN", "RATE_LIMITED", "GROQ_API_KEY", "Settings > Environment variables", "Read only"))
            assertTrue("agent-reach has $must", must in reach)
        assertTrue(StudioSkills.GENERAL.all { it.instructions.length < 30_000 })
    }

    @Test fun the_adapted_skills_are_offered_name_their_licence_and_only_point_to_skills_that_exist() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val names = StudioSkills.GENERAL.map { it.name }
        val ecc = StudioSkills.GENERAL.filter { "github.com/affaan-m/ECC" in it.instructions }
        assertEquals(12, ecc.size); assertTrue(ecc.all { it.instructions.startsWith("# ") && "MIT License" in it.instructions })
        ecc.forEach { s -> Regex("[Ss]kill:? `?([a-z]+-[a-z-]+)").findAll(s.instructions).forEach { assertTrue(s.name + " points to " + it.groupValues[1], it.groupValues[1] in names) } }
        val mad = StudioSkills.GENERAL.filter { "github.com/zernio-dev/madison" in it.instructions }
        assertEquals(7, mad.size); assertTrue(mad.all { it.instructions.startsWith("# ") && "Apache License 2.0; changed for Zauric" in it.instructions })
        val lic = app.assets.open("licenses-madison.txt").bufferedReader().readText()
        assertTrue(mad.all { it.name in lic } && "Version 2.0, January 2004" in lic && "ZERNIO SOFTWARE SL" in lic)
        mad.forEach { s -> Regex("skill ([a-z]+(?:-[a-z]+)*)").findAll(s.instructions).forEach { assertTrue(s.name + " points to " + it.groupValues[1], it.groupValues[1] in names) } }
        assertEquals("no two skills share a name", app.store.allSkills().size, app.store.allSkills().map { it.name }.distinct().size)
    }

    @Test fun the_skills_carry_what_was_learned_on_a_real_studio() {
        val all = StudioSkills.ALL.associateBy { it.name }
        val godot = all.getValue("godot-games").instructions
        // the tested example and the traps it avoids
        for (must in listOf("extends SceneTree", "child.owner = owner_node", "get_node(\"/root/Game\")", "--fixed-fps 60 --quit-after 900 -- --autotest",
                "--check-only --script", "gradle_build/use_gradle_build=false", "config/icon=\"res://icon.svg\"", "move_and_slide()", "Input.action_press"))
            assertTrue("godot-games has $must", must in godot)
        val blender = all.getValue("blender-models").instructions
        for (must in listOf("read_factory_settings(use_empty=True)", "Emission Color", "use_denoising = False", "export_format='GLB'", "collection.objects.link", "BLENDER_WORKBENCH"))
            assertTrue("blender-models has $must", must in blender)
        // the editor's tools, headless: each part ran on the studio
        val editor = all.getValue("godot-editor").instructions
        for (must in listOf("TileMapLayer", "add_physics_layer()", "AnimationLibrary", "CPUParticles2D", "PathFollow2D", "NavigationServer2D.bake_from_source_geometry_data",
                "StyleBoxFlat", "set_collision_layer_value", "img.save_png", "xvfb-run -a", "--write-movie", "--rendering-driver opengl3", "SHADER ERROR"))
            assertTrue("godot-editor has $must", must in editor)
        assertTrue("the games skill points to it", "skill godot-editor" in godot)
        for (must in listOf("bpy.ops.uv.smart_project", "bpy.ops.object.bake(type='DIFFUSE'", "GeometryNodeTree", "ng.interface.new_socket", "convert(target='MESH')",
                "shape_key_add", "export_morph=True", "bake_to_keyframes` fails headless"))
            assertTrue("blender-models has $must", must in blender)
        val ads = all.getValue("godot-ads").instructions
        for (must in listOf("ca-app-pub-3940256099942544", "use_gradle_build=true", "services.gradle.org"))
            assertTrue("godot-ads has $must", must in ads)
        // a sandbox task takes at most 30,000 characters of a skill
        assertTrue(StudioSkills.ALL.all { it.instructions.length < 30_000 })
        assertTrue(StudioHub.guard("--path x --script res://a.gd").endsWith("--script res://a.gd --quit-after 10000"))
        assertEquals("--check-only --script res://a.gd", StudioHub.guard("--check-only --script res://a.gd"))
        assertTrue(StudioHub.scriptErrors("SCRIPT ERROR: Compile Error: Identifier not found: Game"))
        assertFalse(StudioHub.scriptErrors("ERROR: No project icon specified."))
        assertTrue(StudioHub.scriptErrors("SHADER ERROR: Unknown identifier in expression: 'nope'."))
    }
}
