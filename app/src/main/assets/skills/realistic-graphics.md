# Realistic graphics for 3D games

**The rule: a 3D game never ships with flat colours.** Whatever the engine, every 3D game you build or upgrade gets the twelve effects below without being asked. Leave one out only when the scene has nothing for it (no water: no mirror and no caustics), when the phone cannot carry it, or when the user wants another look (cartoon, low-poly, pixel art). Then say which you left out and why. 2D games: not this page.

## 1. The twelve effects
| # | Effect | What it is for | What goes wrong |
|---|---|---|---|
| 1 | Procedural noise | grain in sand, soil, walls | visible tiles: use seamless noise and vary the size |
| 2 | Normal mapping | fine cracks and ripples in rock and ground without more triangles | too strong looks like plastic foil |
| 3 | Roughness maps | only chrome, glass, wet things and polish mirror; sand, cloth and rubber stay dull | one roughness for all: everything looks like clay |
| 4 | Ambient occlusion | dark corners and crevices | black smears: keep it light |
| 5 | Soft directional shadows | cars, trees and people stand on the ground | shadow area too large: blurry blocks. Let it follow the player |
| 6 | Subsurface scattering | flags, sails, leaves, ears glow with the sun behind them | on thick things it looks like wax |
| 7 | Planar reflection | a lake shows the scene upside down | draws the scene twice: one mirror per scene, half size or less |
| 8 | Water caustics | dancing light on the lake bed | only under water, fading with depth |
| 9 | Fresnel rim light | edges stand out from the background | keep it faint, never a glowing outline |
| 10 | Volumetric fog | depth in a canyon, thick below, thin above, warm towards the sun | too thick: everything turns grey |
| 11 | Emissive bloom | fire, sparks, lamps, neon | only what is brighter than white may glow, not the sky |
| 12 | ACES filmic tone mapping | one film-like colour for the whole picture | applied once, at the very end |

The order that pays most when time is short: 12, 5, 3, 2 with 1, 10, 4, 11, then water, then 9 and 6.

## 2. Ready-made kits
Do not write these from memory. Fetch the file into the game's folder, check it, and use it (MIT licence, no pictures inside, everything is computed at the start):

```
B=https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/6c00e6fd273065ef9018e331dae715efce664b36/kits
curl -fsSL $B/realkit.js -o realkit.js      # three.js
curl -fsSL $B/real_look.gd -o real_look.gd  # Godot 4
echo "cda64a912ef9eb89bd5ccd404f8345f95e9be5cbaccf9559ff7c155fea1daae3  realkit.js" | sha256sum -c      # or: 4b2b60eb433b463556160525403d8e1d4dfc6d1ebe64e0358fdd0b3cc4427318  real_look.gd
```
Without a shell, import the first one straight from `https://cdn.jsdelivr.net/gh/thanoxxinfnity/Ai-agent-@6c00e6fd273065ef9018e331dae715efce664b36/kits/realkit.js`.

### three.js (WebGLRenderer, checked with three 0.187.0)
Import map: `"three": "https://cdn.jsdelivr.net/npm/three@0.187.0/build/three.module.js"`, `"three/addons/": "https://cdn.jsdelivr.net/npm/three@0.187.0/examples/jsm/"`. For a game that must run offline, put both into the folder.

