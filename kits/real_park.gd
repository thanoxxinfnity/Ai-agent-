class_name RealPark
extends Node3D
## A wild island for Godot 4: hills, a lake, jungle, winding trails between places that lie far apart, a fenced camp, and dinosaurs that live there.
## Needs real_air.gd. Models: aura-game add <project> jungle, and dinos.
##   park = RealPark.new(); park.park_seed = 3; add_child(park); RealAir.light(self, "morning", 300); hero.position = park.camp + Vector3.UP; hero.cam.yaw = park.gate; park.follow = hero
##   park.dino("velociraptor", park.near(park.places[2], 30))        # lives on its own; hurt(points, from); signals died, bit
## places: camp first, then the others {at, kind: "tower" | "nest" | "ruin" | "meadow" | "pad"}. It is a part, not a game: the game is yours to write.

@export var park_seed := 1
@export var size := 230.0                  # half the side of the island, metres
@export var thick := 1.0                   # jungle: 0.5 open land, 1.4 dense
@export var models := "res://models/jungle"
@export var beasts := "res://models/dinos"
var follow: Node3D
var gate := 0.0                         # hero.cam.yaw = park.gate looks out of the gate of the camp
var camp := Vector3.ZERO
var places: Array[Dictionary] = []
var water := -1.5
var trails: Array[PackedVector2Array] = []
const TILE := 58.0; const NEAR := 75.0
const N := 224                             # squares of the ground to a side
var _h := PackedFloat32Array(); var _way := PackedFloat32Array(); var _rng := RandomNumberGenerator.new(); var _hill := FastNoiseLite.new(); var _rough := FastNoiseLite.new(); var _lake := Vector2.ZERO
var _many := {}; var _scenes := {}; var _noise: NoiseTexture2D; var _trunks: StaticBody3D

func _ready() -> void:
	_rng.seed = park_seed * 6151 + 5; _hill.seed = park_seed; _hill.frequency = 0.0075; _hill.fractal_octaves = 4; _rough.seed = park_seed + 9; _rough.frequency = 0.05
	var n := FastNoiseLite.new(); n.frequency = 0.03; n.fractal_octaves = 4; _noise = NoiseTexture2D.new(); _noise.width = 256; _noise.height = 256; _noise.seamless = true; _noise.generate_mipmaps = true; _noise.noise = n
	_trunks = StaticBody3D.new(); _trunks.add_to_group("jungle"); add_child(_trunks)
	_plan(); _earth(); _sea(); _camp(); for p in places: _place(p)
	_green(); _flush()

# ---------------------------------------------------------------- asking the park
func height(x: float, z: float) -> float:
	var s := size * 2 / N; var u := clampf((x + size) / s, 0, N - 0.001); var v := clampf((z + size) / s, 0, N - 0.001); var i := int(u); var j := int(v); u -= i; v -= j; var w := N + 1
	return lerpf(lerpf(_h[j * w + i], _h[j * w + i + 1], u), lerpf(_h[j * w + w + i], _h[j * w + w + i + 1], u), v)
## the same place, on the ground
func ground(p: Vector3) -> Vector3: return Vector3(p.x, height(p.x, p.z), p.z)
func dry(p: Vector3) -> bool: return height(p.x, p.z) > water + 0.35 and absf(p.x) < size * 0.86 and absf(p.z) < size * 0.86
## a dry place on the ground about r metres from p
func near(p: Vector3, r: float) -> Vector3:
	for i in 30: var q := p + Vector3.FORWARD.rotated(Vector3.UP, _rng.randf() * TAU) * r * _rng.randf_range(0.6, 1.2); if dry(q) and steep(q) < 0.6: return ground(q)
	return ground(p)
func steep(p: Vector3) -> float: return Vector2(height(p.x + 2, p.z) - height(p.x - 2, p.z), height(p.x, p.z + 2) - height(p.x, p.z - 2)).length() / 4
func trail(p: Vector3) -> float:           # metres to the nearest trail
	var q := Vector2(p.x, p.z); var r := INF
	for t in trails: for i in t.size() - 1: r = minf(r, q.distance_to(Geometry2D.get_closest_point_to_segment(q, t[i], t[i + 1])))
	return r
func dino(kind: String, at: Vector3, herd := 0) -> Dino: var d := Dino.new(); d.kind = kind; d.park = self; d.herd = herd; add_child(d); d.global_position = ground(at) + Vector3.UP * 0.1; return d
func map_lines() -> Array: return trails
func dinos() -> Array: return get_children().filter(func(c): return c is Dino and c.alive())

