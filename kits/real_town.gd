class_name RealTown
extends Node3D
## A town that grew, for Godot 4: no grid. Streets meet at every angle, blocks are small and dense in the old middle and wide outside, with towers,
## a market square, parks, trees, lamps, parked cars, traffic that gives way, and people on the pavements. Around it stand woods and hills, so it
## never ends in an empty plain. Needs real_city.gd and real_air.gd beside it (walls, RealCity.Cam, RealCity.Swing). Models: aura-game add <project> town, and people.
## It is a part, not a game: the game is yours to write.
##   var town := RealTown.new(); town.town_seed = 7; add_child(town); RealAir.light(self, "day"); hero.position = town.start(); town.follow = hero

const BAY := 3.2; const FLOOR := 3.5; const SHOP := 4.5      # one window of wall, one floor, the ground floor: as in RealCity
const TILE := 90.0; const NEAR := 95.0
const KERB := 0.16

@export var town_seed := 1
@export var size := 300.0           # metres from the middle to the edge of the built-up part. 180 small, 300 normal, 420 large
@export var tall := 1.0             # 0.4 a small town, 1 a city, 1.5 towers
@export var road := 10.0            # kerb to kerb
@export var night := 0.1            # lit windows: 0.1 by day, 0.5 at night
@export var people := 16            # walking near the one it follows
@export var traffic := 12           # cars driving near the one it follows
@export var models := "res://models/town"
@export var crowd := "res://models/people"
var follow: Node3D                  # the player: life gathers around them
var blocks: Array[Dictionary] = []  # {at: Vector2, kind: "houses" | "towers" | "park" | "square", kerb: PackedVector2Array}
var roofs: Array[Vector3] = []      # the middle of every flat roof, for pick-ups, checkpoints and swings
var nodes: Array[Vector3] = []      # crossings
var links: Array[Array] = []        # crossing -> the crossings it leads to
var star := AStar3D.new()
var _rng := RandomNumberGenerator.new()
var _walls: ShaderMaterial; var _ground: ShaderMaterial; var _pave: ShaderMaterial; var _grass: ShaderMaterial
var _many := {}                     # model -> tile -> transforms
var _scenes := {}; var _cars: Array[Dictionary] = []; var _folk: Array[Dictionary] = []

func _ready() -> void:
	_rng.seed = town_seed * 7919 + 13
	var n := FastNoiseLite.new(); n.frequency = 0.03; n.fractal_octaves = 4
	var t := NoiseTexture2D.new(); t.width = 256; t.height = 256; t.seamless = true; t.generate_mipmaps = true; t.noise = n
	_walls = _shader(RealCity.WALLS, t); _walls.set_shader_parameter("lit", night); _ground = _shader(ASPHALT, t); _pave = _shader(PAVING, t); _grass = _shader(GRASS, t)
	_plan(); _roads(); for b in blocks: _block(b)
	_rim(); _flush()
	if traffic > 0: _start_traffic()
	if people > 0: _start_people()

# ---------------------------------------------------------------- asking the town
## a good place to begin: the pavement of the square in the middle
func start() -> Vector3: var b: Dictionary = blocks[0]; var k: PackedVector2Array = b.kerb; var p: Vector2 = k[0].lerp(k[1], 0.5).lerp(b.at, 0.12); return Vector3(p.x, KERB + 0.05, p.y)
## the crossing nearest to p
func crossing(p: Vector3) -> Vector3: return nodes[star.get_closest_point(p)]
## the way along the streets from a to b: for arrows, chases, deliveries
func way(a: Vector3, b: Vector3) -> PackedVector3Array: return star.get_point_path(star.get_closest_point(a), star.get_closest_point(b))
## the streets as lines, for a map
func map_lines() -> Array:
	var o := []
	for a in links.size(): for b: int in links[a]: if b > a: o.append(PackedVector2Array([Vector2(nodes[a].x, nodes[a].z), Vector2(nodes[b].x, nodes[b].z)]))
	return o
## a place on some pavement, at least 'far' metres away from 'from'
func pavement(rng: RandomNumberGenerator, from := Vector3.ZERO, far := 0.0) -> Vector3:
	var p := Vector3.ZERO
	for i in 40:
		var k: PackedVector2Array = blocks[rng.randi() % blocks.size()].walk; var j := rng.randi() % k.size(); var q := k[j].lerp(k[(j + 1) % k.size()], rng.randf()); p = Vector3(q.x, KERB, q.y)
		if p.distance_to(from) >= far: break
	return p

# ---------------------------------------------------------------- the plan: cells around scattered points, cut apart by streets
func _plan() -> void:
	var at: Array[Vector2] = [Vector2.ZERO]; var tries := 0
	while tries < 5000:
		tries += 1; var a := _rng.randf() * TAU; var r := sqrt(_rng.randf()) * size * 1.2; var p := Vector2(cos(a), sin(a)) * r
		var gap := lerpf(54, 92, clampf(r / size, 0, 1)) * _rng.randf_range(0.9, 1.1); var ok := true
		for q in at: if q.distance_to(p) < gap: ok = false; break
		if ok: at.append(p)
	var built: Array[Vector2] = []
	for i in at.size():
		var cell := PackedVector2Array([Vector2(-999, -999), Vector2(999, -999), Vector2(999, 999), Vector2(-999, 999)])
		for j in at.size():
			if j != i and at[i].distance_to(at[j]) < 420: cell = _cut(cell, (at[i] + at[j]) / 2, at[i] - at[j])
		if at[i].length() > size: continue
		var far := 0.0; for p in cell: far = maxf(far, p.length())
		if far > size * 1.45: continue
		cell = _tidy(cell); if cell.size() < 3: continue
		var kerb := _inset(cell, road / 2); if kerb.is_empty(): continue
		var d := at[i].length() / size; var kind := "houses"; var area := _area(kerb)
		if i == 0: kind = "square"
		elif _rng.randf() < 0.13 and d > 0.15: kind = "park"
		elif d < 0.55 and area > 1500 and _rng.randf() < 0.4 * tall and tall > 0.6: kind = "towers"
		blocks.append({"at": at[i], "cell": cell, "kerb": kerb, "walk": _inset(kerb, 1.3), "lot": _inset(kerb, 3.0), "kind": kind, "d": d}); built.append(at[i])