```js
import * as K from './realkit.js';
const sun = K.sun(scene, { dir: [-6, 6, -3.5] });                       // 5; each frame: sun.follow(player.position)
K.heightFog(scene, sun, { density: 0.012, falloff: 0.15, base: 0 });    // 10; call it BEFORE any material is made
scene.add(new THREE.HemisphereLight(0xbcd4ff, 0x9a6a45, 1.1));          // light from the sky, else shadows are black
const sand = K.caustics(K.surface({ dark: 0xb07a48, light: 0xe6bd85, scale: 8, bump: 1.6, repeat: 10 }), { level: -0.35 });  // 1 2 3 4 and 8
const rock = K.surface({ dark: 0x6e3520, light: 0xd08a5a, scale: 4, octaves: 6, bump: 5, stretch: [1, 3], repeat: 2, seed: 3 });
const chrome = K.rim(new THREE.MeshStandardMaterial({ color: 0xffffff, metalness: 1, roughness: 0.08 }));                    // 3 and 9
const flag = K.thin(new THREE.MeshStandardMaterial({ color: 0xe0462a }), sun);                                               // 6
const fire = new THREE.MeshStandardMaterial({ color: 0, emissive: 0xff6a1a, emissiveIntensity: 5 });                         // 11
const lake = K.water(new THREE.CircleGeometry(7, 48), sun); lake.position.set(-3, -0.35, 1); scene.add(lake);                // 7
const stage = K.stage(renderer, scene, camera);                          // 11 and 12; instead of renderer.render: stage.render(dt), dt in seconds
```
- Every mesh: `castShadow` and `receiveShadow` true. Geometry needs uv and normals (`computeVertexNormals()` after you move vertices).
- Metal needs something to mirror, or it is black: `scene.environment = new THREE.PMREMGenerator(renderer).fromScene(skyScene, 0.02).texture`, where `skyScene` holds a sky colour, a ground colour and one very bright ball as the sun.
- The lake bed must really be lower than the water: dig a hollow into the ground, or caustics have nowhere to fall.
- `stage` measures the time per frame; after two slow seconds it lowers the resolution, then switches the glow off.

### Godot 4 (checked with 4.4.1 and 4.8 in the Compatibility renderer)
```gdscript
RealLook.world(self)                                   # 10 11 12, and 4 once more in Forward+
RealLook.sun(self, Vector3(-55, -60, 0))               # 5
var sand := RealLook.surface(Color(0.55, 0.36, 0.2), Color(0.92, 0.76, 0.52), 0.02, 5.0)            # 1 2 3 4
RealLook.caustics(sand, -0.3)                          # 8
ground.layers = 1 << 19                                # the mirror must not see the lake bed
RealLook.water(self, plane_mesh, -0.3, camera)         # 7, needs a flat mesh and the player's camera
flag.material_override = RealLook.thin(cloth)          # 6
car.material_override = RealLook.rim(RealLook.surface(Color(0.1, 0.3, 0.5), Color(0.2, 0.5, 0.7), 0.01, 0.5, Vector2(0.3, 0.5)))  # 9
fire.material_override = RealLook.glowing(Color(1, 0.4, 0.1))   # 11
```
- Phone games use the Mobile renderer (`renderer/rendering_method="mobile"`). Screen-space occlusion and true volumetric fog exist only in Forward+; the kit then uses height fog and the occlusion texture instead. Set nothing that the renderer does not have.
- A colour written in a shader (`ALBEDO = vec3(0.2)`) is nearly black in the Compatibility renderer, which also draws the test pictures: `shader.code = RealAir.even(code)` makes both alike.
- Noise textures are computed in the background: they can be missing in the first frames. Show the loading screen a moment longer.

### Other engines
Unity (URP): Lit material with normal, mask and occlusion maps, soft shadows, a Volume with Tonemapping ACES, Bloom (threshold 1) and fog, a planar reflection camera, Shader Graph for Fresnel, caustics and light through cloth. Unreal: these are built in (Lumen or a planar reflection, Subsurface shading, Exponential Height Fog with volumetric fog, Fresnel node, filmic tone mapper); set them, do not rebuild them. Load `unity-csharp-scripting` or `unreal-blueprints` for how to work there.

## 2b. Ten more for vehicles, roads, rain and mountains
Use them whenever the scene has such things, without being asked. A truck on a wet mountain road at dusk uses all ten.

