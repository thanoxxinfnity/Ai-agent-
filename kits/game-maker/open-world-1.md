---
name: game-maker-open-world-1
description: Part 1 of 3 of a tested open world survival starter for Godot 4.7 ("Last Camp") - project files, world generator, terrain without physics bodies, water, sky, sounds, tests and export. Part of the game-maker skill.
---

# Open world survival, part 1: land, sky, tools

Part of the skill `game-maker`. This is a separate project, `openworld/`. It does not use the kit. All three parts are needed to run it. It follows the way the real game was built that this skill comes from, in small: a map of 4 x 4 km with an island, villages, roads, woods, day and night, two kinds of walking dead and one large one, searching houses, crafting, six missions that end, saving.

## Why it is built this way

- **The land is numbers in a file** (`height.bin`). The picture card reads them to lift a grid that moves with the camera, coarser with distance. The game reads the same bytes in `Terrain.h(x, z)`. So the land needs no physics body, costs the same everywhere, and picture and rules always agree.
- **A second file says what grows where** (`mask.bin`: woods, dry, road, village). Grass, trees and colours all ask it.
- **Everything is placed by a script** (`make_world.gd`) from a seed. Change the seed or the rules and run it again: new world in a few seconds.
- **Roads look for their way** round hills with a path search that counts slope as cost.

## First run

```bash
cd openworld
$GODOT --headless --path . --import                       # first, so that the names of the scripts are known
$GODOT --headless --path . -s tools/make_world.gd      # assets/height.bin, mask.bin, noise.bin, world.json
$GODOT --headless --path . -s tools/make_sounds.gd
$GODOT --headless --path . -s tools/make_icon.gd
$GODOT --headless --path . --import
HEAD=1 tools/run.sh basic 60            # walls, doors, shots, saving, missions
HEAD=1 SEED=1 tools/run.sh bot 180      # plays all six missions without cheats
tools/run.sh pics 90                    # /tmp/p_*.png: look at all of them
$GODOT --path .                         # play: WASD, mouse, E, R, T, Tab
```

Results when this was written: 0 of 36 walls let the player through, 0 of 36 doors blocked, the robot finished 6 of 6 missions in 18 to 20 game minutes with three seeds, the signed APK had 28 MB. Not run on a phone.

## Files of this part

#### file: openworld/project.godot
```ini
config_version=5

[application]
config/name="Last Camp"
run/main_scene="res://main.tscn"
config/features=PackedStringArray("4.7", "GL Compatibility")

[autoload]
G="*res://scripts/g.gd"
Sfx="*res://scripts/sfx.gd"

[display]
window/size/viewport_width=1280
window/size/viewport_height=720
window/stretch/mode="canvas_items"
window/stretch/aspect="expand"
window/handheld/orientation=4

[input_devices]
pointing/emulate_touch_from_mouse=true

[physics]
3d/physics_engine="Jolt Physics"
common/max_physics_steps_per_frame=4

[rendering]
renderer/rendering_method="gl_compatibility"
renderer/rendering_method.mobile="gl_compatibility"
textures/vram_compression/import_etc2_astc=true

[shader_globals]
cam_g={"type": "vec3", "value": Vector3(0, 0, 0)}
sun_d={"type": "vec3", "value": Vector3(0, 1, 0)}
sky_c={"type": "vec3", "value": Vector3(0.5, 0.6, 0.7)}
wind_t={"type": "float", "value": 0.0}
night_g={"type": "float", "value": 0.0}
```

#### file: openworld/main.tscn
```ini
[gd_scene load_steps=2 format=3]
[ext_resource type="Script" path="res://scripts/main.gd" id="1"]
[node name="Main" type="Node3D"]
script = ExtResource("1")
```

#### file: openworld/export_presets.cfg
```ini
[preset.0]
name="Android"
platform="Android"
runnable=true
export_filter="all_resources"
include_filter="*.json,*.bin"
exclude_filter="tools/*,build/*"
export_path="build/game.apk"

[preset.0.options]
gradle_build/use_gradle_build=false
architectures/armeabi-v7a=false
architectures/arm64-v8a=true
architectures/x86=false
architectures/x86_64=false
version/code=1
version/name="0.1"
package/unique_name="com.example.lastcamp"
package/name="Last Camp"
package/signed=true
package/app_category=2
launcher_icons/main_192x192="res://assets/icon.png"
launcher_icons/adaptive_foreground_432x432="res://assets/icon_fg.png"
launcher_icons/adaptive_background_432x432="res://assets/icon_bg.png"
screen/immersive_mode=true
permissions/vibrate=true
```