# ---------------------------------------------------------------- the plan
func _plan() -> void:
	_lake = Vector2.from_angle(_rng.randf() * TAU) * size * 0.28; var spots: Array[Vector2] = []; var c := -_lake.normalized() * size * 0.55; spots.append(c); var kinds := ["tower", "nest", "meadow", "ruin", "pad", "meadow", "tower"]
	for i in 900:
		var p := Vector2(_rng.randf_range(-1, 1), _rng.randf_range(-1, 1)) * size * 0.7; if p.distance_to(_lake) < size * 0.27: continue
		if spots.all(func(q): return q.distance_to(p) > size * 0.36): spots.append(p)
		if spots.size() > kinds.size(): break
	var to := {}; to[0] = true                                            # every new place is joined to the nearest one that is already on a trail
	for i in range(1, spots.size()):
		var best := -1; var from := -1
		for a in spots.size(): if not to.has(a): for b: int in to: if best < 0 or spots[a].distance_to(spots[b]) < spots[best].distance_to(spots[from]): best = a; from = b
		to[best] = true; trails.append(_wind(spots[from], spots[best]))
	trails.append(_wind(spots[0], spots[spots.size() - 1]))
	var w := N + 1; _h.resize(w * w); _way.resize(w * w); var s := size * 2 / N
	for j in w: for i in w:
		var p := Vector2(i * s - size, j * s - size); var h := (_hill.get_noise_2dv(p) + 0.18) * 26.0 + _rough.get_noise_2dv(p) * 0.9; h = maxf(h, 0.6 + _rough.get_noise_2dv(p) * 0.6)
		var l := p.distance_to(_lake) / (size * 0.25) + _hill.get_noise_2dv(p * 3) * 0.35; h = lerpf(water - 4.5, h, smoothstep(0.45, 1.25, l))
		var rim := maxf(absf(p.x), absf(p.y)) / size; h += pow(smoothstep(0.84, 1.0, rim), 1.5) * (38 + _hill.get_noise_2dv(p * 2) * 40); _h[j * w + i] = h
	for k in spots.size(): _flatten(spots[k], 20.0 if k == 0 else 11.0)
	for t in trails: for q in t: _flatten(q, 2.2, 0.85)
	for t in trails: for a in t.size() - 1: _stain(t[a], t[a + 1], 2.3)
	_stain(spots[0], spots[0] + Vector2(0.1, 0), 15); camp = ground(Vector3(c.x, 0, c.y))
	for k in range(1, spots.size()): places.append({"at": ground(Vector3(spots[k].x, 0, spots[k].y)), "kind": kinds[k - 1]})

func _wind(a: Vector2, b: Vector2) -> PackedVector2Array:
	var o := PackedVector2Array(); var n := maxi(3, int(a.distance_to(b) / 5)); var side := (b - a).orthogonal().normalized(); var k := _rng.randf_range(-1, 1) * 0.16; var f := _rng.randf() * 9
	for i in n + 1:
		var t := float(i) / n; var p := a.lerp(b, t) + side * (sin(t * PI) * k + sin(t * 9 + f) * sin(t * PI) * 0.05) * a.distance_to(b); var v := p - _lake; var r := size * 0.3
		if v.length() < r: p = _lake + v.normalized() * r                  # around the lake, not through it
		o.append(p)
	return o

func _near(p: Vector2, r: float, f: Callable) -> void:
	var s := size * 2 / N; var w := N + 1
	for j in range(maxi(0, int((p.y - r + size) / s)), mini(w, int((p.y + r + size) / s) + 2)): for i in range(maxi(0, int((p.x - r + size) / s)), mini(w, int((p.x + r + size) / s) + 2)): f.call(j * w + i, Vector2(i * s - size, j * s - size).distance_to(p))
func _flatten(p: Vector2, r: float, k := 1.0) -> void: var y := maxf(height(p.x, p.y), water + 1.4); _near(p, r * 2, func(i, d): _h[i] = lerpf(_h[i], y, k * (1 - smoothstep(r, r * 2, d))))
func _stain(a: Vector2, b: Vector2, r: float) -> void: _near((a + b) / 2, r + 5 + a.distance_to(b) / 2, func(i, _d): var s := size * 2 / N; var q := Vector2(i % (N + 1) * s - size, i / (N + 1) * s - size); _way[i] = maxf(_way[i], 1 - smoothstep(r * 0.6, r + 1.4, q.distance_to(Geometry2D.get_closest_point_to_segment(q, a, b)))))

