---
name: game-maker-growing
description: How a small game becomes a big one without breaking - frame rate on cheap phones, twelve graphics effects and cheap substitutes, guidance and missions, vehicles, saves across versions, testing at scale, and a plan for versions. Lessons from a real Android open world game. Part of the game-maker skill.
---

# From a small game to a big one

Part of the skill `game-maker`. The numbers come from a real open world survival game for Android made with Godot 4.7 in the `gl_compatibility` renderer (map 16.5 km wide, 59 missions, 256 MB). It ran at 60 frames per second on open ground on the user's phone. Measurements marked "computer" are from a computer without a graphics card and only say what is dearer than what.

## 1. A plan for versions

| Version | Content | Do not start before |
|---|---|---|
| 0.1 | one verb, one place, win and lose | the starter runs |
| 0.2 | feels right on the user's phone: thumbs, speed, sound | they played 0.1 |
| 0.3 | 30 minutes of content, the game explains itself | |
| 0.4 | look: light, models, small movement, effects | a robot without cheats finishes 0.3 |
| 0.5 | saves, settings, weak phones, real tests | |
| later | one large new thing in each version | the last version has no open fault |

Large wishes ("cities, planes, a story with an end, 1080p") go into a list with an order. Tell the user which version brings what. Two half finished systems are worth less than one that works.

## 2. Speed on cheap phones

**Budget for one picture on a phone with 4 GB:** 16 ms for 60 pictures a second, 33 ms for 30. About 150 to 300 draws, 150,000 to 300,000 triangles, one light with shadow, no more than 8 moving skeletons.

Do these in this order; the first ones bring most:

1. **Fewer draws.** Merge everything of one cell that shares a material into one mesh, in a thread. One picture (atlas or texture array) for all buildings instead of one each. MultiMesh for everything that repeats.
2. **Draw less far away.** Three steps: full, simple, far. Real houses near, boxes with painted windows far, trees as two crossed pictures beyond about 60 m and clumps of trees as one picture beyond 200 m. Haze in the colour of the sky hides the change.
3. **Lower the sharpness, not the frame rate.** `scaling_3d_scale` between 0.6 and 1.0. The text stays sharp.
4. **Shadows are dear** (12 to 21 % of a picture, computer). On the lowest level use a dark soft spot under things.
5. **Think less often.** Enemies beyond 24 m every third frame, looking round three times a second, streaming one thing per frame.
6. **No body for what nobody touches.** Collision only within about 50 m.
7. **Prepare everything at the start.** The first use of a material, a light, a kind of text stops the game: a torch cost 5.9 s once (computer), 0.5 s after preparing. Do not forget lights combined with each material, and 3D text.
8. **Do not make things inside the game loop** that can be kept: bullets, bits, sounds come from pools.

Let the game choose the level by the memory of the phone on the first start (under 5 GB low, under 11 GB middle), then measure and adapt (`_adapt()` in `open-world-3.md`). Always leave a manual switch and an own switch for the sharpness (720 lines, 1080 lines). At 1080 lines the work is about 1.7 times that of 720.

**Measure honestly:** same places, same time of day, this version against the last one (`cost.gd`). If a place got more than 10 % dearer, find out why before going on. Ask the user for the number from their phone in the worst place.

## 3. Effects, dear and cheap

| Effect | Cheap way that looks nearly the same |
|---|---|
| noise on surfaces | one small noise picture, read twice at different sizes. Breaks up flat colours for almost nothing |
| normal maps | on ground, walls and skin only, from middle level up |
| roughness | one number for each material, wet when it rains |
| shade in corners (AO) | baked into the colours of the points (`finish()` in `models-people.md`), not calculated in the game |
| soft shadows | one light, short distance (60 m), blur; a soft spot under far things |
| light through skin and leaves | light that wraps round (`person.gdshader`), leaves brighter against the sun |
| reflections in water | mix the colour of the sky by the angle of view. A second small picture of the world (480 x 270, every second frame) only when water is near: 12 % (computer) |
| light patterns under water | two moving noise pictures multiplied, only below the water line |
| light edge (rim) | one line in the shader, by the angle of view. Helps to see enemies in the dark |
| fog with depth | haze in the shaders plus a few large soft pictures that drift |
| glow | the engine's glow with a high threshold, on lamps and fire: 6 to 10 % (computer) |
| film colours | ACES tone mapping. Then lower the light: colours that looked right before are too bright now |

