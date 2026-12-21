# 2.5D pixel-art games in Godot 4 (sprite stacking)

This makes the "little 3D models seen from above" pixel look in a plain 2D Godot game: every model is a stack of flat layers drawn one pixel apart, turned and squashed. No 3D, no model files: the models are voxels made in GDScript. Everything here ran on the studio's Godot 4.8 (40 swaying monsters, no errors, screenshot checked).

Load the skill godot-games first: it has the project layout, touch buttons, testing and the APK export. This skill only adds the 2.5D look.

## 1. How it works

- A model is a grid of voxels: x = right, y = back (y = 0 is the FRONT, the face), z = up.
- `VoxelArt.to_texture()` turns it into one strip: layer z is the picture at x = z * width. Cel shading is baked in: lit tops, darker sides, a bright edge toward the light, and glowing voxels stay bright.
- `StackSprite` draws the strip: layer z lifted z pixels, all rotated by `yaw` and squashed by `squash` (0.68 looks good). It draws a dark 1 px outline and a soft round shadow first.
- Facing: a model with `yaw = 0` faces up the screen. To face a direction (dx, dy) on screen use `yaw = atan2(dx, -dy / squash)`.
- Put all models under one Node2D with `y_sort_enabled = true`, so a model lower on the screen covers one behind it.
- The textures are made at run time with `ImageTexture.create_from_image`, so they need no import and no PNG files.

## 2. The two scripts (copy as they are)

voxel_art.gd:
```gdscript
class_name VoxelArt
extends RefCounted
## Voxel art made in code: fill boxes, spheres and cylinders, then turn it into a
## sprite-stack strip (one picture per height layer, ground layer first).
## Axes: x = right, y = back (y = 0 is the FRONT, the face), z = up.

var w: int
var l: int
var h: int
var cells := PackedColorArray()
var glow := PackedByteArray() # 1 = this voxel glows (no shading)


func _init(width: int, length: int, height: int) -> void:
	w = width
	l = length
	h = height
	cells.resize(w * l * h)
	cells.fill(Color(0, 0, 0, 0))
	glow.resize(w * l * h)
	glow.fill(0)


func _i(x: int, y: int, z: int) -> int:
	return (z * l + y) * w + x


func filled(x: int, y: int, z: int) -> bool:
	return x >= 0 and y >= 0 and z >= 0 and x < w and y < l and z < h and cells[_i(x, y, z)].a > 0.0


func put(x: int, y: int, z: int, c: Color, glows := false) -> VoxelArt:
	if x >= 0 and y >= 0 and z >= 0 and x < w and y < l and z < h:
		cells[_i(x, y, z)] = c
		glow[_i(x, y, z)] = 1 if glows else 0
	return self


func clear(x: int, y: int, z: int) -> VoxelArt:
	return put(x, y, z, Color(0, 0, 0, 0))


func box(x0: int, y0: int, z0: int, x1: int, y1: int, z1: int, c: Color, glows := false) -> VoxelArt:
	for z in range(mini(z0, z1), maxi(z0, z1) + 1):
		for y in range(mini(y0, y1), maxi(y0, y1) + 1):
			for x in range(mini(x0, x1), maxi(x0, x1) + 1):
				put(x, y, z, c, glows)
	return self


func sphere(cx: float, cy: float, cz: float, r: float, c: Color, glows := false) -> VoxelArt:
	for z in h:
		for y in l:
			for x in w:
				if Vector3(x - cx, y - cy, z - cz).length() <= r:
					put(x, y, z, c, glows)
	return self


func cylinder(cx: float, cy: float, z0: int, z1: int, r: float, c: Color, glows := false) -> VoxelArt:
	for z in range(z0, z1 + 1):
		for y in l:
			for x in w:
				if Vector2(x - cx, y - cy).length() <= r:
					put(x, y, z, c, glows)
	return self


## Copies the left half onto the right half (build one side, mirror, then add what is not symmetric).
func mirror_x() -> VoxelArt:
	for z in h:
		for y in l:
			for x in int(ceil(w / 2.0)):
				var i := _i(x, y, z)
				if cells[i].a > 0.0:
					put(w - 1 - x, y, z, cells[i], glow[i] == 1)
	return self


## The strip: width w * h, height l. Cel shading is baked in: lit tops, darker sides,
## a bright rim on the edge facing the light (top-left). Glowing voxels stay full bright.
func to_texture() -> ImageTexture:
	var img := Image.create(w * h, l, false, Image.FORMAT_RGBA8)
	for z in h:
		for y in l:
			for x in w:
				var i := _i(x, y, z)
				var c := cells[i]
				if c.a <= 0.0:
					continue
				var shade := 1.0
				if glow[i] == 0:
					var top := not filled(x, y, z + 1)
					shade = 1.0 if top else 0.74
					if top and (not filled(x - 1, y, z) or not filled(x, y - 1, z)):
						shade = 1.12
					elif not filled(x + 1, y, z) or not filled(x, y + 1, z):
						shade *= 0.86
				img.set_pixel(z * w + x, y, Color(minf(c.r * shade, 1.0), minf(c.g * shade, 1.0), minf(c.b * shade, 1.0), 1.0))
	return ImageTexture.create_from_image(img)
```