func _earth() -> void:
	var w := N + 1; var s := size * 2 / N; var mat := ShaderMaterial.new(); mat.shader = Shader.new(); mat.shader.code = RealAir.even(EARTH); mat.set_shader_parameter("grime", _noise); mat.set_shader_parameter("water", water); var part := 28
	for cj in N / part: for ci in N / part:
		var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES); var mid := Vector3((ci + 0.5) * part * s - size, 0, (cj + 0.5) * part * s - size)
		for j in range(cj * part, (cj + 1) * part + 1): for i in range(ci * part, (ci + 1) * part + 1):
			var hx := _h[j * w + mini(i + 1, N)] - _h[j * w + maxi(i - 1, 0)]; var hz := _h[mini(j + 1, N) * w + i] - _h[maxi(j - 1, 0) * w + i]
			st.set_normal(Vector3(-hx, 2 * s, -hz).normalized()); st.set_color(Color(_way[j * w + i], 0, 0)); st.add_vertex(Vector3(i * s - size, _h[j * w + i], j * s - size) - mid)
		for j in part: for i in part: var a := j * (part + 1) + i; for k: int in [a, a + 1, a + part + 2, a, a + part + 2, a + part + 1]: st.add_index(k)
		var m := MeshInstance3D.new(); m.mesh = st.commit(); m.material_override = mat; m.position = mid; add_child(m)
	var body := StaticBody3D.new(); body.add_to_group("ground"); add_child(body); var c := CollisionShape3D.new(); var h := HeightMapShape3D.new(); h.map_width = w; h.map_depth = w; var d := PackedFloat32Array(); d.resize(_h.size()); for i in _h.size(): d[i] = _h[i] / s
	h.map_data = d; c.shape = h; c.scale = Vector3.ONE * s; body.add_child(c)
	for k in 4: var b := BoxShape3D.new(); b.size = Vector3(size * 2.2, 160, 2); var e := CollisionShape3D.new(); e.shape = b; e.transform = Transform3D(Basis(Vector3.UP, k * PI / 2), Vector3(0, 40, -size * 0.93).rotated(Vector3.UP, k * PI / 2)); body.add_child(e)

func _sea() -> void:
	var m := MeshInstance3D.new(); var p := PlaneMesh.new(); p.size = Vector2.ONE * size * 1.1; m.mesh = p; m.position = Vector3(_lake.x, water, _lake.y); var t := ShaderMaterial.new(); t.shader = Shader.new(); t.shader.code = RealAir.even(WATER); t.set_shader_parameter("grime", _noise); m.material_override = t; add_child(m)

func _camp() -> void:
	var c := Vector2(camp.x, camp.z); var out := trails[0][2] - c; var a := atan2(out.x, out.y); gate = atan2(-out.x, -out.y); var at := func(x: float, z: float) -> Vector2: return c + Vector2(x, z).rotated(-a)
	_put("cabin", at.call(-8, -7), a + 0.5, 1.0, true); _put("jeep", at.call(7, 2), a + 2.6, 1.0, true); _put("generator", at.call(4, -10), a, 1.0, true); _put("watchtower", at.call(11, -9), a + 0.3, 1.0, true)
	for i in 5: _put("crate", at.call(-4 + i * 1.3, -11 + (i % 2) * 1.2), i * 0.7, 1.0, true)
	var ring := PackedVector2Array(); for i in 25: if i > 0 and i < 24: ring.append(c + Vector2.from_angle(PI / 2 - a + i * TAU / 24) * 19)
	fence(ring)

## a tall wire fence with concrete posts and yellow lamps along these points: around a camp, a pen, a gate
func fence(line: PackedVector2Array, tall := 4.2) -> void:
	var post := BoxMesh.new(); post.size = Vector3(0.32, tall + 1, 0.32); var wire := BoxMesh.new(); wire.size = Vector3(0.025, 0.025, 1); var lamp := BoxMesh.new(); lamp.size = Vector3(0.18, 0.2, 0.18); var b := StaticBody3D.new(); b.add_to_group("fence"); add_child(b); var P: Array[Transform3D] = []; var W: Array[Transform3D] = []; var L: Array[Transform3D] = []
	for i in line.size():
		var p := ground(Vector3(line[i].x, 0, line[i].y)); P.append(Transform3D(Basis(), p + Vector3.UP * (tall - 1) / 2)); L.append(Transform3D(Basis(), p + Vector3.UP * (tall + 0.1)))
		if i == line.size() - 1: break
		var q := ground(Vector3(line[i + 1].x, 0, line[i + 1].y)); for k in 9: var y := Vector3.UP * (0.35 + k * (tall - 0.6) / 8); var v := q - p; W.append(Transform3D(Basis.looking_at(v.normalized()).scaled_local(Vector3(1, 1, v.length())), (p + q) / 2 + y))
		var s := BoxShape3D.new(); s.size = Vector3(0.3, tall, p.distance_to(q)); var c := CollisionShape3D.new(); c.shape = s; c.transform = Transform3D(Basis.looking_at((q - p).normalized()), (p + q) / 2 + Vector3.UP * tall / 2); b.add_child(c)
	for x: Array in [[post, P, Color(0.42, 0.42, 0.4), 0.0, 0.9], [wire, W, Color(0.5, 0.52, 0.54), 0.7, 0.4], [lamp, L, Color(1, 0.72, 0.15), 0.0, 0.5]]:
		var m := StandardMaterial3D.new(); m.albedo_color = x[2]; m.metallic = x[3]; m.roughness = x[4]; if x[0] == lamp: m.emission_enabled = true; m.emission = x[2]; m.emission_energy_multiplier = 1.5
		var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.mesh = x[0]; mm.instance_count = x[1].size(); for i in x[1].size(): mm.set_instance_transform(i, x[1][i])
		var n := MultiMeshInstance3D.new(); n.multimesh = mm; n.material_override = m; add_child(n)

