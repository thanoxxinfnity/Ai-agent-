# Game development guide

More than 100 game skills are one call away. This page finds the right one: read the request, pick from the lists, load it with use_skill by its exact name, and work by it. Load only the skills of the engine in front of you, one per step of the work, a second only when it solves a problem the first one leaves open; never the whole list. Say in one short line which you use.

## 1. What is wanted
| The user says | Start with |
|---|---|
| "Make me a game", "surprise me", keep improving it | `game-loop` leads. An open wish is no reason for questions: pick an original idea and begin. |
| "How do I start?", "which engine?" | Answer first. Build when they ask for it. |
| "It should look better", "more sparkle", a mood | `game-visuals`; `create-game-assets` when new pictures are needed |
| One feature, one bug | the closest single skill below, no whole plan |
| "Play my browser game and find what is wrong" | `web-game-playtest` |
| Try out one idea roughly | `prototype-fast`; `game-jam` when there is a deadline |
| Put it in a store | `steam-publish`, `itch-publish` |

Everyday words mean game terms: "the jump feels heavy" may be a longer wind-up, a faster fall or a stronger landing. Try the jump before changing gravity.

## 2. Which engine
Look at the project before you choose: `project.godot` is Godot; `Assets/` with `ProjectSettings/` Unity; `*.uproject` Unreal; `go.mod` with ebiten Ebitengine; `Cargo.toml` with bevy Bevy; imports of phaser, pixi.js or three say it themselves; `game.project` Defold; `main.lua` with `love.` LÖVE; `import pygame` pygame; `.rbxl` or a Rojo file Roblox. Keep the engine and its version unless the user wants to move.

No project yet: a small game to play at once and share is one HTML file (your skill pixel-games-web for pixel looks, `phaser-core` or `threejs-scene-setup` otherwise). A phone game as an APK, or a bigger one, is Godot: with a 3D studio set, load your skill godot-games first, it says how to build and export here. **No finished game is ever the start: `aura-game new` (godot-games, section 2b) gives an empty frame, and you write a game of its own into it, with real models, surfaces and skies. Your skill game-maker helps to turn any wish into a design and shows how the hard parts are done. Never put a game together from boxes, and never hand over an example or an older game under a new name.**

What you cannot do here: open the Unity, Unreal or Roblox Studio editor. You write the files and scripts, check what can be checked, and tell the user what they have to run themselves.

## 3. The skills
- Godot: `godot-gdscript`, `godot-csharp`, `godot-nodes-scenes`, `godot-signals-groups`, `godot-2d-movement`, `godot-tilemap`, `godot-3d-essentials`, `godot-physics`, `godot-ui-control`, `godot-animation`, `godot-shaders`, `godot-resources`, `godot-audio`, `godot-multiplayer`, `godot-gdscript-headless-testing`, `godot-export`
- Unity: `unity-csharp-scripting`, `unity-input-system`, `unity-physics`, `unity-animation`, `unity-scriptableobjects`, `unity-tilemap-2d`, `unity-navmesh`, `unity-build-pipeline`, `unity-build-size`
- Unreal: `unreal-blueprints`, `unreal-cpp-gameplay`, `unreal-enhanced-input`, `unreal-behavior-trees`, `unreal-niagara`, `unreal-packaging`
- Browser: `phaser-core`, `phaser-arcade-physics`, `pixijs-rendering`, `threejs-scene-setup`, `threejs-gltf-loading`, `threejs-materials-lighting`, `web-game-playtest`
- Roblox: `roblox-luau`, `roblox-studio-workflow`, `roblox-ui`, `roblox-networking`, `roblox-characters`, `roblox-physics`, `roblox-datastores`, `roblox-simulator-economy`
- Other engines: `ebitengine-game`, `bevy-ecs`, `defold-core`, `love2d-core`, `pygame-core`
- Craft, any engine: `game-visuals`, `create-game-assets`, `game-feel`, `camera-systems`, `input-systems`, `physics-tuning`, `level-design`, `game-ui-ux`, `audio-design`, `shader-programming`, `game-ai`, `ai-behavior-trees-utility-ai`, `procedural-gen`, `dialogue-systems`, `save-systems`, `performance-optimization`
- Kinds of game: `platformer`, `roguelike`, `rpg`, `fps-shooter`, `tower-defense`, `card-game`, `visual-novel`, `survival-crafting`, `puzzle`
- Way of working: `game-loop`, `prototype-fast`, `game-jam`, `game-docs`, `steam-publish`, `itch-publish`
- More for Godot: `godot-ability-system`, `godot-camera-system`, `godot-component-system`, `godot-dialogue-system`, `godot-hud-system`, `godot-inventory-system`, `godot-math-essentials`, `godot-mobile-development`, `godot-multiplayer-basics`, `godot-particles-vfx`, `godot-player-controller`, `godot-rendering-pipeline`, `godot-responsive-ui`, `godot-save-load`, `godot-scene-organization`, `godot-tween-animation`, `godot-web-export`, `godot-xr-development`, `godot-localization`, `godot-optimization`, `godot-assets-pipeline`; against wrong code: `godot-4-api-pitfalls` (Godot 3 calls that slip into Godot 4), `godot-verify`, `godot-signals`, `godot-control-layout`, `godot-tilemaplayer`
- More for Three.js: `threejs-game-director` leads a whole game; `threejs-gameplay-systems`, `threejs-aaa-graphics-builder`, `threejs-aaa-vfx-builder`, `threejs-game-ui-designer`, `threejs-debug-profiler`, `threejs-qa-release`, `threejs-code-rules`
- Unity code: `unity-code-rules`
- Models for a game: `blender-vehicle-artist`, `blender-character-artist`, `blender-creature-artist`, `blender-environment-artist`, `blender-prop-artist`, `blender-game-optimization`, `blender-lod-pipeline`, `blender-collision-proxy`, `blender-export-pipelines`; the full table is in your skill blender-models
- More for Unreal: `ue-cpp-foundations`, `ue-animation-system`, `ue-niagara-effects`, `ue-ui-umg-slate`, `ue-gameplay-abilities`, `ue-networking-replication`
- More for Roblox: `roblox-game-systems`, `roblox-world-building`, `roblox-npc-ai`, `roblox-audio`, `roblox-performance`, `roblox-security`, `roblox-monetization`, `roblox-analytics-liveops`
- From a story to a game: `novel-to-game`, `game-design`, `game-qa`

