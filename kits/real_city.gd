class_name RealCity
extends Node3D
## A city without an end for Godot 4, made in code: whole windows at their real size, set-back towers, shops, kerbs, lamps, and streets that
## go on in every direction. With it a camera that never enters a wall (RealCity.Cam) and a swing rope that only holds on buildings
## (RealCity.Swing). Mobile, Compatibility and Forward+. Mobile phones: radius 4. It is a part, not a game: the game is yours to write.

const CELL := 52.0      # from one street's middle to the next
const ROAD := 12.0      # kerb to kerb
const WALK := 3.5       # pavement
const BAY := 3.2        # one window with its piece of wall; every wall is a whole number of them
const FLOOR := 3.5
const SHOP := 4.5       # height of the ground floor

var follow: Node3D                      # the city grows around this one
var radius := 5                         # cells in every direction
var city_seed := 1
var tall := 1.0                         # 0.4 a small town, 1 a city, 1.6 towers
var night := 0.12                       # how many windows are lit: 0.12 by day, 0.5 at night
var cars: Array[PackedScene] = []       # parked along the kerb, real size, facing -z
var trees: Array[PackedScene] = []      # on the pavement, real size
var _chunks := {}
var _wait: Array[Vector2i] = []
var _walls: ShaderMaterial
var _street: ShaderMaterial
var _last := Vector2i(99999, 99999)

func _ready():
	_walls = ShaderMaterial.new(); _walls.shader = Shader.new(); _walls.shader.code = WALLS; _walls.set_shader_parameter("lit", night)
	_street = ShaderMaterial.new(); _street.shader = Shader.new(); _street.shader.code = STREET
	var n := FastNoiseLite.new(); n.frequency = 0.03; n.fractal_octaves = 4
	var t := NoiseTexture2D.new(); t.width = 256; t.height = 256; t.seamless = true; t.generate_mipmaps = true; t.noise = n
	for m: ShaderMaterial in [_walls, _street]: m.set_shader_parameter("grime", t)
	grow(true)

func _process(_d): grow(false)

static func cell_of(p: Vector3) -> Vector2i: return Vector2i(roundi(p.x / CELL), roundi(p.z / CELL))

## the middle of a crossing near p: a good place to start. Cells have their street crossing in the middle
static func crossing(p := Vector3.ZERO) -> Vector3: return Vector3(roundf(p.x / CELL) * CELL, 0, roundf(p.z / CELL) * CELL)

## builds what is missing around the one it follows; all at once (behind a loading screen) or two cells a frame
func grow(all: bool) -> void:
	var at := cell_of(follow.global_position) if is_instance_valid(follow) else Vector2i.ZERO
	if at != _last:
		_last = at; _wait.clear()
		for x in range(-radius, radius + 1): for z in range(-radius, radius + 1):
			if Vector2(x, z).length() <= radius + 0.5 and not _chunks.has(at + Vector2i(x, z)): _wait.append(at + Vector2i(x, z))
		_wait.sort_custom(func(a, b): return (a - at).length_squared() < (b - at).length_squared())
		for c: Vector2i in _chunks.keys(): if (c - at).length() > radius + 1.8: _chunks[c].queue_free(); _chunks.erase(c)
	for i in _wait.size() if all else mini(2, _wait.size()): _build(_wait.pop_front())

## the fog that hides where the city is still growing. Call it after the environment has its sky; fog and horizon get one colour
func haze(env: Environment, colour := Color(0.72, 0.8, 0.9)) -> void:
	env.fog_enabled = true; env.fog_mode = Environment.FOG_MODE_DEPTH; env.fog_light_color = colour; env.fog_sky_affect = 0.0; env.fog_sun_scatter = 0.1
	env.fog_depth_begin = CELL * 0.8; env.fog_depth_end = CELL * (radius - 0.3); env.fog_depth_curve = 1.1; env.fog_density = 1.0
	if env.sky and env.sky.sky_material is ProceduralSkyMaterial:
		var s: ProceduralSkyMaterial = env.sky.sky_material
		s.sky_horizon_color = colour; s.ground_horizon_color = colour; s.ground_bottom_color = colour