func _place(p: Dictionary) -> void:
	var c := Vector2(p.at.x, p.at.z); var a := _rng.randf() * TAU
	match p.kind:
		"tower": _put("watchtower", c, a, 1.0, true); _put("crate", c + Vector2.from_angle(a) * 4, a, 1.0, true); _put("generator", c - Vector2.from_angle(a + 1) * 5, a, 1.0, true)
		"nest": _put("nest", c, a, 1.0); for i in 7: _put("boulder", c + Vector2.from_angle(i * 0.9 + a) * _rng.randf_range(8, 12), i * 2.0, _rng.randf_range(0.7, 1.5), true)
		"ruin": _put("cabin", c, a, 1.0, true); _put("jeep", c + Vector2.from_angle(a) * 8, a + 1, 1.0, true); for i in 4: _put("crate", c + Vector2.from_angle(a + 2 + i * 0.4) * 7, i * 1.0, 1.0, true)
		"pad": _put("helicopter", c, a, 1.0, true); _put("crate", c + Vector2.from_angle(a) * 8, a, 1.0, true)

func _green() -> void:
	var clear := func(p: Vector3, r: float) -> bool: return p.distance_to(camp) > 21 + r and places.all(func(q): return q.at.distance_to(p) > (24.0 if q.kind == "meadow" else 10.0) + r)
	var way := func(p: Vector3) -> float: var s := size * 2 / N; return _way[clampi(roundi((p.z + size) / s), 0, N) * (N + 1) + clampi(roundi((p.x + size) / s), 0, N)]
	for i in int(2100 * thick * pow(size / 230.0, 2)):                       # trees in groves: where the noise is high they stand close, elsewhere there is light
		var p := Vector3(_rng.randf_range(-1, 1) * size, 0, _rng.randf_range(-1, 1) * size); p = ground(p); var g := _hill.get_noise_2d(p.x * 3 + 500, p.z * 3); var edge := maxf(absf(p.x), absf(p.z)) > size * 0.82
		if p.y < water + 0.5 or way.call(p) > 0.02 or not clear.call(p, 0) or (g < _rng.randf_range(-0.35, 0.12) and not edge) or steep(p) > 1.6: continue
		var shore := p.y < water + 2.6; var w := _rng.randf(); var kind := ("palm" if w < 0.75 else "tree_fern") if shore else "tree_pine" if edge and w < 0.35 else "tree_jungle" if w < 0.4 else "tree_wide" if w < 0.62 else "palm" if w < 0.78 else "tree_fern"
		_put(kind, Vector2(p.x, p.z), _rng.randf() * TAU, _rng.randf_range(0.8, 1.35), false, -0.15)
		if not edge: var cy := CylinderShape3D.new(); cy.radius = 0.38; cy.height = 7; var c := CollisionShape3D.new(); c.shape = cy; c.position = p + Vector3.UP * 3; _trunks.add_child(c)
	for i in int(110 * pow(size / 230.0, 2)):
		var p := ground(Vector3(_rng.randf_range(-0.9, 0.9) * size, 0, _rng.randf_range(-0.9, 0.9) * size)); if way.call(p) > 0.01 or not clear.call(p, 2) or p.y < water - 1: continue
		if steep(p) > 0.7 and _rng.randf() < 0.5: _put("cliff", Vector2(p.x, p.z), _rng.randf() * TAU, _rng.randf_range(0.6, 1.1), true, -0.8)
		else: _put("boulder", Vector2(p.x, p.z), _rng.randf() * TAU, _rng.randf_range(0.5, 1.7), true, -0.2)
	for i in int(11000 * thick * pow(size / 230.0, 2)):                       # the low green: most of it along the trails, where one walks
		var p: Vector3
		if i % 2 == 0: var t := trails[_rng.randi() % trails.size()]; var k := _rng.randi() % (t.size() - 1); var q := t[k].lerp(t[k + 1], _rng.randf()) + Vector2.from_angle(_rng.randf() * TAU) * _rng.randf_range(2.4, 15); p = ground(Vector3(q.x, 0, q.y))
		else: p = ground(Vector3(_rng.randf_range(-0.88, 0.88) * size, 0, _rng.randf_range(-0.88, 0.88) * size))
		if p.y < water + 0.25 or way.call(p) > 0.3 or p.distance_to(camp) < 18 or steep(p) > 1.1: continue
		var w := _rng.randf(); _put("grass_tall" if w < 0.62 else "fern" if w < 0.8 else "fern_big" if w < 0.92 else "bush", Vector2(p.x, p.z), _rng.randf() * TAU, _rng.randf_range(0.7, 1.35), false, -0.04)