| | Effect | What it does | What goes wrong |
|---|---|---|---|
| A | Displacement | real hills and stones in the mesh, they stand out against the sky | too few points: folded paper. Players collide with the same shape |
| B | Clear coat | paint with a glossy layer on top, like new | the model needs rounded edges and a sky to mirror, a flat box shows little |
| C | Contact shadow | a dark patch under tyres and body: nothing floats | hide it when the car jumps |
| D | HDRI sky | the picture of the sky lights the whole scene | sun light and sky must have the same direction and colour |
| E | Wet and dry road | puddles shine, dry places stay dull | wet everywhere looks like glass |
| F | Mirror in the puddles | the truck and its lamps upside down in the road | draws the scene twice: one mirror per scene, and only on a flat road |
| G | Tyre spray | drops fly up behind every tyre | only while it drives on a wet road, more with more speed |
| H | Light beams in the haze | the headlights' beams can be seen | too strong hides the road |
| I | Depth of field | the background goes soft, the car stays sharp | for menus, replays and photos; while driving very light or off |
| J | Colour grading | cold night, warm lamps, like in a film | too much and black areas swallow the road |

Godot 4 (checked with 4.8 in the Mobile and Compatibility renderers; I works in Mobile and Forward+ only). It needs `real_look.gd` beside it:

```
curl -fsSL https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/d6a8a843d49f3d28239d707e1f10af7b1270d379/kits/real_road.gd -o real_road.gd
echo "6df68b1cc067b852a76fbb38247a0ce4c55aebc7a434681cc91b069fb376f5d4  real_road.gd" | sha256sum -c
```
```gdscript
var w := RealLook.world(self, Color(0.28, 0.27, 0.36))
RealRoad.sky(w)                                          # D: dusk from code, or RealRoad.sky(w, "res://sky.hdr")
RealRoad.grade(w)                                        # J
var hill: Array = RealRoad.displaced(Vector2(160, 160), 160, 26.0, 0.018, 9.0)   # A: [mesh, collision shape], flat strip of 9 m to both sides of x = 0 for the road
road.layers = 1 << 19                                    # the mirror must not see the road itself
RealRoad.wet_road(self, Vector2(9, 160), 0.0, camera)    # E F: after world and sky; wet 0 to 1, rain 0 or 1
body.material_override = RealRoad.paint(Color(0.55, 0.03, 0.03))   # B: only the painted parts of the model, not glass and tyres
RealRoad.contact(truck, Vector2(3.4, 9.0))               # C
var s := RealRoad.spray(truck, Vector3(1.05, 0.08, 1.9)) # G: one for each wheel; every frame: s.emitting = on_ground and speed > 4.0
RealRoad.headlight(truck, Vector3(0.8, 0.95, -3.15))     # H: -z is forward
RealRoad.focus(camera, 9.0)                              # I: the distance to the car
```
Free .hdr skies under CC0 exist on Poly Haven: take the 1K size and note the source. On a weak phone take away I, then F (keep the puddles shining), then half of G.

three.js has most of it built in (names only, look up how to use them): `displacementMap`, `MeshPhysicalMaterial.clearcoat`, an HDR loader with `scene.environment`, `Points` for spray, `BokehPass`, `LUTPass`; for puddles use `K.water` in shapes cut to the puddles.

## 2c. A whole realistic world: a town or a dinosaur island (Godot 4)
For every game with people in a town (walk, run, drive, swing, shoot, deliver, chase) and for every island, jungle or dinosaur game: **do not build the world from boxes or rows.** One command brings it into the project, with real people, animals, light, sounds and the things on the screen:

```
aura-game new <project> "Title"
aura-game world <project> town                 # or: park.  Add names to take only those: ranger_man velociraptor triceratops
```
It prints every part with its calls: read that, it is the manual. What you get:
| | |
|---|---|
| `RealTown` | a town that grew: streets at every angle, dense old middle, towers, market square, parks, traffic that gives way, people on the pavements, woods and hills around it. `town_seed` makes another town |
| `RealPark` | a wild island: hills, lake, jungle, winding trails between far places (`places`), a fenced camp, dinosaurs that graze, flee, hear, hunt and bite (`park.dino(kind, at, herd)`). `park_seed` makes another island |
| `RealHero` | a real person with the right clip at every speed, a camera that never enters a wall, jump, sneak, a rope, aim and shoot |
| `RealHud` | health, the mark with metres, a round map, cross and hit mark, text |
| `RealAir` | light and sky of a mood, rain, sounds and music |

More models, in real metres and light enough for a phone: `aura-game free find <word>`, then `aura-game free get <project> <name> height=1.8` (or `long=4.5`). Only people: `aura-game world` with their names.

