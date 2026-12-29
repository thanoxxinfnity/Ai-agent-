---
name: game-maker-open-world-3
description: Part 3 of 3 of the open world survival starter for Godot 4.7 - enemies in crowds, effects, the main script with day and night, missions, guidance, automatic quality, the touch screen layer, and the test robots. Part of the game-maker skill.
---

# Open world survival, part 3: enemies, missions, screen, tests

Part of the skill `game-maker`. Goes into the same `openworld/` folder as parts 1 and 2.

- **`zombies.gd` thinks for all, one MultiMesh draws all.** Near ones are real bodies that meet walls, far ones only points that move. Far ones think every third frame. If one is stuck it tries to pass on one side. Shots are tested by maths (line against ball and capsule), not by physics.
- **The walk** in `zombie.gdshader` turns arms and legs in the picture card. The step length decides the pace. With `skins.gd` from `models-people.md` real bodies with bones take over.
- **`main.gd`** holds the day, the missions and three things every bigger game needs:
  - `guide()`: always knows the next place and how to get what is missing. The marker, the text and the robot all use it. If the robot can follow it, a person can.
  - `_adapt()`: measures the time of a frame; when it is too slow it first lowers the sharpness, then the level of detail, and goes back up later.
  - `_warm()`: shows every material and light once behind a loading picture, so nothing stops the game later.
- **`hud.gd`** draws the screen layer by itself and tells fingers apart by their number.

## Files of this part

#### file: openworld/scripts/zombies.gd
```gdscript
class_name Zombies extends Node3D
## thinks for all the dead. Drawing is one MultiMesh, whatever their number
class Zo:
	var body: CharacterBody3D
	var kind := ""
	var pos := Vector3.ZERO
	var hp := 1.0
	var size := 1.0
	var st := "idle"             # idle, bite, stagger, dead
	var t := 0.0
	var yaw := 0.0
	var vy := 0.0
	var goal := Vector3.ZERO
	var home := Vector3.ZERO
	var seen := 0.0              # seconds it still remembers the player
	var cd := 0.0
	var hit := false
	var side := 0.0
	var stuck := 0.0
	var slow := 1.0
	var ph := 0.0
	var ph0 := 0.0               # the phase one step ago: the same means it stands still
	var run := 0.0
	var d := 99.0
	var kb := Vector3.ZERO
	var snd := 0.0
	var acc := 0.0
	var boss := false
var m: Node
var l: Array[Zo] = []
var most := 9                    # how many at once, from the quality level
var tick := 0
var spawn_t := 0.0
var mm: MultiMesh
var skins: Node                  # real skeletons, when assets/zombie.glb and scripts/skins.gd are there
var stride := Vector2(1.15, 2.6) # metres in one cycle of the legs, walking and running

func _ready() -> void:
	mm = MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.use_colors = true; mm.use_custom_data = true; mm.mesh = Kit.meshes.zombie; mm.instance_count = 40; mm.visible_instance_count = 0
	var i := MultiMeshInstance3D.new(); i.multimesh = mm; var s := ShaderMaterial.new(); s.shader = load("res://shaders/zombie.gdshader"); s.set_shader_parameter("nz", Terrain.ntex); i.material_override = s; i.custom_aabb = AABB(Vector3(-3000, -100, -3000), Vector3(6000, 600, 6000)); add_child(i)
	if ResourceLoader.exists("res://assets/zombie.glb") and ResourceLoader.exists("res://scripts/skins.gd"): skins = load("res://scripts/skins.gd").new(); skins.z = self; add_child(skins)
func clear() -> void:
	for z in l: z.body.queue_free()
	l.clear()
func alive() -> int: return l.filter(func(z): return z.st != "dead").size()

func make(kind: String, p: Vector3) -> Zo:
	var z := Zo.new(); var c: Array = D.ZOMBIES[kind]; z.kind = kind; z.size = c[4] * randf_range(0.95, 1.05); z.hp = c[0] * (1.0 + (G.day - 1) * 0.08); z.boss = kind == "brute"
	z.body = CharacterBody3D.new(); z.body.collision_layer = 0; z.body.collision_mask = 1; z.body.floor_max_angle = deg_to_rad(55); var s := CollisionShape3D.new(); var cs := CapsuleShape3D.new(); cs.radius = 0.26; cs.height = 1.6; s.shape = cs; s.position.y = 0.84; z.body.add_child(s); add_child(z.body)
	z.pos = Vector3(p.x, Terrain.h(p.x, p.z), p.z); z.body.global_position = z.pos; z.home = z.pos; z.goal = z.pos; z.yaw = randf() * TAU; z.t = randf() * 4.0; z.snd = randf() * 6.0; z.ph = randf(); l.append(z); return z

## new ones come where the player does not look, out of sight or far enough, never beside the camp
func _spawn(dt: float, p: Vector3) -> void:
	spawn_t -= dt; if spawn_t > 0.0: return
	spawn_t = 0.6; var want := mini(most, int(m.crowd())); if alive() >= want: return
	for k in 6:
		var a := randf() * TAU; var r := randf_range(30.0, 55.0); var q := p + Vector3(cos(a), 0, sin(a)) * r
		if Terrain.h(q.x, q.z) < 1.5 or m.safe(q) or (Vector3(cos(a), 0, sin(a)).dot(m.player.fwd()) > 0.5 and r < 46.0 and not m.night()): continue
		var z := make("runner" if randf() < 0.06 + G.day * 0.03 + (0.15 if m.night() else 0.0) else "walker", q); if m.night() and randf() < 0.35: z.seen = 25.0
		return

func update(dt: float, p: Vector3) -> void:
	tick += 1; _spawn(dt, p); var pl: Player = m.player; var i := 0
	for z: Zo in l.duplicate():
		i += 1; z.pos = z.body.global_position; var v := p - z.pos; z.d = v.length()
		if z.st == "dead":
			z.t -= dt; if z.t < 1.5: z.body.global_position.y -= dt * 0.5
			if z.t <= 0.0: z.body.queue_free(); l.erase(z)
			continue
		if z.d > 95.0 and not z.boss: z.body.queue_free(); l.erase(z); continue
		# the far ones think every third frame, with the time they missed
		z.acc += dt; if z.d > 24.0 and (tick + i) % 3 != 0: continue
		_think(z, z.acc, v, pl); z.acc = 0.0
	_draw_all()

func _think(z: Zo, dt: float, v: Vector3, pl: Player) -> void:
	z.t -= dt; z.cd -= dt; z.snd -= dt; z.seen -= dt; var c: Array = D.ZOMBIES[z.kind]; var fl := Vector3(v.x, 0, v.z); var fd := fl.length(); var g := fl / maxf(fd, 0.01)
	var sight := (17.0 if not m.night() else 24.0) * (1.3 if G.lit and m.night() else 1.0); var front := Vector3(sin(z.yaw), 0, cos(z.yaw)).dot(g) > -0.2
	if not pl.dead and absf(v.y) < 8.0 and (z.d < pl.noise * 30.0 or z.d < sight * (1.0 if front else 0.4) or z.d < 2.2):
		if z.seen <= 0.0 and z.d < 40.0: Sfx.at("moan%d" % (randi() % 4), z.pos + Vector3.UP * 1.5, 3.0, 1.15 / z.size); z.snd = 2.5
		z.seen = maxf(z.seen, 8.0)
	if pl.dead: z.seen = 0.0
	if z.snd <= 0.0 and z.d < 35.0: z.snd = randf_range(3.0, 7.0) * (0.5 if z.seen > 0.0 else 1.0); Sfx.at("moan%d" % (randi() % 4), z.pos + Vector3.UP * 1.5, 0.0, 1.0 / z.size)
	var mo := Vector3.ZERO; var face := z.yaw; var sp := 0.0
	match z.st:
		"stagger": if z.t <= 0.0: z.st = "idle"
		"bite":
			face = atan2(g.x, g.z)
			if not z.hit and z.t < 0.42:
				z.hit = true; if fd < 1.75 * z.size and absf(v.y) < 1.6 and not pl.dead: m.hurt(c[3] * (1.0 + (G.day - 1) * 0.05), z.pos)
			if z.t <= 0.0: z.st = "idle"; z.cd = randf_range(0.5, 1.1)
		_:
			if z.seen > 0.0:
				if fd < 1.35 * z.size and absf(v.y) < 1.6:
					face = atan2(g.x, g.z); if z.cd <= 0.0: z.st = "bite"; z.t = 0.8; z.hit = false; Sfx.at("bite%d" % (randi() % 2), z.pos, 2.0, 1.0 / z.size)
				else:
					if z.stuck > 0.0: z.stuck -= dt; g = g.rotated(Vector3.UP, z.side)      # something is in the way: try past it on one side
					sp = c[2] * (1.18 if m.night() else 1.0); mo = g * sp; face = atan2(g.x, g.z)
			else:
				if z.t <= 0.0: z.t = randf_range(3.0, 9.0); z.goal = z.home + Vector3(randf_range(-14, 14), 0, randf_range(-14, 14)) if randf() < 0.6 else z.pos
				var q := z.goal - z.pos; q.y = 0.0; if q.length() > 0.7: q = q.normalized(); sp = c[1]; mo = q * sp; face = atan2(q.x, q.z)
	z.yaw = lerp_angle(z.yaw, face, 1.0 - exp(-dt * 6.0)); z.run = lerpf(z.run, clampf((sp - 0.8) / 2.6, 0.0, 1.0), 1.0 - exp(-dt * 5.0)); z.ph = fposmod(z.ph + dt * (sp / lerpf(stride.x, stride.y, z.run) / z.size), 1.0)     # the step length sets the pace of the legs, so feet do not slide
	if mo != Vector3.ZERO:
		for o in l: if o != z and o.st != "dead": var q := z.pos - o.pos; q.y = 0.0; var L := q.length(); if L < 0.85 and L > 0.01: mo += q / L * (0.85 - L) * 3.0
	mo += z.kb; z.kb = z.kb.move_toward(Vector3.ZERO, dt * 14.0); if mo == Vector3.ZERO and z.vy == 0.0: return
	var np := z.pos; var h := Terrain.h(np.x, np.z)
	if z.d < 46.0:                                   # near: a real body that meets walls. Far: only a point that moves
		z.vy = z.vy - 16.0 * dt if z.pos.y > h + 0.05 and not z.body.is_on_floor() else 0.0; z.body.velocity = (mo + Vector3(0, z.vy, 0)) * (dt / maxf(get_process_delta_time(), 0.001)); z.body.move_and_slide(); np = m.world.push(z.body.global_position, 0.24)
	else: np += mo * dt
	h = Terrain.h(np.x, np.z); if np.y < h + 0.02 or (np.y < h + 0.3 and not z.body.is_on_floor()): np.y = h
	if not np.is_finite(): np = z.pos                # a broken number must never stay in the game
	z.body.global_position = np
	if z.seen > 0.0 and sp > 1.0 and z.stuck <= 0.0:
		z.slow = lerpf(z.slow, Vector2(np.x - z.pos.x, np.z - z.pos.z).length() / maxf(dt, 0.001) / sp, minf(1.0, dt * 5.0)); if z.slow < 0.3: z.stuck = randf_range(0.5, 1.2); z.side = (1.0 if randf() < 0.5 else -1.0) * randf_range(1.0, 1.7); z.slow = 1.0
	z.pos = np

func _draw_all() -> void:
	if skins: skins.draw(l); return
	var n := 0
	for z in l:
		if n >= mm.instance_count: break
		var blow := clampf(1.0 - absf(z.t - 0.42) / 0.38, 0.0, 1.0) if z.st == "bite" else (0.35 if z.st == "stagger" else 0.0); var fall := clampf((6.0 - z.t) / 0.55, 0.0, 1.0) if z.st == "dead" else 0.0
		mm.set_instance_transform(n, Transform3D(Basis(Vector3.UP, z.yaw).scaled(Vector3.ONE * z.size), z.body.global_position)); mm.set_instance_color(n, D.ZOMBIES[z.kind][5]); mm.set_instance_custom_data(n, Color(z.ph, z.run, blow, fall)); n += 1
	mm.visible_instance_count = n

func head(z: Zo) -> Vector3: return z.pos + Vector3(sin(z.yaw), 0, cos(z.yaw)) * lerpf(0.10, 0.25, z.run) * z.size + Vector3.UP * lerpf(1.62, 1.55, z.run) * z.size
## a line against a ball (head) and a capsule (body)
func ray(o: Vector3, d: Vector3, far: float) -> Dictionary:
	var best := {}; var bd := far
	for z in l:
		if z.st == "dead": continue
		var c := head(z); var t := (c - o).dot(d); if t > 0.0 and t < bd and (o + d * t).distance_to(c) < 0.19 * z.size: bd = t; best = {z = z, d = t, head = true}; continue
		var q := Geometry3D.get_closest_points_between_segments(o, o + d * bd, z.pos + Vector3.UP * 0.2, c - Vector3.UP * 0.2); if q[0].distance_to(q[1]) < 0.30 * z.size and o.distance_to(q[0]) < bd: bd = o.distance_to(q[0]); best = {z = z, d = bd, head = false}
	return best
func hurt(z: Zo, dmg: float, d: Vector3, in_head: bool) -> void:
	if z.st == "dead": return
	z.hp -= dmg * (2.6 if in_head else 1.0) * (1.6 if z.seen <= 0.0 else 1.0); z.seen = 12.0; z.kb = Vector3(d.x, 0, d.z) * (2.4 / z.size); Sfx.at("hit", z.pos + Vector3.UP, 2.0)
	if z.hp <= 0.0: z.st = "dead"; z.t = 6.0; z.kb = Vector3.ZERO; m.killed(z)
	elif not z.boss: z.st = "stagger"; z.t = 0.28
	for o in l: if o.pos.distance_to(z.pos) < 14.0: o.seen = maxf(o.seen, 6.0)
func push(p: Vector3, r: float) -> Vector3:
	for z in l:
		if z.st == "dead": continue
		var v := p - z.pos; if absf(v.y) > 1.6: continue
		v.y = 0.0; var L := v.length(); var R := r + 0.28 * z.size; if L < R and L > 0.001: p += v / L * (R - L) * 0.6
	return p
```