const DARK := {"boulder": Color(0.5, 0.49, 0.45), "cliff": Color(0.62, 0.6, 0.55)}
func _scene(name_: String) -> Dictionary:
	if _scenes.has(name_): return _scenes[name_]
	var r := {}; var f := "%s/%s.glb" % [models, name_]
	if ResourceLoader.exists(f):
		var n: Node3D = (load(f) as PackedScene).instantiate()
		for m: MeshInstance3D in n.find_children("*", "MeshInstance3D", true, false):
			var x := Transform3D(); var k: Node = m
			while k != n and k is Node3D: x = (k as Node3D).transform * x; k = k.get_parent()
			for i in m.mesh.get_surface_count():
				var t := m.mesh.surface_get_material(i) as BaseMaterial3D
				if t and t.transparency != BaseMaterial3D.TRANSPARENCY_DISABLED: m.mesh.surface_set_material(i, RealAir.leaf(t.albedo_texture, Color(1.0, 0.95, 0.72) if name_.begins_with("grass") else Color(0.86, 0.82, 0.74)))
				elif t and name_ in DARK: t.albedo_color = DARK[name_]; t.roughness = 0.95; t.specular_mode = BaseMaterial3D.SPECULAR_DISABLED
			r = {"mesh": m.mesh, "x": x, "box": x * m.get_aabb()}; break
		n.free()
	_scenes[name_] = r; return r

func _put(name_: String, p: Vector2, turn: float, s := 1.0, hard := false, sink := 0.0) -> void:
	if _scene(name_).is_empty(): return
	var y := height(p.x, p.y) + sink; var at := Transform3D(Basis(Vector3.UP, turn).scaled(Vector3.ONE * s), Vector3(p.x, y, p.y)); var tile := Vector2i(floori(p.x / TILE), floori(p.y / TILE))
	if not _many.has(name_): _many[name_] = {}
	if not _many[name_].has(tile): _many[name_][tile] = []
	_many[name_][tile].append(at)
	if hard: var b := BoxShape3D.new(); var box: AABB = _scene(name_).box; b.size = box.size * 0.82 * s; var c := CollisionShape3D.new(); c.shape = b; c.transform = Transform3D(Basis(Vector3.UP, turn), at * box.get_center()); _trunks.add_child(c)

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
	if n in ["grass_tall", "fern", "fern_big", "bush"]: m.visibility_range_end = 62.0; m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	elif low < 3: m.visibility_range_end = 150.0