Also strong and nearly free: a sky with moving clouds, colours that change with the hour, wind in grass and trees, eyes that get used to the dark under a roof (raise the exposure slowly), blood and dust that stay for a while.

In this renderer pictures are **not** turned into linear colours first. When you match the colour of one thing to another, compare the raw numbers of the picture files.

## 4. The land from the air

If anything can fly, the player sees everything at once. Make one picture of the whole map from the same data (ground, roads, fields, roofs), use it for the ground beyond 170 to 430 m, put simple boxes for cities and carpets of tree clumps on top. Curve the streets and vary the houses: from above every pattern shows.

## 5. A game that explains itself

This was the largest gain of all versions.

- **Each mission says why and how**: "The camp has no food left." and "Walk to the yellow marker, go into a house, hold the hand button at a cupboard."
- **One marker** with distance, an arrow at the edge of the screen when it is behind you, a road on the ground for long ways.
- **"What do I do now?"** as a button in the pause page: next step, what is missing, where to get it.
- **A nudge after 80 seconds** without progress. A ring around the button that is meant.
- **Voices for the first ten minutes**, then text.
- **New things are shown once**, when they are first needed, never as a wall of text at the start.
- Test: a robot that does **only** what these hints say must be able to finish.

**Missions are a table:** id, who gives it, what they say, goals (kind, what, how many, text), reward, what must be done before. Kinds that are enough for 50 missions: go to, collect, bring, build, defend for a time, defeat, use, talk, drive to. Each goal is counted by one function `event(kind, what)`. After each new mission check the end of the whole story again: one boss that did not count made the story impossible to finish.

## 6. People that seem alive

- 5 to 10 lines for each situation, shuffled, with the last one never first again.
- They look at the player within 4 m, blink, move their weight, go to work and to bed by the hour.
- They react: run inside when danger comes, thank you after help, comment on rain and night.
- They say what they need. That is a mission without a menu.

## 7. Vehicles in an open world

- `CharacterBody3D` moved by your own rules, not a physics car: speed, steering that needs speed, grip by the ground (road 1.0, grass 0.7, mud 0.5). See `_drive()` in `race.gd`.
- Stand it on four points of the land (`Terrain.h`) and tilt it smoothly to them.
- Push it out of trees and houses along its length with three circles, not one.
- Three cameras: driver, close behind, high behind. The camera swings after the car, not with it.
- Getting out: try left, right, back, and take the first place that is free. Never put the player into a wall.
- Everything that belongs to a car travels with it: people, boxes, trailer.
- Flying: lift from speed (plane) or from the stick (helicopter), slow turning, a warning before the ground, an easy landing. Far view and speed of streaming decide whether it works.
- Sound: one loop, pitch by speed.

## 8. Saves that survive updates

- Save a list of plain values with a version number, not nodes.
- Write to a second file, then swap names.
- When something changes: read the old number, repair step by step (1 to 2, 2 to 3).
- When the map changes: if a saved place is now inside a house or under the ground, move it to the nearest free place.
- Keep one saved game of every version you gave out. Open all of them before each new one.
- Save when the app goes into the background. Android may end it without a word.

## 9. Tests for a large world

1. **Every object:** gap under it, collider there, not inside another thing. In the real game 7,817 objects were checked by script, and only that found the rocks one could walk through.
2. **Every searchable place:** can a person reach it from the door? Fill the free space from the entrance and see which places stay dry.
3. **Every door and stair:** walk through with the robot, both ways.
4. **Two robots:** one with cheats that touches all missions quickly, one without cheats that follows only the hints. Report both numbers separately. "59 missions with cheats, 5 without in half an hour" is an honest sentence.
5. **Pictures from the same places** before and after, side by side.
6. **The packed game**, not only the project, with real clicks and an old save.
7. **Memory and size:** the size of the APK for each version in a list. Pictures compressed for the card (ETC2 or ASTC), sizes a power of two, large ones only where the eye is near.

## 10. Working on a big project as an AI

- Read before you write. Find every place that uses a function before you change it.
- One script for each thing that is made (world, models, sounds), so that everything can be made again.
- Keep notes: what was decided and why, what is weak, what the user said. Your next session has forgotten everything else.
- Let slow jobs run side by side (making models, tests, export), but do not overload the machine: a test on a busy machine measures nothing.
- Never delete the last working version. Keep the project and the APK of each version.
- If something looks wrong in a picture, go to the cause. A trick that hides it comes back in the next version.
- Stop adding when the user's phone gets slower.