func _build(c: Vector2i) -> void:
	var rng := RandomNumberGenerator.new(); rng.seed = hash([c.x, c.y, city_seed])
	var root := StaticBody3D.new(); root.position = Vector3(c.x * CELL, 0, c.y * CELL); root.add_to_group("city"); add_child(root); _chunks[c] = root
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	# the ground of the cell: the crossing in the middle, a quarter of a block in each corner
	var g := PlaneMesh.new(); g.size = Vector2(CELL, CELL)
	var gm := MeshInstance3D.new(); gm.mesh = g; gm.material_override = _street; root.add_child(gm)
	_solid(root, Vector3(0, -0.5, 0), Vector3(CELL, 1, CELL))
	var houses := StaticBody3D.new(); houses.add_to_group("building"); root.add_child(houses)
	var half := CELL / 2
	for sx: float in [-1.0, 1.0]: for sz: float in [-1.0, 1.0]:
		var side := half - ROAD / 2                                         # the quarter block, kerb to the cell's edge
		var mid := Vector3(sx * (ROAD / 2 + side / 2), 0, sz * (ROAD / 2 + side / 2))
		_box(st, mid + Vector3(0, 0.08, 0), Vector3(side, 0.16, side), Color(0.55, 0.55, 0.54, 0.0), 0.0)
		_solid(root, mid + Vector3(0, 0.08, 0), Vector3(side, 0.16, side))
		_house(st, houses, rng, sx, sz, side - WALK)
		var lamp := Vector3(sx * (ROAD / 2 + 0.7), 0.16, sz * (ROAD / 2 + 9.0))
		_box(st, lamp + Vector3(0, 3.5, 0), Vector3(0.14, 7, 0.14), Color(0.16, 0.18, 0.18, 0.0), 0.0)
		_box(st, lamp + Vector3(-sx * 1.0, 7, 0), Vector3(2.2, 0.1, 0.1), Color(0.16, 0.18, 0.18, 0.0), 0.0)
		_box(st, lamp + Vector3(-sx * 2.0, 6.95, 0), Vector3(0.7, 0.12, 0.3), Color(1, 0.9, 0.7, 0.9), 0.0)
		if trees.size() and rng.randf() < 0.7: _put(root, trees[rng.randi() % trees.size()], Vector3(sx * (ROAD / 2 + 0.9), 0.16, sz * (ROAD / 2 + 15.0)), rng.randf() * TAU)
		if cars.size() and rng.randf() < 0.6:
			var p := Vector3(sx * (ROAD / 2 - 1.25), 0, sz * (half - 6.0)); _put(root, cars[rng.randi() % cars.size()], p, 0.0 if sx > 0 else PI)
			_solid(root, p + Vector3.UP * 0.7, Vector3(1.9, 1.4, 4.4))
	st.generate_tangents()
	var m := MeshInstance3D.new(); m.mesh = st.commit(); m.material_override = _walls; root.add_child(m)

func _put(root: Node3D, s: PackedScene, p: Vector3, turn: float) -> void:
	var n: Node3D = s.instantiate(); n.position = p; n.rotation.y = turn; root.add_child(n)

func _solid(body: StaticBody3D, p: Vector3, size: Vector3) -> void:
	var b := BoxShape3D.new(); b.size = size
	var s := CollisionShape3D.new(); s.shape = b; s.position = p; body.add_child(s)