func _cut(poly: PackedVector2Array, p: Vector2, n: Vector2) -> PackedVector2Array:
	var out := PackedVector2Array()
	for i in poly.size():
		var a := poly[i]; var b := poly[(i + 1) % poly.size()]; var da := (a - p).dot(n); var db := (b - p).dot(n)
		if da >= 0: out.append(a)
		if (da >= 0) != (db >= 0): out.append(a.lerp(b, da / (da - db)))
	return out

func _tidy(poly: PackedVector2Array) -> PackedVector2Array:      # corners closer than 2 m become one
	var out := PackedVector2Array()
	for p in poly: if out.is_empty() or (out[-1].distance_to(p) > 2.0 and out[0].distance_to(p) > 2.0): out.append(p)
	return out

func _inset(poly: PackedVector2Array, by: float) -> PackedVector2Array:
	var r := Geometry2D.offset_polygon(poly, -by, Geometry2D.JOIN_MITER); var best := PackedVector2Array()
	for q in r: if best.is_empty() or _area(q) > _area(best): best = q
	if Geometry2D.is_polygon_clockwise(best): best.reverse()
	return best

func _area(p: PackedVector2Array) -> float:
	var s := 0.0
	for i in p.size(): s += p[i].cross(p[(i + 1) % p.size()])
	return absf(s) / 2

func _key(p: Vector2) -> Vector2i: return Vector2i(roundi(p.x / 3.0), roundi(p.y / 3.0))

func _roads() -> void:
	var body := StaticBody3D.new(); body.add_to_group("city"); body.add_to_group("ground"); add_child(body)
	var s := CollisionShape3D.new(); var bx := BoxShape3D.new(); bx.size = Vector3(size * 5, 2, size * 5); s.shape = bx; s.position.y = -1; body.add_child(s)
	var g := MeshInstance3D.new(); var pm := PlaneMesh.new(); pm.size = Vector2.ONE * size * 2.9; g.mesh = pm; g.material_override = _ground; add_child(g)
	# every border between two cells is a street
	var ids := {}; var seen := {}; var paint := SurfaceTool.new(); paint.begin(Mesh.PRIMITIVE_TRIANGLES)
	var node := func(p: Vector2) -> int:
		for dx in [0, -1, 1]: for dy in [0, -1, 1]: if ids.has(_key(p) + Vector2i(dx, dy)): return ids[_key(p) + Vector2i(dx, dy)]
		ids[_key(p)] = nodes.size(); nodes.append(Vector3(p.x, 0, p.y)); links.append([]); star.add_point(nodes.size() - 1, nodes[-1]); return nodes.size() - 1
	for b in blocks:
		var c: PackedVector2Array = b.cell
		for i in c.size():
			var p := c[i]; var q := c[(i + 1) % c.size()]; if p.distance_to(q) < 6: continue
			var a: int = node.call(p); var z: int = node.call(q); if a == z: continue
			var k := Vector2i(mini(a, z), maxi(a, z)); if seen.has(k): continue
			seen[k] = true; links[a].append(z); links[z].append(a); star.connect_points(a, z); _paint(paint, p, q)
	paint.index(); var m := MeshInstance3D.new(); m.mesh = paint.commit(); var w := StandardMaterial3D.new(); w.vertex_color_use_as_albedo = true; w.roughness = 0.75; m.material_override = w; m.visibility_range_end = 260; add_child(m)

func _paint(st: SurfaceTool, p: Vector2, q: Vector2) -> void:
	var d := (q - p).normalized(); var n := Vector2(-d.y, d.x); var l := p.distance_to(q); var gap := road * 0.95; if l < gap * 2 + 6: return
	var white := Color(0.62, 0.62, 0.6)
	var x := gap + 4.6
	while x < l - gap - 6.0: _flat(st, p + d * x, d, n, 2.6, 0.14, white); x += 6.0
	for side: Array in [[p + d * gap, d], [q - d * gap, -d]]:
		var k := -road / 2 + 0.9
		while k < road / 2 - 0.5: _flat(st, side[0] + n * k, side[1], n, 2.6, 0.5, white); k += 1.05
		_flat(st, side[0] + side[1] * 3.6 + n * (road / 4) * (1 if side[1] == d else -1), side[1], n, 0.4, road / 2 - 0.5, white)

func _flat(st: SurfaceTool, at: Vector2, d: Vector2, n: Vector2, l: float, w: float, c: Color) -> void:
	var v := [at - n * w / 2, at + n * w / 2, at + n * w / 2 + d * l, at - n * w / 2 + d * l]
	var flip := (v[1] - v[0] as Vector2).cross(v[2] - v[0]) < 0
	for i: int in ([0, 2, 1, 0, 3, 2] if flip else [0, 1, 2, 0, 2, 3]): st.set_color(c); st.set_normal(Vector3.UP); st.add_vertex(Vector3(v[i].x, 0.025, v[i].y))

# ---------------------------------------------------------------- one block
func _block(b: Dictionary) -> void:
	var kerb: PackedVector2Array = b.kerb; var lot: PackedVector2Array = b.lot; var body := StaticBody3D.new(); body.add_to_group("city"); body.add_to_group("ground"); add_child(body)
	_plate(kerb, KERB, _pave, true)
	var cp := ConvexPolygonShape3D.new(); var pts := PackedVector3Array(); for p in kerb: pts.append(Vector3(p.x, KERB, p.y)); pts.append(Vector3(p.x, -0.5, p.y))
	cp.points = pts; var cs := CollisionShape3D.new(); cs.shape = cp; body.add_child(cs)
	_street_things(kerb, b.kind)
	if lot.size() < 3: return
	match b.kind:
		"park": _park(b, lot)
		"square": _square(b, lot)
		"towers": _towers(b, lot)
		_: _houses(b, lot)

