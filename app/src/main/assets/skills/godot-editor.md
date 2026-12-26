# The Godot editor's tools, without the editor

The studio has no Godot editor window. Everything the editor does, you do with scripts and Godot's command line. Every snippet here ran on the studio's Godot 4.8. Read the skill godot-games first: its ground rules (folders, heredocs, tabs, timeouts, error words) apply here too.

## 1. Editor feature → how to do it here

| In the editor | Here |
|---|---|
| Scene tree, Inspector, "Save scene" | A tool script that makes the nodes, sets their properties and saves the scene (godot-games, section 4). |
| FileSystem dock picks up new files | `--import` (timeout 300) after adding or changing images, sounds, fonts or models. |
| Project Settings | Edit `project.godot`, or `ProjectSettings.set_setting(...)` then `ProjectSettings.save()` in a tool script. |
| Script editor errors | `--check-only --script res://x.gd`. Shader errors print `SHADER ERROR:` when the shader loads. |
| Play (F5) and the Output panel | `--fixed-fps 60 --quit-after N`, with `print()` for what you need to see. |
| Viewport, seeing the game | Screenshots, section 6. |
| TileMap painting, Animation editor, Shader editor, Theme editor, particles, paths, lights, navigation baking | Code, section 3. |
| Image editor | `Image` in code, section 2. |
| Export dialog | `aura-apk <project>` or `aura-apk <project> release` with studio_shell (godot-games, section 8). |
| AssetLib | Addons from their GitHub releases with `curl -L` (godotengine.org may be blocked). Read the addon's README before using it. |

## 2. Make images in code

There is no paint program. Draw images pixel by pixel and save PNGs, then import them. make_art.gd also writes a shader file:
```gdscript
extends SceneTree
## Makes a small tile sheet (two 32x32 tiles) as a PNG. New images need --import before load() can use them.


func _init() -> void:
	DirAccess.make_dir_recursive_absolute(ProjectSettings.globalize_path("res://art"))
	var img := Image.create(64, 32, false, Image.FORMAT_RGBA8)
	img.fill_rect(Rect2i(0, 0, 32, 32), Color("3e7d4a"))
	img.fill_rect(Rect2i(0, 0, 32, 6), Color("66bb6a"))
	img.fill_rect(Rect2i(32, 0, 32, 32), Color("8d6e63"))
	print("ART ", img.save_png("res://art/tiles.png"))
	var sh := FileAccess.open("res://wave.gdshader", FileAccess.WRITE)
	sh.store_string("shader_type canvas_item;\nuniform vec4 tint : source_color = vec4(1.0, 0.5, 0.2, 1.0);\n\nvoid fragment() {\n\tfloat wave = 0.6 + 0.4 * sin(TIME * 3.0 + UV.x * 6.0);\n\tCOLOR = vec4(tint.rgb * wave, 1.0);\n}\n")
	sh.close()
	quit()
```
Run: `--script res://make_art.gd` (prints `ART 0`), then `--import`. A new PNG cannot be `load()`ed before `--import`.

## 3. The editor's tools in one scene (tested)

tools_demo.gd builds a scene with:
- a TileMapLayer painted from a tile sheet, where the grass tile collides;
- a shader on a ColorRect;
- an AnimationPlayer with a looping animation made in code;
- CPU particles;
- an enemy walking a Path2D;
- a PointLight2D;
- a baked navigation area;
- a RigidBody2D on its own collision layer;
- a Theme that styles every Button.