# one house in a corner of the cell: a base with shops, a shaft that steps back, a cornice on every step, things on the roof
func _house(st: SurfaceTool, body: StaticBody3D, rng: RandomNumberGenerator, sx: float, sz: float, room: float) -> void:
	var style := [0.2, 0.2, 0.4, 0.4, 0.6, 0.8][rng.randi() % 6] as float        # brick, plaster, stone bands, glass
	var tint: Color = {0.2: [Color(0.45, 0.2, 0.15), Color(0.55, 0.33, 0.22), Color(0.36, 0.2, 0.17), Color(0.6, 0.47, 0.36)], 0.4: [Color(0.74, 0.69, 0.6), Color(0.62, 0.64, 0.64), Color(0.8, 0.74, 0.66), Color(0.58, 0.5, 0.44)],
		0.6: [Color(0.66, 0.61, 0.53), Color(0.5, 0.5, 0.5)], 0.8: [Color(0.3, 0.38, 0.44), Color(0.22, 0.28, 0.32), Color(0.35, 0.4, 0.4)]}[style][rng.randi() % (2 if style == 0.6 else 3)]
	tint = tint.lerp(Color(rng.randf(), rng.randf(), rng.randf()), 0.05); tint.a = style
	var bays := int((room - 0.3) / BAY); var w := bays - rng.randi_range(0, 1); var d := bays - rng.randi_range(0, 1)
	var floors := maxi(2, int(rng.randf_range(4, 11) * tall)); if rng.randf() < 0.28: floors = int(rng.randf_range(14, 34) * tall)
	var inner := Vector3(sx * (ROAD / 2 + WALK), 0, sz * (ROAD / 2 + WALK))       # the corner at the crossing
	var y := 0.16; var id := float(rng.randi_range(1, 90)); var steps := 1 if floors < 9 else rng.randi_range(2, 3); var left := floors
	for i in steps:
		var n := left if i == steps - 1 else maxi(3, int(left * rng.randf_range(0.45, 0.7))); left -= n
		var size := Vector3(w * BAY, n * FLOOR + (SHOP if i == 0 else 0.0), d * BAY)
		var p := inner + Vector3(sx * (size.x / 2 + i * BAY * 0.5), y + size.y / 2, sz * (size.z / 2 + i * BAY * 0.5))
		_box(st, p, size, tint, id, i == 0); _solid(body, p, size)
		y += size.y
		var trim := tint.lerp(Color(0.75, 0.72, 0.67), 0.5) if style < 0.7 else tint.darkened(0.3); trim.a = 0.0
		_box(st, Vector3(p.x, y + 0.1, p.z), Vector3(size.x + 0.7, 0.5, size.z + 0.7), trim, 0.0)          # cornice
		if i == 0 and style < 0.7: _box(st, Vector3(p.x, 0.16 + SHOP, p.z), Vector3(size.x + 0.4, 0.35, size.z + 0.4), trim, 0.0)
		if i == steps - 1:
			for e: Array in [[Vector3(size.x / 2 - 0.15, 0, 0), Vector3(0.3, 1.0, size.z)], [Vector3(0, 0, size.z / 2 - 0.15), Vector3(size.x, 1.0, 0.3)]]:
				for s: float in [-1.0, 1.0]: _box(st, Vector3(p.x, y + 0.8, p.z) + e[0] * s, e[1], trim, 0.0)                # parapet
			for k in rng.randi_range(1, 4): _box(st, Vector3(p.x + rng.randf_range(-0.3, 0.3) * size.x, y + 0.9, p.z + rng.randf_range(-0.3, 0.3) * size.z), Vector3(rng.randf_range(1.2, 2.6), 1.5, rng.randf_range(1.2, 2.2)), Color(0.5, 0.52, 0.53, 0.0), 0.0)
			if rng.randf() < 0.5: _tank(st, Vector3(p.x + size.x * 0.2, y + 0.2, p.z - size.z * 0.2))
			elif floors > 14: _box(st, Vector3(p.x, y + 6, p.z), Vector3(0.25, 12, 0.25), Color(0.5, 0.15, 0.12, 0.0), 0.0)
		w = maxi(2, w - 1); d = maxi(2, d - 1)