func _plate(poly: PackedVector2Array, y: float, mat: Material, rim := false) -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	for i in range(1, poly.size() - 1):
		for v: Vector2 in [poly[0], poly[i], poly[i + 1]]: st.set_normal(Vector3.UP); st.set_uv(v); st.add_vertex(Vector3(v.x, y, v.y))
	if rim:
		for i in poly.size():
			var a := poly[i]; var c := poly[(i + 1) % poly.size()]; var d := (c - a).normalized(); var n := Vector3(d.y, 0, -d.x)
			for v: Array in [[a, 0.0], [c, y], [c, 0.0], [a, 0.0], [a, y], [c, y]]: st.set_normal(n); st.set_uv(Vector2(v[0].x + v[0].y, v[1])); st.add_vertex(Vector3(v[0].x, v[1], v[0].y))
	var m := MeshInstance3D.new(); m.mesh = st.commit(); m.material_override = mat; m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(m)

func _street_things(kerb: PackedVector2Array, kind: String) -> void:
	for i in kerb.size():
		var a := kerb[i]; var c := kerb[(i + 1) % kerb.size()]; var d := (c - a).normalized(); var out := Vector2(d.y, -d.x); var l := a.distance_to(c); var x := 6.0; var n := 0
		if l < 14: continue
		var face := atan2(out.x, out.y)
		if _rng.randf() < 0.5: _put("traffic_light", a + d * 1.2 - out * 0.7, face, KERB)
		while x < l - 6:
			var p := a + d * x - out * 0.9
			match n % 4:
				0: _put("lamp_old" if kind in ["square", "park"] else "lamp_tall", p, face if kind in ["square", "park"] else face + PI / 2 * 0, KERB)
				1, 3: _put(["tree_street", "tree_slim"][_rng.randi() % 2], p, _rng.randf() * TAU, KERB, _rng.randf_range(0.8, 1.15))
				2:
					var w := _rng.randf()
					_put("bench" if w < 0.35 else "trash_can" if w < 0.6 else "hydrant" if w < 0.75 else "bus_stop" if w < 0.85 else "kiosk_food" if w < 0.9 else "tree_street", p - out * (0.6 if w >= 0.75 and w < 0.92 else 0.0), face if w < 0.75 else face + PI * 0, KERB)
			if _rng.randf() < 0.32:                          # a parked car at the kerb
				var q := a + d * (x + 3.0) + out * 1.25; if x + 3.0 < l - 9 and x > 9: _put(CARS[_rng.randi() % 7], q, atan2(d.x, d.y), 0.0, 1.0, true)
			x += 7.5; n += 1

const CARS := ["car_sedan", "car_white", "car_suv", "car_hatch", "car_pickup", "car_van", "car_taxi", "car_police", "car_rickshaw", "car_bus"]

func _houses(b: Dictionary, lot: PackedVector2Array) -> void:
	_plate(_inset(lot, 2.0) if _inset(lot, 2.0).size() > 2 else lot, KERB + 0.03, _grass)
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES); var body := StaticBody3D.new(); body.add_to_group("city"); body.add_to_group("building"); add_child(body)
	var done: Array[PackedVector2Array] = []; var d: float = b.d; var calm := d > 0.72
	for i in lot.size():
		var a := lot[i]; var c := lot[(i + 1) % lot.size()]; var l := a.distance_to(c); var dir := (c - a).normalized(); var out := Vector2(dir.y, -dir.x); var x := 0.4
		while l - x > BAY * 2 + 0.4:
			var bays := mini(int((l - x - 0.2) / BAY), _rng.randi_range(3, 6) if not calm else _rng.randi_range(2, 4)); if bays < 2: break
			var w := bays * BAY; var deep := BAY * _rng.randi_range(3, 4); var made := false
			var special: String = ["house_brownstone", "house_brick", "house_italian", "house_cafe"][_rng.randi() % 4]
			if _rng.randf() < 0.3 and _scene(special).size():
				var box: AABB = _scene(special).box
				if box.size.x < l - x: w = box.size.x + 0.3; deep = box.size.z; var f := _foot(a + dir * (x + w / 2), dir, out, w - 0.3, deep)
				if box.size.x < l - x and _free(_foot(a + dir * (x + w / 2), dir, out, w - 0.3, deep), lot, done):
					var m := a + dir * (x + w / 2) - out * deep / 2; done.append(_foot(a + dir * (x + w / 2), dir, out, w - 0.3, deep)); _put(special, m, atan2(out.x, out.y), KERB); made = true
					_solid(body, Transform3D(Basis(Vector3.UP, atan2(out.x, out.y)), Vector3(m.x, KERB + box.size.y / 2, m.y)), box.size); roofs.append(Vector3(m.x, KERB + box.size.y, m.y))
			if not made:
				w = bays * BAY
				while deep >= BAY * 2 and not _free(_foot(a + dir * (x + w / 2), dir, out, w, deep), lot, done): deep -= BAY
				if deep >= BAY * 2:
					var f := _foot(a + dir * (x + w / 2), dir, out, w, deep); done.append(f); var m := a + dir * (x + w / 2) - out * deep / 2
					var floors := int(_rng.randf_range(3, 8) * lerpf(1.25, 0.5, d) * lerpf(0.6, 1.0, tall)); if _rng.randf() < 0.12 * tall and d < 0.5: floors += _rng.randi_range(5, 12)
					_house(st, body, Transform3D(Basis(Vector3.UP, atan2(out.x, out.y)), Vector3(m.x, KERB, m.y)), w, deep, maxi(1, floors), not calm)
				else: w = BAY
			x += w + (_rng.randf_range(2.5, 6.0) if calm else (0.0 if _rng.randf() < 0.8 else 2.4))
	var mi := MeshInstance3D.new(); mi.mesh = st.commit(); mi.material_override = _walls; add_child(mi)
	for k in 5:                                                      # green in the yard
		var p: Vector2 = b.at + Vector2(_rng.randf_range(-12, 12), _rng.randf_range(-12, 12)); var clear := true
		for f in done: if Geometry2D.is_point_in_polygon(p, f) or _near(p, f) < 2.5: clear = false
		if clear: _put("tree_wide" if k % 2 else "bush", p, _rng.randf() * TAU, KERB, _rng.randf_range(0.6, 0.9))