#### file: openworld/tools/make_world.gd
```gdscript
extends SceneTree
## builds the land once, on the computer: godot --headless --path . -s tools/make_world.gd
## writes height.bin (u16), mask.bin (rgba8), noise.bin (rgba8) and world.json into assets/
const N := 1024
const PX := 4.0
const W := N * PX
const SEED := 7
var h := PackedFloat32Array()
var rng := RandomNumberGenerator.new()
var towns := []      # {n, x, z, r}
var roads := []      # PackedVector2Array, a point every 6 m
var objs := []       # [kind, x, z, degrees]
var used := []       # Vector3(x, z, radius) of everything placed

func _init() -> void:
	DirAccess.make_dir_recursive_absolute("res://assets"); rng.seed = SEED; h.resize(N * N); var t0 := Time.get_ticks_msec()
	land(); choose_towns(); flatten(); make_roads(); place(); save(); print("world done in %d ms, towns %s, roads %d, objects %d" % [Time.get_ticks_msec() - t0, towns.map(func(t): return t.n), roads.size(), objs.size()]); quit()

func noise(freq: float, oct: int, sd: int) -> FastNoiseLite:
	var n := FastNoiseLite.new(); n.seed = SEED + sd; n.frequency = freq; n.fractal_octaves = oct; n.noise_type = FastNoiseLite.TYPE_SIMPLEX_SMOOTH; return n
func at(x: float, z: float) -> float:
	return h[clampi(int((z + W * 0.5) / PX), 0, N - 1) * N + clampi(int((x + W * 0.5) / PX), 0, N - 1)]
func ss(a: float, b: float, v: float) -> float: var t := clampf((v - a) / (b - a), 0.0, 1.0); return t * t * (3.0 - 2.0 * t)

func land() -> void:
	var edge := noise(0.0011, 4, 1); var hill := noise(0.0016, 5, 2); var ridge := noise(0.0009, 5, 3); var small := noise(0.012, 3, 4)
	for iz in N:
		for ix in N:
			var x := (ix + 0.5) * PX - W * 0.5; var z := (iz + 0.5) * PX - W * 0.5
			var r := Vector2(x, z).length() / (W * 0.5) + edge.get_noise_2d(x, z) * 0.28
			var isl := 1.0 - ss(0.66, 0.88, r)                                    # 1 on the island, 0 out at sea
			var rd := clampf((1.0 - absf(ridge.get_noise_2d(x, z)) * 2.2 - 0.45) / 0.55, 0.0, 1.0)
			var v := 9.0 + hill.get_noise_2d(x, z) * 26.0 + pow(rd, 1.6) * 95.0 * ss(0.0, 0.5, 0.75 - r) + small.get_noise_2d(x, z) * 1.6
			h[iz * N + ix] = lerpf(-14.0, maxf(v, 1.6), isl)

func choose_towns() -> void:
	var names := ["Lake Village", "Pine Village", "Old Mill"]; var tries := 0
	while towns.size() < names.size() and tries < 9000:
		tries += 1; var x := rng.randf_range(-1300, 1300); var z := rng.randf_range(-1300, 1300); var y := at(x, z)
		if y < 5.0 or y > 40.0: continue
		var ok := true
		for t in towns: if Vector2(t.x - x, t.z - z).length() < 620.0: ok = false
		for k in 12: if absf(at(x + cos(k * 0.52) * 90.0, z + sin(k * 0.52) * 90.0) - y) > 9.0: ok = false
		if ok: towns.append({n = names[towns.size()], x = x, z = z, r = 85.0, y = y})
	towns.sort_custom(func(a, b): return a.z > b.z)
	for i in towns.size(): towns[i].n = names[i]

func flatten() -> void:                          # level ground under a village, soft edge
	for t in towns:
		var c := int((t.r + 80.0) / PX); var cx := int((t.x + W * 0.5) / PX); var cz := int((t.z + W * 0.5) / PX)
		for iz in range(cz - c, cz + c): for ix in range(cx - c, cx + c):
			var d := Vector2(ix - cx, iz - cz).length() * PX; var k := 1.0 - ss(t.r, t.r + 75.0, d); h[iz * N + ix] = lerpf(h[iz * N + ix], t.y, k * 0.92)

func make_roads() -> void:                       # cheapest way over the land, then smoothed, then the ground is pressed to it
	var g := AStarGrid2D.new(); var C := 32.0; var G := int(W / C); g.region = Rect2i(0, 0, G, G); g.default_compute_heuristic = AStarGrid2D.HEURISTIC_OCTILE; g.diagonal_mode = AStarGrid2D.DIAGONAL_MODE_ALWAYS; g.update()
	for z in G: for x in G:
		var px := (x + 0.5) * C - W * 0.5; var pz := (z + 0.5) * C - W * 0.5; var y := at(px, pz)
		var sl := maxf(absf(at(px + C, pz) - at(px - C, pz)), absf(at(px, pz + C) - at(px, pz - C))) / (2.0 * C)
		g.set_point_weight_scale(Vector2i(x, z), 1.0 + pow(sl * 9.0, 1.7)); g.set_point_solid(Vector2i(x, z), y < 2.2)
	for i in towns.size() - 1:
		var a: Dictionary = towns[i]; var b: Dictionary = towns[i + 1]; var f := func(t): return Vector2i(int((t.x + W * 0.5) / C), int((t.z + W * 0.5) / C))
		var p := PackedVector2Array(); for c in g.get_id_path(f.call(a), f.call(b)): p.append(Vector2((c.x + 0.5) * C - W * 0.5, (c.y + 0.5) * C - W * 0.5))
		if p.size() < 2: push_error("no way between %s and %s" % [a.n, b.n]); continue
		p[0] = Vector2(a.x, a.z); p[-1] = Vector2(b.x, b.z)
		for k in 3:
			var q := PackedVector2Array([p[0]]); for j in p.size() - 1: q.append(p[j].lerp(p[j + 1], 0.25)); q.append(p[j].lerp(p[j + 1], 0.75))
			q.append(p[-1]); p = q
		var o := PackedVector2Array([p[0]]); var left := 6.0
		for j in p.size() - 1:
			var s := p[j].distance_to(p[j + 1]); var d := left
			while d < s: o.append(p[j].lerp(p[j + 1], d / s)); d += 6.0
			left = d - s
		roads.append(o)
	# a street through every village, so that houses have something to face
	for t in towns: roads.append(PackedVector2Array(range(-12, 13).map(func(k): return Vector2(t.x + k * 6.0, t.z + sin(k * 0.22) * 9.0))))
	for r in roads:
		var ys := PackedFloat32Array(); for p in r: ys.append(maxf(at(p.x, p.y), 2.6))
		for k in 5: for j in range(1, ys.size() - 1): ys[j] = (ys[j - 1] + ys[j] * 2.0 + ys[j + 1]) * 0.25
		var best := {}
		for j in r.size():
			var cx := int((r[j].x + W * 0.5) / PX); var cz := int((r[j].y + W * 0.5) / PX)
			for iz in range(cz - 6, cz + 7): for ix in range(cx - 6, cx + 7):
				var d: float = Vector2((ix + 0.5) * PX - W * 0.5, (iz + 0.5) * PX - W * 0.5).distance_to(r[j]); var k := iz * N + ix
				if d < 24.0 and (not best.has(k) or best[k].x > d): best[k] = Vector2(d, ys[j])
		for k in best: h[k] = lerpf(best[k].y, h[k], ss(5.5, 23.0, best[k].x))

func road_dist(x: float, z: float) -> Array:     # [distance, nearest point]
	var bd := 1e9; var bp := Vector2.ZERO; var p := Vector2(x, z)
	for r in roads: for q: Vector2 in r: var d: float = p.distance_squared_to(q); if d < bd: bd = d; bp = q
	return [sqrt(bd), bp]
func empty(x: float, z: float, r: float) -> bool:
	for u in used: if Vector2(u.x - x, u.y - z).length() < u.z + r: return false
	return true
func put(kind: String, x: float, z: float, deg: float, r: float) -> void: objs.append([kind, snappedf(x, 0.01), snappedf(z, 0.01), snappedf(fposmod(deg, 360.0), 0.1)]); used.append(Vector3(x, z, r))

func place() -> void:
	var c: Dictionary = towns[0]                 # the camp stands at the edge of the first village
	for k in 400:
		var a := rng.randf() * TAU; var x: float = c.x + cos(a) * 62.0; var z: float = c.z + sin(a) * 62.0
		if road_dist(x, z)[0] > 17.0: put("camp", x, z, rad_to_deg(atan2(c.x - x, c.z - z)), 9.0); break
	for t: Dictionary in towns:
		var n := 0; var tries := 0
		while n < 12 and tries < 3000:
			tries += 1; var a := rng.randf() * TAU; var d: float = sqrt(rng.randf()) * t.r; var x: float = t.x + cos(a) * d; var z: float = t.z + sin(a) * d; var rd := road_dist(x, z)
			if rd[0] < 10.0 or rd[0] > 26.0 or not empty(x, z, 7.5): continue
			var f: Vector2 = rd[1] - Vector2(x, z); put(["house", "hut", "house", "shed"][n % 4], x, z, rad_to_deg(atan2(f.x, f.y)) + rng.randf_range(-6, 6), 7.0); n += 1   # the front, +z, looks at the street
		for q in [["crate", 9, 1.0], ["barrel", 7, 0.7], ["fence", 10, 1.6], ["car", 3, 3.0], ["lamp", 5, 0.4]]:
			for i in q[1]:
				for k in 40:
					var a := rng.randf() * TAU; var d: float = sqrt(rng.randf()) * t.r; var x: float = t.x + cos(a) * d; var z: float = t.z + sin(a) * d; var rd: float = road_dist(x, z)[0]
					if rd > (4.6 if q[0] in ["car", "lamp"] else 6.0) and rd < 24.0 and empty(x, z, q[2]): put(q[0], x, z, rng.randf() * 360.0, q[2]); break
	for r in roads.slice(0, towns.size() - 1):       # wrecks along the country road
		for j in range(20, r.size() - 20, 23): var s: Vector2 = (r[j + 1] - r[j]).normalized(); var p: Vector2 = r[j] + Vector2(-s.y, s.x) * 5.6 * (1.0 if rng.randf() < 0.5 else -1.0); if empty(p.x, p.y, 3.0): put("car", p.x, p.y, rad_to_deg(atan2(s.x, s.y)) + rng.randf_range(-25, 25), 3.0)

func save() -> void:
	var hb := PackedByteArray(); hb.resize(N * N * 2); for i in N * N: hb.encode_u16(i * 2, clampi(roundi((h[i] + 100.0) / 0.0125), 0, 65535))
	FileAccess.open("res://assets/height.bin", FileAccess.WRITE).store_buffer(hb)
	var mb := PackedByteArray(); mb.resize(N * N * 4); var fo := noise(0.0032, 4, 9); var dr := noise(0.0021, 3, 10)
	for iz in N: for ix in N:
		var x := (ix + 0.5) * PX - W * 0.5; var z := (iz + 0.5) * PX - W * 0.5; var o := (iz * N + ix) * 4; var v := 0.0
		for t in towns: v = maxf(v, 1.0 - ss(t.r * 0.75, t.r * 1.25, Vector2(t.x - x, t.z - z).length()))
		mb[o] = int(255.0 * clampf(fo.get_noise_2d(x, z) * 2.2 + 0.45, 0.0, 1.0) * (1.0 - v)); mb[o + 1] = int(255.0 * clampf(dr.get_noise_2d(x, z) * 2.0 + 0.1, 0.0, 1.0)); mb[o + 2] = 0; mb[o + 3] = int(255.0 * v)
	for r in roads: for p: Vector2 in r: for iz in range(-2, 3): for ix in range(-2, 3):
		var cx := int((p.x + W * 0.5) / PX) + ix; var cz := int((p.y + W * 0.5) / PX) + iz; var d := Vector2((cx + 0.5) * PX - W * 0.5, (cz + 0.5) * PX - W * 0.5).distance_to(p); var o := (cz * N + cx) * 4 + 2
		mb[o] = maxi(mb[o], int(255.0 * clampf(1.0 - (d - 1.5) / 4.5, 0.0, 1.0)))
	FileAccess.open("res://assets/mask.bin", FileAccess.WRITE).store_buffer(mb)
	var nb := PackedByteArray(); nb.resize(256 * 256 * 4)
	for c in 4:
		var im := noise([0.012, 0.04, 0.02, 0.055][c], 4, 20 + c).get_seamless_image(256, 256); im.convert(Image.FORMAT_L8); var d := im.get_data(); for i in 65536: nb[i * 4 + c] = d[i]
	FileAccess.open("res://assets/noise.bin", FileAccess.WRITE).store_buffer(nb)
	FileAccess.open("res://assets/world.json", FileAccess.WRITE).store_string(JSON.stringify({towns = towns, roads = roads.map(func(r): return Array(r).map(func(p): return [snappedf(p.x, 0.1), snappedf(p.y, 0.1)])), objects = objs}))
```

