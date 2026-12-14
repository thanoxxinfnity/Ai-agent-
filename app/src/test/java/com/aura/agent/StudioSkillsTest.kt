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
    private val names = listOf("godot-games", "godot-editor", "blender-models", "godot-ads")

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