func _near(p: Vector2, f: PackedVector2Array) -> float:
	var r := INF
	for i in f.size(): r = minf(r, p.distance_to(Geometry2D.get_closest_point_to_segment(p, f[i], f[(i + 1) % f.size()])))
	return r

func _foot(front: Vector2, dir: Vector2, out: Vector2, w: float, deep: float) -> PackedVector2Array:
	return PackedVector2Array([front - dir * w / 2, front + dir * w / 2, front + dir * w / 2 - out * deep, front - dir * w / 2 - out * deep])

func _free(f: PackedVector2Array, lot: PackedVector2Array, done: Array[PackedVector2Array]) -> bool:
	for p in f: if not Geometry2D.is_point_in_polygon(p, lot) and _near(p, lot) > 0.25: return false
	for o in done: for q in Geometry2D.intersect_polygons(f, o): if _area(q) > 0.3: return false
	return true

func _house(st: SurfaceTool, body: StaticBody3D, at: Transform3D, w: float, deep: float, floors: int, shops: bool, look := 0.0) -> void:
	var style: float = [0.2, 0.2, 0.4, 0.4, 0.4, 0.6, 0.8][_rng.randi() % 7]; if floors < 5 and style > 0.5: style = 0.4
	if look > 0: style = look
	var tints: Array = {0.2: [Color(0.5, 0.24, 0.17), Color(0.58, 0.38, 0.27), Color(0.38, 0.23, 0.2), Color(0.66, 0.53, 0.42), Color(0.72, 0.68, 0.62)], 0.4: [Color(0.8, 0.75, 0.66), Color(0.66, 0.7, 0.71), Color(0.86, 0.8, 0.68), Color(0.76, 0.6, 0.5), Color(0.6, 0.66, 0.58), Color(0.84, 0.83, 0.8), Color(0.72, 0.56, 0.42)],
		0.6: [Color(0.68, 0.64, 0.56), Color(0.55, 0.55, 0.54)], 0.8: [Color(0.3, 0.38, 0.44), Color(0.24, 0.3, 0.34), Color(0.36, 0.42, 0.42)]}[style]
	var tint: Color = tints[_rng.randi() % tints.size()].lerp(Color(_rng.randf(), _rng.randf(), _rng.randf()), 0.05); tint.a = style
	var id := float(_rng.randi_range(1, 90)); var y := 0.0; var steps := 1 if floors < 9 else 2; var left := floors; var sx := w; var sz := deep
	var trim := tint.lerp(Color(0.8, 0.77, 0.72), 0.55) if style < 0.7 else tint.darkened(0.3); trim.a = 0.0
	for i in steps:
		var n := left if i == steps - 1 else maxi(3, int(left * 0.6)); left -= n
		var s := Vector3(sx, n * FLOOR + (SHOP if i == 0 and shops else 0.0), sz); var p := Vector3(0, y + s.y / 2, (deep - sz) / -4.0)
		_box(st, at, p, s, tint, id, i == 0 and shops); _solid(body, at * Transform3D(Basis(), p), s); y += s.y
		_box(st, at, Vector3(p.x, y + 0.1, p.z), Vector3(s.x + 0.5, 0.45, s.z + 0.5), trim, 0.0)
		if i == 0 and shops and style < 0.7: _box(st, at, Vector3(p.x, SHOP, p.z), Vector3(s.x + 0.1, 0.35, s.z + 0.4), trim, 0.0)
		if i == 0 and style < 0.5 and n > 2 and _rng.randf() < 0.55:                                  # balconies on the street side
			for f in range(1, n):
				for k in int(s.x / BAY): if k % 2 == int(id) % 2: var bp := Vector3(-s.x / 2 + (k + 0.5) * BAY, (SHOP if shops else 0.0) + f * FLOOR + 0.35, p.z + s.z / 2 + 0.45); _box(st, at, bp, Vector3(2.3, 0.14, 0.95), trim, 0.0); _box(st, at, bp + Vector3(0, 0.5, 0.44), Vector3(2.3, 0.9, 0.05), Color(0.12, 0.13, 0.14, 0.0), 0.0)
		if i == steps - 1:
			if floors < 5 and _rng.randf() < 0.65: _gable(st, at, Vector3(p.x, y + 0.3, p.z), s, [Color(0.42, 0.2, 0.15, 0.0), Color(0.25, 0.26, 0.29, 0.0), Color(0.36, 0.27, 0.2, 0.0)][_rng.randi() % 3], tint)
			else:
				for e: Array in [[Vector3(s.x / 2 - 0.12, 0, 0), Vector3(0.24, 1.0, s.z)], [Vector3(0, 0, s.z / 2 - 0.12), Vector3(s.x, 1.0, 0.24)]]:
					for g: float in [-1.0, 1.0]: _box(st, at, Vector3(p.x, y + 0.7, p.z) + e[0] * g, e[1], trim, 0.0)
				_box(st, at, Vector3(p.x - s.x * 0.22, y + 1.4, p.z - s.z * 0.15), Vector3(2.6, 2.6, 3.0), tint.darkened(0.2) * Color(1, 1, 1, 0), 0.0)
				for k in _rng.randi_range(1, 3): _box(st, at, Vector3(p.x + _rng.randf_range(0.0, 0.32) * s.x, y + 0.75, p.z + _rng.randf_range(-0.3, 0.3) * s.z), Vector3(_rng.randf_range(0.9, 1.8), 1.1, _rng.randf_range(0.9, 1.6)), Color(0.55, 0.57, 0.58, 0.0), 0.0)
				var top := at * Vector3(p.x, y + 0.3, p.z); roofs.append(top)
				if floors > 5 and _rng.randf() < 0.35: _put("roof_tank", Vector2((at * Vector3(p.x + s.x * 0.25, 0, p.z - s.z * 0.2)).x, (at * Vector3(p.x + s.x * 0.25, 0, p.z - s.z * 0.2)).z), 0, top.y, 0.75)
		sx = maxf(BAY * 2, sx - BAY); sz = maxf(BAY * 2, sz - BAY)

