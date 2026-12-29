---
name: game-maker-3d-worlds
description: Tested Godot starters for a block world like the famous digging and building games (endless land, caves, trees, digging, placing, crafting, saving) and for a car race with five computer drivers, drift and boost. Part of the game-maker skill, needs kit.md.
---

# 3D worlds made by code: blocks and roads

Part of the skill `game-maker`. Needs `kit.md` unpacked into the same folder.

## `blocks.gd`, the block world

- The land is made of **columns of 16 x 16 x 48 numbers**. The same seed always gives the same land, so only what the player changed is saved (`edits`).
- **Only faces that touch air become triangles.** A thread builds one column at a time, nearest first; the game never waits.
- **No physics bodies.** Walking tests the numbers directly (`_free`), one direction after the other. That is faster than thousands of boxes and never gets stuck on an edge.
- Digging takes time by hardness, a pick makes it three times faster, one block high steps are climbed by themselves (thumbs like that).
- To grow it: new blocks are one entry in the `enum`, `NAME`, `COL` and `HARD`. New recipes are one line in `RECIPES`. For pictures on the blocks put them into one texture and give each corner its place in it. Enemies at night can use `_free` for walking and `_look` for seeing. `SEE = 4` shows 64 m; more costs memory and triangles with the square.
- Own name, own blocks, own look: the idea of digging and building is free, the famous game's textures, creatures and name are not.

## `race.gd`, the car race

- **The road is a list of points.** A new track is a new list; road, edge stones, map, computer drivers and laps follow from it.
- **Cars follow simple rules** instead of wheel physics: speed, turning that needs speed, sliding, less grip on grass (`_drive`). This feels right with thumbs and always gives the same result.
- **Where on the road is the car?** It looks only a few metres round its last place. So nobody can cut across the field and gain half a lap.
- **Computer drivers** look ahead, farther when they are fast, and slow down before bends. Behind the player they get up to 12 % faster, in front up to 10 % slower, so the race stays close.
- **Speed is a feeling:** wider picture when faster, wind bits, near things beside the road.
- For boats, sleds, hover craft change the numbers in `_drive`. For flying add `pitch` and let `p.y` be free. For real cars in an open world see `growing.md`.

## Code

