---
name: game-maker-open-world-2
description: Part 2 of 3 of the open world survival starter for Godot 4.7 - models from code, streaming of houses, trees and grass in cells with threads, the first person player, data tables and saving. Part of the game-maker skill.
---

# Open world survival, part 2: houses, streaming, player

Part of the skill `game-maker`. Goes into the same `openworld/` folder as part 1.

- **`kit.gd` makes every model from flat pieces** with colours at the corners and darker lower edges. One material for everything, so a whole cell of the world is a few draws. A `.glb` with an object of the same name replaces a model (`models-people.md`).
- **`world.gd` cuts the land into cells of 64 m.** Near cells are full (houses with rooms, small things), far ones simple. Each cell is put together in a thread and merged into one mesh; the main thread only hangs it up. Collision exists only within 50 m of the player, and trees need none at all: `push()` keeps bodies out of their trunks.
- **`data.gd` holds the content**: things, recipes, loot for each kind of place, enemies, the gun, the missions. Each mission has a `why` and a `how`, and the game shows both.
- **`player.gd`** walks with a head movement that follows the steps, climbs small steps, and puts the camera between two physics steps so that it looks smooth on every screen.

## Files of this part

#### file: openworld/scripts/g.gd
```gdscript
extends Node
## Autoload G: settings, everything about the player that is saved, the save file
signal toast(text: String)
const SAVE := "user://save.dat"
const CFG := "user://cfg.dat"
const FIELDS := ["hp", "stam", "bag", "mag", "day", "hour", "looted", "picked", "quest", "prog", "kills", "pos", "yaw", "lit"]
var cfg := {q = 1, sens = 1.0, vol = 1.0, fps = true, auto = true, cap = 60}  # q: 0 low, 1 medium, 2 high
var main: Node
var god := false            # tests only
var hp := 100.0
var stam := 100.0
var bag := {}               # id -> count
var mag := 0                # rounds in the gun
var day := 1
var hour := 8.0
var looted := {}            # "object_slot" -> day it was searched
var picked := {}            # things picked up from the ground
var quest := 0              # number of the mission, see D.QUESTS
var prog := 0
var kills := 0
var pos := Vector3.ZERO
var yaw := 0.0
var lit := false            # torch on

func _ready() -> void:
	if FileAccess.file_exists(CFG):
		var d = FileAccess.open(CFG, FileAccess.READ).get_var()
		if d is Dictionary: cfg.merge(d, true)
	elif OS.has_feature("mobile"):   # first start: pick the level from the memory of the phone
		var ram := float(OS.get_memory_info().get("physical", 4e9))
		cfg.q = 0 if ram < 4.6e9 else (1 if ram < 11e9 else 2)
	new_game()

func save_cfg() -> void: FileAccess.open(CFG, FileAccess.WRITE).store_var(cfg)

func new_game() -> void:
	hp = 100.0; stam = 100.0; mag = 8; day = 1; hour = 8.0; quest = 0; prog = 0; kills = 0
	bag = {ammo = 16, bandage = 1}; looted = {}; picked = {}; pos = Vector3.ZERO; yaw = 0.0; lit = false

func n(id: String) -> int: return int(bag.get(id, 0))
func add(id: String, k: int, quiet := false) -> void:
	bag[id] = n(id) + k
	if not quiet: toast.emit("+%d %s" % [k, D.ITEMS[id]])
func take(id: String, k := 1) -> bool:
	if n(id) < k: return false
	bag[id] = n(id) - k
	if bag[id] <= 0: bag.erase(id)
	return true

## write to a second file, then rename: a phone that dies in the middle keeps the old save
func save_game() -> void:
	var d := {v = 1}
	for f in FIELDS: d[f] = get(f)
	var file := FileAccess.open(SAVE + ".tmp", FileAccess.WRITE)
	if file == null: return
	file.store_var(d); file.close()
	DirAccess.rename_absolute(SAVE + ".tmp", SAVE)
func has_save() -> bool: return FileAccess.file_exists(SAVE)
func load_game() -> bool:
	if not has_save(): return false
	var d = FileAccess.open(SAVE, FileAccess.READ).get_var()
	if not d is Dictionary: return false
	new_game()                       # fields that an old save does not know keep a sane value
	for f in FIELDS:
		if d.has(f): set(f, d[f])
	return true
```

#### file: openworld/scripts/data.gd
```gdscript
class_name D
## all numbers and words of the game in one place
const ITEMS := {wood = "Wood", cloth = "Cloth", scrap = "Scrap", ammo = "Ammo", bandage = "Bandage", food = "Canned Food"}
const RECIPES := [["bandage", 1, {cloth = 2}], ["ammo", 8, {scrap = 3}]]
## what a searched place holds: [id, lowest, highest, chance]. Loot fits the place
const LOOT := {
	kitchen = [["food", 1, 2, 0.8], ["cloth", 1, 2, 0.5]],
	wardrobe = [["cloth", 2, 4, 1.0], ["bandage", 1, 1, 0.3]],
	tools = [["scrap", 2, 4, 1.0], ["ammo", 4, 8, 0.6]],
	car = [["scrap", 1, 3, 0.9], ["ammo", 3, 6, 0.4]]}
## name: health, walk m/s, run m/s, damage, size, colour
const ZOMBIES := {
	walker = [60.0, 0.6, 2.5, 9.0, 1.0, Color(0.72, 0.78, 0.62)],
	runner = [45.0, 0.9, 4.3, 7.0, 0.95, Color(0.85, 0.66, 0.55)],
	brute = [260.0, 0.5, 1.9, 22.0, 1.35, Color(0.60, 0.68, 0.78)]}
const GUN := {dmg = 34.0, rate = 0.20, mag = 8, reload = 1.4, range = 70.0, spread = 0.9, recoil = 0.022}
## missions. why: the reason, how: where to get it and what to press. A mission without these two is a mission nobody understands
const QUESTS := [
	{t = "loot", n = 3, title = "Empty Shelves", why = "The camp has no food left.", how = "Follow the yellow marker to the village. Search 3 containers inside the houses.", gift = {ammo = 16}},
	{t = "kill", n = 6, title = "Too Close to Camp", why = "They are gathering near the camp. Thin them out before dark.", how = "Eliminate 6 infected. Headshots deal extra damage.", gift = {bandage = 2}},
	{t = "craft", n = 2, title = "Clean Bandages", why = "Out here, even a scratch can kill you.", how = "Craft 2 Bandages in your Backpack. Search wardrobes for Cloth.", gift = {ammo = 16}},
	{t = "goto", n = 1, place = 1, title = "Signs of Life", why = "Someone lit a fire in the next village last night.", how = "Follow the road and investigate the village.", gift = {ammo = 24, bandage = 1}},
	{t = "night", n = 1, title = "First Night", why = "They move faster after dark. Hold out until sunrise.", how = "Survive until 6:00 AM. Stay close to the campfire.", gift = {ammo = 32, bandage = 2}},
	{t = "brute", n = 1, place = 2, title = "The Brute", why = "It leads the horde. Bring it down and the island is ours again.", how = "Track down and kill the Brute. Keep your distance. Its attacks are slow but deadly.", gift = {food = 5}}]
```