#### file: openworld/shaders/zombie.gdshader
```glsl
shader_type spatial;
render_mode diffuse_lambert, specular_disabled;
// the whole horde is one draw. UV2.x tells the limb: 0 body, 1 head, 2/3 arms, 4/5 thighs, 6/7 shins. INSTANCE_CUSTOM: walk phase, run 0..1, blow 0..1, fall 0..1
uniform sampler2D nz : filter_linear_mipmap, repeat_enable;
varying vec3 tint; varying vec3 lp;
mat3 rx(float a) { float c = cos(a), s = sin(a); return mat3(vec3(1, 0, 0), vec3(0, c, s), vec3(0, -s, c)); }
void turn(inout vec3 p, inout vec3 n, vec3 o, float a) { mat3 m = rx(a); p = m * (p - o) + o; n = m * n; }
void vertex() {
	float ph = INSTANCE_CUSTOM.x * 6.2832, run = INSTANCE_CUSTOM.y, blow = INSTANCE_CUSTOM.z, fall = INSTANCE_CUSTOM.w; int id = int(UV2.x + 0.5);
	vec3 p = VERTEX, n = NORMAL; lp = VERTEX; float sg = (id == 3 || id == 5 || id == 7) ? -1.0 : 1.0; float w = sin(ph) * sg; float amp = mix(0.36, 0.85, run);
	if (id >= 6) turn(p, n, vec3(0.0, 0.48, 0.0), max(0.0, -cos(ph) * sg) * mix(0.55, 1.35, run) + 0.08);       // knee, then the thigh carries it along
	if (id >= 4) turn(p, n, vec3(0.0, 0.92, 0.0), -w * amp);
	if (id == 2 || id == 3) turn(p, n, vec3(0.0, 1.40, 0.0), -mix(1.05, 1.45, run) - w * 0.18 - blow * 0.9 + blow * blow * 1.2);     // arms reach forward
	if (id < 4) turn(p, n, vec3(0.0, 0.95, 0.0), mix(0.12, 0.34, run) + blow * 0.35);
	p.y += abs(cos(ph)) * mix(0.02, 0.05, run); p.x += sin(ph) * 0.03;
	if (fall > 0.0) turn(p, n, vec3(0.0, 0.05, 0.0), -1.52 * fall * fall);
	VERTEX = p; NORMAL = n; tint = COLOR.rgb;
}
void fragment() { float g = texture(nz, lp.xy * 0.9 + lp.zz * 0.4).g; float b = smoothstep(0.58, 0.70, texture(nz, lp.xy * 0.45 + 0.3).r); ALBEDO = mix(tint * (0.65 + 0.9 * g), vec3(0.16, 0.012, 0.008), b * 0.8); ROUGHNESS = 1.0; }
```