func _tank(st: SurfaceTool, p: Vector3) -> void:
	for x: float in [-1.0, 1.0]: for z: float in [-1.0, 1.0]: _box(st, p + Vector3(x, 1.2, z), Vector3(0.15, 2.4, 0.15), Color(0.2, 0.2, 0.2, 0.0), 0.0)
	var n := 10
	for i in n:
		var a := i * TAU / n; var b := (i + 1) * TAU / n; var r := 1.6
		var q := [Vector3(cos(b) * r, 2.4, sin(b) * r), Vector3(cos(a) * r, 2.4, sin(a) * r), Vector3(cos(a) * r, 5.2, sin(a) * r), Vector3(cos(b) * r, 5.2, sin(b) * r)]
		_quad(st, p, q, Vector3(cos((a + b) / 2), 0, sin((a + b) / 2)), Color(0.32, 0.2, 0.13, 0.0), 0.0, Vector2(1, 2.8), 0.0)
		_tri(st, p, [q[3], q[2], Vector3(0, 6.3, 0)], Vector3(cos(a), 1, sin(a)).normalized(), Color(0.25, 0.25, 0.25, 0.0))

# a box whose walls carry their place in metres, so that nothing on them is ever stretched. a = 0 plain, else the kind of house
func _box(st: SurfaceTool, p: Vector3, s: Vector3, col: Color, id: float, shop := false) -> void:
	var h := s / 2; var low := 0.0 if shop else SHOP + FLOOR * 100
	for f: Array in [[Vector3(0, 0, 1), Vector3(1, 0, 0), h.z, h.x], [Vector3(0, 0, -1), Vector3(-1, 0, 0), h.z, h.x], [Vector3(1, 0, 0), Vector3(0, 0, -1), h.x, h.z], [Vector3(-1, 0, 0), Vector3(0, 0, 1), h.x, h.z]]:
		var o: Vector3 = f[0] * f[2]; var r: Vector3 = f[1] * f[3]; var u := Vector3.UP * h.y
		_quad(st, p, [o - r - u, o + r - u, o + r + u, o - r + u], f[0], col, id, Vector2(f[3] * 2, s.y), low)
	var roof := Color(0.3, 0.3, 0.31, 0.0) if id > 0.0 else col
	_quad(st, p, [Vector3(-h.x, h.y, h.z), Vector3(h.x, h.y, h.z), Vector3(h.x, h.y, -h.z), Vector3(-h.x, h.y, -h.z)], Vector3.UP, roof, 0.0, Vector2(s.x, s.z), 0.0)
	if p.y - h.y > 1.0: _quad(st, p, [Vector3(-h.x, -h.y, -h.z), Vector3(h.x, -h.y, -h.z), Vector3(h.x, -h.y, h.z), Vector3(-h.x, -h.y, h.z)], Vector3.DOWN, col if id == 0.0 else roof, 0.0, Vector2(s.x, s.z), 0.0)

func _quad(st: SurfaceTool, p: Vector3, q: Array, n: Vector3, col: Color, id: float, size: Vector2, low: float) -> void:
	var uv := [Vector2(0, low), Vector2(size.x, low), Vector2(size.x, low + size.y), Vector2(0, low + size.y)]
	for i: int in [0, 2, 1, 0, 3, 2]: st.set_color(col); st.set_normal(n); st.set_uv(uv[i]); st.set_uv2(Vector2(id, size.x)); st.add_vertex(p + q[i])

func _tri(st: SurfaceTool, p: Vector3, q: Array, n: Vector3, col: Color) -> void:
	for i: int in [0, 2, 1]: st.set_color(col); st.set_normal(n); st.set_uv(Vector2(q[i].x, q[i].y)); st.set_uv2(Vector2.ZERO); st.add_vertex(p + q[i])