#### file: openworld/scripts/kit.gd
```gdscript
class_name Kit
## every model of the starter, made in code from quads. A mesh of the same name in assets/models.glb takes its place
class B:                                         # collects quads. Corners run counter clockwise when you look at the face
	var v := PackedVector3Array(); var n := PackedVector3Array(); var c := PackedColorArray(); var u := PackedVector2Array(); var u2 := PackedVector2Array(); var ix := PackedInt32Array(); var col := PackedVector3Array()
	var limb := 0.0; var sway := 0.0
	func quad(p: Array, k: Color, solid := true, dark := 1.0) -> void:   # dark: shade at the lower two corners
		var nn: Vector3 = (p[1] - p[0]).cross(p[3] - p[0]).normalized(); if nn == Vector3.ZERO: nn = (p[2] - p[1]).cross(p[3] - p[1]).normalized()
		var o := v.size()
		for i in 4: v.append(p[i]); n.append(nn); var d := dark if i < 2 else 1.0; c.append(Color(k.r * d, k.g * d, k.b * d, k.a)); u.append(Vector2(sway, 0)); u2.append(Vector2(limb, 0))
		ix.append_array([o, o + 2, o + 1, o, o + 3, o + 2])                # the engine wants them clockwise
		if solid: col.append_array([p[0], p[2], p[1], p[0], p[3], p[2]])
	func box(a: Vector3, b: Vector3, k: Color, solid := true, dark := 0.72) -> void:
		var P := func(x, y, z): return Vector3(b.x if x else a.x, b.y if y else a.y, b.z if z else a.z)
		quad([P.call(0,0,1), P.call(1,0,1), P.call(1,1,1), P.call(0,1,1)], k, solid, dark); quad([P.call(1,0,0), P.call(0,0,0), P.call(0,1,0), P.call(1,1,0)], k, solid, dark)
		quad([P.call(1,0,1), P.call(1,0,0), P.call(1,1,0), P.call(1,1,1)], k, solid, dark); quad([P.call(0,0,0), P.call(0,0,1), P.call(0,1,1), P.call(0,1,0)], k, solid, dark)
		quad([P.call(0,1,1), P.call(1,1,1), P.call(1,1,0), P.call(0,1,0)], k, solid); quad([P.call(0,0,0), P.call(1,0,0), P.call(1,0,1), P.call(0,0,1)], k * Color(.6,.6,.6,1), solid)
	func tube(a: Vector3, b: Vector3, r0: float, r1: float, k: Color, seg := 7, solid := false, cap := true) -> void:
		var d := (b - a).normalized(); var x := d.cross(Vector3(0.13, 0.21, 0.97)).normalized(); var y := d.cross(x)
		for i in seg:
			var p := x * cos(TAU * i / seg) + y * sin(TAU * i / seg); var q := x * cos(TAU * (i + 1) / seg) + y * sin(TAU * (i + 1) / seg)
			quad([a + p * r0, a + q * r0, b + q * r1, b + p * r1], k, solid, 0.75)
			if cap: quad([b, b + p * r1, b + q * r1, b], k, false)
	func blob(o: Vector3, r: Vector3, k: Color, sd: int, seg := 7, rings := 4) -> void:   # a lumpy ball: leaves, heads, stones. Normals point away from its middle
		var R := RandomNumberGenerator.new(); R.seed = sd; var pt := []
		for j in rings + 1: for i in seg:
			var a := PI * j / rings; var b := TAU * (i + 0.5 * (j % 2)) / seg; var w := 1.0 if j in [0, rings] else R.randf_range(0.82, 1.16); pt.append(Vector3(sin(a) * cos(b) * w, cos(a), sin(a) * sin(b) * w))
		for j in rings: for i in seg:
			var q := [pt[(j + 1) * seg + i], pt[(j + 1) * seg + (i + 1) % seg], pt[j * seg + (i + 1) % seg], pt[j * seg + i]]; var s := v.size()
			quad(q.map(func(p): return o + p * r).duplicate(), k, false)
			if v.size() == s: continue
			for e in 4: n[s + e] = (q[e] / r).normalized(); var l: float = 0.66 + 0.34 * q[e].y; c[s + e] = Color(k.r * l, k.g * l, k.b * l, k.a)
			if (v[s + 1] - v[s]).cross(v[s + 3] - v[s]).dot(n[s]) < 0.0 or (v[s + 2] - v[s + 1]).cross(v[s + 3] - v[s + 1]).dot(n[s]) < 0.0: var m := ix.size() - 6; var t := ix.slice(m); ix.resize(m); ix.append_array([t[0], t[2], t[1], t[3], t[5], t[4]])
	## a wall with holes. Walk from (x0,z0) to (x1,z1): the outside is on your right. holes: [from, to, low, high]
	func wall(x0: float, z0: float, x1: float, z1: float, y0: float, y1: float, holes: Array, out: Color, inn: Color, th := 0.2) -> void:
		var L := Vector2(x1 - x0, z1 - z0).length(); var dx := (x1 - x0) / L; var dz := (z1 - z0) / L; var us := [0.0, L]; var vs := [y0, y1]
		for o in holes: us.append_array([o[0], o[1]]); vs.append_array([y0 + o[2], y0 + o[3]])
		us.sort(); vs.sort(); var e := th * 0.5; var P := func(a, b, k): return Vector3(x0 + dx * a - dz * k, b, z0 + dz * a + dx * k)
		for i in us.size() - 1: for j in vs.size() - 1:
			var a: float = us[i]; var b: float = us[i + 1]; var lo: float = vs[j]; var hi: float = vs[j + 1]; if b - a < 0.01 or hi - lo < 0.01: continue
			var hole := false; for o in holes: if (a + b) * 0.5 > o[0] and (a + b) * 0.5 < o[1] and (lo + hi) * 0.5 > y0 + o[2] and (lo + hi) * 0.5 < y0 + o[3]: hole = true
			if hole: continue
			var s := 0.62 if j == 0 else 1.0; quad([P.call(a, lo, e), P.call(b, lo, e), P.call(b, hi, e), P.call(a, hi, e)], out, true, s); quad([P.call(b, lo, -e), P.call(a, lo, -e), P.call(a, hi, -e), P.call(b, hi, -e)], inn, true, s)
		for o in holes:                              # the thickness of the wall inside the hole
			var a: float = o[0]; var b: float = o[1]; var lo: float = y0 + o[2]; var hi: float = y0 + o[3]; var k := out * Color(.75,.75,.75,1)
			quad([P.call(a, lo, -e), P.call(a, lo, e), P.call(a, hi, e), P.call(a, hi, -e)], k); quad([P.call(b, lo, e), P.call(b, lo, -e), P.call(b, hi, -e), P.call(b, hi, e)], k); quad([P.call(a, hi, e), P.call(b, hi, e), P.call(b, hi, -e), P.call(a, hi, -e)], k)
			if o[2] > 0.1: quad([P.call(a, lo, -e), P.call(b, lo, -e), P.call(b, lo, e), P.call(a, lo, e)], k); quad([P.call(a, lo, 0.0), P.call(b, lo, 0.0), P.call(b, hi, 0.0), P.call(a, hi, 0.0)], Color(.16,.20,.22,0.0))   # pane, alpha 0: may glow at night
		quad([P.call(0.0, y0, -e), P.call(0.0, y0, e), P.call(0.0, y1, e), P.call(0.0, y1, -e)], out); quad([P.call(L, y0, e), P.call(L, y0, -e), P.call(L, y1, -e), P.call(L, y1, e)], out); quad([P.call(0.0, y1, e), P.call(L, y1, e), P.call(L, y1, -e), P.call(0.0, y1, -e)], out)
	func mesh() -> ArrayMesh:
		var a := []; a.resize(Mesh.ARRAY_MAX); a[Mesh.ARRAY_VERTEX] = v; a[Mesh.ARRAY_NORMAL] = n; a[Mesh.ARRAY_COLOR] = c; a[Mesh.ARRAY_TEX_UV] = u; a[Mesh.ARRAY_TEX_UV2] = u2; a[Mesh.ARRAY_INDEX] = ix
		var m := ArrayMesh.new(); m.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, a); return m

const TREES := ["tree", "tree2", "pine"]
const TRUNK := {tree = 0.30, tree2 = 0.24, pine = 0.26, rock = 0.95}       # radius that stops the player
static var meshes := {}
static var shapes := {}
static var slots := {}       # kind -> [[loot table, place in the house]]
static var mat: ShaderMaterial

static func boot() -> void:
	if mat: return
	mat = ShaderMaterial.new(); mat.shader = load("res://shaders/kit.gdshader"); mat.set_shader_parameter("nz", Terrain.ntex)
	var me: GDScript = load("res://scripts/kit.gd")
	for k in ["house", "hut", "shed", "camp", "crate", "barrel", "fence", "car", "lamp", "tree", "tree2", "pine", "tree_far", "tree2_far", "pine_far", "bush", "rock", "zombie", "gun", "arm"]:
		var b := B.new(); slots[k] = []; me.call("_" + k, b); meshes[k] = b.mesh()
		if b.col.size() > 0: var s := ConcavePolygonShape3D.new(); s.set_faces(b.col); shapes[k] = s
	if ResourceLoader.exists("res://assets/models.glb"):        # your own models: same name, same size, same front (+z)
		var s: Node = load("res://assets/models.glb").instantiate()
		for m in s.find_children("*", "MeshInstance3D", true, false): if meshes.has(str(m.name)): meshes[str(m.name)] = m.mesh
		s.free()

static func _home(b: B, w: float, d: float, H: float, out: Color, inn: Color, roof: Color, k: String) -> void:
	var X := w * 0.5; var Z := d * 0.5; b.box(Vector3(-X - .1, -1.4, -Z - .1), Vector3(X + .1, 0.12, Z + .1), Color(.40,.37,.33)); var y := 0.12; var c := w * 0.5
	b.wall(-X, Z, X, Z, y, y + H, [[c - .55, c + .55, 0.0, 2.1], [0.9, 2.0, 0.9, 1.9]], out, inn); b.wall(X, Z, X, -Z, y, y + H, [[d * .5 - .6, d * .5 + .6, 0.9, 1.9]], out, inn)
	b.wall(X, -Z, -X, -Z, y, y + H, [[c - .6, c + .6, 1.0, 1.9]], out, inn); b.wall(-X, -Z, -X, Z, y, y + H, [], out, inn)
	var t := y + H; var R := H * 0.55; var e := 0.45; var lo := t - e * R / Z
	for s in [1.0, -1.0]:                          # two roof planes, their undersides, two gables
		b.quad([Vector3(-(X + e) * s, lo, (Z + e) * s), Vector3((X + e) * s, lo, (Z + e) * s), Vector3((X + e) * s, t + R, 0), Vector3(-(X + e) * s, t + R, 0)], roof, true, 0.8)
		b.quad([Vector3((X + e) * s, lo - .08, (Z + e) * s), Vector3(-(X + e) * s, lo - .08, (Z + e) * s), Vector3(-(X + e) * s, t + R - .08, 0), Vector3((X + e) * s, t + R - .08, 0)], roof * Color(.45,.45,.45,1), false)
		b.quad([Vector3(X * s, t, Z * s), Vector3(X * s, t, -Z * s), Vector3(X * s, t + R, 0), Vector3(X * s, t + R, 0)], out)
	# furniture. A slot is a thing that can be searched
	var wd := Color(.36,.24,.14); b.box(Vector3(-X + .15, y, -Z + .15), Vector3(-X + 1.35, y + 1.9, -Z + .75), wd); slots[k].append(["wardrobe", Vector3(-X + .75, 1.0, -Z + .75)])
	b.box(Vector3(X - .8, y, -Z + .15), Vector3(X - .12, y + .9, -Z + 2.0), Color(.45,.42,.36)); slots[k].append(["kitchen", Vector3(X - .8, .9, -Z + 1.1)])
	b.box(Vector3(-X + .15, y, Z - 2.3), Vector3(-X + 1.2, y + .45, Z - .25), Color(.30,.34,.42)); b.box(Vector3(-.5, y + .68, -.9), Vector3(.6, y + .74, -.1), wd); for q in [[-.45,-.85],[.5,-.85],[-.45,-.2],[.5,-.2]]: b.box(Vector3(q[0], y, q[1]), Vector3(q[0] + .06, y + .68, q[1] + .06), wd, false)
static func _house(b: B) -> void: _home(b, 8.4, 6.4, 2.8, Color(.62,.55,.44), Color(.55,.56,.47), Color(.36,.17,.11), "house")
static func _hut(b: B) -> void: _home(b, 6.0, 5.0, 2.4, Color(.47,.36,.25), Color(.44,.36,.27), Color(.40,.34,.18), "hut")
static func _shed(b: B) -> void:
	var w := Color(.40,.30,.20); b.box(Vector3(-3, -1.4, -2.5), Vector3(3, .1, 2.5), Color(.33,.30,.26)); b.wall(-3, 2.5, 3, 2.5, .1, 2.6, [[1.4, 4.6, 0.0, 2.2]], w, w, .12); b.wall(3, 2.5, 3, -2.5, .1, 2.6, [], w, w, .12); b.wall(3, -2.5, -3, -2.5, .1, 2.6, [], w, w, .12); b.wall(-3, -2.5, -3, 2.5, .1, 2.6, [], w, w, .12)
	b.box(Vector3(-3.3, 2.6, -2.8), Vector3(3.3, 2.72, 2.9), Color(.38,.40,.40)); b.box(Vector3(-2.7, .1, -2.3), Vector3(-.4, 1.0, -1.6), Color(.34,.24,.15)); slots.shed.append(["tools", Vector3(-1.5, 1.0, -1.6)])
static func _camp(b: B) -> void:
	var g := Color(.26,.30,.20); b.quad([Vector3(-4.8, 0, -1), Vector3(-4.8, 0, -4), Vector3(-3.3, 2.1, -4), Vector3(-3.3, 2.1, -1)], g, true, .7); b.quad([Vector3(-1.8, 0, -4), Vector3(-1.8, 0, -1), Vector3(-3.3, 2.1, -1), Vector3(-3.3, 2.1, -4)], g, true, .7); b.quad([Vector3(-1.8, 0, -4), Vector3(-4.8, 0, -4), Vector3(-3.3, 2.1, -4), Vector3(-3.3, 2.1, -4)], g * Color(.8,.8,.8,1))
	for i in 9: b.blob(Vector3(cos(i * .7) * .75, .08, sin(i * .7) * .75), Vector3(.17,.13,.17), Color(.42,.41,.39), i, 5, 3)
	for i in 3: b.tube(Vector3(cos(i * 2.1) * .5, .1, sin(i * 2.1) * .5), Vector3(-cos(i * 2.1) * .3, .3, -sin(i * 2.1) * .3), .07, .06, Color(.22,.15,.10))
	b.tube(Vector3(-1.2, .22, 2.1), Vector3(1.3, .22, 2.3), .2, .2, Color(.34,.25,.17), 8, true)
static func _crate(b: B) -> void: b.box(Vector3(-.45, 0, -.45), Vector3(.45, .85, .45), Color(.44,.32,.19)); b.box(Vector3(-.48, .36, -.48), Vector3(.48, .48, .48), Color(.36,.26,.15), false)
static func _barrel(b: B) -> void: b.tube(Vector3.ZERO, Vector3(0, .95, 0), .31, .31, Color(.22,.34,.40), 10, true); b.tube(Vector3(0, .3, 0), Vector3(0, .36, 0), .33, .33, Color(.18,.28,.33), 10)
static func _fence(b: B) -> void:
	for i in 3: b.box(Vector3(-1.5 + i * 1.45, -.4, -.05), Vector3(-1.4 + i * 1.45, 1.1, .05), Color(.36,.27,.18))
	for y in [.35, .8]: b.box(Vector3(-1.5, y, -.03), Vector3(1.5, y + .12, .03), Color(.42,.32,.21))
static func _car(b: B) -> void:                   # length along z
	var p := Color(.36,.14,.10); b.box(Vector3(-.85, .38, -2.0), Vector3(.85, .92, 2.0), p); b.quad([Vector3(-.78, .92, 1.0), Vector3(.78, .92, 1.0), Vector3(.62, 1.42, .45), Vector3(-.62, 1.42, .45)], Color(.10,.13,.15)); b.quad([Vector3(.78, .92, -1.5), Vector3(-.78, .92, -1.5), Vector3(-.62, 1.42, -1.0), Vector3(.62, 1.42, -1.0)], Color(.10,.13,.15))
	for s in [1.0, -1.0]: b.quad([Vector3(.78 * s, .92, 1.0 if s > 0 else -1.5), Vector3(.78 * s, .92, -1.5 if s > 0 else 1.0), Vector3(.62 * s, 1.42, -1.0 if s > 0 else .45), Vector3(.62 * s, 1.42, .45 if s > 0 else -1.0)], Color(.12,.15,.17))
	b.quad([Vector3(-.62, 1.42, .45), Vector3(.62, 1.42, .45), Vector3(.62, 1.42, -1.0), Vector3(-.62, 1.42, -1.0)], p)
	for x in [-.86, .70]: for z in [1.25, -1.25]: b.tube(Vector3(x, .32, z), Vector3(x + .16, .32, z), .32, .32, Color(.06,.06,.06), 10); b.tube(Vector3(x + .16, .32, z), Vector3(x, .32, z), .32, .32, Color(.06,.06,.06), 10)
	slots.car.append(["car", Vector3(0, .9, 2.1)])
static func _lamp(b: B) -> void: b.tube(Vector3(0, -.5, 0), Vector3(0, 5.2, 0), .09, .05, Color(.25,.26,.27), 6, true); b.tube(Vector3(0, 5.1, 0), Vector3(1.1, 5.4, 0), .04, .04, Color(.25,.26,.27), 5); b.box(Vector3(.9, 5.32, -.12), Vector3(1.4, 5.42, .12), Color(.7,.66,.5,0.0), false)
static func _crown(b: B, k: Color, H: float, R: float, parts: int, seg: int, sd: int) -> void:
	b.sway = 0.6; b.blob(Vector3(0, H, 0), Vector3(R, R * .8, R), k, sd, seg, 4)
	for i in parts: var a := i * TAU / parts + sd; b.blob(Vector3(cos(a) * R * .72, H - R * .22 + sin(i * 2.7) * R * .3, sin(a) * R * .72), Vector3(R * .62, R * .52, R * .62), k.lightened(.05 * (i % 3)), sd + i, seg, 3)
	b.sway = 0.0
static func _tree(b: B) -> void:
	b.tube(Vector3(0, -.5, 0), Vector3(.1, 3.4, 0), .34, .20, Color(.30,.22,.15))
	for i in 4: b.tube(Vector3(.05, 2.4, 0), Vector3(cos(i * 1.6) * 1.5, 4.0, sin(i * 1.6) * 1.5), .13, .05, Color(.30,.22,.15), 5)
	_crown(b, Color(.20,.30,.10), 4.9, 2.2, 6, 7, 1)
static func _tree2(b: B) -> void:
	b.tube(Vector3(0, -.5, 0), Vector3(-.1, 4.4, .1), .26, .14, Color(.42,.38,.32)); _crown(b, Color(.30,.34,.12), 5.6, 1.6, 5, 7, 5)
static func _pine(b: B) -> void:
	b.tube(Vector3(0, -.5, 0), Vector3(0, 7.0, 0), .28, .06, Color(.27,.18,.12)); b.sway = .4
	for i in 6: var y := 1.5 + i * 1.05; var r := 2.0 - i * .30; b.tube(Vector3(0, y, 0), Vector3(0, y + 1.9, 0), r, .05, Color(.10,.19,.10).lightened(i * .03), 9, false, false)
	b.sway = 0.0
static func _tree_far(b: B) -> void: b.tube(Vector3(0, -.5, 0), Vector3(0, 3.6, 0), .3, .2, Color(.30,.22,.15), 4, false, false); b.blob(Vector3(0, 4.7, 0), Vector3(2.9, 2.1, 2.9), Color(.19,.28,.10), 1, 6, 3)
static func _tree2_far(b: B) -> void: b.tube(Vector3(0, -.5, 0), Vector3(0, 4.4, 0), .24, .15, Color(.42,.38,.32), 4, false, false); b.blob(Vector3(0, 5.4, 0), Vector3(2.1, 1.7, 2.1), Color(.28,.32,.12), 5, 6, 3)
static func _pine_far(b: B) -> void:
	for i in 2: b.tube(Vector3(0, 1.4 + i * 2.6, 0), Vector3(0, 5.2 + i * 2.9, 0), 2.0 - i * .8, .05, Color(.11,.20,.11), 6, false, false)
static func _bush(b: B) -> void:
	b.sway = .3
	for i in 4: b.blob(Vector3(cos(i * 1.7) * .4, .35, sin(i * 1.7) * .4), Vector3(.5, .42, .5), Color(.22,.28,.10).lightened(i * .03), i, 6, 3)
	b.sway = 0.0
static func _rock(b: B) -> void: b.blob(Vector3(0, .25, 0), Vector3(1.0, .75, .85), Color(.42,.41,.38), 3, 8, 4)
static func _zombie(b: B) -> void:                # white parts take the colour of the kind, see D.ZOMBIES. Pivots stand in zombie.gdshader
	var sk := Color(.86,.88,.76); var sh := Color(.62,.36,.30); var pt := Color(.30,.34,.46)
	b.blob(Vector3(0, 1.17, 0), Vector3(.23, .34, .15), sh, 1, 8, 5); b.blob(Vector3(0, .93, 0), Vector3(.19, .16, .15), pt, 2, 8, 3)
	b.limb = 1.0; b.blob(Vector3(0, 1.62, .03), Vector3(.105, .145, .125), sk, 3, 8, 5); b.tube(Vector3(0, 1.42, 0), Vector3(0, 1.55, .02), .06, .055, sk, 6); b.box(Vector3(-.055, 1.635, .135), Vector3(-.02, 1.655, .155), Color(1,.9,.5), false); b.box(Vector3(.02, 1.635, .135), Vector3(.055, 1.655, .155), Color(1,.9,.5), false); b.box(Vector3(-.04, 1.53, .13), Vector3(.04, 1.56, .15), Color(.10,.03,.02), false)
	for s in [1.0, -1.0]:
		b.limb = 2.0 if s > 0 else 3.0; b.tube(Vector3(.23 * s, 1.42, 0), Vector3(.27 * s, 1.14, 0), .065, .055, sh, 7); b.tube(Vector3(.27 * s, 1.14, 0), Vector3(.28 * s, .86, .02), .05, .036, sk, 7); b.blob(Vector3(.28 * s, .80, .03), Vector3(.035, .075, .045), sk, 4, 6, 3)
		b.limb = 4.0 if s > 0 else 5.0; b.tube(Vector3(.10 * s, .92, 0), Vector3(.11 * s, .48, 0), .092, .068, pt, 8)
		b.limb = 6.0 if s > 0 else 7.0; b.tube(Vector3(.11 * s, .50, 0), Vector3(.11 * s, .08, 0), .066, .05, pt * Color(.9,.9,.9,1), 8); b.box(Vector3(.11 * s - .045, 0, -.07), Vector3(.11 * s + .045, .085, .17), Color(.16,.13,.11), false)
	b.limb = 0.0
static func _gun(b: B) -> void:                   # points to -z, the grip is at the origin
	var m := Color(.17,.18,.20); b.box(Vector3(-.014, .035, -.185), Vector3(.014, .075, .045), m, false); b.box(Vector3(-.012, .012, -.15), Vector3(.012, .036, .03), Color(.12,.12,.13), false); b.box(Vector3(-.013, -.075, -.02), Vector3(.013, .015, .032), Color(.24,.16,.10), false); b.box(Vector3(-.003, .075, -.18), Vector3(.003, .085, -.172), m, false); b.box(Vector3(-.010, .075, .03), Vector3(-.004, .085, .04), m, false); b.box(Vector3(.004, .075, .03), Vector3(.010, .085, .04), m, false)
static func _arm(b: B) -> void:                   # a right hand round a grip at the origin, sleeve towards the elbow
	var sk := Color(.62,.44,.33); var sl := Color(.25,.29,.20); b.blob(Vector3(.012, -.035, .035), Vector3(.032, .045, .04), sk, 1, 8, 5)
	for i in 4: b.tube(Vector3(.028, -.008 - i * .019, .012), Vector3(.022, -.010 - i * .019, -.028), .0105, .010, sk, 6); b.tube(Vector3(.022, -.010 - i * .019, -.028), Vector3(-.018, -.012 - i * .019, -.030), .010, .0085, sk, 6)
	b.tube(Vector3(-.004, .0, .045), Vector3(-.022, .014, .0), .012, .009, sk, 6); b.tube(Vector3(.022, -.055, .06), Vector3(.05, -.12, .14), .030, .036, sk, 8); b.tube(Vector3(.046, -.11, .13), Vector3(.15, -.30, .42), .046, .066, sl, 9)
```

