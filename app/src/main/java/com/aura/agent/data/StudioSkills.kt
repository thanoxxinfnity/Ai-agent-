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
        // adapted from ECC (MIT, see assets/licenses-ecc.txt); every text was read and cut to what Aura can do
        Meta("frontend-design-direction", "Give a website, dashboard or app screen a clear design direction instead of a generic look: purpose, tone, hierarchy, content states, and a check of the rendered page. Load it before building or restyling UI.", needsStudio = false),
        Meta("make-interfaces-feel-better", "Small details that make a UI feel polished: radius, alignment, shadows, text wrapping, motion, touch targets. Load it when a UI feels flat, cramped or unfinished.", needsStudio = false),
        Meta("compose-multiplatform-patterns", "Jetpack Compose and Compose Multiplatform: screen state, navigation, theming, recomposition and performance. Load it for Compose UI work.", needsStudio = false),
        Meta("kotlin-coroutines-flows", "Kotlin coroutines and Flow on Android: scopes, StateFlow, cancellation, errors, testing. Load it for async Kotlin code or concurrency bugs.", needsStudio = false),
        Meta("android-clean-architecture", "Structure an Android or Kotlin Multiplatform project: modules, use cases, repositories, Room, Ktor, dependency injection.", needsStudio = false),
        Meta("security-review", "Security checklist with code for logins, user input, uploads, secrets, API endpoints, payments and database rules. Load it before shipping anything with accounts, data or money.", needsStudio = false),
        Meta("error-handling", "Solid error handling in TypeScript, Python and Go: typed errors, retries with backoff, error boundaries, messages users understand.", needsStudio = false),
        Meta("postgres-patterns", "PostgreSQL and Supabase: schema, indexes, slow queries, row level security, pagination, queues.", needsStudio = false),
        Meta("click-path-audit", "Find why a button does nothing or ends in the wrong state: trace every handler and state change in order. Load it when the code looks right but the UI misbehaves.", needsStudio = false),
        Meta("seo", "Improve a site's search visibility: crawling, titles, structured data, Core Web Vitals, keywords.", needsStudio = false),
        Meta("content-engine", "Write posts, threads, video scripts and content calendars made for each platform from the user's own material, without filler.", needsStudio = false),
        Meta("short-video-distribution", "Get a finished vertical video ready for YouTube Shorts, Instagram Reels and TikTok: check the file, captions per platform, privacy and disclosure, the user's yes, then posting.", needsStudio = false),
        Meta("design-options", "Show two or three really different looks for a screen, page or graphic side by side, then settle on one with the user.", needsStudio = false),
        Meta("wireframe", "Plan what goes where before the look: the flow, the screens and their states as simple grey boxes.", needsStudio = false),
        Meta("clickable-prototype", "A demo to tap through in one HTML file: the whole main path with states, sample data and an optional panel to adjust the look.", needsStudio = false),
        Meta("slide-deck", "Make a presentation: the story as titles first, then clear slides as HTML, PDF or an editable .pptx, each one checked by eye.", needsStudio = false),
        Meta("design-system-kit", "Turn scattered colours, sizes and components into one system: named tokens for light and dark, components with all states, a DESIGN.md.", needsStudio = false),
        Meta("design-handoff", "Pack an agreed design so a developer or another tool can build it without this chat: README, screens, states, tokens, assets.", needsStudio = false),
        Meta("html-email", "Designed emails that hold up in real mail programs: tables, inline styles, dark mode, a plain text version, checked before sending.", needsStudio = false),
        Meta("print-document", "Flyers, posters, menus, certificates, letters and resumes for paper or PDF, with right sizes, margins and picture quality.", needsStudio = false),
        Meta("writing-voice", "Write mails, messages and posts the way the user writes: learn their style from their own texts, then draft, cut and get a yes.", needsStudio = false),
        // adapted from Madison (Apache-2.0, see assets/licenses-madison.txt), rewritten for what Aura can do without an ad account
        Meta("business-profile", "Learn the user's business once (what they sell, to whom, prices, proof, voice, competitors) and remember it, so every later text and plan fits it. Load it when they want their business known, or before marketing work when nothing is saved.", needsStudio = false),
        Meta("ad-copy", "Headlines, hooks, taglines and full ad texts for Google, Facebook, Instagram or a poster: many lines by named techniques, true claims only, counted to each platform's limits.", needsStudio = false),
        Meta("ad-creative-brief", "Plan an ad picture, carousel or video: one idea, the exact words on it, sizes, layout and a shot list, then make it when a tool for it is there.", needsStudio = false),
        Meta("keyword-research", "Find what buyers type into search: seeds, intent, groups with a page for each, and the words to exclude. Never invents search volumes.", needsStudio = false),
        Meta("competitor-research", "Look at a competitor with dated sources: what they promise, what they charge, which ads can be seen, and where the user can win.", needsStudio = false),
        Meta("landing-page-check", "Judge a page against the ad or post that sends people to it: same promise, price, one clear next step, trust, phone view, then the few fixes that matter most.", needsStudio = false),
        Meta("ab-test", "Plan a fair test of one change, with sample size and an end date fixed before it starts, or read the result of one honestly.", needsStudio = false),
        Meta("teach-me", "Teach a subject in small rounds with examples, practice and hints, from where the user stands now.", needsStudio = false),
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

    /** the skills that need no studio, always offered */
    val GENERAL: List<Skill>
        get() {
            always.takeIf { it.isNotEmpty() }?.let { return it }
            val metas = META.filter { !it.needsStudio }
            return load(metas).also { if (it.size == metas.size) always = it }
        }
}