#### file: openworld/scripts/fx.gd
```gdscript
class_name Fx extends Node3D
## all small flying things in one draw: blood, dust, sparks, fire
const N := 220
var mm: MultiMesh
var a: Array = []                # [place, speed, size, growth, life, age, colour, weight]
var light: OmniLight3D
func _ready() -> void:
	mm = MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.use_colors = true; var q := QuadMesh.new(); mm.mesh = q; mm.instance_count = N; mm.visible_instance_count = 0
	var i := MultiMeshInstance3D.new(); i.multimesh = mm; var s := ShaderMaterial.new(); s.shader = load("res://shaders/fx.gdshader"); i.material_override = s; i.custom_aabb = AABB(Vector3(-3000, -100, -3000), Vector3(6000, 600, 6000)); i.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(i)
	light = OmniLight3D.new(); light.omni_range = 9.0; light.light_energy = 0.0; light.light_color = Color(1, 0.75, 0.4); add_child(light)
func rv(k: float) -> Vector3: return Vector3(randf_range(-k, k), randf_range(-k, k), randf_range(-k, k))
func put(p: Vector3, v: Vector3, size: float, grow: float, life: float, c: Color, g := 0.0) -> void: a.append([p, v, size, grow, life, 0.0, c, g]); if a.size() > N: a.pop_front()
func blood(p: Vector3, d: Vector3) -> void:
	for i in 9: put(p, d * randf_range(0.6, 3.6) + rv(1.2) + Vector3.UP, randf_range(0.03, 0.08), 0.0, randf_range(0.35, 0.7), Color(0.26, 0.012, 0.008, 1), 9.8)
	put(p, d * 0.8, 0.16, 1.2, 0.35, Color(0.30, 0.02, 0.015, 0.6))
func dust(p: Vector3, n: Vector3) -> void: for i in 5: put(p, n * randf_range(0.5, 2.0) + rv(0.6), 0.10, 0.7, randf_range(0.4, 0.8), Color(0.45, 0.39, 0.30, 0.5), 0.5)
func fire(p: Vector3) -> void: put(p + rv(0.2) * Vector3(1, 0, 1), Vector3(0, randf_range(0.8, 1.6), 0), randf_range(0.25, 0.42), -0.25, randf_range(0.4, 0.7), [Color(1, 0.72, 0.22, 0.8), Color(1, 0.42, 0.10, 0.7)][randi() % 2]); if randf() < 0.25: put(p + Vector3.UP * 0.7, Vector3(0.2, 1.1, 0), 0.2, 0.5, 2.0, Color(0.2, 0.2, 0.2, 0.25))
func flash(p: Vector3) -> void: light.global_position = p; light.light_energy = 5.0; put(p, Vector3.ZERO, 0.22, 0.0, 0.05, Color(1, 0.85, 0.5, 0.9))
func _process(dt: float) -> void:
	light.light_energy = move_toward(light.light_energy, 0.0, dt * 60.0)
	a = a.filter(func(q): q[5] += dt; return q[5] < q[4]); var n := 0
	for q in a:
		q[1].y -= q[7] * dt; q[0] += q[1] * dt; q[2] = maxf(0.001, q[2] + q[3] * dt); var c: Color = q[6]; c.a *= 1.0 - q[5] / q[4]
		mm.set_instance_transform(n, Transform3D(Basis.from_scale(Vector3.ONE * q[2]), q[0])); mm.set_instance_color(n, c); n += 1
	mm.visible_instance_count = n
```