#### file: openworld/scripts/world.gd
```gdscript
class_name World extends Node3D
## brings houses, things and trees close to the player to life and lets go of what is far
const CELL := 64.0
var data := {}
var objs: Array = []
var cells := {}              # Vector2i -> numbers of the objects in it
var shown := {}              # Vector2i -> Node3D
var wait := {}
var jobs := []
var live := {}               # object number -> body to bump into, only near the player
var trees := {}              # Vector2i -> [[kind, x, y, z, turn, size]]
var view := 300.0            # how far houses and trees are built
var near := 90.0             # nearer than this trees have all their leaves
var tick := 0
var grass: MultiMeshInstance3D

func _ready() -> void:
	Terrain.boot(); Kit.boot(); add_child(Terrain.new())
	data = JSON.parse_string(FileAccess.get_file_as_string("res://assets/world.json")); objs = data.objects
	for i in objs.size():
		var k := Vector2i(floori(objs[i][1] / CELL), floori(objs[i][2] / CELL))
		if not cells.has(k): cells[k] = []
		cells[k].append(i)
	_grass()

func xf(o: Array) -> Transform3D: return Transform3D(Basis(Vector3.UP, deg_to_rad(o[3])), Vector3(o[1], Terrain.h(o[1], o[2]), o[2]))
func town(i: int) -> Vector3: var t: Dictionary = data.towns[i]; return Vector3(t.x, Terrain.h(t.x, t.z), t.z)
func find(kind: String) -> Array: return objs.filter(func(o): return o[0] == kind)

func update(p: Vector3, now := false) -> void:
	tick += 1
	for j in jobs.duplicate(): if WorkerThreadPool.is_task_completed(j): WorkerThreadPool.wait_for_task_completion(j); jobs.erase(j)
	var c := Vector2i(floori(p.x / CELL), floori(p.z / CELL)); var n := ceili(view / CELL)
	for ring in n + 1: for z in range(-ring, ring + 1): for x in range(-ring, ring + 1):          # nearest first
		if maxi(absi(x), absi(z)) != ring: continue
		var k := c + Vector2i(x, z); if shown.has(k) or wait.has(k) or _far(k, p) > view: continue
		if now: _put(k, _make(k))
		elif wait.size() < 4: wait[k] = true; jobs.append(WorkerThreadPool.add_task(func(): _put.call_deferred(k, _make(k))))   # the mesh is made in a thread, only hanging it up happens here
	if tick % 20 == 0 or now:
		for k in shown.keys():
			var d := _far(k, p)
			if d > view + 60.0: shown[k].queue_free(); shown.erase(k); trees.erase(k)
			else: _detail(shown[k], d)
	if tick % 6 == 0 or now: _bodies(p)
func _exit_tree() -> void: for j in jobs: WorkerThreadPool.wait_for_task_completion(j)
func _far(k: Vector2i, p: Vector3) -> float:
	return Vector2(maxf(maxf(k.x * CELL - p.x, p.x - (k.x + 1) * CELL), 0.0), maxf(maxf(k.y * CELL - p.z, p.z - (k.y + 1) * CELL), 0.0)).length()

## runs in a thread: touch no node here
func _make(k: Vector2i) -> Dictionary:
	var org := Vector3(k.x * CELL, 0, k.y * CELL); var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES); var any := false
	for i in cells.get(k, []): var t := xf(objs[i]); t.origin -= org; st.append_from(Kit.meshes[objs[i][0]], 0, t); any = true
	return {org = org, mesh = st.commit() if any else null, trees = _grow(k)}
func _put(k: Vector2i, d: Dictionary) -> void:
	wait.erase(k); if shown.has(k): return
	var n := Node3D.new(); n.position = d.org; add_child(n); shown[k] = n; trees[k] = d.trees
	if d.mesh: var m := MeshInstance3D.new(); m.mesh = d.mesh; m.material_override = Kit.mat; n.add_child(m)     # all houses of a square: one draw
	var by := {}
	for t in d.trees:
		if not by.has(t[0]): by[t[0]] = []
		by[t[0]].append(Transform3D(Basis(Vector3.UP, t[4]).scaled(Vector3.ONE * t[5]), Vector3(t[1], t[2] - 0.08, t[3]) - d.org))
	for q in by:
		var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.mesh = Kit.meshes[q]; mm.instance_count = by[q].size(); for i in by[q].size(): mm.set_instance_transform(i, by[q][i])
		var m := MultiMeshInstance3D.new(); m.multimesh = mm; m.material_override = Kit.mat; m.set_meta("kind", q); n.add_child(m)
	_detail(n, 0.0 if G.main == null else _far(k, G.main.player.global_position))
func _detail(n: Node3D, d: float) -> void:
	for c in n.get_children():
		if not c.has_meta("kind"): continue
		var q: String = c.get_meta("kind"); if Kit.meshes.has(q + "_far"): c.multimesh.mesh = Kit.meshes[q + ("_far" if d > near else "")]
		c.visible = q != "bush" or d < near

## trees are not stored anywhere: the same square always grows the same trees, from its own number
func _grow(k: Vector2i) -> Array:
	var r := RandomNumberGenerator.new(); r.seed = hash(k); var out := []; var S := 9
	for iz in S: for ix in S:
		var x := (k.x + (ix + r.randf_range(.12, .88)) / S) * CELL; var z := (k.y + (iz + r.randf_range(.12, .88)) / S) * CELL; var a := r.randf(); var b := r.randf(); var turn := r.randf() * TAU; var size := r.randf_range(.8, 1.3)
		var y := Terrain.h(x, z); if y < 2.6: continue
		var m := Terrain.mask(x, z); if m.b > 0.12 or m.a > 0.75 or Terrain.normal(x, z).y < 0.78: continue
		if a < m.r * 0.62 + 0.015: out.append([("pine" if y > 34.0 or b > 0.82 else ("tree2" if b > 0.5 else "tree")), x, y, z, turn, size])
		elif a < 0.72 and b < 0.10 + m.r * 0.25: out.append(["bush", x, y, z, turn, size])
		elif a > 0.978: out.append(["rock", x, y, z, turn, size])
	return out

## solid things: a real body for houses and cars near the player, a push for trunks and stones
func _bodies(p: Vector3) -> void:
	var c := Vector2i(floori(p.x / CELL), floori(p.z / CELL)); var want := {}
	for z in range(-1, 2): for x in range(-1, 2): for i in cells.get(c + Vector2i(x, z), []): if Vector2(objs[i][1] - p.x, objs[i][2] - p.z).length() < 50.0: want[i] = true
	for i in want:
		if live.has(i) or not Kit.shapes.has(objs[i][0]): continue
		var b := StaticBody3D.new(); b.collision_layer = 1; b.collision_mask = 0; var s := CollisionShape3D.new(); s.shape = Kit.shapes[objs[i][0]]; b.add_child(s); b.transform = xf(objs[i]); add_child(b); live[i] = b
	for i in live.keys(): if not want.has(i): live[i].queue_free(); live.erase(i)
func push(p: Vector3, r: float) -> Vector3:
	var c := Vector2i(floori(p.x / CELL), floori(p.z / CELL))
	for z in range(-1, 2): for x in range(-1, 2):
		for t in trees.get(c + Vector2i(x, z), []):
			if not Kit.TRUNK.has(t[0]): continue
			var d := Vector2(p.x - t[1], p.z - t[3]); var R: float = Kit.TRUNK[t[0]] * t[5] + r; var L := d.length()
			if L < R and L > 0.001 and p.y - t[2] < 3.0: p.x = t[1] + d.x / L * R; p.z = t[3] + d.y / L * R
	return p

func _grass() -> void:
	var v := PackedVector3Array(); var ix := PackedInt32Array(); var r := RandomNumberGenerator.new(); r.seed = 5
	for i in 5: var a := r.randf() * TAU; var o := Vector3(r.randf_range(-.22, .22), 0, r.randf_range(-.22, .22)); var s := Vector3(cos(a), 0, sin(a)) * .035; var q := v.size(); v.append_array([o - s, o + s, o + Vector3(cos(a * 3.0) * .16, r.randf_range(.35, .75), sin(a * 3.0) * .16)]); ix.append_array([q, q + 1, q + 2])
	var ar := []; ar.resize(Mesh.ARRAY_MAX); ar[Mesh.ARRAY_VERTEX] = v; ar[Mesh.ARRAY_INDEX] = ix; var m := ArrayMesh.new(); m.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, ar)
	var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.mesh = m; mm.instance_count = 5000
	for i in 5000: mm.set_instance_transform(i, Transform3D(Basis(Vector3.UP, r.randf() * TAU).scaled(Vector3.ONE * r.randf_range(.7, 1.25)), Vector3(r.randf() * 36.0, 0, r.randf() * 36.0)))
	var mt := ShaderMaterial.new(); mt.shader = load("res://shaders/grass.gdshader"); mt.set_shader_parameter("htex", Terrain.htex); mt.set_shader_parameter("mtex", Terrain.mtex)
	grass = MultiMeshInstance3D.new(); grass.multimesh = mm; grass.material_override = mt; grass.custom_aabb = AABB(Vector3(-3000, -100, -3000), Vector3(6000, 600, 6000)); grass.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(grass)
```