func _gable(st: SurfaceTool, at: Transform3D, p: Vector3, s: Vector3, col: Color, wall: Color) -> void:
	var h := s.z * 0.36; var x := s.x / 2 + 0.35; var z := s.z / 2 + 0.45; var plain := wall; plain.a = 0.0
	for g: float in [-1.0, 1.0]:
		var n := Vector3(0, z, g * h).normalized(); var q := [Vector3(-x * g, 0, z * g), Vector3(x * g, 0, z * g), Vector3(x * g, h, 0), Vector3(-x * g, h, 0)]
		_quad(st, at, p, q, n, col, 0.0, Vector2(s.x, s.z * 0.6), 0.0)
		for k: int in [0, 2, 1]: st.set_color(plain); st.set_normal(at.basis * Vector3(g, 0, 0)); st.set_uv(Vector2(k, 0)); st.set_uv2(Vector2.ZERO); st.add_vertex(at * (p + [Vector3(g * s.x / 2, 0, g * s.z / 2), Vector3(g * s.x / 2, 0, -g * s.z / 2), Vector3(g * s.x / 2, h * 0.93, 0)][k]))

func _box(st: SurfaceTool, at: Transform3D, p: Vector3, s: Vector3, col: Color, id: float, shop := false) -> void:
	var h := s / 2; var low := 0.0 if shop else SHOP + FLOOR * 100
	for f: Array in [[Vector3(0, 0, 1), Vector3(1, 0, 0), h.z, h.x], [Vector3(0, 0, -1), Vector3(-1, 0, 0), h.z, h.x], [Vector3(1, 0, 0), Vector3(0, 0, -1), h.x, h.z], [Vector3(-1, 0, 0), Vector3(0, 0, 1), h.x, h.z]]:
		var o: Vector3 = f[0] * f[2]; var r: Vector3 = f[1] * f[3]; var u := Vector3.UP * h.y
		_quad(st, at, p, [o - r - u, o + r - u, o + r + u, o - r + u], f[0], col, id, Vector2(f[3] * 2, s.y), low)
	_quad(st, at, p, [Vector3(-h.x, h.y, h.z), Vector3(h.x, h.y, h.z), Vector3(h.x, h.y, -h.z), Vector3(-h.x, h.y, -h.z)], Vector3.UP, Color(0.34, 0.34, 0.34, 0.0) if id > 0.0 else col, 0.0, Vector2(s.x, s.z), 0.0)
	if p.y - h.y > 1.0 and id == 0.0: _quad(st, at, p, [Vector3(-h.x, -h.y, -h.z), Vector3(h.x, -h.y, -h.z), Vector3(h.x, -h.y, h.z), Vector3(-h.x, -h.y, h.z)], Vector3.DOWN, col, 0.0, Vector2(s.x, s.z), 0.0)

func _quad(st: SurfaceTool, at: Transform3D, p: Vector3, q: Array, n: Vector3, col: Color, id: float, sz: Vector2, low: float) -> void:
	var uv := [Vector2(0, low), Vector2(sz.x, low), Vector2(sz.x, low + sz.y), Vector2(0, low + sz.y)]; var nn := at.basis * n
	for i: int in [0, 2, 1, 0, 3, 2]: st.set_color(col); st.set_normal(nn); st.set_uv(uv[i]); st.set_uv2(Vector2(id, sz.x)); st.add_vertex(at * (p + q[i]))

func _solid(body: StaticBody3D, at: Transform3D, s: Vector3) -> void:
	var b := BoxShape3D.new(); b.size = s; var c := CollisionShape3D.new(); c.shape = b; c.transform = at; body.add_child(c)

func _towers(b: Dictionary, lot: PackedVector2Array) -> void:
	var room := _near(b.at, lot); var pick := ""
	for t: String in ["tower_glass", "tower_deco"]:
		if _scene(t).size() and Vector2(_scene(t).box.size.x, _scene(t).box.size.z).length() / 2 < room + 1.5 and (pick == "" or _rng.randf() < 0.5): pick = t
	if pick != "" and _rng.randf() < 0.45 or pick == "" and room > 9: _glass(b, lot, minf(room * 1.25, 27)); return
	if pick == "": _houses(b, lot); return
	var l := lot[1] - lot[0]; var face := atan2(l.y, -l.x); var box: AABB = _scene(pick).box; _put(pick, b.at, face, KERB)
	var body := StaticBody3D.new(); body.add_to_group("city"); body.add_to_group("building"); add_child(body); _solid(body, Transform3D(Basis(Vector3.UP, face), Vector3(b.at.x, KERB + box.size.y / 2, b.at.y)), box.size * (Vector3(0.9, 1, 0.9)))
	_ring(lot)