#### file: openworld/scripts/main.gd
```gdscript
extends Node3D
## holds everything together: day and night, what the hand can do, shots, quality, missions
var world: World
var player: Player
var zombies: Zombies
var fx: Fx
var hud: Control
var env: Environment
var sun: DirectionalLight3D
var sky: ShaderMaterial
var fire_light: OmniLight3D
var state := "menu"              # menu, play
var paused := false
var tick := 0
var cur := {}                    # what the hand button would do now: {t, p, f}
var hold := 0.0                  # how long it has been held
var camp := Vector3.ZERO
var dead_t := 0.0
var was_night := false
var save_t := 60.0
var warm := 0
var drop := 0                    # quality steps taken away because the phone was too slow
var sharp := 1.0
var low_t := 0.0
var ok_t := 0.0
var brute: Zombies.Zo = null

func _ready() -> void:
	G.main = self; get_tree().auto_accept_quit = false; get_tree().quit_on_go_back = false
	world = World.new(); add_child(world); fx = Fx.new(); add_child(fx); zombies = Zombies.new(); zombies.m = self; add_child(zombies); player = Player.new(); player.m = self; add_child(player)
	_sky(); var c: Array = world.find("camp")[0]; camp = world.xf(c).origin; fire_light = OmniLight3D.new(); fire_light.omni_range = 14.0; fire_light.light_color = Color(1, 0.62, 0.28); fire_light.position = camp + Vector3.UP * 1.1; add_child(fire_light)
	var cl := CanvasLayer.new(); add_child(cl); hud = load("res://scripts/hud.gd").new(); hud.m = self; cl.add_child(hud)
	quality(); G.hour = 17.6; player.put(camp + Vector3(6, 0, 5), 0.9); world.update(camp, true); light(); warm = 8

func start(from_save: bool) -> void:
	if not (from_save and G.load_game()): G.new_game()
	zombies.clear(); brute = null; state = "play"; paused = false; player.dead = false; player.fire = false; player.mv = Vector2.ZERO; player.rel = 0.0; dead_t = 0.0; was_night = night()
	var p: Vector3 = G.pos if G.pos != Vector3.ZERO else world.xf(world.find("camp")[0]) * Vector3(2.6, 0, 4.0); var t := world.town(0); player.put(p, G.yaw if G.pos != Vector3.ZERO else atan2(p.x - t.x, p.z - t.z)); world.update(p, true); light(); hud.play()
	if not from_save: hud.say("Easy now. You're safe here. " + D.QUESTS[0].why)
func save_now() -> void:
	if state == "play" and not player.dead: G.pos = player.global_position; G.yaw = player.yaw; G.save_game()
func _notification(w: int) -> void:
	if w == NOTIFICATION_WM_GO_BACK_REQUEST: hud.back()
	elif w == NOTIFICATION_APPLICATION_PAUSED: save_now()                        # Android may end the app at any time after this
	elif w == NOTIFICATION_WM_CLOSE_REQUEST: save_now(); get_tree().quit()

func night() -> bool: return G.hour > 19.3 or G.hour < 5.6
func safe(p: Vector3) -> bool: return p.distance_to(camp) < 26.0
func crowd() -> float:             # how many dead belong here
	var p := player.global_position; var n := 2.5 + G.day * 0.4
	for t in world.data.towns: if Vector2(t.x - p.x, t.z - p.z).length() < t.r * 1.2: n = 6.0 + G.day * 0.5
	if night(): n *= 1.7
	elif G.day == 1: n *= 0.8
	return n * (0.4 if safe(p) else 1.0)

func _process(dt: float) -> void:
	tick += 1; RenderingServer.global_shader_parameter_set("wind_t", fmod(Time.get_ticks_msec() * 0.001, 3600.0))
	if warm > 0: _warm(); return
	if state == "menu": light(); fx.fire(camp + Vector3.UP * 0.2) if tick % 3 == 0 else null; return
	_adapt(dt); if paused: return
	var p := player.global_position; G.hour += dt * 24.0 / 1200.0; if G.hour >= 24.0: G.hour -= 24.0; G.day += 1             # a day lasts 20 minutes
	if tick % 4 == 0: light()
	if was_night and not night(): was_night = false; event("night"); hud.say("Day %d" % G.day)
	elif not was_night and night(): was_night = true; hud.say("Night is falling. Stay close to the fire.")
	world.update(p); zombies.update(dt, p); _brute()
	if p.distance_to(camp) < 60.0: fire_light.light_energy = 2.0 + sin(tick * 0.31) * 0.3 + randf() * 0.2; if tick % 4 == 0: fx.fire(camp + Vector3.UP * 0.2)
	if safe(p) and player.since_hit > 6.0: G.hp = minf(100.0, G.hp + dt * 2.0)
	if tick % 8 == 0: cur = _find(p)
	if player.dead:
		dead_t += dt; if dead_t > 3.5: G.hp = 100.0; player.dead = false; dead_t = 0.0; zombies.clear(); brute = null; player.put(camp + Vector3(3, 0, 3)); G.hour = 8.0 if night() else G.hour; hud.say("You were found and brought back to camp.")
	var g: Dictionary = D.QUESTS[G.quest] if G.quest < D.QUESTS.size() else {}
	if g and g.t == "goto" and tick % 20 == 0 and world.town(g.place).distance_to(p) < 70.0: event("goto")
	if g and tick % 10 == 0 and G.prog >= g.n: _done(g)
	save_t -= dt; if save_t <= 0.0: save_t = 60.0; save_now()

# ---- missions
func event(t: String, n := 1) -> void: if G.quest < D.QUESTS.size() and D.QUESTS[G.quest].t == t: G.prog += n
func _done(g: Dictionary) -> void:
	for k in g.gift: G.add(k, g.gift[k])
	Sfx.play("done", -3.0); G.quest += 1; G.prog = 0; hud.say("Objective Complete: %s" % g.title); if G.quest < D.QUESTS.size(): hud.say(D.QUESTS[G.quest].why)
	else: hud.say("The island is finally quiet. You survived.")
	save_now()
## where to go now. Every mission has an answer here, so the player never stands around
func guide() -> Dictionary:
	if G.quest >= D.QUESTS.size(): return {}
	var g: Dictionary = D.QUESTS[G.quest]; var p := player.global_position; var best := {}
	match g.t:
		"loot": best = _nearest_slot(["kitchen", "wardrobe", "tools"], p)
		"craft": best = {} if G.n("cloth") >= 2 else _nearest_slot(["wardrobe"], p)
		"kill":
			var bd := 1e9; for z in zombies.l: if z.st != "dead" and z.d < bd: bd = z.d; best = {p = z.pos + Vector3.UP * 1.9, red = true}
			if best.is_empty(): best = {p = world.town(0), red = true}
		"goto": best = {p = world.town(g.place)}
		"night": best = {p = camp + Vector3.UP * 2.0}
		"brute": best = {p = (brute.pos + Vector3.UP * 2.6) if brute else world.town(g.place), red = true}
	return best
func _slots(i: int) -> Array: return Kit.slots.get(world.objs[i][0], [])
func _nearest_slot(kinds: Array, p: Vector3) -> Dictionary:
	var bd := 1e9; var b := {}
	for i in world.objs.size():
		var o: Array = world.objs[i]; if Vector2(o[1] - p.x, o[2] - p.z).length() > bd + 10.0: continue
		var s := _slots(i); for k in s.size(): if s[k][0] in kinds and not G.looted.has("%d_%d" % [i, k]): var q: Vector3 = world.xf(o) * s[k][1]; if q.distance_to(p) < bd: bd = q.distance_to(p); b = {p = q + Vector3.UP * 0.5}
	return b
func _brute() -> void:
	if G.quest >= D.QUESTS.size() or D.QUESTS[G.quest].t != "brute" or brute != null: return
	var t := world.town(D.QUESTS[G.quest].place); if t.distance_to(player.global_position) < 90.0: brute = zombies.make("brute", t + Vector3(8, 0, 8)); hud.say("There it is!")
func killed(z: Zombies.Zo) -> void:
	G.kills += 1; event("kill"); if z.boss: brute = null; event("brute")
	if randf() < 0.35: G.add("ammo", randi_range(2, 5))

# ---- the hand
func _find(p: Vector3) -> Dictionary:
	var b := {}; var bs := 0.0; var o := player.eye(); var f := player.fwd(); var c := Vector2i(floori(p.x / World.CELL), floori(p.z / World.CELL))
	for z in range(-1, 2): for x in range(-1, 2): for i in world.cells.get(c + Vector2i(x, z), []):
		var s := _slots(i); for k in s.size():
			var key := "%d_%d" % [i, k]; if int(G.looted.get(key, -9)) > G.day - 3: continue       # shelves fill again after three days
			var q: Vector3 = world.xf(world.objs[i]) * s[k][1]; var d := q.distance_to(o); if d > 2.4: continue
			var w := f.dot((q - o).normalized()); if w > 0.35 and w > bs: bs = w; b = {t = "Search", p = q, T = 0.8, f = _search.bind(key, s[k][0])}
	if b.is_empty() and p.distance_to(camp) < 5.0 and night(): b = {t = "Sleep Until Morning", p = camp + Vector3.UP, T = 1.2, f = _sleep}
	return b
func _search(key: String, table: String) -> void:
	G.looted[key] = G.day; event("loot"); Sfx.play("pick"); var any := false
	for q in D.LOOT[table]: if randf() < q[3]: G.add(q[0], randi_range(q[1], q[2])); any = true
	if not any: G.toast.emit("Empty")
func _sleep() -> void: G.hour = 6.0; G.day += 1; G.hp = 100.0; event("night"); was_night = false; zombies.clear(); hud.say("Day %d" % G.day); save_now()
func craft(i: int) -> void:
	var r: Array = D.RECIPES[i]; for k in r[2]: if G.n(k) < r[2][k]: Sfx.play("empty"); return
	for k in r[2]: G.take(k, r[2][k])
	G.add(r[0], r[1]); Sfx.play("pick"); event("craft") if r[0] == "bandage" else null
func heal() -> void: if G.hp < 99.0 and G.take("bandage"): G.hp = minf(100.0, G.hp + 45.0); Sfx.play("pick")
func eat() -> void: if G.hp < 99.0 and G.take("food"): G.hp = minf(100.0, G.hp + 20.0); G.stam = 100.0; Sfx.play("pick")

# ---- fighting
func hurt(d: float, from: Vector3) -> void:
	if player.dead or G.god: return
	if player.since_hit < 0.45: d *= 0.3                                     # a crowd can not kill in one second
	player.since_hit = 0.0; G.hp -= d; player.shake = 0.8; hud.hurt(from); Sfx.play("hurt", -2.0)
	if G.hp <= 0.0: G.hp = 0.0; player.dead = true; player.fire = false; hud.say("You Died")
func bullet(o: Vector3, d: Vector3) -> void:
	var far: float = D.GUN.range; var r := get_world_3d().direct_space_state.intersect_ray(PhysicsRayQueryParameters3D.create(o, o + d * far, 1)); if r: far = o.distance_to(r.position)
	var t := 0.0                                                             # the land has no body: walk along the line until it is below the ground
	while t < far:
		var q := o + d * t; var up := q.y - Terrain.h(q.x, q.z)
		if up < 0.0: far = t; r = {position = q, normal = Terrain.normal(q.x, q.z)}
		else: t += clampf(up * 0.5, 0.3, 6.0)
	var z := zombies.ray(o, d, far)
	if z: fx.blood(o + d * z.d, d); hud.hit(z.head); zombies.hurt(z.z, D.GUN.dmg, d, z.head)
	elif r: fx.dust(r.position, r.normal)

# ---- light
const DAY := [[0.0, Color(.05,.08,.16), Color(.15,.19,.27), Color(.45,.56,.9), Color(.26,.35,.6), .75, .45], [5.4, Color(.14,.20,.38), Color(.62,.45,.38), Color(1,.66,.44), Color(.48,.48,.58), .7, .5], [7.2, Color(.27,.38,.52), Color(.80,.71,.58), Color(1,.80,.56), Color(.56,.60,.68), .72, 1.0], [12.0, Color(.22,.36,.53), Color(.66,.73,.77), Color(1,.95,.84), Color(.58,.67,.78), .80, 1.2], [16.5, Color(.25,.35,.48), Color(.76,.70,.60), Color(1,.82,.58), Color(.60,.63,.71), .82, 1.05], [18.2, Color(.17,.20,.38), Color(.82,.46,.28), Color(1,.56,.32), Color(.54,.50,.58), .80, .7], [19.8, Color(.05,.08,.17), Color(.16,.19,.28), Color(.45,.56,.9), Color(.27,.36,.6), .75, .45], [24.0, Color(.05,.08,.16), Color(.15,.19,.27), Color(.45,.56,.9), Color(.26,.35,.6), .75, .45]]
func _sky() -> void:
	var we := WorldEnvironment.new(); env = Environment.new(); we.environment = env; add_child(we); env.background_mode = Environment.BG_COLOR; env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; env.fog_enabled = true; env.fog_mode = Environment.FOG_MODE_EXPONENTIAL; env.fog_sky_affect = 0.0; env.tonemap_mode = Environment.TONE_MAPPER_ACES; env.tonemap_white = 4.0
	env.glow_intensity = 0.8; env.glow_bloom = 0.02; env.glow_hdr_threshold = 0.95
	sun = DirectionalLight3D.new(); sun.shadow_bias = 0.06; sun.shadow_normal_bias = 1.5; sun.directional_shadow_mode = DirectionalLight3D.SHADOW_ORTHOGONAL; sun.directional_shadow_max_distance = 36.0; add_child(sun)
	var d := MeshInstance3D.new(); var s := SphereMesh.new(); s.radius = 1.0; s.height = 2.0; s.radial_segments = 24; s.rings = 12; d.mesh = s; sky = ShaderMaterial.new(); sky.shader = load("res://shaders/sky.gdshader"); sky.set_shader_parameter("nz", Terrain.ntex); sky.render_priority = -128; d.material_override = sky; d.custom_aabb = AABB(Vector3.ONE * -1e5, Vector3.ONE * 2e5); d.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(d)
func light() -> void:
	var i := 0; while i < DAY.size() - 2 and G.hour >= DAY[i + 1][0]: i += 1
	var a: Array = DAY[i]; var b: Array = DAY[i + 1]; var f := clampf((G.hour - a[0]) / (b[0] - a[0]), 0.0, 1.0); var hor: Color = a[2].lerp(b[2], f); var sc: Color = a[3].lerp(b[3], f); var ni := clampf(((6.2 - G.hour) if G.hour < 12.0 else (G.hour - 18.4)) / 1.1, 0.0, 1.0)
	var an := (G.hour - 6.0) / 12.0 * PI; var sd := Vector3(cos(an) * 0.85, sin(an), 0.42).normalized(); if sd.y < 0.05: sd = Vector3(-0.45, 0.72, -0.5).normalized()       # at night the moon takes over
	sun.look_at_from_position(sd * 10.0, Vector3.ZERO); sun.light_color = sc; sun.light_energy = lerpf(a[6], b[6], f)
	env.ambient_light_color = a[4].lerp(b[4], f); env.ambient_light_energy = lerpf(a[5], b[5], f); env.fog_light_color = hor; env.background_color = hor; env.fog_density = [0.0062, 0.0040, 0.0027][lvl()] * lerpf(1.0, 1.5, ni)
	var v := func(c: Color): return Vector3(c.r, c.g, c.b)
	RenderingServer.global_shader_parameter_set("sun_d", sd); RenderingServer.global_shader_parameter_set("sky_c", v.call(hor)); RenderingServer.global_shader_parameter_set("night_g", ni)
	sky.set_shader_parameter("top", v.call(a[1].lerp(b[1], f))); sky.set_shader_parameter("hor", v.call(hor)); sky.set_shader_parameter("glow", v.call(sc) * (1.0 - ni)); sky.set_shader_parameter("stars", ni)

# ---- speed
func lvl() -> int: return clampi(int(G.cfg.q) - drop, 0, 2)
func quality() -> void:
	var q := lvl(); var v := get_viewport(); var h := maxf(DisplayServer.window_get_size().y, 320.0)
	v.scaling_3d_scale = clampf([490.0, 640.0, 1080.0][q] * sharp / h, 0.25, 1.0)      # the 3D picture has its own size, the letters stay sharp
	v.msaa_3d = Viewport.MSAA_2X if q == 2 else Viewport.MSAA_DISABLED; sun.shadow_enabled = q >= 1; RenderingServer.directional_shadow_atlas_set_size(2048, true); env.glow_enabled = q >= 1
	world.view = [210.0, 320.0, 460.0][q]; world.near = [45.0, 80.0, 130.0][q]; world.grass.multimesh.visible_instance_count = [1200, 2800, 5000][q]; zombies.most = [8, 13, 20][q]; Engine.max_fps = int(G.cfg.cap); light()
## too slow for three seconds: first a softer picture, then one level down. Long smooth: sharper again
func _adapt(dt: float) -> void:
	if not G.cfg.auto or paused: return
	var f := Engine.get_frames_per_second(); var cap := float(G.cfg.cap)
	if f > 1.0 and f < 27.0: low_t += dt; ok_t = 0.0
	elif f > cap - 4.0: ok_t += dt; low_t = maxf(0.0, low_t - dt)
	if low_t > 3.0:
		low_t = 0.0; if sharp > 0.7: sharp -= 0.12; quality()
		elif lvl() > 0: drop += 1; sharp = 0.9; quality()
	elif ok_t > 10.0 and sharp < 1.0: ok_t = 0.0; sharp = minf(1.0, sharp + 0.12); quality()
## the graphics chip prepares a shader when it is first seen, and that stops the picture. So show everything once behind the black cover: in the dark, in torch light, beside a lamp
func _warm() -> void:
	warm -= 1; var c := player.cam; var x: Transform3D = world.xf(world.find("camp")[0]); c.global_position = x * Vector3(2.2, 1.5, 7.5); c.look_at(x * Vector3(-0.8, 1.1, 0)); var q := x * Vector3(0, 0.4, 2.5)
	if warm == 7: zombies.make("walker", q)
	player.torch.visible = warm % 4 >= 2; fire_light.light_energy = 2.0 if warm % 2 else 0.0; G.hour = 23.0 if warm < 4 else 12.0; light(); player.hands.visible = true; fx.blood(q, Vector3.UP); fx.flash(q); fx.fire(q)
	for z in zombies.l: z.body.global_position = q
	zombies._draw_all(); world.update(camp)
	if warm == 0: zombies.clear(); zombies._draw_all(); fx.a.clear(); player.torch.visible = false; player.hands.visible = false; G.hour = 17.6; hud.menu()
```