const EARTH := """
shader_type spatial;
uniform sampler2D grime : repeat_enable, filter_linear_mipmap; uniform float water;
varying vec3 w; varying float up;
void vertex() { w = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; up = NORMAL.y; }
void fragment() {
	float n = texture(grime, w.xz * 0.018).r, f = texture(grime, w.xz * 0.31).r * 0.45 + texture(grime, w.zx * 1.7).r * 0.55, m = texture(grime, w.xz * 0.11 + 0.37).r;
	vec3 grass = mix(vec3(0.075, 0.105, 0.03), vec3(0.155, 0.165, 0.055), n) * mix(0.5, 1.4, f); vec3 mud = vec3(0.2, 0.145, 0.095) * mix(0.55, 1.3, f) * mix(0.8, 1.15, m); vec3 rock = vec3(0.25, 0.24, 0.22) * mix(0.5, 1.35, texture(grime, vec2(w.x + w.z, w.y * 2.2) * 0.035).r * 0.6 + texture(grime, vec2(w.x - w.z, w.y * 1.6) * 0.16).r * 0.4);
	float path = smoothstep(0.25, 0.75, COLOR.r + (m - 0.5) * 0.7); vec3 c = mix(grass, vec3(0.13, 0.105, 0.065) * mix(0.6, 1.3, f), smoothstep(0.55, 0.7, m) * 0.6); c = mix(c, mud, path);
	c = mix(c, rock, smoothstep(0.84, 0.7, up + (m - 0.5) * 0.2)); float wet = smoothstep(1.3, 0.1, w.y - water); c = mix(c, mud * 0.75, wet); ALBEDO = c; ROUGHNESS = mix(0.96, 0.45, max(wet, path * smoothstep(0.55, 0.75, n) * 0.5)); SPECULAR = 0.25;
	float e = 0.02, b = texture(grime, w.zx * 1.7).r; vec2 g = vec2(b - texture(grime, (w.zx + vec2(0.0, e)) * 1.7).r, b - texture(grime, (w.zx + vec2(e, 0.0)) * 1.7).r) * 1.5 * smoothstep(30.0, 3.0, -VERTEX.z); NORMAL = normalize(NORMAL + (VIEW_MATRIX * vec4(g.x, 0.0, g.y, 0.0)).xyz);
}
"""
const WATER := """
shader_type spatial;
render_mode cull_disabled;
uniform sampler2D grime : repeat_enable, filter_linear_mipmap; varying vec3 w;
void vertex() { w = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; }
void fragment() {
	vec2 a = w.xz * 0.06 + TIME * vec2(0.012, 0.007), b = w.xz * 0.11 - TIME * vec2(0.009, 0.014); float e = 0.01; float h = texture(grime, a).r + texture(grime, b).r;
	vec2 g = vec2(texture(grime, a + vec2(e, 0.0)).r + texture(grime, b + vec2(e, 0.0)).r - h, texture(grime, a + vec2(0.0, e)).r + texture(grime, b + vec2(0.0, e)).r - h); NORMAL = normalize((VIEW_MATRIX * vec4(-g.x * 1.6, 1.0, -g.y * 1.6, 0.0)).xyz);
	float fr = pow(1.0 - clamp(dot(NORMAL, VIEW), 0.0, 1.0), 4.0); ALBEDO = mix(vec3(0.035, 0.07, 0.06), vec3(0.3, 0.38, 0.42), fr); ROUGHNESS = 0.08; SPECULAR = 0.6; ALPHA = mix(0.82, 0.97, fr);
}
"""