**It is the stage. The game is still yours**: own title, idea, goals, enemies, levels, colours, seed. Write that into `game/rules.gd`. This one was played by the test player through three levels; take the way it is put together, not its story:
```gdscript
extends Node3D
const ABOUT := "Bring every parcel before its time runs out"
const PAD := {stick = ["left", "right", "up", "down"], buttons = [["Jump", "jump"], ["Run", "sprint"]], look = true}
const LOOK := {ink = Color("10151c"), tint = Color("f2b233"), round = 14}
var player: RealHero; var town: RealTown; var hud := RealHud.new(); var rng := RandomNumberGenerator.new()
var full := false; var done := 0; var left := 60.0

func _ready() -> void:
	rng.seed = Shell.level * 31
	RealAir.light(self, ["day", "overcast", "dusk"][(Shell.level - 1) % 3]); RealAir.air(self, "air_town", -14)      # every level another light and another town
	town = RealTown.new(); town.town_seed = 40 + Shell.level; add_child(town)
	player = RealHero.make(self, "hoodie_man", town.start()); player.add_to_group("player"); town.follow = player
	hud.hero = player; hud.map = town; hud.tint = LOOK.tint; add_child(hud)
	player.died.connect(func() -> void: Shell.lose("Robbed", done))
	_next(25)                                                         # the first thing to do is near, the next ones further
func begin() -> void: hud.say("Fetch the parcel. Follow the mark.")
func look(v: Vector2) -> void: player.cam.turn(v)
func _next(far: float) -> void: hud.target = town.pavement(rng, player.global_position, far)
func _physics_process(dt: float) -> void:
	player.move = Input.get_vector("left", "right", "up", "down"); player.sprint = Input.is_action_pressed("sprint")
	if Input.is_action_just_pressed("jump"): player.jump()
	left -= dt; hud.note = "%d s" % maxi(0, ceili(left)); Shell.goal("Bring it to the mark" if full else "Fetch the parcel"); Shell.score("%d / %d" % [done, 2 + Shell.level])
	if left <= 0: Shell.lose("Too late", done)
	if player.global_position.distance_to(hud.target) < 2.5: _arrive()
func _arrive() -> void:
	full = not full; Shell.sound("coin"); left += 25
	if full: _next(90)
	else: done += 1; _next(40); if done >= 2 + Shell.level: Shell.win("All parcels delivered", done * 100 + int(left))
```
On the island the same way: `park = RealPark.new(); park.park_seed = 3; add_child(park); player = RealHero.make(self, "ranger_man", park.camp + Vector3.UP); player.cam.yaw = park.gate; player.arm(); park.follow = player; hud.map = park`, goals at `park.places`, and `var d := park.dino("velociraptor", park.near(place, 32), 0)`, `d.died.connect(...)`. Shooting with rounds: `if Input.is_action_pressed("fire") and rounds > 0 and player.loaded(): rounds -= 1; player.fire()`. A person who hunts the player is another `RealHero`: set its `cam.yaw` towards the next point of `town.way(from, to)` and its `move` to `Vector2(0, -1)`, then call `player.cam.make_current()` again.

**What makes it a good game and not a walk:** a reason in one sentence; something to do within ten seconds; every goal a small story of its own (start the generator and the noise calls a hunter); quiet and danger take turns, and the music with them (`music_calm`, `music_danger`); a last stand at the end; every level another light, another place, one new danger; winning and losing both possible. Dinosaurs: herds to see first, one hunter at a time, later two from the sides. A hunter close to the start of a new player is no fun.

Ugly signs, all seen in real tries: streets like a ruler, houses as plain boxes, one street only, a hero made of a pill, enemies that are red boxes, an empty plain behind the last house. `aura-game test` looks for the first ones.