#### file: openworld/scripts/terrain.gd
```gdscript
class_name Terrain extends Node3D
## one mesh for the whole land. Its rings follow the camera, the graphics chip lifts every corner to the height it reads from a picture
const N := 1024
const PX := 4.0
const W := N * PX
static var hb: PackedByteArray
static var mb: PackedByteArray
static var htex: ImageTexture
static var mtex: ImageTexture
static var ntex: ImageTexture

static func boot() -> void:
	if htex: return
	hb = FileAccess.get_file_as_bytes("res://assets/height.bin"); mb = FileAccess.get_file_as_bytes("res://assets/mask.bin")
	htex = ImageTexture.create_from_image(Image.create_from_data(N, N, false, Image.FORMAT_RG8, hb))
	mtex = ImageTexture.create_from_image(Image.create_from_data(N, N, false, Image.FORMAT_RGBA8, mb))
	var im := Image.create_from_data(256, 256, false, Image.FORMAT_RGBA8, FileAccess.get_file_as_bytes("res://assets/noise.bin")); im.generate_mipmaps(); ntex = ImageTexture.create_from_image(im)

## the same bytes and the same sums as in the shader, so feet and ground always agree. Used in place of a physics body for the land
static func h(x: float, z: float) -> float:
	var fx := clampf((x + W * 0.5) / PX - 0.5, 0.0, N - 1.001); var fz := clampf((z + W * 0.5) / PX - 0.5, 0.0, N - 1.001)
	var ix := int(fx); var iz := int(fz); fx -= ix; fz -= iz; var o := (iz * N + ix) * 2
	return lerpf(lerpf(hb.decode_u16(o), hb.decode_u16(o + 2), fx), lerpf(hb.decode_u16(o + N * 2), hb.decode_u16(o + N * 2 + 2), fx), fz) * 0.0125 - 100.0
static func normal(x: float, z: float) -> Vector3: return Vector3(h(x - 2, z) - h(x + 2, z), 4.0, h(x, z - 2) - h(x, z + 2)).normalized()
static func mask(x: float, z: float) -> Color:   # r forest, g dry, b road, a village
	var o := (clampi(int((z + W * 0.5) / PX), 0, N - 1) * N + clampi(int((x + W * 0.5) / PX), 0, N - 1)) * 4; return Color8(mb[o], mb[o + 1], mb[o + 2], mb[o + 3])

func _ready() -> void:
	boot(); var big := AABB(Vector3(-6000, -200, -6000), Vector3(12000, 900, 12000))
	var m := ShaderMaterial.new(); m.shader = load("res://shaders/terrain.gdshader"); m.set_shader_parameter("htex", htex); m.set_shader_parameter("mtex", mtex); m.set_shader_parameter("nz", ntex); _add(_rings(48, 8), m, big)
	var w := ShaderMaterial.new(); w.shader = load("res://shaders/water.gdshader"); w.set_shader_parameter("htex", htex); _add(_disc(), w, big)
func _add(me: Mesh, mt: Material, box: AABB) -> void:
	var i := MeshInstance3D.new(); i.mesh = me; i.material_override = mt; i.custom_aabb = box; i.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(i)
func _mesh(v: PackedVector3Array, ix: PackedInt32Array) -> ArrayMesh:
	var a := []; a.resize(Mesh.ARRAY_MAX); a[Mesh.ARRAY_VERTEX] = v; a[Mesh.ARRAY_INDEX] = ix; var m := ArrayMesh.new(); m.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, a); return m
func _rings(n: int, rings: int) -> ArrayMesh:     # y holds the grid step, not a height
	var v := PackedVector3Array(); var ix := PackedInt32Array()
	for r in rings:
		var s := pow(2, r); var base := v.size()
		for z in n + 1: for x in n + 1: v.append(Vector3(x - n / 2, s, z - n / 2))
		for z in n: for x in n:
			if r > 0 and x >= n / 4 + 2 and x <= n * 3 / 4 - 3 and z >= n / 4 + 2 and z <= n * 3 / 4 - 3: continue
			var a := base + z * (n + 1) + x
			if (x + z) & 1: ix.append_array([a, a + 1, a + n + 1, a + 1, a + n + 2, a + n + 1])
			else: ix.append_array([a, a + 1, a + n + 2, a, a + n + 2, a + n + 1])
	return _mesh(v, ix)
func _disc() -> ArrayMesh:
	var v := PackedVector3Array(); var ix := PackedInt32Array(); var rad := [0.0, 8.0, 18.0, 34.0, 60.0, 110.0, 200.0, 400.0, 900.0, 3000.0]
	for r in rad: for a in 24: v.append(Vector3(cos(TAU * a / 24) * r, 0, sin(TAU * a / 24) * r))
	for r in rad.size() - 1: for a in 24: var p := r * 24 + a; var q := r * 24 + (a + 1) % 24; ix.append_array([p, p + 24, q, q, p + 24, q + 24])
	return _mesh(v, ix)
```

