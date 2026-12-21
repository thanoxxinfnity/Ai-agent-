package com.aura.agent.data

/**
 * The skills that come with the 3D studio (Settings > Headless Blender & Godot Studio): how to make games with Godot and use the
 * Godot editor's tools headless, models with Blender (with the editor's tools), and ads in a Godot game, written down step by step and checked on a real studio. They are offered to the AI, and shown
 * in the skill list, only while a studio is set, except the browser game skill, which needs no studio and is always offered.
 * The texts are bundled files (assets/skills/<id>.md) so they stay readable.
 */
object StudioSkills {
    /** reads a bundled skill text; the app sets it (tests may set their own) */
    @Volatile var read: ((String) -> String?)? = null

    private class Meta(val id: String, val description: String, val needsStudio: Boolean = true)

    private val META = listOf(
        Meta("godot-games", "Make or change a game with Godot 4 on the 3D studio: project, scenes, GDScript, touch controls, testing headless and exporting an APK. Load it before any Godot work."),
        Meta("godot-editor", "Do what the Godot editor does, without its window: tile maps, animations, particles, shaders, UI themes, paths, lights, navigation, images made in code, project settings, addons, and screenshots of the running game."),
        Meta("blender-models", "Make 3D models with Blender's Python on the 3D studio: shapes, materials, animation, low-poly for games, preview images, .glb export, and the editor's tools (UV unwrap, baking, geometry nodes, 3D text, curves, shape keys, physics). Load it before any Blender work."),
        Meta("godot-ads", "Add ads (AdMob banner, interstitial, rewarded) to a Godot Android game: what it needs, test ads first, and the rules that keep the user's ad account safe."),
        Meta("godot-pixel-25d", "Make a 2.5D pixel-art Godot game where characters look like little 3D models seen from above (sprite stacking): voxel models made in GDScript, outlines, cel shading, shadows, sway and bounce. Load it with godot-games."),
        Meta("create-pixel-art-video", "Create a pixel-art video (Reels, Shorts, a story, an intro) with voxel characters, effects, camera moves, a title and a soundtrack made in code, rendered on the sandbox with ply2d and ffmpeg, and always given to the user as an .mp4.", needsStudio = false),
        Meta("agent-reach", "Search and read content from many platforms with the read-only Agent Reach tool on the sandbox: web pages, YouTube subtitles, GitHub, Reddit, X, Bilibili, LinkedIn jobs, stock quotes and more, with install steps and what each error means. Load it when your own web tools fail or miss what the user needs.", needsStudio = false),
        Meta("pixel-games-web", "Make a 2.5D pixel-art browser game in one HTML file with the ply2d library: voxel characters made in code, top-down camera, effects, phone touch controls, sound, and a browser test.", needsStudio = false),
    )

    @Volatile private var cache: List<Skill> = emptyList()
    @Volatile private var always: List<Skill> = emptyList()

    private fun load(metas: List<Meta>): List<Skill> {
        val r = read ?: return emptyList()
        return metas.mapNotNull { m -> r(m.id)?.takeIf { it.isNotBlank() }?.let { Skill("studio-" + m.id, m.id, m.description, it.trim(), builtin = true) } }
    }

    /** every studio skill whose text could be read (offered only while a studio is set) */
    val ALL: List<Skill>
        get() {
            cache.takeIf { it.isNotEmpty() }?.let { return it }
            val metas = META.filter { it.needsStudio }
            return load(metas).also { if (it.size == metas.size) cache = it }
        }

    /** the game skills that need no studio (browser games run on any sandbox), always offered */
    val GENERAL: List<Skill>
        get() {
            always.takeIf { it.isNotEmpty() }?.let { return it }
            val metas = META.filter { !it.needsStudio }
            return load(metas).also { if (it.size == metas.size) always = it }
        }
}