#### file: kit/games/blocks.gd
```gdscript
extends Game3D
## a world of blocks: dig, collect, build, craft. The world is made of columns of 16 x 16 x 48 numbers; only faces that touch air become triangles. No physics bodies: walking tests the numbers directly
const CW := 16; const CH := 48; const SEE := 4           # columns seen in each direction (4 = 64 m)
enum {AIR, GRASS, DIRT, STONE, WOOD, LEAF, SAND, WATER, COAL, IRON, PLANK, LAMP}
const NAME := ["", "Grass", "Dirt", "Stone", "Wood", "Leaves", "Sand", "Water", "Coal", "Iron", "Planks", "Lamp"]
const COL := [Color.BLACK, Color(0.42, 0.66, 0.28), Color(0.50, 0.36, 0.24), Color(0.52, 0.52, 0.54), Color(0.40, 0.28, 0.18), Color(0.24, 0.46, 0.18), Color(0.85, 0.78, 0.55), Color(0.22, 0.48, 0.72), Color(0.25, 0.25, 0.27), Color(0.72, 0.58, 0.48), Color(0.72, 0.54, 0.34), Color(1.0, 0.90, 0.60)]
const HARD := [0, 0.4, 0.4, 1.3, 0.8, 0.2, 0.4, 0, 1.6, 2.0, 0.7, 0.3]      # seconds to dig by hand
const RECIPES := [[PLANK, 4, {WOOD: 1}], [LAMP, 4, {COAL: 1, WOOD: 1}], ["pick", 1, {PLANK: 3, STONE: 3}]]
const GOALS := [["Gather 4 Wood. Face a tree and hold Mine.", WOOD, 4], ["Craft 4 Planks from the Craft menu.", PLANK, 4], ["Mine 6 Stone below the surface.", STONE, 6], ["Craft a Pickaxe to mine 3x faster.", "pick", 1], ["Place 10 blocks to build your first shelter.", "placed", 10]]
const SIDES := [[Vector3i(0, 1, 0), [Vector3(0, 1, 0), Vector3(1, 1, 0), Vector3(1, 1, 1), Vector3(0, 1, 1)], 1.0], [Vector3i(0, -1, 0), [Vector3(0, 0, 1), Vector3(1, 0, 1), Vector3(1, 0, 0), Vector3(0, 0, 0)], 0.5], [Vector3i(1, 0, 0), [Vector3(1, 1, 1), Vector3(1, 1, 0), Vector3(1, 0, 0), Vector3(1, 0, 1)], 0.8], [Vector3i(-1, 0, 0), [Vector3(0, 1, 0), Vector3(0, 1, 1), Vector3(0, 0, 1), Vector3(0, 0, 0)], 0.8], [Vector3i(0, 0, 1), [Vector3(0, 1, 1), Vector3(1, 1, 1), Vector3(1, 0, 1), Vector3(0, 0, 1)], 0.9], [Vector3i(0, 0, -1), [Vector3(1, 1, 0), Vector3(0, 1, 0), Vector3(0, 0, 0), Vector3(1, 0, 0)], 0.7]]
var seed_ := 1
var hills := FastNoiseLite.new()
var caves := FastNoiseLite.new()
var cols := {}                   # Vector2i -> PackedByteArray, index x + z * 16 + y * 256
var pics := {}                   # Vector2i -> MeshInstance3D
var dirty := {}                  # columns whose picture is old
var edits := {}                  # Vector3i -> block: only what the player changed is saved
var jobs := {}                   # columns that a thread is drawing
var me := Vector3(8.5, 40, 8.5)  # the feet
var v := Vector3.ZERO
var floor_ := false
var bag := {}
var hand := 0                    # which block of the bag is held
var dig := 0.0
var target := {}
var goal := 0
var menu_on := false
var frame: MeshInstance3D
var day := 0.25
var block_mat: ShaderMaterial

func title() -> String: return "Blockland"
func help() -> String: return "Hold Mine to break blocks. Tap Place to build. Progress saves automatically."
func info() -> String: return "%s     %s" % [GOALS[goal][0] if goal < GOALS.size() else "Build freely", "   ".join(bag.keys().map(func(k): return "%s %d" % [NAME[k] if k is int else str(k).capitalize(), bag[k]]))]
func progress() -> float: return goal * 100.0 + score
func testing() -> bool: return not OS.get_cmdline_user_args().is_empty()
func setup() -> void:
	pad.setup(true, true, [["dig", "Mine", KEY_F], ["jump", "Jump", KEY_SPACE], ["place", "Place", KEY_E], ["next", "Swap", KEY_Q], ["craft", "Craft", KEY_C]])
	var d := {} if testing() else G.read("blocks"); seed_ = d.get("seed", rng.randi() % 100000 if not testing() else 7); if d.has("edits"): edits = d.edits; bag = d.bag; goal = d.goal; me = d.me; day = d.day
	hills.seed = seed_; hills.frequency = 0.012; hills.fractal_octaves = 4; caves.seed = seed_ + 1; caves.frequency = 0.05
	block_mat = ShaderMaterial.new(); block_mat.shader = Shader.new(); block_mat.shader.code = "shader_type spatial; render_mode specular_disabled; varying vec3 p; varying vec3 m; void vertex() { p = VERTEX; m = NORMAL; } float h(vec3 q) { return fract(sin(dot(q, vec3(12.9, 78.2, 37.7))) * 43758.5); } void fragment() { float g = h(floor(p * 8.0 - m * 0.05)); ALBEDO = COLOR.rgb * (0.86 + 0.28 * g); ROUGHNESS = 1.0; }"
	for x in range(-1, 2): for z in range(-1, 2): _column(Vector2i(x, z)); _draw_column(Vector2i(x, z), false)
	if not d.has("me"): me.y = top(8, 8) + 1.0
	frame = MeshInstance3D.new()
	var im := ImmediateMesh.new()
	im.surface_begin(Mesh.PRIMITIVE_LINES)
	for a in [0, 1]:
		for b in [0, 1]:
			for e in [[Vector3(0, a, b), Vector3(1, a, b)], [Vector3(a, 0, b), Vector3(a, 1, b)], [Vector3(a, b, 0), Vector3(a, b, 1)]]:
				for q in e:
					im.surface_add_vertex(q * 1.01 - Vector3.ONE * 0.005)
	im.surface_end(); frame.mesh = im; var k := StandardMaterial3D.new(); k.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; k.albedo_color = Color.BLACK; frame.material_override = k; add_child(frame); sun.shadow_enabled = false
func save() -> void: if not testing(): G.write("blocks", {seed = seed_, edits = edits, bag = bag, goal = goal, me = me, day = day})
func _exit_tree() -> void:
	for j in jobs.values():
		WorkerThreadPool.wait_for_task_completion(j)
	jobs.clear()
	save()
func height(x: int, z: int) -> int: return clampi(int(18.0 + hills.get_noise_2d(x, z) * 16.0), 3, 40)
func tree_at(x: int, z: int) -> bool: return posmod(hash(Vector3i(x, z, seed_)), 90) == 0 and height(x, z) > 15
func _column(c: Vector2i) -> void:                          # the numbers of one column, always the same for the same seed
	if cols.has(c): return
	var b := PackedByteArray(); b.resize(CW * CW * CH)
	for x in CW: for z in CW:
		var wx := c.x * CW + x; var wz := c.y * CW + z; var h := height(wx, wz)
		for y in maxi(h, 14) + 1:
			var k := AIR; if y > h: k = WATER
			elif y == h: k = SAND if h < 16 else GRASS
			elif y > h - 4: k = SAND if h < 16 else DIRT
			else:
				k = STONE
				if y > 1 and caves.get_noise_3d(wx, y * 1.5, wz) > 0.38:
					k = AIR
				elif posmod(hash(Vector3i(wx, y, wz)), 40) == 0: k = COAL if y > 8 else IRON
			b[x + z * CW + y * 256] = k
	for x in range(-2, CW + 2): for z in range(-2, CW + 2):     # trees reach into the next column, so look a little over the edge
		var wx := c.x * CW + x; var wz := c.y * CW + z; if not tree_at(wx, wz): continue
		var h := height(wx, wz)
		for dy in range(1, 8): for dx in range(-2, 3): for dz in range(-2, 3):
			var px := x + dx; var pz := z + dz; if px < 0 or pz < 0 or px >= CW or pz >= CW or h + dy >= CH: continue
			var i := px + pz * CW + (h + dy) * 256
			if dx == 0 and dz == 0 and dy < 6: b[i] = WOOD
			elif dy > 3 and absi(dx) + absi(dz) + maxi(0, dy - 5) < 4 and b[i] == AIR: b[i] = LEAF
	cols[c] = b
	for e in edits: if Vector2i(floori(e.x / float(CW)), floori(e.z / float(CW))) == c: b[posmod(e.x, CW) + posmod(e.z, CW) * CW + e.y * 256] = edits[e]
	cols[c] = b
func at(p: Vector3i) -> int:
	if p.y < 0: return STONE
	if p.y >= CH: return AIR
	var c := Vector2i(floori(p.x / float(CW)), floori(p.z / float(CW))); if not cols.has(c): return STONE
	return cols[c][posmod(p.x, CW) + posmod(p.z, CW) * CW + p.y * 256]
func top(x: int, z: int) -> int:
	for y in range(CH - 1, 0, -1):
		if at(Vector3i(x, y, z)) not in [AIR, LEAF, WATER]:
			return y
	return 0
func put(p: Vector3i, k: int) -> void:
	var c := Vector2i(floori(p.x / float(CW)), floori(p.z / float(CW))); if not cols.has(c) or p.y < 1 or p.y >= CH: return
	cols[c][posmod(p.x, CW) + posmod(p.z, CW) * CW + p.y * 256] = k; edits[p] = k; dirty[c] = true
	for d in [Vector2i(1, 0), Vector2i(-1, 0), Vector2i(0, 1), Vector2i(0, -1)]: if (posmod(p.x, CW) == (CW - 1 if d.x > 0 else 0) and d.x != 0) or (posmod(p.z, CW) == (CW - 1 if d.y > 0 else 0) and d.y != 0): dirty[c + d] = true
## from numbers to triangles. Runs in a thread on copies, so the game never waits for it
static func build(b: PackedByteArray, near: Array, c: Vector2i) -> Array:
	var vs := PackedVector3Array(); var ns := PackedVector3Array(); var cs := PackedColorArray(); var ix := PackedInt32Array()
	for i in b.size():
		var k := b[i]; if k == AIR: continue
		var x := i & 15; var z := (i >> 4) & 15; var y := i >> 8
		for s in SIDES:
			var q: Vector3i = Vector3i(x, y, z) + s[0]; var o := STONE
			if q.y >= CH: o = AIR
			elif q.y < 0: o = STONE
			elif q.x < 0: o = near[0][15 + q.z * 16 + q.y * 256] if near[0].size() > 0 else STONE
			elif q.x > 15: o = near[1][q.z * 16 + q.y * 256] if near[1].size() > 0 else STONE
			elif q.z < 0: o = near[2][q.x + 240 + q.y * 256] if near[2].size() > 0 else STONE
			elif q.z > 15: o = near[3][q.x + q.y * 256] if near[3].size() > 0 else STONE
			else: o = b[q.x + q.z * 16 + q.y * 256]
			if o != AIR and not (o == WATER and k != WATER): continue
			var n := vs.size(); var kc: Color = COL[k] * s[2]; var dark := clampf(0.45 + y * 0.03, 0.45, 1.0); kc = Color(kc.r * dark, kc.g * dark, kc.b * dark) if k != LAMP else COL[LAMP]
			for p in s[1]: vs.append(Vector3(x, y - (0.12 if k == WATER and p.y > 0.5 else 0.0), z) + p); ns.append(Vector3(s[0])); cs.append(kc)
			ix.append_array([n, n + 1, n + 2, n, n + 2, n + 3])
	var a := []; a.resize(Mesh.ARRAY_MAX); a[Mesh.ARRAY_VERTEX] = vs; a[Mesh.ARRAY_NORMAL] = ns; a[Mesh.ARRAY_COLOR] = cs; a[Mesh.ARRAY_INDEX] = ix; return a
func _draw_column(c: Vector2i, thread := true) -> void:
	dirty.erase(c); var near := []; for d in [Vector2i(-1, 0), Vector2i(1, 0), Vector2i(0, -1), Vector2i(0, 1)]: near.append(cols.get(c + d, PackedByteArray()))
	if not thread: _show(c, build(cols[c], near, c)); return
	var b: PackedByteArray = cols[c]; jobs[c] = WorkerThreadPool.add_task(func(): _show.call_deferred(c, build(b, near, c)))
func _show(c: Vector2i, a: Array) -> void:
	if jobs.has(c): WorkerThreadPool.wait_for_task_completion(jobs[c]); jobs.erase(c)
	if not is_inside_tree() or a[Mesh.ARRAY_VERTEX].size() == 0: return
	if not pics.has(c): var m := MeshInstance3D.new(); m.position = Vector3(c.x * CW, 0, c.y * CW); m.material_override = block_mat; add_child(m); pics[c] = m
	var am := ArrayMesh.new(); am.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, a); pics[c].mesh = am
func _stream() -> void:                                     # one new column a step, nearest first. Changed ones at once
	var c := Vector2i(floori(me.x / CW), floori(me.z / CW)); for k in dirty.keys(): if not jobs.has(k) and pics.has(k): _draw_column(k)
	if jobs.size() > 2: return
	for r in SEE + 1: for x in range(-r, r + 1): for z in range(-r, r + 1):
		if maxi(absi(x), absi(z)) != r: continue
		var k := c + Vector2i(x, z); if pics.has(k) or jobs.has(k): continue
		for d in [Vector2i.ZERO, Vector2i(1, 0), Vector2i(-1, 0), Vector2i(0, 1), Vector2i(0, -1)]: if not cols.has(k + d): _column(k + d); return
		_draw_column(k); return
	for k in pics.keys(): if maxi(absi(k.x - c.x), absi(k.y - c.y)) > SEE + 2: pics[k].queue_free(); pics.erase(k); return
func _free(p: Vector3) -> bool:                             # may a body of 0.6 x 1.75 stand here?
	for y in [0.0, 0.9, 1.7]: for x in [-0.28, 0.28]: for z in [-0.28, 0.28]: if at(Vector3i((p + Vector3(x, y, z)).floor())) not in [AIR, WATER]: return false
	return true
func _look() -> Dictionary:                                 # walk along the view until a block is met
	var a := cam.global_position; var f := -cam.global_basis.z; var last := Vector3i(a.floor())
	for i in 100:
		var p := Vector3i((a + f * i * 0.05).floor())
		if p != last:
			if at(p) not in [AIR, WATER]:
				return {p = p, free = last}
			last = p
	return {}
func give(k, n: int) -> void: bag[k] = bag.get(k, 0) + n; if bag[k] <= 0: bag.erase(k)
func _craft_box(i: int) -> Rect2: return Rect2(cam.get_viewport().get_visible_rect().size * 0.5 + Vector2(-260, -130 + i * 84), Vector2(520, 72))
func can(r: Array) -> bool: return r[2].keys().all(func(k): return bag.get(k, 0) >= r[2][k])
func step(dt: float) -> void:
	_stream(); day = fmod(day + dt / 600.0, 1.0); var light := clampf(sin(day * TAU) * 1.6 + 0.6, 0.10, 1.0); sun.light_energy = 0.9 * light; env.ambient_light_energy = 0.12 + 0.45 * light; env.background_energy_multiplier = light; env.fog_light_energy = light; sun.rotation.x = -0.4 - sin(day * PI) * 0.8
	if pad.just("craft"): menu_on = not menu_on
	if menu_on:
		for t in pad.taps:
			for i in RECIPES.size():
				if not _craft_box(i).has_point(t) or not can(RECIPES[i]): continue
				for k in RECIPES[i][2]: give(k, -RECIPES[i][2][k])
				give(RECIPES[i][0], RECIPES[i][1]); Sfx.play("coin")
		return
	turn_view(); var d := stick_dir() * 4.6; var wet := at(Vector3i((me + Vector3(0, 0.6, 0)).floor())) == WATER; v.x = move_toward(v.x, d.x, dt * 40.0); v.z = move_toward(v.z, d.z, dt * 40.0); v.y = maxf(v.y - dt * (8.0 if wet else 24.0), -3.0 if wet else -40.0)
	if pad.just("jump") and floor_: v.y = 8.2
	elif pad.held.has("jump") and wet: v.y = 3.5
	for a in 3:                                              # one direction after the other, as in 2D
		var m := Vector3.ZERO; m[a] = v[a] * dt
		if _free(me + m):
			me += m
			if a == 1:
				floor_ = false
		elif a == 1:
			floor_ = v.y < 0.0; v.y = 0.0
			if floor_ and _free(Vector3(me.x, roundf(me.y), me.z)): me.y = roundf(me.y)
		elif floor_ and pad.move.length() > 0.5 and _free(me + m + Vector3(0, 1.05, 0)): v.y = 7.6; floor_ = false       # climbs one block by itself: easier with thumbs
		else: v[a] = 0.0
	if me.y < -10.0: me.y = CH
	cam.global_transform = Transform3D(Basis.from_euler(Vector3(pit, yaw, 0)), me + Vector3(0, 1.6, 0))
	var t := _look(); if t and target and t.p != target.p: dig = 0.0
	target = t if t and Vector3(t.p).distance_to(me) < 6.0 else {}; frame.visible = not target.is_empty(); if target: frame.position = Vector3(target.p)
	if target and pad.held.has("dig"):
		var k := at(target.p); dig += dt * (3.0 if bag.has("pick") else 1.0) / HARD[k]; if fmod(time, 0.22) < dt: Sfx.play("hit", 1.4, -12.0)
		if dig >= 1.0: dig = 0.0; put(target.p, AIR); give(k if k != GRASS else DIRT, 1); score += 1; Sfx.play("pop"); burst(Vector3(target.p) + Vector3.ONE * 0.5, COL[k], 14, 2.5)
	else: dig = 0.0
	var blocks := bag.keys().filter(func(k): return k is int); if blocks.size() > 0: hand = posmod(hand + (1 if pad.just("next") else 0), blocks.size())
	if pad.just("place") and target and blocks.size() > 0:
		var p: Vector3i = target.free; put(p, blocks[hand]); if _free(me): give(blocks[hand], -1); give("placed", 1); Sfx.play("place")
		else: put(p, AIR)                                    # never build a block into yourself
	if goal < GOALS.size() and bag.get(GOALS[goal][1], 0) >= GOALS[goal][2]: goal += 1; score += 50; say("New Objective: " + GOALS[goal][0] if goal < GOALS.size() else "All objectives complete. The world is yours.", 4.0); Sfx.play("win")
	if fmod(time, 20.0) < dt: save()
func bot(dt: float) -> void:
	if goal >= GOALS.size():
		if time > 60.0: end(true)
		return
	pad.held.erase("dig"); pad.move = Vector2.ZERO; var want = GOALS[goal][1]; var now := fmod(time, 0.5) < dt
	if want is String and want == "placed":
		_face(me + Vector3(0.01, -1, 0))                         # jump and put a block under the feet: a tower
		if floor_: pad.press("jump")
		elif v.y < 1.5 and v.y > -3.0: pad.press("place")
		if fmod(time, 1.7) < dt: pad.press("next")
	elif want is int and want != PLANK: _bot_dig(want)
	else:
		var i := 0 if want is int or bag.get(PLANK, 0) < 3 else 2
		if bag.get(want, 0) < GOALS[goal][2] and not can(RECIPES[i]) and not menu_on: _bot_dig(WOOD if i == 0 else STONE)
		elif now and menu_on and can(RECIPES[i]) and bag.get(want, 0) < GOALS[goal][2]: pad.taps.append(_craft_box(i).get_center())
		elif now: pad.press("craft")
func _face(p: Vector3) -> float:
	var q := p - cam.global_position
	var a := angle_difference(yaw, atan2(-q.x, -q.z))
	var b := atan2(q.y, Vector2(q.x, q.z).length()) - pit
	pad.look = Vector2(-clampf(a, -0.15, 0.15), -clampf(b, -0.15, 0.15)) / 0.0045
	return absf(a) + absf(b)
var _aim := Vector3i.ZERO
func _bot_dig(k: int) -> void:                              # the nearest block of this kind, looked up twice a second. Stone: straight down
	if k != STONE and (at(_aim) != k or fmod(time, 3.0) < 0.017):
		if fmod(time, 0.5) > 0.017: return
		var bd := 999.0; var o := Vector3i(me.floor())
		for x in range(-14, 15): for z in range(-14, 15): for y in range(-3, 7):
			var p := o + Vector3i(x, y, z)
			if at(p) == k and Vector3(p).distance_to(me + Vector3(0, 1, 0)) < bd: bd = Vector3(p).distance_to(me + Vector3(0, 1, 0)); _aim = p
	if k == STONE or at(_aim) != k:
		var m := Basis(Vector3.UP, -yaw) * (Vector3(floorf(me.x) + 0.5, 0, floorf(me.z) + 0.5) - Vector3(me.x, 0, me.z))      # stand in the middle of the block, or the edge of the next one holds you
		_face(me + Vector3(0.01, -1, 0)); pad.press("dig"); pad.move = Vector2(m.x, m.z) * 2.0 if k == STONE else Vector2(0, -1); return
	var c := Vector3(_aim) + Vector3.ONE * 0.5; var off := _face(c)
	pad.move = Vector2(0, -1) if Vector2(c.x - me.x, c.z - me.z).length() > 2.0 else Vector2.ZERO
	if off < 0.2: pad.press("dig")                            # leaves that hang in between are dug away too
func overlay(c: Control) -> void:
	crosshair(c); if dig > 0.0: bar(c, Rect2(c.size * 0.5 + Vector2(-40, 26), Vector2(80, 10)), dig, Color.WHITE)
	var l := bag.keys().filter(func(k): return k is int); var o := Vector2(c.size.x * 0.5 - l.size() * 32.0, c.size.y - 74)
	for i in l.size():
		var r := Rect2(o + Vector2(i * 64, 0), Vector2(58, 58))
		c.draw_rect(r, Color(0, 0, 0, 0.45))
		c.draw_rect(r.grow(-10), COL[l[i]])
		if i == hand:
			c.draw_rect(r, Color.WHITE, false, 3.0)
		label(c, r.end - Vector2(14, 6), str(bag[l[i]]), 18)
	if menu_on:
		for i in RECIPES.size():
			var r := _craft_box(i)
			var q: Array = RECIPES[i]
			c.draw_rect(r, Color(0.12, 0.13, 0.18, 0.95))
			c.draw_rect(r, Color.GOLD if can(q) else Color(1, 1, 1, 0.2), false, 2.0)
			label(c, r.get_center() + Vector2(0, 8), "%d %s  =  %s" % [q[1], NAME[q[0]] if q[0] is int else q[0].capitalize(), " + ".join(q[2].keys().map(func(k): return "%d %s" % [q[2][k], NAME[k]]))], 24, Color.WHITE if can(q) else Color(1, 1, 1, 0.45))
```