#### file: openworld/shaders/inc.gdshaderinc
```glsl
// height of the land, from the same bytes that the game code reads. Size must match terrain.gd
const float WS = 4096.0; const int HN = 1024; const float PX = 4.0;
uniform highp sampler2D htex : filter_nearest, repeat_disable;
global uniform highp vec3 cam_g;
float hraw(ivec2 p) { p = clamp(p, ivec2(0), ivec2(HN - 1)); vec2 v = texelFetch(htex, p, 0).rg; return (v.r * 255.0 + v.g * 65280.0) * 0.0125 - 100.0; }
float height(highp vec2 w) {
	highp vec2 f = (w + WS * 0.5) / PX - 0.5; ivec2 i = ivec2(floor(f)); f -= vec2(i);
	return mix(mix(hraw(i), hraw(i + ivec2(1, 0)), f.x), mix(hraw(i + ivec2(0, 1)), hraw(i + ivec2(1, 1)), f.x), f.y);
}
```

#### file: openworld/shaders/terrain.gdshader
```glsl
shader_type spatial;
render_mode diffuse_lambert, specular_disabled, shadows_disabled;
#include "inc.gdshaderinc"
uniform sampler2D mtex : filter_linear, repeat_disable;          // r forest, g sand/dry, b road, a village
uniform sampler2D nz : filter_linear_mipmap, repeat_enable;      // four tiling noises in one picture
varying highp vec3 wp; varying vec3 wn;
void vertex() {
	// VERTEX.y is the grid step of this ring. The rings snap to their own grid around the camera and melt into the next one
	float s = VERTEX.y; vec2 c = floor(cam_g.xz / (2.0 * s) + 0.5) * 2.0 * s; vec2 w = c + VERTEX.xz * s;
	vec2 dl = abs(w - cam_g.xz) / (24.0 * s); float d = max(dl.x, dl.y);
	w -= fract(VERTEX.xz * 0.5) * 2.0 * s * clamp((d - 0.72) / 0.2, 0.0, 1.0);
	float y = height(w); if (s > 1.5 && d < 0.36) y -= 1.0 + s * 0.8;      // hide the part under the finer ring
	float e = max(s, 2.0);
	wn = normalize(vec3(height(w - vec2(e, 0)) - height(w + vec2(e, 0)), 2.0 * e, height(w - vec2(0, e)) - height(w + vec2(0, e))));
	VERTEX = vec3(w.x, y, w.y); NORMAL = wn; wp = VERTEX;
}
void fragment() {
	highp vec2 u = wp.xz; vec4 m = texture(mtex, u / WS + 0.5); float dist = length(wp - cam_g);
	vec4 a = texture(nz, u * 0.13), b = texture(nz, u * 0.021), c = texture(nz, u * 0.0037);
	float mac = b.r * 0.55 + c.g * 0.45; float fine = mix(a.g, 0.5, smoothstep(20.0, 90.0, dist));
	vec3 grass = mix(vec3(0.15, 0.21, 0.07), vec3(0.30, 0.31, 0.12), smoothstep(0.38, 0.72, mac));
	vec3 wood = mix(vec3(0.12, 0.12, 0.06), vec3(0.22, 0.17, 0.10), fine);
	vec3 dirt = mix(vec3(0.25, 0.20, 0.13), vec3(0.37, 0.31, 0.21), b.b);
	vec3 col = mix(grass, wood, smoothstep(0.35, 0.60, m.r + (b.g - 0.5) * 0.4));
	col = mix(col, dirt, smoothstep(0.55, 0.95, m.g * 0.75 + m.a * 0.42 + (b.b - 0.5) * 0.9));
	col = mix(col, vec3(0.62, 0.54, 0.38), smoothstep(3.4, 1.4, wp.y + (b.r - 0.5) * 2.0));                 // beach
	col = mix(col, vec3(0.30, 0.29, 0.27) * (0.7 + 0.6 * b.a), smoothstep(0.84, 0.70, wn.y + (a.r - 0.5) * 0.12));  // rock on slopes
	float road = smoothstep(0.42, 0.62, m.b + (a.a - 0.5) * 0.25); col = mix(col, vec3(0.25, 0.215, 0.175) * (0.75 + 0.5 * a.g), road);
	col *= 0.72 + 0.56 * fine; col *= mix(1.0, 0.7, smoothstep(0.5, 0.0, wp.y));
	ALBEDO = col; NORMAL = normalize((VIEW_MATRIX * vec4(wn, 0.0)).xyz); ROUGHNESS = 1.0;
}
```