const WALLS := """
shader_type spatial;
uniform sampler2D grime : repeat_enable, filter_linear_mipmap;
uniform float lit = 0.12;
varying vec3 place;
float h21(vec2 p) { p = floor(p * 8.0 + 0.5) / 8.0; p = fract(p * vec2(123.34, 345.45)); p += dot(p, p + 34.345); return fract(p.x * p.y); }
float inside(vec2 p, vec2 a, vec2 b, vec2 s) { vec2 v = smoothstep(a - s, a + s, p) * (1.0 - smoothstep(b - s, b + s, p)); return v.x * v.y; }
void vertex() { place = VERTEX; }
void fragment() {
	float kind = COLOR.a; vec3 wall = COLOR.rgb; wall *= wall;
	vec2 m = UV; vec2 px = fwidth(m) * 0.6 + 0.004; float far = clamp(length(px) * 9.0, 0.0, 1.0);
	float dirt = texture(grime, m * 0.05).r, fine = texture(grime, place.xz * 0.11 + m * 0.3).r;
	vec3 c = wall * mix(0.86, 1.1, dirt) * mix(0.9, 1.1, fine); float rough = 0.88, metal = 0.0, ao = 1.0; vec3 glow = vec3(0.0);
	if (kind > 0.85) { glow = vec3(1.0, 0.8, 0.5) * (lit > 0.3 ? 4.0 : 0.2); }
	else if (kind > 0.1) {
		float id = floor(UV2.x + 0.5); bool shop = m.y < 4.5; bool glass = kind > 0.7;
		vec2 size = shop ? vec2(3.2, 4.5) : vec2(3.2, 3.5); vec2 q = shop ? m : vec2(m.x, m.y - 4.5);
		vec2 cell = floor(q / size + 0.0005); vec2 p = q - cell * size; float r = h21(cell + id), r2 = h21(cell * 1.7 + id * 3.1);
		// what the wall is made of; it fades away in the distance instead of flickering
		if (kind < 0.3) { vec2 b = m / vec2(0.5, 0.16); b.x += 0.5 * mod(floor(b.y), 2.0); vec2 k = fract(b); float joint = max(step(0.94, k.x), step(0.86, k.y)); float tone = h21(floor(b)) * 0.35 + 0.82; c = mix(c * mix(tone, 1.35, joint * 0.6), c, far); }
		else if (kind > 0.5 && !glass) { float band = step(0.95, fract(m.y / 0.875)) + step(0.975, fract(m.x / 1.6)); c *= 1.0 - 0.35 * clamp(band, 0.0, 1.0) * (1.0 - far); }
		vec2 a, b;
		if (shop) { a = vec2(0.25, 0.5); b = vec2(2.95, 3.3); }
		else if (glass) { a = vec2(0.06, 0.75); b = vec2(3.14, 3.44); }
		else if (kind > 0.5) { a = vec2(0.55, 0.45); b = vec2(2.65, 3.1); }
		else { a = vec2(0.85, 0.85); b = vec2(2.35, 2.95); }
		float hole = inside(p, a, b, px), frame = inside(p, a - 0.13, b + 0.13, px);
		vec3 trim = glass ? wall * 0.5 : mix(wall, vec3(0.62, 0.6, 0.55), 0.6);
		if (!glass) { c = mix(c, trim, frame * (shop ? 0.4 : 1.0)); float sill = inside(p, vec2(a.x - 0.25, a.y - 0.3), vec2(b.x + 0.25, a.y - 0.1), px); c = mix(c, trim * 1.1, sill * (shop ? 0.0 : 1.0)); ao -= 0.35 * inside(p, vec2(a.x - 0.2, a.y - 0.6), vec2(b.x + 0.2, a.y - 0.3), px) * (shop ? 0.0 : 1.0); }
		else if (!shop) { c = mix(wall * 0.55, wall * 1.1, step(p.y, 0.7)); }
		// glass: dark room, curtain or blind, bars, a shadow from the wall above, and the sky in it
		float on = step(1.0 - lit, r); float curtain = step(0.55, r2) * step(mix(b.y, a.y, r * 0.8), p.y);
		vec3 room = mix(vec3(0.02, 0.028, 0.035), vec3(0.3, 0.27, 0.22) * (0.5 + 0.5 * r), curtain * (glass ? 0.25 : 0.8));
		float bar = glass ? 0.0 : (shop ? 0.0 : max(inside(p, vec2(1.56, a.y), vec2(1.64, b.y), px), inside(p, vec2(a.x, 1.85), vec2(b.x, 1.93), px)));
		float shade = smoothstep(b.y - 0.55, b.y - 0.1, p.y) + smoothstep(a.x + 0.3, a.x + 0.05, p.x) * 0.6; if (glass) shade = 0.0;
		float pane = hole * (1.0 - bar);
		c = mix(c, room * (1.0 - 0.7 * clamp(shade, 0.0, 1.0)), pane); rough = mix(rough, glass ? 0.06 : 0.12, pane); metal = mix(0.0, glass ? 0.75 : 0.25, pane);
		if (glass) c = mix(c, wall * 1.6 + 0.05, pane * 0.75);
		glow = vec3(1.0, 0.72, 0.4) * on * pane * (0.25 + 0.75 * r2) * (lit > 0.3 ? 1.4 : 0.35);
		if (shop) {
			vec3 sign = mix(vec3(0.25, 0.05, 0.04), vec3(0.04, 0.12, 0.16), r2); sign = mix(sign, vec3(0.3, 0.2, 0.05), step(0.7, r));
			float board = step(3.45, m.y) * step(m.y, 4.25); c = mix(c, sign, board); float stripe = step(0.5, fract(m.x / 0.64));
			float awning = step(0.45, r) * inside(p, vec2(0.15, 2.75), vec2(3.05, 3.45), px); c = mix(c, mix(vec3(0.5), sign * 2.0, stripe), awning);
			rough = mix(rough, 0.8, max(board, awning)); metal *= 1.0 - max(board, awning); glow = vec3(1.0, 0.8, 0.55) * pane * (1.0 - awning) * (1.0 - board) * mix(0.06, 0.8, step(0.3, lit)) * step(0.25, r2);
		}
		ao *= mix(0.55, 1.0, smoothstep(0.0, 1.6, m.y)); c *= mix(1.0, 0.8, smoothstep(0.35, 0.7, texture(grime, vec2(m.x * 0.21, m.y * 0.012)).r) * (glass ? 0.0 : 1.0));   // rain marks
	}
	ALBEDO = c * ao; ROUGHNESS = rough; METALLIC = metal; SPECULAR = 0.5; EMISSION = glow;
}
"""