#### file: kit/games/race.gd
```gdscript
extends Game3D
## a circuit with five other cars. The road is a closed curve through a few points; cars are moved by simple rules, not by wheel physics: that is what feels right on a phone
const POINTS := [Vector3(0, 0, 0), Vector3(70, 0, -10), Vector3(120, 2, 30), Vector3(110, 5, 90), Vector3(60, 3, 100), Vector3(40, 0, 60), Vector3(0, 0, 55), Vector3(-30, 0, 100), Vector3(-85, 4, 95), Vector3(-100, 5, 40), Vector3(-60, 1, 0)]
const WIDE := 13.0; const LAPS := 3; const TOP := 38.0
class Car:
	var n: Node3D; var p := Vector3.ZERO; var yaw := 0.0; var speed := 0.0; var slip := 0.0; var at := 0.0; var way := 0.0; var top := TOP; var line := 0.0; var wheel := []; var done := 0.0; var steer := 0.0
var road := Curve3D.new()
var cars: Array[Car] = []
var me: Car
var count := 3.5
var place := 1
var boost := 1.0

func title() -> String: return "Race"
func help() -> String: return "Finish in the top 3. Drift through corners to charge your Boost."
func info() -> String: return "Position %d / %d     Lap %d / %d     %d km/h" % [place, cars.size(), clampi(int(me.way / road.get_baked_length()) + 1, 1, LAPS), LAPS, me.speed * 3.6]
func progress() -> float: return me.way
func setup() -> void:
	pad.setup(true, false, [["gas", "Gas", KEY_W], ["drift", "Drift", KEY_SPACE], ["boost", "Boost", KEY_E], ["brake", "Brake", KEY_S]])
	for i in POINTS.size() + 1: var a: Vector3 = POINTS[i % POINTS.size()]; var h: Vector3 = (POINTS[(i + 1) % POINTS.size()] - POINTS[(i - 1 + POINTS.size()) % POINTS.size()]) * 0.2; road.add_point(a, -h, h)
	road.bake_interval = 1.0; _road_mesh(); show_mesh([["box", Vector3(0, -3.0, 40), Vector3(900, 2, 900), Color(0.30, 0.42, 0.20)]])
	var trees := []
	for i in 420:
		var p := Vector3(rng.randf_range(-190, 210), -2.0, rng.randf_range(-100, 190))
		if road.get_closest_point(p).distance_to(p) > WIDE * 1.3:
			trees.append(Transform3D(Basis(Vector3.UP, rng.randf() * TAU).scaled(Vector3.ONE * rng.randf_range(1.2, 2.2)), p))
	scatter([["tube", Vector3(0, 1.0, 0), Vector3(0.4, 2.2, 0.4), Color(0.33, 0.23, 0.15)], ["cone", Vector3(0, 3.2, 0), Vector3(2.6, 3.4, 2.6), Color(0.15, 0.32, 0.17)], ["cone", Vector3(0, 4.8, 0), Vector3(1.8, 2.6, 1.8), Color(0.18, 0.37, 0.19)]], trees)
	for i in 6:
		var c := Car.new(); c.n = Node3D.new(); add_child(c.n); var k := Color.from_hsv(i / 6.0, 0.75, 0.75); var m := MeshInstance3D.new()
		m.mesh = mesh([["box", Vector3(0, 0.55, 0), Vector3(1.8, 0.45, 4.1), k], ["wedge", Vector3(0, 0.98, 0.1), Vector3(1.5, 0.5, 2.2), Color(0.10, 0.13, 0.17)], ["box", Vector3(0, 0.98, 0.35), Vector3(1.45, 0.42, 1.2), k.darkened(0.15)], ["box", Vector3(0, 1.05, 1.85), Vector3(1.8, 0.08, 0.4), k.darkened(0.3)], ["box", Vector3(0.6, 0.6, 2.06), Vector3(0.4, 0.14, 0.05), Color(0.9, 0.1, 0.1)], ["box", Vector3(-0.6, 0.6, 2.06), Vector3(0.4, 0.14, 0.05), Color(0.9, 0.1, 0.1)]]); c.n.add_child(m)
		for x in [-0.85, 0.85]: for z in [-1.3, 1.3]: var w := MeshInstance3D.new(); w.mesh = mesh([["tube", Vector3.ZERO, Vector3(0.68, 0.28, 0.68), Color(0.07, 0.07, 0.08), Vector3(0, 0, 90)]]); w.position = Vector3(x, 0.34, z); c.n.add_child(w); c.wheel.append(w)
		c.way = -10.0 - (5 - i if i > 0 else 5) * 6.0; c.line = 3.0 if i % 2 == 0 else -3.0; c.top = TOP * rng.randf_range(0.80, 0.95); var L := road.get_baked_length(); var q := road.sample_baked(fposmod(c.way, L)); var f := _dir(fposmod(c.way, L)); c.yaw = atan2(-f.x, -f.z); c.p = q + Vector3(f.z, 0, -f.x) * c.line; c.at = fposmod(c.way, L); cars.append(c)
	me = cars[0]; me.top = TOP; yaw = me.yaw
func _dir(d: float) -> Vector3: var L := road.get_baked_length(); return (road.sample_baked(fposmod(d + 1.0, L)) - road.sample_baked(fposmod(d - 1.0, L))).normalized()
func _road_mesh() -> void:                    # strips along the curve: grass bank, edge stones, tar
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES); var L := road.get_baked_length(); var n := int(L / 2.5); var rows := [[-WIDE * 1.6, -2.4, Color(0.30, 0.42, 0.20)], [-WIDE * 0.56, -0.05, Color(0.34, 0.45, 0.22)], [-WIDE * 0.5, 0.02, Color.WHITE], [WIDE * 0.5, 0.02, Color.WHITE], [WIDE * 0.56, -0.05, Color(0.34, 0.45, 0.22)], [WIDE * 1.6, -2.4, Color(0.30, 0.42, 0.20)]]
	for i in n: for s in rows.size() - 1:
		var q := []
		for e in [[i, s], [i + 1, s], [i + 1, s + 1], [i, s + 1]]:
			var d: float = float(e[0]) / n * L
			var p := road.sample_baked(fposmod(d, L))
			var f := _dir(d)
			var low: float = rows[e[1]][1]
			q.append(Vector3(p.x, p.y + low if low > -1.0 else -2.02, p.z) + Vector3(-f.z, 0, f.x).normalized() * rows[e[1]][0])
		var k: Color = Color(0.20, 0.20, 0.22) if s == 2 else (Color(0.8, 0.15, 0.15) if (s == 1 or s == 3) and i % 4 < 2 else (Color(0.85, 0.85, 0.85) if s == 1 or s == 3 else rows[0][2])); if i < 2 and s == 2: k = Color(0.9, 0.9, 0.9)
		var nn: Vector3 = (q[3] - q[0]).cross(q[1] - q[0]).normalized(); for j in [0, 1, 2, 0, 2, 3]: st.set_color(k); st.set_normal(nn if nn.y > 0 else -nn); st.add_vertex(q[j])
	var m := MeshInstance3D.new(); m.mesh = st.commit(); var mm := mat.duplicate(); mm.cull_mode = BaseMaterial3D.CULL_DISABLED; m.material_override = mm; add_child(m)
func _drive(c: Car, gas: float, turn: float, drift: bool, dt: float) -> void:
	var off := Vector2(c.p.x, c.p.z).distance_to(_flat(road.sample_baked(c.at))) > WIDE * 0.56; var top := c.top * (0.45 if off else 1.0)
	c.speed = move_toward(c.speed, top * maxf(gas, 0.0), dt * (15.0 if c.speed < top * gas else (22.0 if gas <= 0.0 or off else 7.0))) if gas >= 0.0 else move_toward(c.speed, -8.0, dt * 34.0)
	c.steer = lerpf(c.steer, turn, 1.0 - exp(-dt * 8.0)); var grip := clampf(c.speed / 9.0, -1.0, 1.0) * (1.0 - 0.35 * absf(c.speed) / TOP); c.yaw -= c.steer * grip * dt * (2.7 if drift else 1.75); c.slip = lerpf(c.slip, c.steer * (0.55 if drift else 0.08) * grip, 1.0 - exp(-dt * 4.0))
	var f := Vector3(-sin(c.yaw + c.slip * 0.5), 0, -cos(c.yaw + c.slip * 0.5)); c.p += f * c.speed * dt
	var L := road.get_baked_length(); var best := c.at; var bd := 1e9                     # where on the road am I? Only look near the last place, so nobody can jump over half a lap
	for i in range(-6, 13): var q := fposmod(c.at + i * 0.7, L); var d := _flat(road.sample_baked(q)).distance_to(_flat(c.p)); if d < bd: bd = d; best = q
	c.way += wrapf(best - c.at, -L * 0.5, L * 0.5); c.at = best; var g := road.sample_baked(best); if bd > WIDE * 0.95: var back_ := (g - c.p); back_.y = 0.0; c.p += back_ * (bd - WIDE * 0.95) / bd; c.speed *= 1.0 - dt * 1.5
	c.p.y = lerpf(c.p.y, g.y, 1.0 - exp(-dt * 10.0)); var ahead := _dir(best); var slope := asin(clampf(ahead.y, -1, 1)); c.n.position = c.p; c.n.rotation = Vector3(slope * (1.0 if absf(angle_difference(c.yaw, atan2(-ahead.x, -ahead.z))) < 1.5 else -1.0), c.yaw - c.slip, -c.steer * 0.05)
	for i in 4: c.wheel[i].rotation.x -= c.speed * dt / 0.34; c.wheel[i].rotation.y = -c.steer * 0.4 if i % 2 == 0 else 0.0
func _flat(p: Vector3) -> Vector2: return Vector2(p.x, p.z)
func _steer_to(c: Car, side: float) -> float:                                             # steering of a computer driver: look ahead on the road, farther when fast
	var L := road.get_baked_length(); var d := c.at + 7.0 + c.speed * 0.42; var f := _dir(d); var q := road.sample_baked(fposmod(d, L)) + Vector3(-f.z, 0, f.x) * side - c.p; return clampf(angle_difference(atan2(-q.x, -q.z), c.yaw) * 2.6, -1.0, 1.0)
func step(dt: float) -> void:
	count -= dt; if count > 0.0: if fmod(count, 1.0) < dt: say(str(int(count + 0.5)) if count > 0.6 else "GO!", 0.9); Sfx.play("tap", 0.8)
	var go := count <= 0.5; var boosting: bool = pad.held.has("boost") and boost > 0.0 and go; if boosting: boost -= dt * 0.5
	me.top = TOP * (1.3 if boosting else 1.0); var drift: bool = pad.held.has("drift") and absf(pad.move.x) > 0.3 and me.speed > 14.0; if drift: boost = minf(1.0, boost + dt * 0.35)
	_drive(me, 0.0 if not go else (-1.0 if pad.held.has("brake") else (1.0 if pad.held.has("gas") or boosting else 0.0)), pad.move.x, drift, dt)
	for c in cars.slice(1):
		var bend := _dir(c.at + 26.0 + c.speed * 0.5).angle_to(_dir(c.at + 5.0)); _drive(c, clampf(1.12 - bend * 0.55, 0.45, 1.0) * (1.0 + clampf((me.way - c.way) * 0.002, -0.10, 0.12)) if go else 0.0, _steer_to(c, c.line + sin(time * 0.4 + c.line) * 1.2), false, dt)       # slower before a bend; a little faster behind the player, so the race stays close
	for a in cars: for b in cars: if a != b: var q := a.p - b.p; q.y = 0.0; var d := q.length(); if d < 2.6 and d > 0.01: a.p += q / d * (2.6 - d) * 0.5; if a == me and a.speed > 8.0 and shake < 0.5: shake = 1.5; Sfx.play("hit", 0.8)
	place = 1 + cars.filter(func(c): return c != me and c.way > me.way).size(); var L := road.get_baked_length()
	if me.way >= L * LAPS: score = [0, 1000, 700, 500, 300, 200, 100][place]; end(place <= 3)
	yaw = lerp_angle(yaw, me.yaw, 1.0 - exp(-dt * 6.0)); pit = -0.22; cam.fov = lerpf(cam.fov, 68.0 + me.speed * 0.35 + (8.0 if boosting else 0.0), 1.0 - exp(-dt * 4.0)); follow(me.p + Vector3(0, 1.4, 0), 6.2)
	if drift and fmod(time, 0.05) < dt: burst(me.p + Vector3(sin(me.yaw), 0.1, cos(me.yaw)) * 1.5, Color(0.8, 0.8, 0.8), 2, 1.2)
func bot(_dt: float) -> void:
	var bend := _dir(me.at + 24.0 + me.speed * 0.5).angle_to(_dir(me.at + 5.0)); pad.move = Vector2(_steer_to(me, 0.0), 0); if bend < 0.9 or me.speed < 24.0: pad.press("gas")
	else: pad.let("gas")
	if bend < 0.2 and boost > 0.3: pad.press("boost")
	elif bend > 0.35: pad.let("boost")
func overlay(c: Control) -> void:
	bar(c, Rect2(c.size.x * 0.5 - 110, c.size.y - 40, 220, 16), boost, Color(0.3, 0.8, 1.0)); var o := Vector2(c.size.x - 200, 100); var k := 0.62
	for i in 60: var a := road.sample_baked(i / 60.0 * road.get_baked_length()); var b := road.sample_baked(fmod((i + 1) / 60.0, 1.0) * road.get_baked_length()); c.draw_line(o + _flat(a) * k, o + _flat(b) * k, Color(1, 1, 1, 0.6), 4.0)
	for x in cars: c.draw_circle(o + _flat(x.p) * k, 6 if x == me else 4, Color.GOLD if x == me else Color.TOMATO)
```