func _glass(b: Dictionary, lot: PackedVector2Array, wide: float) -> void:      # an office tower of glass on a lower base
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES); var body := StaticBody3D.new(); body.add_to_group("city"); body.add_to_group("building"); add_child(body)
	var l := lot[1] - lot[0]; var at := Transform3D(Basis(Vector3.UP, atan2(l.y, -l.x)), Vector3(b.at.x, KERB, b.at.y)); var n := maxi(3, int(wide / BAY)); var floors := int(_rng.randf_range(13, 30) * tall)
	_house(st, body, at, n * BAY, n * BAY, floors, true, 0.8 if _rng.randf() < 0.7 else 0.6)
	var mi := MeshInstance3D.new(); mi.mesh = st.commit(); mi.material_override = _walls; add_child(mi); _ring(lot)

func _ring(lot: PackedVector2Array) -> void:
	var ring := _inset(lot, 1.5)
	for i in ring.size():
		var a := ring[i]; var c := ring[(i + 1) % ring.size()]; var n := int(a.distance_to(c) / 9.0)
		for k in n: _put("tree_slim" if k % 2 else "bench", a.lerp(c, (k + 0.5) / n), atan2((c - a).y, -(c - a).x), KERB)

func _park(b: Dictionary, lot: PackedVector2Array) -> void:
	_plate(lot, KERB + 0.03, _grass); var r := _near(b.at, lot); _put("fountain", b.at, 0, KERB, 1.0, true)
	for i in int(_area(lot) / 42.0):
		var p: Vector2 = b.at + Vector2.from_angle(_rng.randf() * TAU) * sqrt(_rng.randf()) * r * 1.5
		if p.distance_to(b.at) < 7 or not Geometry2D.is_point_in_polygon(p, lot) or _near(p, lot) < 2: continue
		var w := _rng.randf(); _put("tree_wide" if w < 0.3 else "tree_street" if w < 0.45 else "bush" if w < 0.8 else "tree_slim", p, _rng.randf() * TAU, KERB, _rng.randf_range(0.75, 1.15))
	for i in 6: var a := i * TAU / 6; _put("bench", b.at + Vector2.from_angle(a) * 5.5, atan2(-cos(a), -sin(a)), KERB)

func _square(b: Dictionary, lot: PackedVector2Array) -> void:
	_put("clock_tower", b.at, 0, KERB); var box: AABB = _scene("clock_tower").get("box", AABB(Vector3.ZERO, Vector3(9, 32, 9)))
	var body := StaticBody3D.new(); body.add_to_group("city"); body.add_to_group("building"); add_child(body); _solid(body, Transform3D(Basis(), Vector3(b.at.x, KERB + box.size.y / 2, b.at.y)), box.size * Vector3(0.85, 1, 0.85))
	var r := _near(b.at, lot)
	for i in 10:
		var a := i * TAU / 10 + 0.2; var p: Vector2 = b.at + Vector2.from_angle(a) * r * 0.82; _put(["kiosk_food", "tree_street", "bench", "bush", "tree_street"][i % 5], p, atan2(cos(a), sin(a)) + (PI if i % 5 == 2 else 0.0), KERB, 1.0, i % 5 == 0)

func _rim() -> void:                                                 # woods and hills close the view, a soft wall keeps everybody in
	var edge := size * 1.12; var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES); var K := 72; var nz := FastNoiseLite.new(); nz.seed = town_seed; nz.frequency = 0.9; var R := [1.0, 1.25, 1.7, 2.4, 3.2]; var Hh := [-0.1, 2.0, 26.0, 70.0, 95.0]
	var v := func(i: int, j: int) -> Vector3: var a := (i % K) * TAU / K; return Vector3(cos(a) * edge * R[j], Hh[j] * (1.0 + (nz.get_noise_2d(cos(a) * 3, sin(a) * 3 + j) * 1.1 if j > 1 else 0.0)), sin(a) * edge * R[j])
	for i in K: for j in R.size() - 1:
		for p: Vector3 in [v.call(i, j), v.call(i + 1, j + 1), v.call(i + 1, j), v.call(i, j), v.call(i, j + 1), v.call(i + 1, j + 1)]: st.set_smooth_group(0); st.set_uv(Vector2(p.x, p.z)); st.add_vertex(p)
	st.index(); st.generate_normals(); var m := MeshInstance3D.new(); m.mesh = st.commit(); m.material_override = _grass; m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(m)
	for i in 520: var a := _rng.randf() * TAU; var d := _rng.randf_range(1.0, 1.5); _put("tree_wide" if i % 3 else "tree_slim", Vector2(cos(a), sin(a)) * edge * d, _rng.randf() * TAU, maxf(0.0, (d - 1.25) * 50.0), _rng.randf_range(0.9, 1.5))
	var body := StaticBody3D.new(); add_child(body)
	for i in 24: var a := i * TAU / 24; _solid(body, Transform3D(Basis(Vector3.UP, -a), Vector3(cos(a) * edge * 1.02, 60, sin(a) * edge * 1.02)), Vector3(2, 160, edge * 0.28))

# ---------------------------------------------------------------- models, many at once
func _scene(name_: String) -> Dictionary:
	if _scenes.has(name_): return _scenes[name_]
	var r := {}; var f := "%s/%s.glb" % [models, name_]
	if ResourceLoader.exists(f):
		var n: Node3D = (load(f) as PackedScene).instantiate()
		for m: MeshInstance3D in n.find_children("*", "MeshInstance3D", true, false):
			var x := Transform3D(); var k: Node = m
			while k != n and k is Node3D: x = (k as Node3D).transform * x; k = k.get_parent()
			for k2 in m.mesh.get_surface_count():
				var mt := m.mesh.surface_get_material(k2) as BaseMaterial3D
				if mt and mt.transparency != BaseMaterial3D.TRANSPARENCY_DISABLED: mt.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA_SCISSOR; mt.alpha_scissor_threshold = 0.3; mt.cull_mode = BaseMaterial3D.CULL_DISABLED; mt.specular_mode = BaseMaterial3D.SPECULAR_DISABLED; mt.albedo_color = Color(0.9, 0.82, 0.78)   # leaves: far trees keep their crown
			r = {"mesh": m.mesh, "x": x, "box": x * m.get_aabb()}; break
		n.free()
	_scenes[name_] = r; return r