#### file: openworld/shaders/water.gdshader
```glsl
shader_type spatial;
render_mode unshaded, depth_draw_never;
#include "inc.gdshaderinc"
global uniform vec3 sky_c; global uniform vec3 sun_d; global uniform float wind_t; global uniform float night_g;
varying highp vec3 wp;
void vertex() { VERTEX.xz += cam_g.xz; wp = VERTEX; }
void fragment() {
	vec3 v = normalize(cam_g - wp); float dist = length(cam_g - wp); highp vec2 p = wp.xz; float t = wind_t;
	vec2 g = vec2(cos(p.x * 0.21 + t * 1.1 + sin(p.y * 0.13)) * 0.5 + cos(p.x * 0.9 - p.y * 0.6 + t * 2.0) * 0.3, cos(p.y * 0.24 + t * 0.9) * 0.5 + cos(p.y * 1.1 + p.x * 0.5 - t * 1.7) * 0.3) * 0.10 / (1.0 + dist * 0.012);
	vec3 n = normalize(vec3(-g.x, 1.0, -g.y)); float d = clamp(-height(p), 0.0, 30.0);
	float fr = 0.04 + 0.96 * pow(1.0 - max(dot(n, v), 0.0), 5.0);
	vec3 deep = mix(vec3(0.05, 0.20, 0.20), vec3(0.012, 0.055, 0.085), clamp(d / 9.0, 0.0, 1.0)) * (sky_c * 1.4 + 0.02);
	float sp = pow(max(dot(reflect(-v, n), sun_d), 0.0), 240.0) * 2.0 * (1.0 - night_g * 0.7);
	float foam = smoothstep(0.55, 0.05, d + 0.25 * sin(p.x * 0.7 + p.y * 0.5 + t * 1.2));
	ALBEDO = mix(mix(deep, sky_c, fr * 0.9 + 0.1) + sp, sky_c * 0.9 + 0.08, foam * 0.6); ALPHA = clamp(d * 0.42 + fr * 0.6 + foam * 0.5, 0.0, 0.97);
}
```

#### file: openworld/shaders/sky.gdshader
```glsl
shader_type spatial;
render_mode unshaded, cull_disabled, fog_disabled, shadows_disabled, depth_draw_never;
uniform vec3 top = vec3(0.2, 0.4, 0.8); uniform vec3 hor = vec3(0.7, 0.8, 0.9); uniform vec3 glow = vec3(1.0, 0.6, 0.3); uniform float stars = 0.0;
uniform sampler2D nz : filter_linear_mipmap, repeat_enable;
global uniform vec3 sun_d; global uniform float wind_t; global uniform highp vec3 cam_g;
varying vec3 d;
void vertex() { d = VERTEX; VERTEX = VERTEX * 3000.0 + cam_g; }
void fragment() {
	vec3 v = normalize(d); float y = max(v.y, 0.0); float s = max(dot(v, sun_d), 0.0);
	vec3 c = mix(hor, top, 1.0 - pow(1.0 - min(y * 1.15, 1.0), 3.2)); c += glow * (pow(s, 5.0) * 0.24 + pow(s, 48.0) * 0.5) + smoothstep(0.9992, 0.9996, s) * 2.0;
	if (stars > 0.01) { vec2 q = v.xz / (abs(v.y) + 0.35) * 70.0; float r = fract(sin(dot(floor(q), vec2(127.1, 311.7))) * 43758.5); c += step(0.988, r) * smoothstep(0.24, 0.04, length(fract(q) - 0.5)) * stars * y * 2.0; }
	if (v.y > 0.004) { vec2 p = v.xz / (v.y + 0.10) * 0.06 + wind_t * 0.0004; float n = texture(nz, p).r * 0.7 + texture(nz, p * 4.3).b * 0.3; c = mix(c, mix(hor, vec3(1.0), 0.35) * (0.75 + 0.5 * n) * (1.0 - stars * 0.75), smoothstep(0.52, 0.72, n) * smoothstep(0.0, 0.2, v.y) * 0.85); }
	ALBEDO = c;
}
```