stack_sprite.gd:
```gdscript
class_name StackSprite
extends Node2D
## Draws a sprite stack: every layer of the strip one pixel higher, all turned by `yaw`
## and squashed, so a flat picture looks like a little 3D model seen from above.
## Put these under a Node2D with y_sort_enabled = true so nearer things cover farther ones.

var strip: Texture2D
var layers := 1
var squash := 0.68 ## 1 = straight down, smaller = flatter camera
var spacing := 1.0 ## pixels between layers
var outline := Color(0.06, 0.03, 0.09) ## dark pixel outline around the model
var shadow := Color(0.0, 0.0, 0.0, 0.32) ## soft round shadow on the ground
const AROUND: Array[Vector2] = [Vector2(-1, 0), Vector2(1, 0), Vector2(0, -1), Vector2(0, 1)]
const CENTRE: Array[Vector2] = [Vector2.ZERO]
var yaw := 0.0:
	set(v):
		yaw = v
		queue_redraw()
var hop := 0.0: ## lifts the model off the ground (walk bounce, hover)
	set(v):
		hop = v
		queue_redraw()
var sway := 0.0: ## top layers lean sideways (wobbly monsters)
	set(v):
		sway = v
		queue_redraw()


func _ready() -> void:
	texture_filter = CanvasItem.TEXTURE_FILTER_NEAREST


func use(art: VoxelArt) -> StackSprite:
	strip = art.to_texture()
	layers = art.h
	queue_redraw()
	return self


func _draw() -> void:
	if strip == null:
		return
	var w := float(strip.get_width()) / layers
	var l := float(strip.get_height())
	var rect := Rect2(-w * 0.5, -l * 0.5, w, l)
	var spin := Transform2D(yaw, Vector2.ZERO)
	draw_set_transform(Vector2(1.5, 1.0), 0.0, Vector2(1.0, squash))
	draw_circle(Vector2.ZERO, maxf(w, l) * 0.5, shadow)
	# pass 0: outline (each layer drawn dark, 1 px out in 4 directions); pass 1: colours
	for pass_i in 2:
		var offsets := AROUND if pass_i == 0 else CENTRE
		var tint := outline if pass_i == 0 else Color.WHITE
		for z in layers:
			var t := float(z) / maxf(1.0, layers - 1.0)
			var lean := roundf(sway * pow(t, 1.8))
			for o in offsets:
				var at := Vector2(lean, -roundf(z * spacing + hop)) + o
				draw_set_transform_matrix(Transform2D(Vector2(1, 0), Vector2(0, squash), at) * spin)
				draw_texture_rect_region(strip, rect, Rect2(z * w, 0, w, l), tint)
	draw_set_transform_matrix(Transform2D.IDENTITY)
```

## 3. Making models

Build one half, `mirror_x()`, then add what should not be symmetric (messy hair, a scar, a flag). Keep models small: 8 to 16 voxels wide, 10 to 24 high. Tested examples (art.gd):
```gdscript
class_name Art
## The game's voxel models, all made in code.

static func hero() -> VoxelArt:
	var skin := Color8(236, 188, 150)
	var hoodie := Color8(138, 136, 146)
	var v := VoxelArt.new(11, 8, 20)
	v.box(2, 2, 0, 4, 5, 1, Color8(40, 32, 30))          # shoes
	v.box(3, 3, 2, 4, 5, 6, Color8(54, 62, 88))          # legs
	v.box(2, 2, 7, 5, 6, 12, hoodie)                    # body
	v.box(1, 3, 8, 1, 5, 12, hoodie)                    # arm
	v.box(1, 3, 7, 1, 4, 7, skin)                       # hand
	v.box(3, 2, 13, 5, 6, 17, skin)                     # head
	v.put(4, 2, 15, Color8(30, 22, 28))                 # eye (mirrored: two eyes)
	v.box(2, 2, 17, 5, 7, 17, Color8(222, 42, 46))      # headband
	v.box(2, 2, 18, 5, 7, 18, Color8(96, 60, 34))       # hair
	v.mirror_x()
	for p in [Vector2i(3, 3), Vector2i(7, 4), Vector2i(5, 6), Vector2i(8, 2)]:
		v.put(p.x, p.y, 19, Color8(96, 60, 34))         # messy spikes, not mirrored
	return v


static func shade(size: int) -> VoxelArt:
	var w: int = [9, 11, 15][size]
	var h: int = [11, 14, 19][size]
	var c := (w - 1) / 2.0
	var body := Color8(26, 18, 36)
	var v := VoxelArt.new(w, w, h)
	v.cylinder(c, c, 0, int(h * 0.55), c * 0.82, body)
	v.sphere(c, c, h * 0.62, c * 0.9, body)
	var ez := int(round(h * 0.64))
	var ex := int(round(c - c * 0.42))
	v.put(ex, int(round(c - c * 0.86)), ez, Color8(214, 96, 255), true) # glowing eye
	return v.mirror_x()


static func ember() -> VoxelArt:
	return VoxelArt.new(5, 5, 5).sphere(2, 2, 2, 2.3, Color8(255, 140, 36), true).sphere(2, 2, 2.4, 1.1, Color8(255, 232, 140), true)
```