func _put(name_: String, p: Vector2, turn: float, y: float, s := 1.0, hard := false) -> void:
	if _scene(name_).is_empty(): return
	var at := Transform3D(Basis(Vector3.UP, turn).scaled(Vector3.ONE * s), Vector3(p.x, y, p.y)); var tile := Vector2i(floori(p.x / TILE), floori(p.y / TILE))
	if not _many.has(name_): _many[name_] = {}
	if not _many[name_].has(tile): _many[name_][tile] = []
	_many[name_][tile].append(at)
	if hard:
		var b := StaticBody3D.new(); b.add_to_group("city"); add_child(b); var box: AABB = _scene(name_).box; _solid(b, at * Transform3D(Basis(), box.get_center()), box.size * 0.95)

func _flush() -> void:                                                # one draw call for all of a kind in a tile; far trees are simple ones
	for n: String in _many: for tile: Vector2i in _many[n]:
		if _scene(n + "_far").is_empty(): _lay(n, n, tile, 0.0, 0.0)
		else: _lay(n, n, tile, 0.0, NEAR); _lay(n, n + "_far", tile, NEAR, 0.0)
	_many.clear()

func _lay(n: String, what: String, tile: Vector2i, from: float, to: float) -> void:
	var l: Array = _many[n][tile]; var s := _scene(what); var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.mesh = s.mesh; mm.instance_count = l.size(); var mid := Vector3((tile.x + 0.5) * TILE, 0, (tile.y + 0.5) * TILE)
	for i in l.size(): mm.set_instance_transform(i, Transform3D(Basis(), -mid) * l[i] * s.x)
	var m := MultiMeshInstance3D.new(); m.multimesh = mm; m.position = mid; m.lod_bias = 0.5; m.visibility_range_begin = from; m.visibility_range_end = to; add_child(m); var low: float = s.box.size.y
	if from > 0: m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	if low < 1.5: m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	if m.visibility_range_end == 0 and low < 9: m.visibility_range_end = 150.0 if low < 3.2 else 300.0

# ---------------------------------------------------------------- life
func _centre() -> Vector3: return follow.global_position if is_instance_valid(follow) else Vector3.ZERO

func _start_traffic() -> void:
	for i in traffic:
		var n: String = CARS[_rng.randi() % CARS.size()]; var s := _scene(n); if s.is_empty(): continue
		var b := AnimatableBody3D.new(); b.sync_to_physics = false; b.add_to_group("car"); var m := MeshInstance3D.new(); m.mesh = s.mesh; m.transform = s.x; b.add_child(m); m.visibility_range_end = 260
		var c := CollisionShape3D.new(); var bx := BoxShape3D.new(); bx.size = s.box.size * 0.95; c.shape = bx; c.position = s.box.get_center(); b.add_child(c); add_child(b)
		var car := {"n": b, "v": 0.0, "top": _rng.randf_range(7.5, 11.5), "long": s.box.size.z / 2}; _cars.append(car); _place_car(car, 0.0)

func _place_car(c: Dictionary, near: float) -> void:
	for i in 60:
		var a := _rng.randi() % nodes.size(); if links[a].is_empty(): continue
		var p := nodes[a].distance_to(_centre()); if p < near or p > 170: continue
		c.a = a; c.b = links[a][_rng.randi() % links[a].size()]; c.t = _rng.randf_range(0.25, 0.7) * nodes[c.a].distance_to(nodes[c.b]); _car_pose(c, 1.0)
		var clear := true; for o in _cars: if o != c and o.has("a") and (o.n as Node3D).position.distance_to((c.n as Node3D).position) < 14: clear = false
		if clear: return

func _lane(a: int, b: int) -> Array: var p := nodes[a]; var q := nodes[b]; var d := (q - p).normalized(); var side := Vector3(-d.z, 0, d.x) * road * 0.22; return [p + side, q + side, d]

func _car_pose(c: Dictionary, soft: float) -> void:
	var l := _lane(c.a, c.b); var p: Vector3 = l[0] + l[2] * c.t; var n: Node3D = c.n
	n.position = n.position.lerp(p, soft) if soft < 1 else p; n.rotation.y = lerp_angle(n.rotation.y, atan2(l[2].x, l[2].z), minf(1, soft * 1.2))

func _physics_process(delta: float) -> void:
	var me := _centre()
	for c in _cars:
		if not c.has("a"): continue
		var n: Node3D = c.n; var long := nodes[c.a].distance_to(nodes[c.b]); var d: Vector3 = _lane(c.a, c.b)[2]; var want: float = c.top; var rest: float = long - c.t
		if rest < 14: want = minf(want, 4.5)
		for o in _cars: if o != c: want = minf(want, _room(n.position, d, (o.n as Node3D).position, c.long + o.long + 2.0))
		if me.y < 3: want = minf(want, _room(n.position, d, me, c.long + 3.5))
		if want < 0.5: c.wait = c.get("wait", 0.0) + delta
		else: c.wait = 0.0
		if c.wait > 7.0 and n.position.distance_to(me) > 45: c.wait = 0.0; _place_car(c, 60); continue       # nobody waits forever
		c.v = move_toward(c.v, want, (14.0 if want < c.v else 4.0) * delta); c.t += c.v * delta
		if c.t >= long - 1.0:
			var go: Array = links[c.b].filter(func(x): return x != c.a); var was: int = c.b; c.b = c.a if go.is_empty() else go[_rng.randi() % go.size()]; c.a = was; c.t = 1.0
		_car_pose(c, 1.0 - exp(-6.0 * delta))
		if n.position.distance_to(me) > 210: _place_car(c, 110)

func _room(p: Vector3, d: Vector3, o: Vector3, keep: float) -> float:
	var v := o - p; v.y = 0; var ahead := v.dot(d); if ahead < 0 or ahead > keep + 14 or (v - d * ahead).length() > 1.9: return INF
	return maxf(0.0, (ahead - keep) * 0.9)