## ---------------------------------------------------------------- an animal with a mind of its own
## Meat eaters wander, hear and see, roar, hunt, bite, and give up; raptors come from the sides. Plant eaters graze in herds, flee together, and the armoured ones charge.
class Dino extends CharacterBody3D:
	signal died
	signal bit(points: float)
	signal noticed
	# length, height, walk and run of the clip, run of the animal, health, bite, sees (metres), eats meat
	const KINDS := {"tyrannosaurus": [9.0, 3.9, 1.1, 5.7, 7.4, 900, 45, 55, true], "carnotaurus": [6.2, 2.7, 1.0, 4.8, 8.4, 420, 28, 55, true], "velociraptor": [2.8, 1.25, 0.8, 3.0, 8.6, 75, 11, 45, true], "dilophosaurus": [4.8, 2.1, 1.2, 4.2, 7.2, 190, 17, 45, true], "spinosaurus": [11.0, 4.6, 1.1, 5.7, 6.8, 1100, 50, 50, true],
		"parasaurolophus": [7.5, 3.3, 1.0, 5.2, 7.6, 320, 0, 30, false], "triceratops": [7.0, 2.9, 0.9, 2.6, 6.2, 800, 30, 16, false], "stegosaurus": [8.0, 3.4, 0.9, 2.6, 4.2, 700, 26, 13, false], "ankylosaurus": [7.0, 2.1, 0.8, 2.3, 4.0, 850, 28, 12, false], "brachiosaurus": [16.0, 10.5, 1.3, 3.7, 4.4, 2200, 0, 14, false]}
	var kind := "velociraptor"; var park: RealPark; var herd := 0; var health := 100.0; var tall := 1.5; var long := 3.0; var mood := "graze"; var prey: Node3D
	var _k: Array; var _a: AnimationPlayer; var _m: Node3D; var _t := 0.0; var _goal := Vector3.ZERO; var _home := Vector3.ZERO; var _hit := 0.0; var _clip := ""; var _stuck := 0.0; var _mind := 0.0; var _side := 1.0; var _sees := false; var _foot := 0.0; var _rng := RandomNumberGenerator.new()

	func _ready() -> void:
		_k = KINDS[kind]; long = _k[0]; tall = _k[1]; health = _k[5]; _rng.randomize(); _side = [-1.0, 1.0][_rng.randi() % 2]; add_to_group("dino"); add_to_group("enemy"); floor_snap_length = 0.8; floor_max_angle = deg_to_rad(55); collision_layer = 3
		_m = (load("%s/%s.glb" % [park.beasts, kind]) as PackedScene).instantiate(); add_child(_m); _a = _m.find_child("AnimationPlayer", true, false); _a.playback_default_blend_time = 0.25; 
		for g: GeometryInstance3D in _m.find_children("*", "GeometryInstance3D", true, false): g.extra_cull_margin = 3; g.visibility_range_end = 260; for i in (g.mesh.get_surface_count() if g is MeshInstance3D else 0):
				var t := g.mesh.surface_get_material(i) as BaseMaterial3D
				if t: t.albedo_color = Color(0.78, 0.75, 0.69); t.roughness = 0.8; t.metallic = 0; t.metallic_specular = 0.25
		var r := minf(tall * 0.3, 1.5); var s := SphereShape3D.new(); s.radius = r; var c := CollisionShape3D.new(); c.shape = s; c.position.y = r; add_child(c)
		var b := CapsuleShape3D.new(); b.radius = minf(tall * 0.24, 1.3); b.height = long * 0.62; var d := CollisionShape3D.new(); d.shape = b; d.rotation.x = PI / 2; d.position = Vector3(0, minf(tall * 0.62, 4.5), 0); add_child(d)
		rotation.y = _rng.randf() * TAU; _home = global_position; (func(): _home = global_position; _goal = _home).call_deferred(); _t = _rng.randf_range(0, 4); _play("idle")

	func alive() -> bool: return mood != "dead"
	func hurt(points: float, from := Vector3.ZERO) -> void:
		if mood == "dead": return
		health -= points
		if health <= 0: _voice(0); mood = "dead"; _clip = ""; _play("die"); collision_layer = 2; remove_from_group("enemy"); died.emit(); var t := create_tween(); t.tween_interval(25); t.tween_property(self, "position:y", position.y - tall, 4); t.tween_callback(queue_free); return
		if is_instance_valid(park.follow): prey = park.follow
		if _k[8] or _k[6] > 0 and points > 10:
			if mood != "attack": _go("hunt", 12)
		else: _flee(from)
		for o in park.dinos():
			if o == self or herd == 0 or o.herd != herd or o.global_position.distance_to(global_position) > 40: continue
			if _k[8]:
				o.prey = prey; if o.mood in ["graze", "wander"]: o._go("hunt", 10)
			elif o.mood != "flee": o._flee(from)

	func _go(m: String, t: float) -> void: mood = m; _t = t; if m == "roar": _voice()
	func _flee(from: Vector3) -> void:
		var v := global_position - from; v.y = 0; _goal = global_position + v.normalized().rotated(Vector3.UP, _rng.randf_range(-0.5, 0.5)) * 60; _go("flee", 9)
		if not park.dry(_goal): _goal = _home
	func _play(c: String, speed := 1.0) -> void:
		if c != _clip and _a.has_animation(c): _clip = c; _a.get_animation(c).loop_mode = Animation.LOOP_LINEAR if c in ["idle", "walk", "run", "eat"] else Animation.LOOP_NONE; _a.play(c, 0.25)
		_a.speed_scale = clampf(speed, 0.5, 2.4)
	func _voice(db := 4.0) -> void: RealAir.play(self, "roar_big" if tall > 2.5 and _k[8] else "roar_small" if _k[8] else "call_herd", db, clampf(1.5 - tall * 0.13, 0.7, 1.3), 140)

	## the noise a hero makes: running is heard far, crouching hardly
	func _feel(me: Node3D) -> bool:
		var v := me.global_position - global_position; var d := v.length(); var far: float = _k[7]; var loud := 1.0
		if "crouch" in me and me.crouch: loud = 0.35
		elif "velocity" in me and me.velocity.length() > 5.5: loud = 1.25
		if d > far * loud: return false
		if d < far * 0.3 * loud: return true
		if global_basis.z.dot(v / d) < 0.2: return false
		var q := PhysicsRayQueryParameters3D.create(global_position + Vector3.UP * tall * 0.8, me.global_position + Vector3.UP * 1.2, 1, [get_rid(), me.get_rid()] if me is CollisionObject3D else [get_rid()]); return get_world_3d().direct_space_state.intersect_ray(q).is_empty()

	func _physics_process(dt: float) -> void:
		if not is_on_floor(): velocity.y -= 22 * dt
		if global_position.y < -40: global_position = park.ground(_home) + Vector3.UP
		if mood == "dead": velocity.x = 0; velocity.z = 0; move_and_slide(); return
		var me: Node3D = park.follow; var there: bool = is_instance_valid(me) and (not me.has_method("alive") or me.alive()); var far := global_position.distance_to(me.global_position) if is_instance_valid(me) else 999.0
		if far > 170 and mood != "flee": return                            # far away it sleeps, and costs nothing
		_t -= dt; _hit -= dt; _mind -= dt; var want := 0.0; var aim := _goal
		if _mind < 0: _mind = 0.3; _sees = there and _feel(me)
		if _sees and mood in ["graze", "wander"]:
			if _k[8]: prey = me; noticed.emit(); _go("roar", 1.5 if tall < 2 else 2.2)
			elif _k[6] > 0 and far < _k[7] * 0.7: prey = me; _go("roar", 1.6)
			elif _k[6] == 0 and far < _k[7] * 0.8: _flee(me.global_position)
		match mood:
			"graze":
				_play("eat" if not _k[8] and int(_home.x) % 2 == 0 or _k[8] and _t > 5 else "idle"); if _t < 0: _goal = park.near(_home, 26); _go("wander", 22)
			"wander":
				want = _k[2] * 1.15; if _t < 0 or _flat(_goal) < long * 0.4 + 1: _go("graze", _rng.randf_range(3, 9))
			"roar":
				aim = prey.global_position if is_instance_valid(prey) else _goal; _play("roar"); if _t < 0: _go("hunt", 14)
			"hunt":
				if not is_instance_valid(prey) or not there or _t < 0: _goal = park.near(_home, 12); _go("wander", 30)
				else:
					if _sees: _t = maxf(_t, 7)
					aim = prey.global_position; want = _k[4]; var d := _flat(aim); if herd > 0 and d > 9: var v := (aim - global_position).normalized(); aim += v.cross(Vector3.UP) * _side * minf(d * 0.5, 12)
					if d < long * 0.5 + 1.1 and absf(prey.global_position.y - global_position.y) < tall + 1 and _hit < 0: _go("attack", 0.95); _hit = 1.5; _clip = ""; _play("attack", 1.1); RealAir.play(self, "bite", 2)
					elif d < long * 0.45 + 0.6: want = 0
			"attack":
				aim = prey.global_position if is_instance_valid(prey) else aim; want = 1.5 if _flat(aim) > long * 0.5 else 0.0
				if _t < 0.5 and _t + dt >= 0.5 and there and _flat(aim) < long * 0.5 + 1.9 and absf(aim.y - global_position.y) < tall + 1 and prey.has_method("hurt"): prey.hurt(_k[6], global_position); bit.emit(_k[6])
				if _t < 0: _go("hunt", 10)
			"flee":
				want = _k[4]; if _t < 0 or _flat(_goal) < 4: _home = park.ground(global_position); _go("graze", 6)
		# the way: round trees and deep water
		var dir := aim - global_position; dir.y = 0; dir = dir.normalized()
		if want > 0:
			var ahead := global_position + global_basis.z * (long * 0.5 + 3); if not park.dry(ahead) and park.height(ahead.x, ahead.z) < park.water - 0.9 or _stuck > 0: dir = dir.rotated(Vector3.UP, _side * 1.3)
		if dir.length() > 0.1 and mood != "graze": rotation.y = rotate_toward(rotation.y, atan2(dir.x, dir.z), (2.6 if tall > 2.5 else 4.5) * dt)
		var go := global_basis.z * want * maxf(0.15, global_basis.z.dot(dir)); var flat := Vector3(velocity.x, 0, velocity.z).move_toward(go, 12 * dt); velocity.x = flat.x; velocity.z = flat.z; move_and_slide(); var real := Vector3(velocity.x, 0, velocity.z).length()
		_stuck = _stuck - dt if _stuck > 0 else 0.0; if want > 1 and real < want * 0.25 and flat.length() < want * 0.3 and is_on_wall() and _stuck <= 0: _stuck = 1.1; if _rng.randf() < 0.4: _side = -_side
		if want > 0 or mood == "hunt":
			if real < 0.35: _play("idle")
			elif real < lerpf(_k[2], _k[3], 0.45): _play("walk", real / _k[2])
			else: _play("run", real / _k[3])
		if real > 0.5 and tall > 1.8: _foot -= real * dt; if _foot < 0: _foot = long * (0.3 if real < 3 else 0.5); RealAir.play(self, "stomp", clampf(tall * 2.5 - 12, -12, 6), clampf(1.4 - tall * 0.1, 0.6, 1.2), 60)
		# the body lies on the slope
		if is_on_floor() and far < 90: var n := global_basis.inverse() * get_floor_normal(); _m.rotation.x = lerpf(_m.rotation.x, clampf(atan2(n.z, n.y), -0.5, 0.5), 4 * dt); _m.rotation.z = lerpf(_m.rotation.z, clampf(-atan2(n.x, n.y), -0.35, 0.35), 4 * dt)

	func _flat(p: Vector3) -> float: return Vector2(p.x - global_position.x, p.z - global_position.z).length()