#### file: openworld/scripts/hud.gd
```gdscript
extends Control
## everything flat: buttons for the thumbs, bars, markers, pages. Touches are told apart by their number
var m: Node
var tid := {}                    # touch number -> {k: joy, look or the name of a button, s: where it began}
var joy_c := Vector2.ZERO
var joy := Vector2.ZERO
var btn := {}
var toasts := []
var lines := []
var line_t := 0.0
var red := 0.0
var hits := []
var mark := 0.0
var mark_head := false
var page: Control
var font: Font
const PAD := 26.0
const C := Color(1, 0.95, 0.82)

func _ready() -> void:
	set_anchors_and_offsets_preset(PRESET_FULL_RECT); mouse_filter = MOUSE_FILTER_IGNORE; font = ThemeDB.fallback_font; G.toast.connect(func(t): toasts.append([t, 0.0]); if toasts.size() > 5: toasts.pop_front())
func say(t: String) -> void: lines.append(t)
func hit(h: bool) -> void: mark = 0.16; mark_head = h
func hurt(from: Vector3) -> void: red = minf(1.0, red + 0.5); hits.append([from, 1.0])
func play() -> void: _close(); lines.clear(); toasts.clear(); _reset()
func _reset() -> void: tid.clear(); joy = Vector2.ZERO; m.player.mv = Vector2.ZERO; m.player.fire = false; m.hold = 0.0
func _on(k: String) -> bool:
	if k == "use": return not m.cur.is_empty()
	return k != "heal" or G.n("bandage") > 0

func _layout() -> void:           # from the corners, so it fits every screen shape. A thumb needs about 9 mm: radius 40 and more at 720 lines
	var S := size; btn = {fire = [Vector2(S.x - 128, S.y - 190), 62.0], aim = [Vector2(S.x - 262, S.y - 118), 42.0], jump = [Vector2(S.x - 66, S.y - 66), 42.0], load = [Vector2(S.x - 150, S.y - 58), 38.0], use = [Vector2(S.x - 270, S.y - 240), 48.0], heal = [Vector2(S.x - 58, S.y - 310), 36.0], torch = [Vector2(S.x - 58, S.y - 392), 34.0], bag = [Vector2(S.x - 118, 52), 34.0], pause = [Vector2(S.x - 46, 52), 34.0]}

func _input(e: InputEvent) -> void:
	if m.state != "play" or m.warm > 0: return
	if e is InputEventKey and not e.echo: _key(e); return
	if page or m.player.dead: return
	if e is InputEventScreenTouch:
		if e.pressed:
			var best := ""; var bd := 1.25
			for k in btn: if _on(k): var d: float = e.position.distance_to(btn[k][0]) / btn[k][1]; if d < bd: bd = d; best = k
			if best != "": tid[e.index] = {k = best}; _press(best)
			elif e.position.x < size.x * 0.42: tid[e.index] = {k = "joy", s = e.position}; joy_c = e.position
			else: tid[e.index] = {k = "look"}
		elif tid.has(e.index):
			var k: String = tid[e.index].k; tid.erase(e.index)
			if k == "joy": joy = Vector2.ZERO; m.player.mv = Vector2.ZERO; m.player.sprint = false
			elif k == "fire": m.player.fire = false
			elif k == "use": m.hold = 0.0
	elif e is InputEventScreenDrag and tid.has(e.index):
		var t: Dictionary = tid[e.index]
		if t.k == "joy":
			joy = (e.position - joy_c) / 78.0; if joy.length() > 1.6: joy_c = e.position - joy.normalized() * 78.0 * 1.6; joy = joy.normalized() * 1.6
			m.player.mv = joy.limit_length(1.0) if joy.length() > 0.12 else Vector2.ZERO; m.player.sprint = joy.length() > 1.2 and joy.y < 0.1       # push further to run
		elif t.k in ["look", "fire", "aim"]: m.player.look(e.relative * 1280.0 / maxf(size.x, 1.0))                                                   # the thumb on the fire button turns the view too
func _key(e: InputEventKey) -> void:   # for the computer
	var P: Player = m.player; P.mv = Vector2(Input.get_axis("ui_left", "ui_right"), Input.get_axis("ui_up", "ui_down")); if P.mv == Vector2.ZERO: P.mv = Vector2(float(Input.is_physical_key_pressed(KEY_D)) - float(Input.is_physical_key_pressed(KEY_A)), float(Input.is_physical_key_pressed(KEY_S)) - float(Input.is_physical_key_pressed(KEY_W))).limit_length(1.0)
	P.sprint = Input.is_physical_key_pressed(KEY_SHIFT); if e.keycode == KEY_F: P.fire = e.pressed
	if e.keycode == KEY_E: tid[99] = {k = "use"} if e.pressed else {k = ""}; m.hold = 0.0
	if e.pressed: match e.keycode:
		KEY_ESCAPE: back()
		KEY_SPACE: P.jump()
		KEY_R: P.reload()
		KEY_T: _press("torch")
		KEY_TAB: _press("bag")
func _press(k: String) -> void:
	match k:
		"fire": m.player.fire = true
		"aim": m.player.aim = not m.player.aim
		"jump": m.player.jump()
		"load": m.player.reload()
		"heal": m.heal()
		"torch": G.lit = not G.lit; Sfx.play("empty", -8.0)
		"bag": bag()
		"pause": pause()

func _process(dt: float) -> void:
	_layout(); red = move_toward(red, 0.0, dt); mark -= dt; hits = hits.filter(func(h): h[1] -= dt; return h[1] > 0.0); toasts = toasts.filter(func(t): t[1] += dt; return t[1] < 2.6)
	if lines.size() > 0: line_t += dt; if line_t > 1.6 + lines[0].length() * 0.05: lines.pop_front(); line_t = 0.0
	if tid.values().any(func(t): return t.k == "use") and not m.cur.is_empty(): m.hold += dt; if m.hold >= m.cur.T: m.hold = -0.3; m.cur.f.call(); m.cur = {}
	queue_redraw()

func _txt(p: Vector2, t: String, s: int, c := C, w := -1.0, al := HORIZONTAL_ALIGNMENT_LEFT) -> void: draw_string_outline(font, p, t, al, w, s, 6, Color(0, 0, 0, 0.75 * c.a)); draw_string(font, p, t, al, w, s, c)
func _bar(p: Vector2, w: float, f: float, c: Color) -> void: draw_rect(Rect2(p, Vector2(w, 12)), Color(0, 0, 0, 0.5)); draw_rect(Rect2(p + Vector2(2, 2), Vector2((w - 4) * clampf(f, 0, 1), 8)), c)
func _draw() -> void:
	var S := size
	if m.warm > 0: draw_rect(Rect2(Vector2.ZERO, S), Color(0.04, 0.04, 0.05)); _txt(Vector2(0, S.y * 0.5), "Loading...", 30, C, S.x, HORIZONTAL_ALIGNMENT_CENTER); return
	if m.state != "play": return
	if red > 0.0: for i in 5: draw_rect(Rect2(Vector2.ONE * i * 9.0, S - Vector2.ONE * i * 18.0), Color(0.55, 0.0, 0.0, red * 0.5 * (1.0 - i / 5.0)), false, 10.0)
	for h in hits: var v: Vector3 = h[0] - m.player.global_position; var a: float = atan2(v.x, v.z) - m.player.yaw + PI; draw_arc(S * 0.5, 110, -a - PI * 0.5 - 0.3, -a - PI * 0.5 + 0.3, 12, Color(0.9, 0.1, 0.05, h[1]), 7.0)
	_bar(Vector2(PAD, 24), 230, G.hp / 100.0, Color(0.80, 0.22, 0.16)); _bar(Vector2(PAD, 42), 170, G.stam / 100.0, Color(0.55, 0.70, 0.30)); _txt(Vector2(PAD, 80), "Day %d   %02d:%02d" % [G.day, int(G.hour), int(fmod(G.hour, 1.0) * 60)], 20); if G.cfg.fps: _txt(Vector2(PAD + 180, 80), "%d FPS" % Engine.get_frames_per_second(), 20, Color(0.7, 1, 0.7))
	_txt(Vector2(S.x - 330, S.y - 24), "%d / %d" % [G.mag, G.n("ammo")], 30)
	if G.quest < D.QUESTS.size():     # the mission box: what, why it matters, how
		var g: Dictionary = D.QUESTS[G.quest]; var w := 400.0; draw_rect(Rect2(PAD, 96, w + 20, 112), Color(0, 0, 0, 0.35)); _txt(Vector2(PAD + 10, 124), "%s   %d / %d" % [g.title, G.prog, g.n], 24, Color(1, 0.86, 0.4)); draw_multiline_string(font, Vector2(PAD + 10, 148), g.how, HORIZONTAL_ALIGNMENT_LEFT, w, 17, 3, C)
	_marker(); var c := S * 0.5
	if not m.player.aim: for d in [Vector2(0, 1), Vector2(0, -1), Vector2(1, 0), Vector2(-1, 0)]: draw_line(c + d * 7.0, c + d * 14.0, Color(1, 1, 1, 0.8), 2.0)
	if mark > 0.0: for d in [Vector2(1, 1), Vector2(-1, 1), Vector2(1, -1), Vector2(-1, -1)]: draw_line(c + d * 8.0, c + d * 16.0, Color(1, 0.3, 0.2) if mark_head else Color.WHITE, 3.0)
	if lines.size() > 0:
		var q := Vector2(S.x * 0.2, S.y - 118); draw_multiline_string_outline(font, q, lines[0], HORIZONTAL_ALIGNMENT_CENTER, S.x * 0.48, 25, 3, 6, Color(0, 0, 0, 0.75)); draw_multiline_string(font, q, lines[0], HORIZONTAL_ALIGNMENT_CENTER, S.x * 0.48, 25, 3, C)
	for i in toasts.size(): _txt(Vector2(PAD, 250 + i * 28), toasts[i][0], 21, Color(C, minf(1.0, (2.6 - toasts[i][1]) * 2.0)))
	if m.player.dead: draw_rect(Rect2(Vector2.ZERO, S), Color(0.08, 0, 0, clampf(m.dead_t / 3.0, 0.0, 0.9)))
	if tid.values().any(func(t): return t.k == "joy"): draw_arc(joy_c, 78, 0, TAU, 40, Color(1, 1, 1, 0.35), 3.0); draw_circle(joy_c + joy * 78.0, 30, Color(1, 1, 1, 0.35))
	for k in btn: if _on(k): _button(k, btn[k][0], btn[k][1])
	if not m.cur.is_empty(): _txt(btn.use[0] + Vector2(-150, -62), m.cur.t, 22, C, 300, HORIZONTAL_ALIGNMENT_CENTER); draw_arc(btn.use[0], btn.use[1] + 5, -PI / 2, -PI / 2 + TAU * clampf(m.hold / m.cur.T, 0, 1), 40, Color(1, 0.86, 0.4), 6.0)
func _button(k: String, c: Vector2, r: float) -> void:     # small drawings, no picture files needed
	var down: bool = tid.values().any(func(t): return t.k == k); var w := Color(1, 0.97, 0.88, 0.95); draw_circle(c, r, Color(0.05, 0.05, 0.06, 0.62 if down else 0.42)); draw_arc(c, r, 0, TAU, 40, Color(w, 0.6), 2.0); var u := r * 0.5; var L := func(a, b): draw_line(c + a * u, c + b * u, w, 4.0, true)
	match k:
		"fire": draw_circle(c, u * 0.35, w); draw_arc(c, u * 0.9, 0, TAU, 28, w, 4.0)
		"aim": draw_arc(c, u * 0.7, 0, TAU, 28, w, 3.0); L.call(Vector2(0, -1.1), Vector2(0, -.4)); L.call(Vector2(0, 1.1), Vector2(0, .4)); L.call(Vector2(-1.1, 0), Vector2(-.4, 0)); L.call(Vector2(1.1, 0), Vector2(.4, 0))
		"jump": L.call(Vector2(-.7, .1), Vector2(0, -.7)); L.call(Vector2(0, -.7), Vector2(.7, .1)); L.call(Vector2(0, -.7), Vector2(0, .9))
		"load": draw_arc(c, u * 0.8, 0.6, TAU - 0.3, 28, w, 4.0); L.call(Vector2(.8, -.7), Vector2(.75, -.1)); L.call(Vector2(.75, -.1), Vector2(.2, -.25))
		"use": for i in 4: L.call(Vector2(-.45 + i * .3, .1), Vector2(-.5 + i * .33, -.8)); if i == 3: L.call(Vector2(-.45, .1), Vector2(-.3, .8)); L.call(Vector2(-.3, .8), Vector2(.4, .8)); L.call(Vector2(.4, .8), Vector2(.45, .1)); L.call(Vector2(-.45, .3), Vector2(-.95, -.1))
		"heal": draw_rect(Rect2(c - Vector2(u * .22, u * .8), Vector2(u * .44, u * 1.6)), w); draw_rect(Rect2(c - Vector2(u * .8, u * .22), Vector2(u * 1.6, u * .44)), w)
		"torch": L.call(Vector2(-.8, .5), Vector2(0, 0)); for q in [Vector2(.9, -.9), Vector2(1, -.2), Vector2(.3, -1)]: L.call(Vector2(.15, -.1), q)
		"bag": draw_rect(Rect2(c - Vector2(u * .7, u * .4), Vector2(u * 1.4, u * 1.2)), w, false, 4.0); draw_arc(c - Vector2(0, u * .4), u * .4, PI, TAU, 14, w, 4.0)
		"pause": draw_rect(Rect2(c - Vector2(u * .5, u * .6), Vector2(u * .32, u * 1.2)), w); draw_rect(Rect2(c + Vector2(u * .18, -u * .6), Vector2(u * .32, u * 1.2)), w)
func _marker() -> void:           # on the goal, or at the edge of the screen when it is behind you
	var g: Dictionary = m.guide(); if g.is_empty(): return
	var cam: Camera3D = m.player.cam; var S := size; var back := cam.is_position_behind(g.p); var p := cam.unproject_position(g.p); var c := S * 0.5; if back: p = c - (p - c)
	var lim := Vector2(S.x * 0.40, S.y * 0.34); var v := p - c; if back and v.length() < 10.0: v = Vector2(0, lim.y)
	var k := maxf(absf(v.x) / lim.x, absf(v.y) / lim.y); var out := back or k > 1.0; if out: v /= maxf(k, 0.001)
	p = c + v; var col := Color(1, 0.36, 0.25) if g.has("red") else Color(1, 0.84, 0.3); if out: var d := v.normalized(); var q := d.orthogonal(); draw_colored_polygon(PackedVector2Array([p + d * 18.0, p + q * 11.0, p - q * 11.0]), col)
	else: draw_colored_polygon(PackedVector2Array([p, p + Vector2(-10, -16), p + Vector2(0, -24), p + Vector2(10, -16)]), col)
	_txt(p + Vector2(-60, 24 if not out else 42), "%d m" % int(g.p.distance_to(m.player.global_position)), 19, col, 120, HORIZONTAL_ALIGNMENT_CENTER)

# ---- pages
func back() -> void:
	if page and m.state == "play": _close(); m.paused = false
	elif m.state == "play": pause()
func _close() -> void: if page: page.queue_free(); page = null
func _page(title: String) -> VBoxContainer:
	_close(); _reset(); page = Control.new(); page.set_anchors_and_offsets_preset(PRESET_FULL_RECT); add_child(page); var bg := ColorRect.new(); bg.color = Color(0.05, 0.05, 0.06, 0.55 if m.state == "menu" else 0.8); bg.set_anchors_and_offsets_preset(PRESET_FULL_RECT); page.add_child(bg)
	var v := VBoxContainer.new(); v.set_anchors_and_offsets_preset(PRESET_CENTER); v.grow_horizontal = GROW_DIRECTION_BOTH; v.grow_vertical = GROW_DIRECTION_BOTH; v.custom_minimum_size = Vector2(460, 0); v.add_theme_constant_override("separation", 10); page.add_child(v); _label(v, title, 46); return v
func _label(v: Control, t: String, s: int) -> void: var l := Label.new(); l.text = t; l.add_theme_font_size_override("font_size", s); l.add_theme_color_override("font_color", C); l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; v.add_child(l)
func _but(v: Control, t: String, f: Callable, on := true) -> void: var b := Button.new(); b.text = t; b.disabled = not on; b.custom_minimum_size = Vector2(0, 58); b.add_theme_font_size_override("font_size", 25); b.focus_mode = FOCUS_NONE; b.pressed.connect(func(): Sfx.play("empty", -6.0); f.call()); v.add_child(b)
func menu() -> void:
	m.state = "menu"; m.player.hands.visible = false; var v := _page("LAST CAMP"); if G.has_save(): _but(v, "Continue", func(): m.start(true))
	_but(v, "New Game", func(): m.start(false)); _but(v, "Settings", settings.bind(menu))
func pause() -> void: m.paused = true; m.save_now(); var v := _page("Paused"); _but(v, "Resume", back); _but(v, "Settings", settings.bind(pause)); _but(v, "Main Menu", menu)
func settings(from: Callable) -> void:
	var v := _page("Settings"); var set_ := func(k, x): G.cfg[k] = x; G.save_cfg(); m.drop = 0; m.sharp = 1.0; m.quality(); Sfx.volume(); settings(from)
	_but(v, "Graphics: %s" % ["Low", "Medium", "High"][G.cfg.q], func(): set_.call("q", (G.cfg.q + 1) % 3)); _but(v, "Look Sensitivity: %.1f" % G.cfg.sens, func(): set_.call("sens", 0.6 if G.cfg.sens > 1.9 else G.cfg.sens + 0.2)); _but(v, "Volume: %d" % roundi(G.cfg.vol * 10), func(): set_.call("vol", 0.0 if G.cfg.vol > 0.95 else G.cfg.vol + 0.2))
	_but(v, "Show FPS: %s" % ("On" if G.cfg.fps else "Off"), func(): set_.call("fps", not G.cfg.fps)); _but(v, "Dynamic Quality: %s" % ("On" if G.cfg.auto else "Off"), func(): set_.call("auto", not G.cfg.auto)); _but(v, "Back", from)
func bag() -> void:
	m.paused = true; var v := _page("Backpack"); var t := []; for k in G.bag: t.append("%s %d" % [D.ITEMS[k], G.bag[k]])
	_label(v, "   ".join(t) if t.size() > 0 else "Empty", 24)
	for i in D.RECIPES.size():
		var r: Array = D.RECIPES[i]; var need := []; var ok := true
		for k in r[2]: need.append("%d/%d %s" % [G.n(k), r[2][k], D.ITEMS[k]]); ok = ok and G.n(k) >= r[2][k]
		_but(v, "Craft %d %s   (%s)" % [r[1], D.ITEMS[r[0]], ", ".join(need)], func(): m.craft(i); bag(), ok)
	_but(v, "Eat Canned Food", func(): m.eat(); bag(), G.n("food") > 0 and G.hp < 99.0); _but(v, "Close", back)
```