```gdscript
extends SceneTree
## The editor's tools, done in code: tile map, animation, particles, shader, theme, path, light, navigation, physics layers.

var failed := false


func own(node: Node, root: Node) -> void:
	for c in node.get_children():
		c.owner = root
		own(c, root)


func _init() -> void:
	var root := Node2D.new()
	root.name = "Demo"
	var run: Script = load("res://tools_demo_run.gd")
	if run == null:
		failed = true
	root.set_script(run)

	# TileMapLayer with a TileSet made from an imported PNG; the grass tile collides
	var ts := TileSet.new()
	ts.tile_size = Vector2i(32, 32)
	ts.add_physics_layer()
	var src := TileSetAtlasSource.new()
	src.texture = load("res://art/tiles.png")
	src.texture_region_size = Vector2i(32, 32)
	src.create_tile(Vector2i(0, 0))
	src.create_tile(Vector2i(1, 0))
	var sid := ts.add_source(src)
	var grass := src.get_tile_data(Vector2i(0, 0), 0)
	grass.add_collision_polygon(0)
	grass.set_collision_polygon_points(0, 0, PackedVector2Array([Vector2(-16, -16), Vector2(16, -16), Vector2(16, 16), Vector2(-16, 16)]))
	var tiles := TileMapLayer.new()
	tiles.name = "Tiles"
	tiles.tile_set = ts
	for x in 23:
		tiles.set_cell(Vector2i(x, 30), sid, Vector2i(0, 0))
		tiles.set_cell(Vector2i(x, 31), sid, Vector2i(1, 0))
	root.add_child(tiles)

	# a shader on a ColorRect, from a .gdshader file
	var wave := ColorRect.new()
	wave.name = "Wave"
	wave.position = Vector2(40, 120)
	wave.size = Vector2(640, 80)
	var mat := ShaderMaterial.new()
	mat.shader = load("res://wave.gdshader")
	mat.set_shader_parameter("tint", Color("29b6f6"))
	wave.material = mat
	root.add_child(wave)

	# a coin that bobs: an AnimationPlayer with one looping animation made in code
	var coin := Polygon2D.new()
	coin.name = "Coin"
	coin.color = Color("ffd54f")
	coin.polygon = PackedVector2Array([Vector2(0, -20), Vector2(20, 0), Vector2(0, 20), Vector2(-20, 0)])
	coin.position = Vector2(360, 330)
	root.add_child(coin)
	var anim := Animation.new()
	anim.length = 1.0
	anim.loop_mode = Animation.LOOP_LINEAR
	var t := anim.add_track(Animation.TYPE_VALUE)
	anim.track_set_path(t, "Coin:position")
	anim.track_insert_key(t, 0.0, Vector2(360, 330))
	anim.track_insert_key(t, 0.5, Vector2(360, 290))
	anim.track_insert_key(t, 1.0, Vector2(360, 330))
	var lib := AnimationLibrary.new()
	lib.add_animation("bob", anim)
	var player := AnimationPlayer.new()
	player.name = "AnimationPlayer"
	player.add_animation_library("", lib)
	player.autoplay = "bob"
	root.add_child(player)

	# sparks: CPU particles work with every renderer
	var sparks := CPUParticles2D.new()
	sparks.name = "Sparks"
	sparks.position = Vector2(360, 600)
	sparks.amount = 60
	sparks.lifetime = 1.2
	sparks.direction = Vector2(0, -1)
	sparks.spread = 40.0
	sparks.initial_velocity_min = 150.0
	sparks.initial_velocity_max = 260.0
	sparks.gravity = Vector2(0, 300)
	sparks.scale_amount_min = 3.0
	sparks.scale_amount_max = 6.0
	sparks.color = Color("ff7043")
	root.add_child(sparks)

	# an enemy that walks a path
	var path := Path2D.new()
	path.name = "Patrol"
	var curve := Curve2D.new()
	for p in [Vector2(80, 780), Vector2(640, 780), Vector2(360, 900), Vector2(80, 780)]:
		curve.add_point(p)
	path.curve = curve
	var follow := PathFollow2D.new()
	follow.name = "Follow"
	follow.loop = true
	var enemy := Polygon2D.new()
	enemy.name = "Enemy"
	enemy.color = Color("ef5350")
	enemy.polygon = PackedVector2Array([Vector2(-18, -18), Vector2(18, -18), Vector2(18, 18), Vector2(-18, 18)])
	follow.add_child(enemy)
	path.add_child(follow)
	root.add_child(path)

	# a soft light
	var light := PointLight2D.new()
	light.name = "Glow"
	light.position = Vector2(360, 330)
	var g := GradientTexture2D.new()
	g.fill = GradientTexture2D.FILL_RADIAL
	g.fill_from = Vector2(0.5, 0.5)
	g.fill_to = Vector2(1.0, 0.5)
	g.width = 256
	g.height = 256
	light.texture = g
	light.energy = 1.5
	root.add_child(light)

	# navigation: a walkable area from an outline, baked here
	var region := NavigationRegion2D.new()
	region.name = "Walkable"
	var nav := NavigationPolygon.new()
	nav.add_outline(PackedVector2Array([Vector2(0, 700), Vector2(720, 700), Vector2(720, 940), Vector2(0, 940)]))
	var geo := NavigationMeshSourceGeometryData2D.new()
	NavigationServer2D.bake_from_source_geometry_data(nav, geo)
	region.navigation_polygon = nav
	root.add_child(region)
	print("NAV polygons=", nav.get_polygon_count())

	# a body on physics layer 2 that only meets layer 1
	var crate := RigidBody2D.new()
	crate.name = "Crate"
	crate.position = Vector2(560, 500)
	crate.collision_layer = 0
	crate.set_collision_layer_value(2, true)
	crate.collision_mask = 0
	crate.set_collision_mask_value(1, true)
	var cs := CollisionShape2D.new()
	var box := RectangleShape2D.new()
	box.size = Vector2(40, 40)
	cs.shape = box
	crate.add_child(cs)
	var look := ColorRect.new()
	look.size = Vector2(40, 40)
	look.position = Vector2(-20, -20)
	look.color = Color("a1887f")
	crate.add_child(look)
	root.add_child(crate)

	# UI with a Theme: every Button under it gets the look
	var hud := CanvasLayer.new()
	hud.name = "HUD"
	var ui := Control.new()
	ui.name = "UI"
	ui.set_anchors_preset(Control.PRESET_FULL_RECT)
	var theme := Theme.new()
	var sb := StyleBoxFlat.new()
	sb.bg_color = Color("ff7043")
	sb.set_corner_radius_all(18)
	theme.set_stylebox("normal", "Button", sb)
	theme.set_color("font_color", "Button", Color.WHITE)
	theme.set_font_size("font_size", "Button", 34)
	ui.theme = theme
	var play := Button.new()
	play.name = "Play"
	play.text = "Play"
	play.position = Vector2(260, 40)
	play.size = Vector2(200, 70)
	ui.add_child(play)
	hud.add_child(ui)
	root.add_child(hud)

	own(root, root)
	var packed := PackedScene.new()
	var err := packed.pack(root)
	if err == OK:
		err = ResourceSaver.save(packed, "res://tools_demo.tscn")
	print("SAVED tools_demo.tscn ", err)
	root.free()
	quit(0 if err == OK and not failed else 1)
```
tools_demo_run.gd (the scene's script: Tween, path walking, a check that prints what moved):
```gdscript
extends Node2D
## Runs the demo: the enemy walks its path, the button pulses with a Tween, and a self-check prints what moved.

@onready var follow: PathFollow2D = $Patrol/Follow
@onready var play: Button = $HUD/UI/Play
var frames := 0


func _ready() -> void:
	var tw := create_tween().set_loops()
	tw.tween_property(play, "scale", Vector2(1.08, 1.08), 0.4)
	tw.tween_property(play, "scale", Vector2.ONE, 0.4)
	$Sparks.emitting = true


func _process(delta: float) -> void:
	follow.progress += 220.0 * delta
	frames += 1
	if frames == 90:
		print("DEMO path=%d coin_y=%d crate_y=%d" % [int(follow.progress), int($Coin.position.y), int($Crate.position.y)])
```
Order: make_art.gd, `--import`, `--check-only --script res://tools_demo_run.gd`, `--script res://tools_demo.gd` (prints `SAVED tools_demo.tscn 0`), then run it with `--fixed-fps 60 --quit-after 120`. Tested output: `DEMO path=329 coin_y=291 crate_y=940`. The path moved, the coin bobbed, and the crate fell and landed on the tiles.

What to remember:
- **Tiles**: `TileSet.add_physics_layer()` before giving a tile a collision polygon. Polygon points are around the tile's centre (−16..16 for 32 px tiles). `set_cell(coords, source_id, atlas_coords)` paints one cell.
- **Animation**: track paths are relative to the AnimationPlayer's parent (`"Coin:position"`, `"Player/Sprite2D:modulate"`). Add the animation to a library (`add_animation_library("", lib)`) and set `autoplay` or call `$AnimationPlayer.play("bob")`. Key types must match the property (`Vector2` for position, `Color` for modulate).
- **Tweens** are for one-off moves in code: `create_tween().tween_property(node, "scale", Vector2(1.1, 1.1), 0.3)`.
- **Particles**: use `CPUParticles2D`/`CPUParticles3D`. They work with every renderer and need no material. Set `emitting = true`; `one_shot = true` for a burst.
- **Shaders**: write `.gdshader` files. A shader mistake prints `SHADER ERROR:` with the line as soon as the shader loads, also headless (tested): the tool script that builds the scene shows it. Fix it before you go on, because the scene still saves.
- **Collision layers**: `set_collision_layer_value(n, true)` and `set_collision_mask_value(n, true)`, with n from 1 to 32. A body is on its layers and collides with what is on its mask.
- **Navigation**: bake in code with `NavigationServer2D.bake_from_source_geometry_data(nav, NavigationMeshSourceGeometryData2D.new())`. `get_polygon_count()` must be above 0. Agents then use `NavigationAgent2D` with `target_position` and `get_next_path_position()`.
- **Light**: a `PointLight2D` needs a `texture`; a radial `GradientTexture2D` works. Lights show in renders, not in headless runs.
- **Theme**: set a Theme on a parent Control. Every Button, Label and so on under it uses it. `set_stylebox`, `set_color`, `set_font_size` take the item name and the class ("normal", "Button").
- **Nodes made in a tool script**: every node, at any depth, needs `owner = root` or it is not saved. `own()` in tools_demo.gd does that for the whole tree. Run it after adding all children.

## 4. Common project settings

Put them in `project.godot` under the section named before the first `/`:
- Pixel art (sharp pixels): `[rendering]` `textures/canvas_textures/default_texture_filter=0`.
- Fit every phone screen: `[display]` `window/stretch/mode="canvas_items"` and `window/stretch/aspect="expand"`.
- Each section appears once: add new keys under the existing `[display]` or `[rendering]` line, not in a second copy of it. (Tested: these keys load with no error.)
- Portrait or landscape: `[display]` `window/handheld/orientation=1` (portrait) or `0` (landscape).
- Main scene: `[application]` `run/main_scene="res://main.tscn"`.
- Always-loaded script: `[autoload]` `Game="*res://game.gd"`, then reach it with `get_node("/root/Game")` (godot-games, section 5).

## 5. Addons

- Put addons in `res://addons/<name>/` and turn them on in `project.godot`: `[editor_plugins]` `enabled=PackedStringArray("res://addons/<name>/plugin.cfg")`.
- Run `--import` after adding one. Read its README and example files before writing code for it, and check every script that uses it with `--check-only`.

## 6. Screenshots: see the game the way a phone shows it

Headless runs draw nothing. To get real pictures, render with a virtual screen (xvfb, installed by the studio setup) through `studio_shell`, not `studio_godot` (that one adds `--headless`):
```bash
cd ~/aura-studio/projects/coin-runner
rm -rf ~/aura-studio/work/shots && mkdir -p ~/aura-studio/work/shots
timeout 180 xvfb-run -a -s "-screen 0 1280x1280x24" godot --path . --rendering-driver opengl3 \
  --write-movie ~/aura-studio/work/shots/f.png --fixed-fps 30 --quit-after 60 2>&1 | grep -iE "error|Done recording"
ls ~/aura-studio/work/shots | tail -2
```
- It writes one PNG per frame: `f00000000.png` up to `f000000NN.png`, where NN is `--quit-after` minus 1. 60 frames at 30 fps is 2 seconds of game. It also writes `f.wav`.
- Pick a frame, copy it to `~/aura-studio/out/`, and send it with `studio_send_file`. To show a moment later in the game, raise `--quit-after`. To show a scene other than the main one, put `res://that_scene.tscn` last.
- The screen size is the project's viewport (720x1280 in the examples). The virtual screen must be at least that big.
- `ALSA lib ...` lines in the output are harmless: the studio has no sound card.
- If `xvfb-run` is missing, ask the user to run the studio's Auto-Setup again (Settings > 3D Studio); it installs xvfb.
- If you cannot see pictures, never guess that a scene looks right. `aura-apk` measures how much is on the screen and refuses an almost empty game; besides that, print for the main scene what the camera has in view: every visible `MeshInstance3D`/`Sprite2D` with its size, position and material (`camera.is_position_in_frustum(...)`), and check that ground, scenery, player, goal, HUD and buttons are all in it. Then send a picture to the user.
- Tested: the Coin Runner frame shows the HUD, the player on the ground and the three buttons below the ground. The tools demo frame shows the themed button, the shader strip, the coin, the particles, the enemy and the tiles.