## 2d. The parts alone: an endless city, a camera and a rope
For a town without end, or a game that only needs the camera: `real_city.gd`, already in the project after `aura-game world`, or alone:
```
curl -fsSL https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/74b4d9a871c40bf0aa20f0d561ae7b088de4b6bc/kits/real_city.gd -o real_city.gd
echo "737bab5073c48fb57a3ef54363dd4a26f18384e9f0bebbe4b37d0f361d7f4f57  real_city.gd" | sha256sum -c
```
```gdscript
var city := RealCity.new()                       # streets, shops, towers with real windows; it grows around the hero and never ends
city.follow = hero; city.tall = 1.0              # 0.4 a small town, 1.6 towers; city.radius = 4 on weak phones; city.night = 0.5 lights the windows
city.cars = [load("res://real/car/car.gltf")]; city.trees = [...]   # your own models, real size
city.haze(world_environment.environment)         # fog and horizon in one colour: the far end is never seen
add_child(city)
var cam := RealCity.Cam.new(); cam.hero = hero; add_child(cam); cam.make_current()    # hero a CharacterBody3D with its feet at 0; cam.turn(drag) for the finger
var rope := RealCity.Swing.new(); rope.hero = hero; add_child(rope)
# in _physics_process, way = where the stick points, flat and as the camera looks:
hero.velocity.y -= 20.0 * delta
if Input.is_action_just_pressed("swing"): if not rope.grab(way): show_no_hold()       # no house in reach, no rope
if Input.is_action_just_released("swing") and rope.on: rope.let_go(); hero.velocity += way * 4.0 + Vector3.UP * 5.0    # the leap at the end
rope.step(way, delta); hero.move_and_slide()
```
**At night** the haze must be dark too, or white towers stand before a black sky: `city.haze(env, Color(0.07, 0.09, 0.16)); city.night = 0.6; env.background_energy_multiplier = 1.0; env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; env.ambient_light_color = Color(0.45, 0.55, 0.85); env.ambient_light_energy = 0.55`, a cool DirectionalLight3D as the moon (energy 0.5, shadows), glow on, and warm OmniLight3D only near the hero (at most six). The player must still see the ground, the next house and the hero clearly.

Houses are in the group `building`, so walls to climb or break can ask for it. `RealCity.crossing(p)` gives a free place to start. The hero needs a model with animations for running, jumping, hanging and landing. Never a bare pill or box: `RealHero` above is a real person; for a cartoon look `aura-game add <project> heroes Rogue_Hooded` (those look along +Z: `model.look_at(model.global_position + way, Vector3.UP, true)`).

What players called bad in a city game, and what to do instead:
| They saw | Do |
|---|---|
| houses like stretched boxes with yellow stripes | windows in metres, never a picture pulled over the whole wall |
| a rope that hangs from the sky | hold only where a ray really hits a house |
| the camera stuck to a wall, a tiny hero | a ball feels the way from the head to the camera; the hero is a quarter to a third of the picture high |
| the town ends and green ground begins | build around the hero, fog at the end |
| nothing collected after a minute | the first thing to get is in sight at the start, 15 m away; then an arrow or a beam of light to the next, never more than 20 s apart |

## 3. Phone budget
- 60 pictures a second on an ordinary phone, 30 at the very least. Up to about 150 draw calls and 200,000 triangles in view; repeat rocks and grass with InstancedMesh or MultiMesh.
- Textures 256 px on a phone, 512 on a computer; 1 shadow light, map 1024; mirror 256; pixel ratio at most 1.5.
- Too slow? Take away in this order: glow, mirror size, pixel ratio, shadow map size. Colours, normal maps, roughness and tone mapping stay: they cost almost nothing.

## 4. Check with your eyes
In Godot `aura-game look <project> 20 hold=up` plays the game and puts six pictures on one sheet: open it, name the worst thing in it, repair that, and look again, at least three rounds. For a browser game take six pictures the same way while it is played. A game nobody has looked at is not finished.

Take a picture from the player's camera and look at it: ground (grain, no tiles), an edge in the light, a corner, the shadow under the car or person, chrome beside rubber, the flag with the sun behind it, the lake from flat above and along the surface, far rocks in the fog, fire, bright areas that are not burnt out. Repair what looks flat, grey or burnt and look again. Then measure the time per frame. A test in a browser without a graphics card says nothing about a phone's speed: tell the user that.