#### file: openworld/tools/t/_h.gd
```gdscript
extends Node
## helpers for all tests
var m: Node
func run() -> void: pass
func w(n := 1) -> void: for i in n: await get_tree().process_frame
func shot(n: String) -> void:
	if DisplayServer.get_name() == "headless": return
	await w(3); await RenderingServer.frame_post_draw; get_viewport().get_texture().get_image().save_png("/tmp/%s.png" % n)
func go(level := 1) -> void: G.cfg.q = level; m.quality(); m.start(false); await w(5)
func tp(p: Vector3, yaw := 0.0, pit := -0.05) -> void: m.player.put(p, yaw); m.player.pit = pit; m.world.update(p, true); await w(4)
func see(p: Vector3) -> void: var v: Vector3 = p - m.player.eye(); m.player.yaw = atan2(-v.x, -v.z); m.player.pit = atan2(v.y, Vector2(v.x, v.z).length())
func ok(what: String, c: bool) -> void: print("TEST ", "ok    " if c else "FAIL  ", what)
```

#### file: openworld/tools/t/basic.gd
```gdscript
extends "res://tools/t/_h.gd"
## quick: does it start, walk, collide, shoot, save and load
func run() -> void:
	await go(); G.god = true; m.zombies.most = 0; m.zombies.clear(); var P: Player = m.player; ok("stands on the ground", absf(P.global_position.y - Terrain.h(P.global_position.x, P.global_position.z)) < 0.6)
	var a := P.global_position; P.mv = Vector2(0, -1); for i in 60: await get_tree().physics_frame
	P.mv = Vector2.ZERO; ok("walks %.1f m in a second" % a.distance_to(P.global_position), a.distance_to(P.global_position) > 1.5)
	# every house: straight at the wall from outside must stop, through the door must work
	var through := 0; var stuck := 0; var n := 0
	for o in m.world.objs:
		if not o[0] in ["house", "hut", "shed"]: continue
		n += 1; var x: Transform3D = m.world.xf(o); var door := 0.0 if o[0] != "shed" else 0.0; var back := x * Vector3(1.2, 0, -7.0); await tp(back); see(x * Vector3(1.2, 1.6, 0)); P.pit = 0.0; P.mv = Vector2(0, -1); for i in 110: await get_tree().physics_frame
		P.mv = Vector2.ZERO; if (x.affine_inverse() * P.global_position).z > -1.5: through += 1
		await tp(x * Vector3(door, 0, 6.5)); see(x * Vector3(door, 1.6, 0)); P.pit = 0.0; P.mv = Vector2(0, -1); for i in 130: await get_tree().physics_frame
		P.mv = Vector2.ZERO; if (x.affine_inverse() * P.global_position).z > 2.4: stuck += 1
	ok("walls hold, %d of %d let the player through" % [through, n], through == 0); ok("doors open the way, %d of %d are blocked" % [stuck, n], stuck == 0)
	# head shot at 12 m
	await tp(m.camp + Vector3(8, 0, 40)); var z = m.zombies.make("walker", P.global_position + Vector3(0, 0, -12)); z.t = 9.0; await w(2); see(m.zombies.head(z)); await w(2); P.aim = true; G.mag = 8; var k := G.kills; for i in 60: P.fire = z.st != "dead"; see(m.zombies.head(z)); await w(1)
	P.fire = false; P.aim = false; ok("shots kill, rounds left %d" % G.mag, G.kills > k)
	# save and load
	G.add("cloth", 7); G.quest = 2; G.day = 4; m.save_now(); var p := P.global_position; m.start(true); await w(3); ok("save keeps everything", G.n("cloth") == 7 and G.quest == 2 and G.day == 4 and P.global_position.distance_to(p) < 0.5)
	for g in D.QUESTS.size() - 0: G.quest = g; if g == 5: m._brute()
	G.quest = 0; for g in D.QUESTS.size(): G.quest = g; G.bag.erase("cloth"); ok("mission %d tells where to go" % g, not m.guide().is_empty())
```