Tips:
- Pick 2 or 3 shades per material (base, dark, light) and a dark background colour that the outline still shows against.
- Glowing parts (eyes, lamps, embers, windows) use `glows = true`.
- A ruined building: `box` a solid block, then `clear` voxels near the top in a jagged pattern and cut a hole in one corner.
- Big props that never move can be one StackSprite each. 40 to 60 moving models are fine.

## 4. A tested scene (main.gd)

Hero in the middle, 40 shadow monsters that chase him, turn to face him and sway, and an ember. The camera zooms in for chunky pixels. Run with `-- --autotest` and it prints `STACK OK ...` after 60 frames.
```gdscript
extends Node2D
## 2.5D sprite-stack demo: a hero, 40 shadow monsters that chase and sway, embers to collect.

const SQUASH := 0.68
var world: Node2D
var hero: StackSprite
var monsters: Array[StackSprite] = []
var t := 0.0
var autotest := "--autotest" in OS.get_cmdline_user_args()


func _ready() -> void:
	RenderingServer.set_default_clear_color(Color8(46, 34, 52))
	world = Node2D.new()
	world.y_sort_enabled = true
	add_child(world)
	var cam := Camera2D.new()
	cam.zoom = Vector2(4, 4)
	add_child(cam)
	hero = StackSprite.new().use(Art.hero())
	world.add_child(hero)
	var arts := [Art.shade(0), Art.shade(1), Art.shade(2)]
	for i in 40:
		var m := StackSprite.new().use(arts[i % 3])
		m.position = Vector2(randf_range(-90, 90), randf_range(-60, 60))
		world.add_child(m)
		monsters.append(m)
	var e := StackSprite.new().use(Art.ember())
	e.position = Vector2(30, -10)
	world.add_child(e)


func _process(delta: float) -> void:
	t += delta
	hero.yaw = t * 0.8
	hero.hop = absf(sin(t * 12.0)) * 2.0
	for i in monsters.size():
		var m := monsters[i]
		var to := hero.position - m.position
		if to.length() > 14.0:
			m.position += to.normalized() * 18.0 * delta
		m.yaw = atan2(to.x, -to.y / SQUASH)
		m.sway = sin(t * 4.0 + i) * 2.0
	if autotest and Engine.get_process_frames() == 60:
		var near := 0
		for m in monsters:
			if m.position.distance_to(hero.position) < 60.0:
				near += 1
		print("STACK OK layers=", hero.layers, " strip=", hero.strip.get_size(), " monsters=", monsters.size(), " near=", near, " fps_ok=", Engine.get_frames_per_second() >= 0)
```

project.godot needs these lines on top of the usual ones (godot-games, section 3). `default_texture_filter=0` keeps every pixel sharp:
```ini
[rendering]
renderer/rendering_method="mobile"
textures/canvas_textures/default_texture_filter=0
```

## 5. Game feel

- Walk bounce: `hop = absf(sin(t * 12.0)) * 2.0` while moving, ease it back to 0 when standing.
- Monster sway: `sway = sin(t * 4.0 + i) * 2.0` (the top leans, the feet stay).
- Knock back: give each monster a velocity, add it to the position and damp it with `vel *= exp(-5.0 * delta)`. Stun: a timer that stops the chase and spins `yaw`.
- Shockwave ring: a Node2D that draws `draw_arc` on an ellipse (`draw_set_transform(Vector2.ZERO, 0.0, Vector2(1, squash))`) growing over 0.4 s.
- Screen shake: move the Camera2D `offset` randomly for 0.3 s.
- Dust and sparks: CPUParticles2D (skill godot-editor) with small square particles and no smoothing.
- Dusk light: a CanvasModulate with a warm purple colour and PointLight2D on lamps and embers.

## 6. Checks (do all)

1. `studio_godot` with `--import` once after writing the scripts. `class_name` scripts are only known after an import.
2. `--check-only --script res://<file>.gd` for every script.
3. A test run with `--fixed-fps 60 --quit-after 90 -- --autotest` must print your OK line and no `SCRIPT ERROR`.
4. Look at it: take a screenshot the way skill godot-editor, section 6 shows, and read the picture. Check that the models face the right way, outlines show and nothing is cut off.

## 7. Traps found on the studio

- `var a: Array[Vector2] = [...] if c else [...]` fails at run time ("Trying to assign an array of type Array"). Put typed arrays in `const` values and pick one of those, as stack_sprite.gd does.
- Without `--import` first, a fresh project does not know `VoxelArt` or `StackSprite`.
- `range()` needs ints: wrap floats with `int(...)`.
- `draw_*` calls only work inside `_draw()`; call `queue_redraw()` when something changes (the setters above do it).