const STREET := """
shader_type spatial;
uniform sampler2D grime : repeat_enable, filter_linear_mipmap;
void fragment() {
	vec2 p = (UV - 0.5) * 52.0; vec2 w = (INV_VIEW_MATRIX * vec4(VERTEX, 1.0)).xz; vec2 a = abs(p); vec2 px = fwidth(p) * 0.6 + 0.01;
	float n = texture(grime, w * 0.035).r, f = texture(grime, w * 0.45).r, crack = smoothstep(0.035, 0.0, abs(texture(grime, w * 0.021).r - 0.5));
	vec3 c = vec3(0.13, 0.132, 0.138) * mix(0.7, 1.35, n) * mix(0.75, 1.25, f); c *= 1.0 - 0.45 * crack;
	bool across = a.x < 6.0; bool along = a.y < 6.0; float paint = 0.0; vec3 tone = vec3(0.62);
	if (across != along) {
		vec2 q = across ? p : p.yx; vec2 b = abs(q); vec2 s = across ? px : px.yx;
		float middle = (smoothstep(0.24 + s.x, 0.24, b.x) - smoothstep(0.08 + s.x, 0.08, b.x)) * step(11.5, b.y); if (middle > 0.01) { tone = vec3(0.6, 0.38, 0.05); paint = middle; }
		float zebra = step(7.0, b.y) * step(b.y, 10.0) * step(0.5, fract(q.x / 1.2 + 0.25)); float stop = step(10.6, b.y) * step(b.y, 11.0); float park = smoothstep(0.07 + s.x, 0.07, abs(b.x - 3.6)) * step(13.0, b.y);
		paint = max(paint, max(zebra, max(stop * step(0.3, b.x), park * 0.8)));
	}
	paint *= smoothstep(0.2, 0.5, f + n * 0.4); c = mix(c, tone, paint * 0.85);
	float wet = smoothstep(0.62, 0.72, n); ALBEDO = c * mix(1.0, 0.6, wet); ROUGHNESS = mix(mix(0.92, 0.7, paint), 0.3, wet); SPECULAR = 0.4;
}
"""