#### file: openworld/tools/t/bot.gd
```gdscript
extends "res://tools/t/_h.gd"
## plays like a person who only knows what the game shows: goes to the marker, holds the hand button, fights what comes near. No cheats
var done := 0
var stuck := 0.0
var side := 0.0
var deaths := 0
func run() -> void:
	seed(int(OS.get_environment("SEED"))); await go(1); var P: Player = m.player; var t := 0.0; var limit := 60.0 * float(OS.get_environment("MIN") if OS.has_environment("MIN") else "25"); var was := false
	while t < limit and G.quest < D.QUESTS.size():
		await get_tree().physics_frame; t += 1.0 / 60.0; if P.dead and not was: deaths += 1; print("TEST bot dies on mission %d at %d min" % [G.quest, t / 60.0])
		was = P.dead; if P.dead: continue
		if G.quest > done: done = G.quest; print("TEST mission %d done after %.1f min, health %d, bullets %d, killed %d" % [done, t / 60.0, G.hp, G.n("ammo") + G.mag, G.kills])
		if G.quest >= D.QUESTS.size(): break
		P.fire = false; P.mv = Vector2.ZERO; P.sprint = false; var z = null; var zd := 26.0
		for q in m.zombies.l: if q.st != "dead" and q.d < zd and (q.seen > 0.0 or D.QUESTS[G.quest].t == "kill" or q.boss): zd = q.d; z = q
		if G.hp < 50.0 and G.n("bandage") > 0: m.heal()
		if G.hp < 60.0 and G.n("food") > 0: m.eat()
		if D.QUESTS[G.quest].t == "craft" and G.n("cloth") >= 2: m.craft(0)
		if G.n("ammo") < 8 and G.n("scrap") >= 3: m.craft(1)
		if z != null and G.mag + G.n("ammo") > 0 and _clear(z):
			var a := P.yaw; var b := P.pit; see(m.zombies.head(z) + Vector3(randfn(0, 0.06), randfn(0, 0.06), randfn(0, 0.06)) * zd * 0.12); P.yaw = lerp_angle(a, P.yaw, 0.18); P.pit = lerpf(b, P.pit, 0.18); P.fire = zd < 20.0; P.mv = Vector2(0, 1.0) if zd < 4.0 else (Vector2(0, -0.7) if zd > 17.0 else Vector2.ZERO); continue
		if not m.cur.is_empty() and D.QUESTS[G.quest].t in ["loot", "craft", "night"]:
			see(m.cur.p); m.hold += 1.0 / 60.0
			if m.hold >= m.cur.T: m.hold = 0.0; m.cur.f.call(); m.cur = {}
			continue
		m.hold = 0.0; var g: Dictionary = m.guide(); if g.is_empty(): continue
		_walk(g.p, 1.0 / 60.0)
	print("TEST bot: %d of %d missions in %.1f min, %d deaths" % [G.quest, D.QUESTS.size(), t / 60.0, deaths])
func _clear(z) -> bool: return m.get_world_3d().direct_space_state.intersect_ray(PhysicsRayQueryParameters3D.create(m.player.eye(), m.zombies.head(z), 1)).is_empty()
func _walk(p: Vector3, dt: float) -> void:
	var P: Player = m.player; var o := P.global_position; var q := p
	for i in m.world.live:                            # a goal inside a house: first to a point in front of the door
		var ob: Array = m.world.objs[i]; if not ob[0] in ["house", "hut", "shed"]: continue
		var x: Transform3D = m.world.xf(ob); var a: Vector3 = x.affine_inverse() * p; var b: Vector3 = x.affine_inverse() * o; var X := 4.4 if ob[0] == "house" else 3.2; var Z := 3.3 if ob[0] == "house" else 2.7; var inp := absf(a.x) < X and absf(a.z) < Z; var ino := absf(b.x) < X and absf(b.z) < Z
		if inp and not ino or ino and not inp: q = x * Vector3(0, 0, Z - 0.8 if (inp and absf(b.x) < 0.6 and b.z > 0.0) or (ino and absf(b.x) > 0.45) else Z + 1.6)
	var v := q - o; v.y = 0.0; var d := v.length(); if d < 0.35 and q == p: return
	stuck = stuck + dt if P.spd < 0.8 else maxf(0.0, stuck - dt * 2.0); if stuck > 0.6: stuck = 0.0; side = randf_range(0.6, 1.4) * (1.0 if randf() < 0.5 else -1.0); P.jump()
	side = move_toward(side, 0.0, dt * 0.8); P.yaw = lerp_angle(P.yaw, atan2(-v.x, -v.z) + side, 0.2); P.pit = lerpf(P.pit, -0.05, 0.1); P.mv = Vector2(0, -1.0 if d > 1.0 else -0.5); P.sprint = d > 14.0 and G.stam > 25.0
	if q == p and d < 2.2: see(p)
```