#### file: openworld/shaders/grass.gdshader
```glsl
shader_type spatial;
render_mode cull_disabled, diffuse_lambert, specular_disabled, shadows_disabled;
// the same few hundred tufts follow the camera: each one jumps to the other side of the square when it falls out of it. No work for the processor
#include "inc.gdshaderinc"
uniform sampler2D mtex : filter_linear, repeat_disable;
global uniform float wind_t;
uniform float span = 36.0;
varying vec3 tint;
void vertex() {
	highp vec2 o = MODEL_MATRIX[3].xz; highp vec2 c = cam_g.xz - span * 0.5; o = mod(o - c, span) + c;
	float d = length(o - cam_g.xz); vec4 m = textureLod(mtex, o / WS + 0.5, 0.0); float h = height(o);
	float r = fract(sin(dot(floor(MODEL_MATRIX[3].xz * 7.0), vec2(12.99, 78.2))) * 4375.5);
	float keep = (1.0 - smoothstep(0.25, 0.5, m.b)) * (1.0 - 0.75 * smoothstep(0.3, 0.6, m.a)) * (1.0 - 0.6 * m.g);
	float k = smoothstep(span * 0.5, span * 0.36, d) * step(2.4, h) * step(r, keep) * (1.0 - step(0.9, m.a));
	vec3 v = mat3(MODEL_MATRIX) * VERTEX * k * (0.7 + 0.6 * r);
	v.xz += vec2(0.13, 0.08) * sin(wind_t * 1.9 + o.x * 0.6 + o.y * 0.45) * VERTEX.y * k;
	vec2 aw = o - cam_g.xz; v.xz += normalize(aw + 0.001) * (1.0 - smoothstep(0.3, 1.1, d)) * VERTEX.y * 0.5;
	tint = mix(vec3(0.20, 0.27, 0.09), vec3(0.44, 0.42, 0.17), r) * (0.45 + 0.75 * VERTEX.y) * mix(1.0, 0.6, m.r);
	VERTEX = (VIEW_MATRIX * vec4(vec3(o.x, h - 0.05, o.y) + v, 1.0)).xyz; NORMAL = normalize((VIEW_MATRIX * vec4(0.0, 1.0, 0.0, 0.0)).xyz);
	POSITION = PROJECTION_MATRIX * vec4(VERTEX, 1.0); MODELVIEW_MATRIX = mat4(1.0);
}
void fragment() { ALBEDO = tint; NORMAL = normalize((VIEW_MATRIX * vec4(0.0, 1.0, 0.0, 0.0)).xyz); ROUGHNESS = 1.0; }
```

#### file: openworld/shaders/kit.gdshader
```glsl
shader_type spatial;
render_mode cull_disabled, diffuse_lambert, specular_disabled;
// one material for every solid thing: vertex colour, dirt from the world position. COLOR.a below 0.5: a pane that glows at night. UV.x: how much the wind moves it
uniform sampler2D nz : filter_linear_mipmap, repeat_enable;
global uniform float wind_t; global uniform float night_g;
varying highp vec3 wp; varying vec3 wn;
void vertex() {
	wp = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; wn = normalize(mat3(MODEL_MATRIX) * NORMAL);
	float a = sin(wind_t * 1.3 + wp.x * 0.35 + wp.z * 0.27) + 0.5 * sin(wind_t * 3.1 + wp.x * 1.7); VERTEX.xz += vec2(0.10, 0.06) * a * UV.x;
}
void fragment() {
	vec3 n = abs(wn); vec2 u = n.y > 0.6 ? wp.xz : (n.x > n.z ? wp.zy : wp.xy);
	float g = texture(nz, u * 0.31).g * 0.55 + texture(nz, u * 0.043).r * 0.45;
	ALBEDO = COLOR.rgb * (0.62 + 0.72 * g); ROUGHNESS = 1.0;
	if (COLOR.a < 0.5) EMISSION = vec3(1.0, 0.58, 0.22) * night_g * step(0.86, fract(sin(floor(wp.x * 0.13) * 12.9 + floor(wp.z * 0.13) * 78.2) * 437.5));
	if (!FRONT_FACING) NORMAL = -NORMAL;
}
```

#### file: openworld/shaders/fx.gdshader
```glsl
shader_type spatial;
render_mode unshaded, cull_disabled, depth_draw_never, shadows_disabled, blend_mix;
// round soft spots that always face the camera
varying vec4 col;
void vertex() { float s = length(MODEL_MATRIX[0].xyz); vec3 o = (VIEW_MATRIX * vec4(MODEL_MATRIX[3].xyz, 1.0)).xyz; col = COLOR; VERTEX = o + vec3(VERTEX.xy * s, 0.0); POSITION = PROJECTION_MATRIX * vec4(VERTEX, 1.0); MODELVIEW_MATRIX = mat4(1.0); }
void fragment() { float d = length(UV - 0.5) * 2.0; ALBEDO = col.rgb; ALPHA = col.a * smoothstep(1.0, 0.35, d); }
```