## Looks over the shoulder, never into a wall, and keeps the hero large: height of the hero on the picture is about a third.
class Cam extends Camera3D:
	var hero: CollisionObject3D
	var head := 1.5                      # metres above the hero's feet: what it looks at
	var distance := 4.6
	var yaw := 0.0
	var pitch := -0.18
	var side := 0.45                     # over the shoulder
	var fast := 25.0                     # at this speed the view is widest
	var _d := 4.6
	var _still := 9.0
	var _off := Vector2.ZERO
	var _dodge := Vector2.ZERO
	var _v := Vector3.ZERO
	var _old := Vector3.INF
	var _ball := SphereShape3D.new()

	# thinner than the hero, or it begins inside the wall the hero leans on
	func _ready(): _ball.radius = 0.25; near = 0.08; far = 900; process_physics_priority = 100; fov = 65
	## the finger or the mouse: pixels moved
	func turn(by: Vector2, speed := 0.005) -> void: yaw -= by.x * speed; pitch = clampf(pitch - by.y * speed, -1.1, 0.7); _still = 0.0

	func _physics_process(dt):
		if not is_instance_valid(hero): return
		var at := hero.global_position; if _old == Vector3.INF: _old = at
		_v = _v.lerp((at - _old) / dt, 1.0 - exp(-6.0 * dt)); _old = at; _still += dt
		var flat := Vector3(_v.x, 0, _v.z); var k := clampf(_v.length() / fast, 0.0, 1.0)
		if _still > 1.2 and flat.length() > 3.0: yaw = lerp_angle(yaw, atan2(-flat.x, -flat.z), 1.0 - exp(-2.2 * dt)); pitch = lerpf(pitch, clampf(_v.y * 0.012 - 0.18, -0.5, 0.25), 1.0 - exp(-2.0 * dt))
		var b := Basis.from_euler(Vector3(pitch, yaw, 0)); var from := at + Vector3.UP * head
		from += b.x * maxf(0.0, side * _free(from, b.x * side) - 0.05)
		var want := distance * (1.0 + 0.25 * k); var room := want * _free(from, b.z * want)
		if room < 2.2:       # a wall right behind the hero: go where there is room instead of into the hero's head
			for o: Vector2 in [Vector2(0.0, -0.6), Vector2(0.7, 0.0), Vector2(-0.7, 0.0), Vector2(1.3, -0.2), Vector2(-1.3, -0.2), Vector2(0.0, -1.0), Vector2(2.2, -0.2), Vector2(-2.2, -0.2)]:
				var nb := Basis.from_euler(Vector3(clampf(pitch + o.y, -1.2, 0.7), yaw + o.x, 0)); var nr := want * _free(from, nb.z * want)
				if nr > maxf(room * 1.5, 2.2): _dodge = o; break
		else: _dodge = Vector2.ZERO if _free(from, Basis.from_euler(Vector3(pitch, yaw, 0)).z * want) * want > 2.4 else _dodge
		_off = _off.lerp(_dodge, 1.0 - exp(-9.0 * dt))
		if _off.length() > 0.01:
			b = Basis.from_euler(Vector3(clampf(pitch + _off.y, -1.2, 0.7), yaw + _off.x, 0)); room = want * _free(from, b.z * want)
		_d = room if room < _d else lerpf(_d, room, 1.0 - exp(-4.0 * dt))      # in at once, out slowly
		global_transform = Transform3D(b, from + b.z * _d); fov = lerpf(fov, lerpf(65.0, 80.0, k), 1.0 - exp(-4.0 * dt))

	func _free(from: Vector3, way: Vector3) -> float:
		var q := PhysicsShapeQueryParameters3D.new(); q.shape = _ball; q.transform.origin = from; q.motion = way; q.exclude = [hero.get_rid()]
		var space := get_world_3d().direct_space_state; var k: float = space.cast_motion(q)[0]
		# the ball does not feel what it already touches, a ray does
		var h := space.intersect_ray(PhysicsRayQueryParameters3D.create(from, from + way, 0xFFFFFFFF, [hero.get_rid()]))
		return k if h.is_empty() else clampf((from.distance_to(h.position) - 0.25) / maxf(way.length(), 0.01), 0.0, k)