func _start_people() -> void:
	var all: Array[String] = []
	if DirAccess.dir_exists_absolute(crowd): for f in DirAccess.get_files_at(crowd): var g := f.trim_suffix(".import").trim_suffix(".remap"); if g.ends_with(".glb") and not all.has(g) and not g.begins_with("soldier"): all.append(g)
	if all.is_empty(): return
	for i in people:
		var h: Node3D = (load(crowd + "/" + all[i % all.size()]) as PackedScene).instantiate(); add_child(h); h.add_to_group("person"); var a: AnimationPlayer = h.find_child("AnimationPlayer", true, false)
		for m: GeometryInstance3D in h.find_children("*", "GeometryInstance3D", true, false): m.visibility_range_end = 120
		var w := {"n": h, "a": a, "v": _rng.randf_range(1.0, 1.35), "way": 1 if _rng.randf() < 0.5 else -1, "stop": 0.0}; _folk.append(w); _place_person(w, 0.0); _play(w, "walk")

func _play(w: Dictionary, clip: String) -> void:
	var a: AnimationPlayer = w.a; if a and a.has_animation(clip): a.play(clip, 0.25, w.v / 1.1 if clip == "walk" else 1.0); a.seek(_rng.randf() * a.current_animation_length)

func _place_person(w: Dictionary, near: float) -> void:
	var me := _centre()
	for i in 80:
		var b := blocks[_rng.randi() % blocks.size()]; if b.walk.size() < 3: continue
		var k := _rng.randi() % int(b.walk.size()); var p: Vector2 = b.walk[k].lerp(b.walk[(k + 1) % b.walk.size()], _rng.randf()); var d := Vector2(me.x, me.z).distance_to(p)
		if d < near or d > 85: continue
		w.b = b; w.k = (k + 1) % b.walk.size() if w.way > 0 else k; w.n.position = Vector3(p.x, KERB, p.y); return

func _process(delta: float) -> void:
	var me := _centre()
	for w in _folk:
		if not w.has("b"): continue
		var n: Node3D = w.n; var far := n.position.distance_to(me); if far > 105: _place_person(w, 55); continue
		if w.stop > 0: w.stop -= delta; if w.stop <= 0: _play(w, "walk")
		else:
			if _rng.randf() < delta * 0.012: w.stop = _rng.randf_range(3, 7); _play(w, ["look", "talk", "idle"][_rng.randi() % 3]); continue
			var t: Vector2 = w.b.walk[w.k]; var v := t - Vector2(n.position.x, n.position.z)
			if v.length() < 0.5: w.k = posmod(w.k + w.way, w.b.walk.size()); continue
			v = v.normalized(); n.position += Vector3(v.x, 0, v.y) * w.v * delta; n.rotation.y = lerp_angle(n.rotation.y, atan2(v.x, v.y), 1 - exp(-6 * delta))

func _shader(code: String, t: Texture2D) -> ShaderMaterial: var m := ShaderMaterial.new(); m.shader = Shader.new(); m.shader.code = code; m.set_shader_parameter("grime", t); return m

const ASPHALT := """
shader_type spatial;
uniform sampler2D grime : repeat_enable, filter_linear_mipmap;
void fragment() {
	vec2 w = (INV_VIEW_MATRIX * vec4(VERTEX, 1.0)).xz; float n = texture(grime, w * 0.035).r, f = texture(grime, w * 0.45).r, crack = smoothstep(0.012, 0.0, abs(texture(grime, w * 0.021).r - 0.5)) * step(0.52, n);
	vec3 c = vec3(0.115, 0.117, 0.122) * mix(0.75, 1.3, n) * mix(0.8, 1.2, f); c *= 1.0 - 0.22 * crack; ALBEDO = c; ROUGHNESS = mix(0.95, 0.72, smoothstep(0.55, 0.75, n)); SPECULAR = 0.35;
}
"""
const PAVING := """
shader_type spatial;
uniform sampler2D grime : repeat_enable, filter_linear_mipmap;
void fragment() {
	vec2 w = (INV_VIEW_MATRIX * vec4(VERTEX, 1.0)).xz; vec2 q = w / vec2(0.9, 0.6); q.x += 0.5 * mod(floor(q.y), 2.0); vec2 k = fract(q); float far = clamp(length(fwidth(q)) * 2.0, 0.0, 1.0);
	float id = fract(sin(dot(floor(q), vec2(12.99, 78.23))) * 43758.5); float joint = 1.0 - step(0.03, k.x) * step(0.045, k.y); float n = texture(grime, w * 0.05).r, f = texture(grime, w * 0.5).r;
	vec3 c = vec3(0.25, 0.245, 0.235) * mix(1.0, mix(0.86, 1.1, id), 1.0 - far) * mix(0.75, 1.15, n) * mix(0.9, 1.1, f); c *= 1.0 - 0.45 * joint * (1.0 - far); ALBEDO = c; ROUGHNESS = 0.9; SPECULAR = 0.3;
}
"""
const GRASS := """
shader_type spatial;
uniform sampler2D grime : repeat_enable, filter_linear_mipmap;
void fragment() {
	vec2 w = (INV_VIEW_MATRIX * vec4(VERTEX, 1.0)).xz; float n = texture(grime, w * 0.02).r, f = texture(grime, w * 0.9).r, g = texture(grime, w * 0.13 + 0.3).r;
	vec3 c = mix(vec3(0.085, 0.125, 0.035), vec3(0.165, 0.18, 0.065), n) * mix(0.55, 1.35, f); c = mix(c, vec3(0.17, 0.13, 0.085) * mix(0.7, 1.2, f), smoothstep(0.6, 0.72, g) * 0.55); ALBEDO = c; ROUGHNESS = 0.96; SPECULAR = 0.15;
}
"""