#### file: openworld/tools/make_sounds.gd
```gdscript
extends SceneTree
## godot --headless --path . -s tools/make_sounds.gd    noise and sine waves shaped into the sounds of the starter
const SR := 22050
var r := RandomNumberGenerator.new()
func _init() -> void:
	r.seed = 3; DirAccess.make_dir_recursive_absolute("res://assets/snd")
	save("shot", tone(0.45, func(t): return 160.0 * exp(-t * 26.0) + 45.0, 9.0, 0.9, 0.35, 3.0)); save("empty", tone(0.05, func(_t): return 2400.0, 90.0, 0.5, 0.6, 1.0)); save("reload", tone(0.12, func(t): return 1500.0 - t * 5000.0, 34.0, 0.5, 0.5, 1.0))
	save("hit", tone(0.14, func(t): return 240.0 - t * 900.0, 26.0, 0.8, 0.12, 2.0)); save("step", tone(0.09, func(_t): return 90.0, 42.0, 0.9, 0.10, 1.0)); save("hurt", tone(0.3, func(t): return 210.0 - t * 300.0, 11.0, 0.5, 0.2, 2.0))
	save("pick", tone(0.16, func(t): return 700.0 if t < 0.06 else 1050.0, 14.0, 0.0, 0.5, 1.0)); save("done", tone(0.7, func(t): return [523.0, 659.0, 784.0, 1046.0][mini(3, int(t / 0.12))], 3.5, 0.0, 0.5, 1.0))
	for i in 4: save("moan%d" % i, growl([1.0, 1.3, 0.8, 1.1][i], [92.0, 78.0, 118.0, 104.0][i], 30 + i))
	for i in 2: save("bite%d" % i, growl(0.45, 160.0 + i * 30.0, 50 + i))
	print("sounds done"); quit()
## one voice: a falling pitch, some noise through a simple low pass, a decay
func tone(d: float, freq: Callable, decay: float, noise: float, lp: float, drive: float) -> PackedFloat32Array:
	var o := PackedFloat32Array(); o.resize(int(d * SR)); var ph := 0.0; var f := 0.0
	for i in o.size(): var t := i / float(SR); ph += TAU * freq.call(t) / SR; f += (r.randf_range(-1, 1) - f) * lp; o[i] = tanh((sin(ph) * (1.0 - noise * 0.5) + f * noise * 2.2) * exp(-t * decay) * drive)
	return o
## a throat: a rough buzz, two mouth resonances that wander
func growl(d: float, base: float, sd: int) -> PackedFloat32Array:
	r.seed = sd; var o := PackedFloat32Array(); o.resize(int(d * SR)); var ph := 0.0; var a := Vector2.ZERO; var b := Vector2.ZERO; var f1 := r.randf_range(380, 560); var f2 := r.randf_range(900, 1300)
	for i in o.size():
		var t := i / float(SR); ph = fmod(ph + base * (1.0 + 0.16 * sin(t * 9.0 + sd) - 0.25 * t / d) / SR, 1.0); var s := (ph * 2.0 - 1.0) * (1.0 + 0.7 * sin(TAU * 27.0 * t)) + r.randf_range(-.5, .5)
		var g1 := f1 * (1.0 + 0.2 * sin(t * 4.0)); a = _res(a, s, g1, 90.0); b = _res(b, s, f2, 170.0); o[i] = tanh((a.x + b.x * 0.6) * 0.16) * minf(t / 0.08, 1.0) * minf((d - t) / 0.2, 1.0)
	return o
func _res(z: Vector2, s: float, f: float, bw: float) -> Vector2: var q := exp(-PI * bw / SR); return Vector2(s + 2.0 * q * cos(TAU * f / SR) * z.x - q * q * z.y, z.x)
func save(n: String, x: PackedFloat32Array) -> void:
	var m := 0.001; for v in x: m = maxf(m, absf(v))
	var b := PackedByteArray(); b.resize(x.size() * 2); for i in x.size(): b.encode_s16(i * 2, int(x[i] / m * 29000.0))
	var w := AudioStreamWAV.new(); w.format = AudioStreamWAV.FORMAT_16_BITS; w.mix_rate = SR; w.data = b; ResourceSaver.save(w, "res://assets/snd/%s.res" % n)
```

#### file: openworld/scripts/sfx.gd
```gdscript
extends Node
## Autoload Sfx: a few players that take turns. Sounds come from tools/make_sounds.gd or from your own files with the same names
var lib := {}
var flat: Array[AudioStreamPlayer] = []
var space: Array[AudioStreamPlayer3D] = []
var i2 := 0
var i3 := 0
var last := {}
func _ready() -> void:
	process_mode = PROCESS_MODE_ALWAYS
	for f in ResourceLoader.list_directory("res://assets/snd"): if f.get_extension() in ["res", "wav", "ogg"]: lib[f.get_basename()] = load("res://assets/snd/" + f)
	for i in 8: var a := AudioStreamPlayer.new(); add_child(a); flat.append(a)
	for i in 14: var a := AudioStreamPlayer3D.new(); a.unit_size = 8.0; a.max_distance = 90.0; add_child(a); space.append(a)
	volume()
func volume() -> void: AudioServer.set_bus_volume_db(0, linear_to_db(maxf(G.cfg.vol, 0.001)))
func _again(n: String, gap: int) -> bool:        # the same sound twice in one moment is only loud, not better
	var t := Time.get_ticks_msec(); if t - int(last.get(n, -9999)) < gap: return false
	last[n] = t; return true
func play(n: String, db := 0.0, pitch := 1.0) -> void:
	if not lib.has(n) or not _again(n, 30): return
	var a := flat[i2]; i2 = (i2 + 1) % flat.size(); a.stream = lib[n]; a.volume_db = db; a.pitch_scale = pitch * randf_range(0.95, 1.05); a.play()
func at(n: String, p: Vector3, db := 0.0, pitch := 1.0) -> void:
	if not lib.has(n) or not _again(n, 40): return
	var a := space[i3]; i3 = (i3 + 1) % space.size(); a.stream = lib[n]; a.global_position = p; a.volume_db = db; a.pitch_scale = pitch * randf_range(0.92, 1.08); a.play()
```

#### file: openworld/tools/make_icon.gd
```gdscript
extends SceneTree
## a simple icon until you have a drawn one: godot --headless --path . -s tools/make_icon.gd
func _init() -> void:
	DirAccess.make_dir_recursive_absolute("res://assets")
	for q in [["icon", 192, true, true], ["icon_fg", 432, false, true], ["icon_bg", 432, true, false]]:
		var n: int = q[1]; var im := Image.create(n, n, false, Image.FORMAT_RGBA8); var k := 1.0 if q[0] == "icon" else 0.62        # Android cuts the outer third of the two layers away
		for y in n: for x in n:
			var u := (Vector2(x, y) / n * 2.0 - Vector2.ONE) / k; var c := Color(0.55, 0.16, 0.08).lerp(Color(0.10, 0.05, 0.09), y / float(n)) if q[2] else Color(0, 0, 0, 0)
			if q[3]:
				if u.distance_to(Vector2(0.35, -0.35)) < 0.26: c = Color(1, 0.86, 0.55)
				if u.y > absf(u.x + 0.1) * 1.5 - 0.42 and u.y < 0.55: c = Color(0.10, 0.12, 0.09) if absf(u.x + 0.1) > (u.y + 0.1) * 0.28 else Color(1, 0.62, 0.2)
			im.set_pixel(x, y, c)
		im.save_png("res://assets/%s.png" % q[0])
	print("icon done"); quit()
```

#### file: openworld/tools/play.tscn
```ini
[gd_scene load_steps=2 format=3]
[ext_resource type="Script" path="res://tools/play.gd" id="1"]
[node name="Play" type="Node"]
script = ExtResource("1")
```