#### file: openworld/tools/t/pics.gd
```gdscript
extends "res://tools/t/_h.gd"
## pictures from the height of the player. Look at every one of them
func run() -> void:
	await shot("p_menu"); await go(1); G.god = true; m.zombies.most = 0; m.zombies.clear(); var t: Vector3 = m.world.town(0); var h: Array = m.world.find("house")[0]; var x: Transform3D = m.world.xf(h)
	G.hour = 9.5; m.light(); await tp(m.camp + Vector3(6, 0, 6)); see(m.camp + Vector3.UP); await w(20); await shot("p_camp")
	await tp(t + Vector3(-40, 0, 4)); see(t + Vector3(20, 2, 0)); await w(20); await shot("p_village"); await tp(x * Vector3(0, 0.2, 2.2)); see(x * Vector3(-1.5, 1.0, -3)); await w(10); await shot("p_room")
	await tp(t + Vector3(-300, 0, -200)); m.player.pit = 0.0; await w(20); await shot("p_wild"); var f: Vector3 = m.player.fwd(); f.y = 0.0
	for i in 5: var z = m.zombies.make(["walker", "runner", "walker", "brute", "walker"][i], m.player.global_position + f.normalized() * (4.0 + i * 1.5) + f.cross(Vector3.UP) * (i - 2) * 1.6); z.seen = 20.0
	await w(10); await shot("p_dead"); m.zombies.clear(); G.hour = 23.0; m.light(); G.lit = true; await tp(t + Vector3(-40, 0, 4)); see(t + Vector3(20, 2, 0)); await w(20); await shot("p_night"); m.hud.bag(); await w(3); await shot("p_bag")
```

#### file: openworld/tools/t/cost.gd
```gdscript
extends "res://tools/t/_h.gd"
## what a place costs: middle frame time, draws, triangles. Compare with the numbers of the last version, not with a phone
func run() -> void:
	for q in 3:
		await go(q); G.god = true; m.zombies.most = 0; Engine.max_fps = 0; get_viewport().scaling_3d_scale = 0.5
		for s in [["camp", m.camp + Vector3(6, 0, 6)], ["village", m.world.town(0) + Vector3(-40, 0, 4)], ["woods", m.world.town(0) + Vector3(-300, 0, -200)]]:
			await tp(s[1]); see(m.world.town(0)); await w(12); var a := []; for i in 11: var t := Time.get_ticks_usec(); await w(); a.append((Time.get_ticks_usec() - t) / 1000.0)
			a.sort(); print("TEST level %d %-8s %5.0f ms  %4d draws  %4d k triangles" % [q, s[0], a[5], RenderingServer.get_rendering_info(RenderingServer.RENDERING_INFO_TOTAL_DRAW_CALLS_IN_FRAME), RenderingServer.get_rendering_info(RenderingServer.RENDERING_INFO_TOTAL_PRIMITIVES_IN_FRAME) / 1000])
```