#### file: openworld/scripts/player.gd
```gdscript
class_name Player extends CharacterBody3D
## first person: walking, looking, the gun in the hand
var m: Node
var cam: Camera3D
var yaw := 0.0
var pit := 0.0
var mv := Vector2.ZERO          # from the stick or the keys, -y is forward
var sprint := false
var fire := false
var aim := false
var dead := false
var vy := 0.0
var ground := true
var spd := 0.0
var cd := 0.0
var rel := 0.0
var noise := 0.0                # how loud, the dead hear it
var stride := 0.0
var fell := 0.0
var shake := 0.0
var since_hit := 99.0
var torch: SpotLight3D
var hands: Node3D
var kick := 0.0
var aimk := 0.0
var bob := 0.0
var camy := 0.0
var p0 := Vector3.ZERO
var p1 := Vector3.ZERO
var kc := KinematicCollision3D.new()

func _ready() -> void:
	collision_layer = 2; collision_mask = 1; floor_max_angle = deg_to_rad(52); floor_snap_length = 0.35; safe_margin = 0.02
	var c := CollisionShape3D.new(); var s := CapsuleShape3D.new(); s.radius = 0.28; s.height = 1.7; c.shape = s; c.position.y = 0.87; add_child(c)
	cam = Camera3D.new(); cam.near = 0.05; cam.far = 3600.0; cam.fov = 72.0; cam.top_level = true; add_child(cam); cam.current = true
	torch = SpotLight3D.new(); torch.spot_range = 40.0; torch.spot_angle = 30.0; torch.light_energy = 14.0; torch.light_cull_mask = 1; torch.spot_attenuation = 0.7; torch.light_color = Color(1, 0.95, 0.82); torch.position = Vector3(0.18, -0.05, 0.0); torch.visible = false; cam.add_child(torch)
	hands = Node3D.new(); cam.add_child(hands)
	# the thing in the hand gets its own lens and its own depth, so it never pokes into a wall and never looks stretched
	var mt := StandardMaterial3D.new(); mt.vertex_color_use_as_albedo = true; mt.roughness = 0.7; mt.use_z_clip_scale = true; mt.z_clip_scale = 0.35; mt.use_fov_override = true; mt.fov_override = 56.0; mt.cull_mode = BaseMaterial3D.CULL_DISABLED
	for k in ["gun", "arm", "arm"]:
		var i := MeshInstance3D.new(); i.mesh = Kit.meshes[k]; i.material_override = mt; i.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; i.extra_cull_margin = 4.0; i.layers = 2; hands.add_child(i)
	hands.get_child(2).transform = Transform3D(Basis(Vector3(0, 0, 1), 0.35).scaled(Vector3(-1, 1, 1)), Vector3(-0.012, -0.014, 0.008))      # the left hand is the right one in the mirror

func put(p: Vector3, y := 0.0) -> void:
	global_position = Vector3(p.x, maxf(p.y, Terrain.h(p.x, p.z)), p.z); yaw = y; pit = 0.0; vy = 0.0; velocity = Vector3.ZERO; p0 = global_position; p1 = p0; camy = p0.y; reset_physics_interpolation()
func eye() -> Vector3: return cam.global_position
func fwd() -> Vector3: return -cam.global_basis.z
func look(d: Vector2) -> void:
	var k: float = 0.0042 * G.cfg.sens * (0.55 if aim else 1.0); yaw = wrapf(yaw - d.x * k, -PI, PI); pit = clampf(pit - d.y * k, -1.45, 1.45)

## door sills, kerbs, stairs: lift, go forward, set down again
func _step_up(v: Vector3, dt: float) -> void:
	var mo := Vector3(v.x, 0, v.z) * dt; if mo.length() < 0.002: return
	var t := global_transform; if not test_move(t, mo, kc, 0.001) or kc.get_normal().y > 0.6: return
	t.origin += Vector3(0, 0.46, 0) if not test_move(t, Vector3(0, 0.46, 0), kc, 0.001) else kc.get_travel()
	var f := mo.normalized() * maxf(mo.length(), 0.09); if test_move(t, f, null, 0.001): return
	t.origin += f; if not test_move(t, Vector3(0, -0.62, 0), kc, 0.001) or kc.get_normal().y < 0.62: return
	var y := t.origin.y + kc.get_travel().y; if y > global_position.y + 0.02: global_position = Vector3(t.origin.x, y, t.origin.z)

func _physics_process(dt: float) -> void:
	if m.state != "play" or m.paused or dead: return
	p0 = global_position; noise = maxf(0.0, noise - dt * 0.9); since_hit += dt
	var f := mv.length(); var run := sprint and f > 0.5 and mv.y < 0.2 and not aim and G.stam > 1.0; var sp := 0.0
	if f > 0.08: sp = (5.6 if run else (2.0 if aim else 3.5)) * clampf((f - 0.08) * 1.2, 0.3, 1.0) * (0.78 if mv.y > 0.3 else 1.0)
	G.stam = clampf(G.stam + dt * (-8.0 if run and spd > 4.0 else 12.0), 0.0, 100.0); if G.stam <= 1.0: sprint = false
	var dir := Vector3(mv.x, 0, mv.y).rotated(Vector3.UP, yaw) / maxf(f, 0.01)
	var hv := Vector3(velocity.x, 0, velocity.z).move_toward(dir * sp, dt * (18.0 if ground else 7.0))
	if not ground: vy -= 18.0 * dt
	velocity = Vector3(hv.x, vy, hv.z); if ground and sp > 0.0: _step_up(hv, dt)
	move_and_slide()
	var p: Vector3 = m.world.push(global_position, 0.28); p = m.zombies.push(p, 0.45); var h := Terrain.h(p.x, p.z); var on := is_on_floor()
	if h < -1.0: p.x = p0.x; p.z = p0.z; h = Terrain.h(p.x, p.z)               # the sea is the edge of the world
	if p.y <= h + 0.02 or (ground and vy <= 0.0 and p.y < h + 0.35 and not on): p.y = h; on = true
	if on:
		if fell > 6.0: m.hurt((fell - 5.5) * 9.0, p)
		elif fell > 0.8: Sfx.play("step", 0.0, 0.7)
		vy = 0.0; fell = 0.0
	else: fell += maxf(0.0, p0.y - p.y)
	global_position = p; ground = on; p1 = p; spd = Vector2(p.x - p0.x, p.z - p0.z).length() / dt
	if ground and spd > 0.5:
		var s0 := stride; stride += spd * dt / (1.5 if spd < 4.4 else 2.3); if int(s0 * 2.0) != int(stride * 2.0): Sfx.play("step", -10.0 if spd < 4.4 else -5.0); noise = maxf(noise, 0.55 if spd > 4.4 else 0.25)
func jump() -> void: if ground and G.stam > 8.0 and not dead: vy = 6.2; ground = false; G.stam -= 8.0

func _process(dt: float) -> void:
	if m.state != "play": return
	cd -= dt; if rel > 0.0: rel -= dt; if rel <= 0.0: var k := mini(D.GUN.mag - G.mag, G.n("ammo")); G.take("ammo", k); G.mag += k
	if fire and not dead and not m.paused: shoot()
	# the camera runs between two physics steps, else walking looks like shivering on a 90 or 120 Hz screen
	var gp := p0.lerp(p1, Engine.get_physics_interpolation_fraction()); camy = clampf(lerpf(camy, gp.y, 1.0 - exp(-dt * 16.0)), gp.y - 0.5, gp.y + 0.5)
	bob = lerpf(bob, clampf(spd / 3.4, 0.0, 1.0) if ground else 0.0, 1.0 - exp(-dt * 8.0)); var ph := stride * TAU; aimk = move_toward(aimk, 1.0 if aim and rel <= 0.0 else 0.0, dt * 7.0)
	kick = lerpf(kick, 0.0, 1.0 - exp(-dt * 11.0)); shake = move_toward(shake, 0.0, dt * 2.6); var sh := Vector3(randf() - 0.5, randf() - 0.5, 0.0) * shake * 0.05
	var b := Basis.from_euler(Vector3(pit, yaw, -sin(ph) * 0.005 * bob)); var up := 1.62 if not dead else 0.35
	cam.global_transform = Transform3D(b, Vector3(gp.x, camy + up, gp.z) + b * Vector3(sin(ph) * 0.016, -cos(ph * 2.0) * 0.018, 0) * bob + sh); cam.fov = lerpf(72.0, 55.0, aimk)
	RenderingServer.global_shader_parameter_set("cam_g", cam.global_position)
	var r := sin(clampf(rel / D.GUN.reload, 0.0, 1.0) * PI); var hip := Vector3(0.15, -0.155, -0.48); var ads := Vector3(0.0, -0.089, -0.42)
	hands.transform = Transform3D(Basis.from_euler(Vector3(kick * 2.6 - r * 0.7, 0.05 * (1.0 - aimk), r * 0.5)), hip.lerp(ads, aimk) + Vector3(sin(ph) * 0.006, -absf(cos(ph)) * 0.008, 0) * bob * (1.0 - aimk * 0.8) + Vector3(0, -0.10 * r, kick * 0.9)); hands.visible = not dead
	torch.visible = G.lit and not dead

func reload() -> void: if rel <= 0.0 and G.mag < D.GUN.mag and G.n("ammo") > 0: rel = D.GUN.reload; Sfx.play("reload")
func shoot() -> void:
	if cd > 0.0 or rel > 0.0: return
	cd = D.GUN.rate
	if G.mag <= 0:
		Sfx.play("empty"); fire = false; reload(); return
	G.mag -= 1; noise = 2.2; kick = 0.06; pit = minf(1.45, pit + D.GUN.recoil); yaw += randf_range(-0.5, 0.5) * D.GUN.recoil; Sfx.play("shot", 0.0)
	var d := fwd(); var s := deg_to_rad(D.GUN.spread * (0.35 if aim else 1.0) * (1.0 + spd * 0.25)); d = (d + cam.global_basis.x * randfn(0, s) * 0.5 + cam.global_basis.y * randfn(0, s) * 0.5).normalized()
	m.bullet(eye(), d); m.fx.flash(cam.global_transform * Vector3(0.10, -0.06, -0.7))
```