#### file: openworld/tools/play.gd
```gdscript
extends Node
## runs one test inside the real game: godot --path . res://tools/play.tscn -- bot
func _ready() -> void:
	for f in DirAccess.get_files_at("res://scripts"): if f.ends_with(".gd"): var s: GDScript = load("res://scripts/" + f); if s == null or not s.can_instantiate(): print("TEST BROKEN SCRIPT ", f)
	var m: Node = load("res://main.tscn").instantiate(); add_child(m); var t: Node = load("res://tools/t/%s.gd" % OS.get_cmdline_user_args()[0]).new(); t.m = m; add_child(t); G.cfg.auto = false
	while m.warm > 0: await get_tree().process_frame
	await t.run(); print("TEST end"); get_tree().quit()
```

#### file: openworld/tools/run.sh
```bash
#!/bin/bash
# tools/run.sh test [seconds] [WxH]     GODOT=path of the engine. Without a screen it uses xvfb-run, with HEAD=1 no picture at all (much faster)
cd "$(dirname "$0")/.."; T=$1; S=${2:-100}; R=${3:-1280x720}; O="${GODOT:-godot} --path . --audio-driver Dummy"
if [ -n "$HEAD" ]; then C="$O --headless --fixed-fps 30"; elif [ -z "$DISPLAY" ]; then C="xvfb-run -a -s '-screen 0 ${R}x24' $O --resolution $R"; else C="$O --resolution $R"; fi
HOME_=$(mktemp -d); XDG_DATA_HOME=$HOME_ eval "timeout $S $C res://tools/play.tscn -- $T" 2>&1 | grep -A3 -E "^TEST|SCRIPT ERROR|Parse Error|SHADER ERROR|^ERROR" | grep -vE "ALSA|leaked|still in use|never freed|^--" | head -${LINES_MAX:-60}
```

#### file: openworld/tools/pack_test.sh
```bash
#!/bin/bash
# tools/pack_test.sh   the exported pack, on this computer, with real taps. Finds files that are missing in the export. Needs xvfb, xdotool, imagemagick
cd "$(dirname "$0")/.."; G=$(readlink -f "${GODOT:-$(which godot)}"); $G --headless --path . --export-pack Android /tmp/game.pck >/dev/null 2>&1
export XDG_DATA_HOME=$(mktemp -d); Xvfb :77 -screen 0 1280x720x24 >/dev/null 2>&1 & X=$!; export DISPLAY=:77; sleep 1; cd /tmp; timeout 60 $G --main-pack /tmp/game.pck --audio-driver Dummy --resolution 1280x720 > /tmp/pack.log 2>&1 & P=$!
s(){ import -window root /tmp/pack$1.png; }; c(){ xdotool mousemove $1 $2 sleep .1 mousedown 1 sleep .2 mouseup 1; }
sleep 8; s 0; c 100 650; sleep .5; c 640 365; sleep 4; s 1;   # the first click only gives the window the focus
 xdotool mousemove 200 560 sleep .1 mousedown 1 sleep .1 mousemove 200 440; sleep 3; s 2; xdotool mouseup 1; c 1152 530; sleep .3; s 3; c 1162 52; sleep 1; s 4
kill $P $X; grep -E "ERROR" -A2 /tmp/pack.log | grep -vE "ALSA|vsync|leaked" | head; montage /tmp/pack[0-4].png -tile 3x -geometry 640x+3+3 /tmp/pack.jpg; echo "look at /tmp/pack.jpg"
```

#### file: openworld/tools/apk.sh
```bash
#!/bin/bash
# tools/apk.sh   builds, signs and checks the APK. Needs: Java 17+, an Android SDK folder in $ANDROID_HOME, the export templates of the same Godot version
set -e; cd "$(dirname "$0")/.."; G=${GODOT:-godot}; mkdir -p build; touch build/.gdignore
V=$($G --version | sed -E 's/^([0-9.]+)\..*/\1/; s/\.(stable|beta.*|rc.*)$//' ); CFG=${XDG_CONFIG_HOME:-$HOME/.config}/godot/editor_settings-$(echo $V | cut -d. -f1,2).tres; mkdir -p "$(dirname "$CFG")"
JAVA=${JAVA_HOME:-$(dirname $(dirname $(readlink -f $(which java))))}
[ -f "$CFG" ] || printf '[gd_resource type="EditorSettings" format=3]\n\n[resource]\n' > "$CFG"
for kv in "export/android/java_sdk_path=$JAVA" "export/android/android_sdk_path=$ANDROID_HOME"; do sed -i "\#^${kv%%=*} = #d" "$CFG"; echo "${kv%%=*} = \"${kv#*=}\"" >> "$CFG"; done
# one key for the whole life of the game. Lose it and no update installs over the old version. It lives outside the project, its password in the environment
: ${KEY:=$HOME/keys/game.keystore} ${KEY_ALIAS:=game}; [ -n "$KEY_PASS" ] || { echo "set KEY_PASS first"; exit 1; }
[ -f "$KEY" ] || { mkdir -p "$(dirname "$KEY")"; keytool -genkeypair -keystore "$KEY" -alias "$KEY_ALIAS" -storepass:env KEY_PASS -keypass:env KEY_PASS -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Game"; }
export GODOT_ANDROID_KEYSTORE_RELEASE_PATH=$KEY GODOT_ANDROID_KEYSTORE_RELEASE_USER=$KEY_ALIAS GODOT_ANDROID_KEYSTORE_RELEASE_PASSWORD=$KEY_PASS
rm -f build/game.apk; $G --headless --path . --export-release Android build/game.apk 2>&1 | grep -E "ERROR|WARNING|error" | grep -v leaked | head -20 || true
[ -f build/game.apk ] || { echo "NO APK"; exit 1; }
S=$(ls -d $ANDROID_HOME/build-tools/* | tail -1); $S/apksigner verify --print-certs build/game.apk | grep -E "SHA-256|DOES NOT"; ls -l build/game.apk | awk '{print $5/1048576 " MiB"}'
for f in height.bin mask.bin noise.bin world.json; do unzip -l build/game.apk | grep -q "assets/assets/$f" || { echo "MISSING IN APK: $f"; exit 1; }; done; echo "apk ok"
```