## 4. Pairs that belong together
| Problem | First | Then, if still needed |
|---|---|---|
| Godot double jump | `godot-2d-movement` | `platformer` for buffering and coyote time |
| Falls through the floor in Unity | `unity-physics` (tiles: `unity-tilemap-2d`) | `physics-tuning` for fast bodies |
| Godot errors like "not found in base" | `godot-4-api-pitfalls` | `godot-verify` |
| Three.js screen stays black | `threejs-debug-profiler` | `threejs-scene-setup` |
| Hits feel weak | `game-feel` | `camera-systems` |
| Pretty but slow | `performance-optimization` | `game-visuals` |
| Dungeon that is new each time | `procedural-gen` | `roguelike` |
| Inventory | `rpg`, or `survival-crafting` for recipes | `save-systems` |
| Roblox tycoon | `roblox-simulator-economy` | `roblox-networking`, `roblox-datastores` |

## 5. The order of work
For a new game go through all eight. For an upgrade, look at which steps are weak or missing and do those. Small wish, small game: each step may be a few lines, but none is skipped in silence.

1. **One-page plan.** `GAME.md` in the project: the idea in one sentence, three things that no other game you made has, what the player does every ten seconds, goal and how one loses, controls on phone and keyboard, look, sound, list of levels, what is NOT in it. (`game-docs`)
2. **Playable first.** One level, the main action (plain shapes for the moment). Try it before anything gets pretty; not fun yet: change the action, not the colours. This stage is for you: never hand it over or call it a game, go straight on to the next steps. (`prototype-fast`)
3. **Levels with a rhythm.** Teach a thing safely, test it, combine it, then a rest. Tension rises in waves. Then hunt for dead ends: from every place the player can reach, the goal or a restart must be reachable; keys and doors in every order, a fall behind a one-way step, saving at a bad moment. Check it with a script that walks through all states when the level is data. (`level-design`)
4. **Feel.** Every action answers within 0.1 s: easing instead of straight lines, a stop of 0.05 to 0.1 s on a hit, a short camera shake that fades, squash, particles, sound. A switch to turn shake off. (`game-feel`, `camera-systems`)
5. **Menus and display.** Start, pause, settings, end, restart. Built for a phone first: touch areas of at least 48 dp, thumbs at the lower corners, nothing under the notch, readable at 360 px width, upright and sideways or locked to one of them. (`game-ui-ux`)
6. **Dialogue**, only when the game tells a story: branches as data, not in code; every branch ends somewhere, choices are remembered. (`dialogue-systems`)
7. **One look.** Decide a palette of 8 to 16 colours, one light direction, one pixel or detail size, one outline rule, and hold every sprite, tile and texture to it. (`create-game-assets`, `game-visuals`) **Every 3D game: load your skill realistic-graphics and put its twelve effects in place of flat colours; a town, an island or dinosaurs: its section 2c has the whole world ready.**
8. **Sound and mix.** Load your skill game-sound: effects, ambience and button sounds made in code, then the mix.

## 6. Before you call it done
Start the game, play it with its normal controls from the first screen to an ending or a restart, look at a picture of it, and read the error output. Repair the weakest part and play again. Tell the user what they can play and how, and what you could not test.

If a skill cannot be loaded, go on without it.