## A rope to swing on. It holds only on something of the group "building" that is really there, in front and above; no house, no swing.
class Swing extends MeshInstance3D:
	var hero: CharacterBody3D
	var hand := Vector3(0.3, 1.7, 0)     # from the hero's feet
	var longest := 60.0
	var on := false
	var anchor := Vector3.ZERO
	var length := 0.0

	func _ready():
		var c := CylinderMesh.new(); c.top_radius = 0.02; c.bottom_radius = 0.02; c.height = 1; c.radial_segments = 5; mesh = c; top_level = true; visible = false
		var m := StandardMaterial3D.new(); m.albedo_color = Color(0.92, 0.94, 0.97); m.roughness = 0.5; material_override = m

	## the best place to hold on for going that way, or {} when there is none (show the player that there is none)
	func find(way: Vector3) -> Dictionary:
		var space := get_world_3d().direct_space_state; var from := hero.global_position + Vector3.UP * hand.y; var best := {}; var points := -INF
		way.y = 0; way = way.normalized() if way.length() > 0.01 else -hero.global_basis.z
		for a: float in [-70.0, -50.0, -32.0, -16.0, 0.0, 16.0, 32.0, 50.0, 70.0]: for e: float in [28.0, 40.0, 52.0, 64.0]:
			var d := way.rotated(Vector3.UP, deg_to_rad(a)); d = d.rotated(d.cross(Vector3.UP).normalized(), deg_to_rad(e))
			var h := space.intersect_ray(PhysicsRayQueryParameters3D.create(from, from + d * longest, 0xFFFFFFFF, [hero.get_rid()]))
			if h.is_empty() or not h.collider.is_in_group("building"): continue
			var up: float = h.position.y - from.y; var ahead: float = (h.position - from).dot(way)
			if up < 7.0 or ahead < 3.0: continue
			var s: float = -absf(up - 24.0) - absf(ahead - 18.0) * 0.7 - absf(a) * 0.12
			if s > points: points = s; best = h
		return best

	func grab(way: Vector3) -> bool:
		var h := find(way); if h.is_empty(): return false
		anchor = h.position; length = (anchor - _hand()).length() * 0.94; length = minf(length, maxf(4.0, anchor.y - 3.0)); on = true; return true   # short enough not to hit the street

	func let_go() -> void: on = false; visible = false

	## after gravity, before move_and_slide: turns the hero's velocity into a swing. A little push keeps it alive
	func step(way: Vector3, dt: float) -> void:
		if not on: return
		var r := _hand() - anchor; var d := r.length(); var out := r / d
		var hit := get_world_3d().direct_space_state.intersect_ray(PhysicsRayQueryParameters3D.create(_hand(), anchor - out * -0.3, 0xFFFFFFFF, [hero.get_rid()]))
		if not hit.is_empty() and hit.position.distance_to(anchor) > 1.5: let_go(); return        # a house came in between
		hero.velocity += way.normalized() * 9.0 * dt if way.length() > 0.1 else Vector3.ZERO
		if d > length:
			var v := hero.velocity.dot(out); if v > 0.0: hero.velocity -= out * v
			hero.velocity -= out * minf((d - length) * 6.0, 14.0)
		hero.velocity = hero.velocity.limit_length(34.0)

	func _hand() -> Vector3: return hero.global_transform * hand

	func _process(_d):
		visible = on; if not on or not is_instance_valid(hero): return
		var a := hero.get_global_transform_interpolated() * hand; var v := anchor - a; var y := v.normalized(); var x := y.cross(Vector3.FORWARD if absf(y.z) < 0.9 else Vector3.RIGHT).normalized()
		global_transform = Transform3D(Basis(x, y * v.length(), x.cross(y)), (a + anchor) / 2)
