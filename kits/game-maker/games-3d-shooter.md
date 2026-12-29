---
name: game-maker-3d-shooter
description: Tested Godot starters for 3D games with people - battle royale with 15 computer players, loot, shrinking circle, third or first person view, and a 3D jump and run. Part of the game-maker skill, needs kit.md.
---

# 3D games with people in them

Part of the skill `game-maker`. Needs `kit.md` unpacked into the same folder.

`royale.gd` is a complete round of "last one standing": 16 players, houses with loot, four guns, armour, medical kits, a circle that shrinks, a small map. Set `VIEW := "first"` and it is a first person shooter with the gun in front of the camera. Both views were played by the robot.

`jump3d.gd` is a jump and run: double jump, moving and falling platforms, springs, enemies to jump on, flags that save.

## What matters in a shooter

- **The bullet flies from the eye to the point under the crosshair**, not straight out of the gun. In third person the camera stands beside the player; without this the shots miss everything near (`_aim_dir`).
- **Help the thumb.** Within 2 degrees the shot goes to the body, but only when no wall is in between.
- **Computer players must be beatable and look alive:** they look round three times a second and not in every frame (cheaper, and it gives them a reaction time), they see only in front of them, they miss more when you run, they walk sideways while shooting, they flee into the circle, heal, and fetch better guns (`_brain`). `skill` between 0.45 and 0.95 makes them different.
- **Every hit has an answer:** mark on the crosshair, sound, bits. A head shot sounds higher.
- **Weapons are one line each** in `GUNS`: damage, pause, spread, reach, magazine, reload, pellets. Compare them by damage per second and by reach; none should be best at both.
- **Teams:** add `team` to `Man`, skip equal teams in `_brain`, `_fire` and `_aim_dir`, colour the shirts.
- **A larger map** needs the streaming of `open-world-*.md`. Up to about 250 m across, everything can stay loaded as it is here.
- **Weak phones:** 16 `Figure`s are about 160 draws. For more than 20 people use one skinned model each (`models-people.md`) and move far ones only every second or fourth frame.

## What matters in a 3D jump and run

- The shadow under the hero tells where they will land. Keep the sun nearly above.
- Jump late and early (`air < 0.12`), hold for higher, second jump in the air.
- The camera follows the walking direction slowly and gives way to walls.
- The next platform is always visible from the last one.

## Code

#### file: kit/games/royale.gd
```gdscript
extends Game3D
## last one standing: land, find guns, shoot, stay inside the shrinking circle. Computer players follow the same rules as you.
## VIEW "third" looks over the shoulder, "first" looks through the eyes: that is all it takes to make it an FPS
const VIEW := "third"
const SIZE := 110.0              # half the length of the island
const GUNS := {                  # damage, seconds between shots, spread, reach, magazine, reload, pellets
	pistol = [16, 0.28, 0.018, 70.0, 12, 1.2, 1], rifle = [19, 0.11, 0.026, 110.0, 30, 1.9, 1], shotgun = [11, 0.85, 0.085, 28.0, 6, 2.2, 8], sniper = [85, 1.4, 0.002, 220.0, 5, 2.6, 1]}
const LOOK := {pistol = [["box", Vector3(0, 0, 0.12), Vector3(0.05, 0.10, 0.26), Color(0.15, 0.15, 0.17)]], rifle = [["box", Vector3(0, 0, 0.25), Vector3(0.06, 0.10, 0.75), Color(0.17, 0.18, 0.16)], ["box", Vector3(0, -0.12, 0.2), Vector3(0.05, 0.2, 0.08), Color(0.1, 0.1, 0.1)]], shotgun = [["box", Vector3(0, 0, 0.25), Vector3(0.07, 0.09, 0.80), Color(0.35, 0.22, 0.12)]], sniper = [["box", Vector3(0, 0, 0.35), Vector3(0.05, 0.08, 1.1), Color(0.2, 0.26, 0.18)], ["tube", Vector3(0, 0.09, 0.2), Vector3(0.06, 0.25, 0.06), Color.BLACK, Vector3(90, 0, 0)]]}
class Man:
	var b: CharacterBody3D; var f: Figure; var hp := 100.0; var armor := 0.0; var gun := "pistol"; var mag := 12; var cd := 0.0; var yaw := 0.0; var kits := 1
	var goal := Vector3.ZERO; var foe: Man = null; var see := 0.0; var think := 0.0; var skill := 0.5; var stuck := 0.0; var dead := false; var last := Vector3.ZERO; var hurt_t := 9.0
var men: Array[Man] = []
var me: Man
var loot := []                   # {p, k, n}: place, kind, picture
var mid := Vector2.ZERO          # the circle now, and the one it shrinks to
var rad := 150.0
var mid2 := Vector2.ZERO
var rad2 := 70.0
var phase := 0
var clock := 30.0
var ring: MeshInstance3D
var trace := []                  # lines of shots: [from, to, seconds]
var mark := 0.0
var mine: MeshInstance3D         # the gun and arm in front of the camera, only for VIEW "first"

func title() -> String: return "Last One Standing"
func help() -> String: return "Search buildings for weapons. Stay in the safe zone. Be the last one standing."
func info() -> String: return "Alive %d     Kills %d     %s" % [alive(), score / 100, "Safe zone shrinks in %ds" % clock if phase % 2 == 0 else "Safe zone shrinking"]
func progress() -> float: return score + time * 0.1
func alive() -> int: return men.filter(func(m): return not m.dead).size()
func setup() -> void:
	pad.setup(true, true, [["fire", "Fire", KEY_SPACE], ["jump", "Jump", KEY_E], ["load", "Reload", KEY_R], ["heal", "Heal", KEY_H]])
	solid(Vector3(0, -1, 0), Vector3(SIZE * 2.4, 2, SIZE * 2.4)); show_mesh([["box", Vector3(0, -1, 0), Vector3(SIZE * 2.2, 2, SIZE * 2.2), Color(0.33, 0.43, 0.22)], ["box", Vector3(0, -1.3, 0), Vector3(700, 2, 700), Color(0.18, 0.42, 0.58)]])
	var used := []; var free_ := func(p: Vector3, r: float) -> bool: return used.all(func(u): return u[0].distance_to(p) > u[1] + r)
	for i in 26:
		var p := _spot(12.0); if not free_.call(p, 9.0): continue
		used.append([p, 7.0]); _house(p, rng.randi() % 4 * PI * 0.5)
	var trees := []; var stones := []
	for i in 260:
		var p := _spot(4.0); if not free_.call(p, 1.5): continue
		used.append([p, 1.2]); var s := rng.randf_range(0.8, 1.4); var t := Transform3D(Basis(Vector3.UP, rng.randf() * TAU).scaled(Vector3.ONE * s), p)
		if i % 5 == 0: stones.append(t); solid(p + Vector3(0, 0.6 * s, 0), Vector3(1.6, 1.2, 1.4) * s)
		else: trees.append(t); solid(p + Vector3(0, 2, 0), Vector3(0.45, 4, 0.45))
	scatter([["tube", Vector3(0, 1.4, 0), Vector3(0.4, 2.8, 0.4), Color(0.36, 0.25, 0.16)], ["ball", Vector3(0, 3.6, 0), Vector3(3.0, 2.6, 3.0), Color(0.22, 0.42, 0.18)], ["ball", Vector3(0.7, 4.4, 0.3), Vector3(2.0, 1.8, 2.0), Color(0.27, 0.48, 0.20)]], trees); scatter([["ball", Vector3(0, 0.5, 0), Vector3(2.0, 1.5, 1.7), Color(0.48, 0.48, 0.46)]], stones)
	for i in 16:
		var m := Man.new(); m.b = walker(); m.f = Figure.new(Color.from_hsv(rng.randf(), 0.55, 0.65) if i > 0 else Color(0.20, 0.35, 0.65)); m.b.add_child(m.f); m.f.hold(LOOK.pistol); m.f.aim = 0.0; var p := _spot(10.0); while not free_.call(p, 1.0): p = _spot(10.0)
		m.b.position = p + Vector3(0, 0.5, 0); m.skill = rng.randf_range(0.45, 0.95); m.goal = p; men.append(m)
	me = men[0]; if VIEW == "first": me.f.visible = false; mine = MeshInstance3D.new(); mine.rotation.y = PI; cam.add_child(mine); _in_hand()
	var r := CylinderMesh.new(); r.top_radius = 1.0; r.bottom_radius = 1.0; r.height = 60.0; r.cap_top = false; r.cap_bottom = false; r.radial_segments = 64; ring = MeshInstance3D.new(); ring.mesh = r; var k := StandardMaterial3D.new(); k.albedo_color = Color(0.3, 0.6, 1.0, 0.25); k.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA; k.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; k.cull_mode = BaseMaterial3D.CULL_DISABLED; ring.material_override = k; add_child(ring); _next_circle()
func _in_hand() -> void: if mine: mine.mesh = mesh(LOOK[me.gun] + [["box", Vector3(-0.06, -0.13, -0.20), Vector3(0.11, 0.11, 0.50), Color(0.20, 0.35, 0.65), Vector3(-18, -14, 0)], ["ball", Vector3(0, -0.06, 0.02), Vector3(0.10, 0.12, 0.14), Color(0.80, 0.60, 0.46)]])
func _spot(edge: float) -> Vector3: var s := SIZE - edge; return Vector3(rng.randf_range(-s, s), 0, rng.randf_range(-s, s))
func _house(p: Vector3, turn: float) -> void:                                     # four walls with a door on two sides and windows to shoot through
	var n := Node3D.new(); n.position = p; n.rotation.y = turn; add_child(n); var k := Color.from_hsv(rng.randf_range(0.05, 0.13), 0.35, 0.62); var parts := []
	for w in [[Vector3(-2.6, 1.5, 3), Vector3(2.8, 3, 0.2)], [Vector3(2.6, 1.5, 3), Vector3(2.8, 3, 0.2)], [Vector3(0, 2.6, 3), Vector3(2.4, 0.8, 0.2)], [Vector3(-2.6, 1.5, -3), Vector3(2.8, 3, 0.2)], [Vector3(2.6, 1.5, -3), Vector3(2.8, 3, 0.2)], [Vector3(0, 2.6, -3), Vector3(2.4, 0.8, 0.2)], [Vector3(-4, 0.5, 0), Vector3(0.2, 1, 6)], [Vector3(-4, 2.5, 0), Vector3(0.2, 1, 6)], [Vector3(-4, 1.5, 2), Vector3(0.2, 1, 2)], [Vector3(-4, 1.5, -2), Vector3(0.2, 1, 2)], [Vector3(4, 1.5, 0), Vector3(0.2, 3, 6)], [Vector3(0, 3.1, 0), Vector3(8.6, 0.2, 6.6)]]:
		parts.append(["box", w[0], w[1], k if w[1].y > 0.3 else Color(0.5, 0.25, 0.2)]); solid(w[0], w[1], n)
	parts.append(["box", Vector3(0, 0.02, 0), Vector3(7.8, 0.05, 5.8), Color(0.45, 0.36, 0.28)]); var m := MeshInstance3D.new(); m.mesh = mesh(parts); n.add_child(m)
	for i in 3: _loot(p + Vector3(rng.randf_range(-3, 3), 0, rng.randf_range(-2, 2)).rotated(Vector3.UP, turn), ["rifle", "shotgun", "sniper", "kit", "armor", "kit", "rifle"][rng.randi() % 7])
func _loot(p: Vector3, k: String) -> void:
	var look: Array = LOOK.get(k, [["box", Vector3(0, 0, 0), Vector3(0.4, 0.25, 0.3), Color(0.9, 0.9, 0.9) if k == "kit" else Color(0.25, 0.35, 0.6)], ["box", Vector3(0, 0.13, 0), Vector3(0.25, 0.03, 0.08), Color(0.9, 0.2, 0.2)]])
	loot.append({p = p, k = k, n = show_mesh(look, p + Vector3(0, 0.35, 0))})
func _next_circle() -> void: rad2 = maxf(4.0, rad * 0.55); mid2 = mid + Vector2.from_angle(rng.randf() * TAU) * rng.randf() * minf(rad - rad2, SIZE * 0.5); mid2 = mid2.clamp(Vector2.ONE * -SIZE * 0.7, Vector2.ONE * SIZE * 0.7)
func flat(p: Vector3) -> Vector2: return Vector2(p.x, p.z)
func eye(m: Man) -> Vector3: return m.b.global_position + Vector3(0, 1.55, 0)

func step(dt: float) -> void:
	clock -= dt; mark -= dt
	if phase % 2 == 1: rad = move_toward(rad, rad2, dt * 6.0); mid = mid.lerp(mid2, 1.0 - exp(-dt * 0.8))
	if clock <= 0.0:
		phase += 1
		clock = 14.0 if phase % 2 == 1 else 18.0
		if phase % 2 == 0:
			mid = mid2
			rad = rad2
			_next_circle()
		else: say("The safe zone is shrinking!"); Sfx.play("win", 0.7)
	ring.position = Vector3(mid.x, 20, mid.y); ring.scale = Vector3(rad, 1, rad)
	for m in men: if not m.dead:
		m.cd -= dt; m.hurt_t += dt; if flat(m.b.global_position).distance_to(mid) > rad: _damage(m, dt * (3.0 + phase * 1.5), null)
		if m.b.global_position.y < -5.0: m.b.global_position = _spot(20.0) + Vector3(0, 1, 0)
		for l in loot: if l.p.distance_to(m.b.global_position) < 1.3: _take(m, l)
	loot = loot.filter(func(l): return l.k != "")
	for m in men: if m.dead: m.f.fall = minf(1.0, m.f.fall + dt * 2.5); m.f.move(0.0, dt); if m.f.fall < 1.0: m.f.position.y = 0.15
	if me.dead: end(false); return
	if alive() <= 1: score += 500; end(true); return
	_player(dt); for i in range(1, men.size()): if not men[i].dead: _brain(men[i], dt)
	trace = trace.filter(func(t): t[2] -= dt; return t[2] > 0.0)
func _player(dt: float) -> void:
	turn_view(); var d := stick_dir(); walk(me.b, d, 6.0 if pad.move.length() > 0.8 else 3.2, dt, 7.5 if pad.just("jump") else 0.0); me.yaw = yaw + PI
	if pad.held.has("fire"): _fire(me, _aim_dir(), 1.0)
	if pad.just("load") and me.mag < GUNS[me.gun][4]: me.cd = GUNS[me.gun][5]; me.mag = GUNS[me.gun][4]; Sfx.play("place")
	if pad.just("heal") and me.kits > 0 and me.hp < 100.0: me.kits -= 1; me.hp = minf(100.0, me.hp + 50.0); Sfx.play("win", 1.4)
	me.f.aim = move_toward(me.f.aim, 1.0 if me.cd > -1.5 else 0.0, dt * 6.0); me.f.rotation.y = lerp_angle(me.f.rotation.y, me.yaw if me.f.aim > 0.3 or pad.move == Vector2.ZERO else atan2(d.x, d.z), 1.0 - exp(-dt * 14.0)); var v := me.b.velocity; me.f.move(Vector2(v.x, v.z).length(), dt, not me.b.is_on_floor())
	if VIEW == "first": follow(eye(me), 0.0); mine.position = Vector3(0.17 + sin(me.f.ph) * 0.008, -0.17 + absf(cos(me.f.ph)) * 0.008, -0.42 + shake * 0.05)
	else: follow(me.b.global_position + Vector3(0, 1.7, 0), 3.4, 0.55)
func _aim_dir() -> Vector3:                                                       # from the gun to the point under the crosshair, with a little help for thumbs
	var a := cam.global_position; var f := -cam.global_basis.z; var h := ray(a + f * (0.0 if VIEW == "first" else 3.0), a + f * 220.0, 3, [me.b.get_rid()]); var to: Vector3 = h.position if h else a + f * 220.0
	for m in men: if m != me and not m.dead: var c := m.b.global_position + Vector3(0, 1.1, 0); if f.angle_to(c - a) < 0.035 and not ray(eye(me), c): to = c; break
	return (to - eye(me)).normalized()
func _fire(m: Man, d: Vector3, miss: float) -> void:
	var g: Array = GUNS[m.gun]; if m.cd > 0.0: return
	if m.mag <= 0: m.cd = g[5]; m.mag = g[4]; return
	m.mag -= 1; m.cd = g[1]; var near := me.b.global_position.distance_to(m.b.global_position); if near < 90.0: Sfx.play("shoot", {pistol = 1.2, rifle = 1.0, shotgun = 0.7, sniper = 0.55}[m.gun], -near * 0.3)
	if m == me: shake = 1.0; pit += 0.004
	for i in g[6]:
		var q: Vector3 = (d + Vector3(rng.randf_range(-1, 1), rng.randf_range(-1, 1), rng.randf_range(-1, 1)) * g[2] * miss).normalized(); var o := eye(m); var h := ray(o, o + q * g[3], 3, [m.b.get_rid()]); var to: Vector3 = h.position if h else o + q * g[3]
		trace.append([o + q * 1.2 - Vector3(0, 0.2, 0), to, 0.06]); if not h: continue
		var hit: Man = null; for x in men: if x.b == h.collider: hit = x
		if hit:
			var head: bool = h.position.y - hit.b.global_position.y > 1.45
			_damage(hit, g[0] * (2.0 if head else 1.0), m)
			burst(to, Color(0.7, 0.1, 0.1), 5, 2.0)
			if m == me:
				mark = 0.15
				Sfx.play("pop", 1.5 if head else 1.0)
		else: burst(to, Color(0.6, 0.55, 0.45), 3, 2.0)
func _damage(m: Man, n: float, by: Man) -> void:
	if m.dead: return
	var a := minf(m.armor, n * 0.5); m.armor -= a; m.hp -= n - a; m.hurt_t = 0.0; if by and m != me and (m.foe == null or m.foe.dead): m.foe = by; m.see = 4.0
	if m == me and by: shake = 2.0; Sfx.play("hurt", 1.0, -4.0)
	if m.hp <= 0.0:
		m.dead = true
		m.b.collision_layer = 0
		m.b.velocity = Vector3.ZERO
		var p := m.b.global_position
		p.y = maxf(0.0, p.y - 0.1)
		if m.gun != "pistol":
			_loot(p + Vector3(0.6, 0, 0), m.gun)
		if m.dead:
			if rng.randf() < 0.5:
				_loot(m.b.global_position + Vector3(-0.6, 0, 0), "kit")
			if by == me: score += 100; say("Enemy eliminated. %d remaining." % alive(), 1.5); Sfx.play("coin")
func _worth(k: String) -> int: return ["pistol", "shotgun", "sniper", "rifle"].find(k)
func _take(m: Man, l: Dictionary) -> void:
	if l.k in GUNS:
		if _worth(l.k) <= _worth(m.gun):
			return
		m.gun = l.k; m.mag = GUNS[l.k][4]; m.f.hold(LOOK[l.k]); if m == me: _in_hand()
	elif l.k == "kit":
		if m.kits >= 3:
			return
		m.kits += 1
	elif m.armor >= 50.0: return
	else: m.armor = 50.0
	if m == me: say({kit = "Medkit", armor = "Body Armor"}.get(l.k, l.k.capitalize()), 1.2); Sfx.play("coin")
	l.k = ""; l.n.queue_free()
## a computer player: circle first, then the enemy it sees, then healing, then loot, then walking about
func _brain(m: Man, dt: float) -> void:
	var p := m.b.global_position; m.think -= dt; m.see -= dt
	if m.think <= 0.0:                                                            # looking round is dear, so each one does it three times a second
		m.think = 0.33 + rng.randf() * 0.1; var bd := 75.0; if m.foe and (m.foe.dead or m.see <= 0.0): m.foe = null
		for o in men: if o != m and not o.dead: var d := p.distance_to(o.b.global_position); if d < bd and (d < 14.0 or Vector3(sin(m.yaw), 0, cos(m.yaw)).dot((o.b.global_position - p) / d) > 0.2) and not ray(eye(m), eye(o)): bd = d; m.foe = o; m.see = 3.0
		if m.hp < 45.0 and m.kits > 0 and m.hurt_t > 2.5: m.kits -= 1; m.hp = minf(100.0, m.hp + 50.0)
		var far := flat(p).distance_to(mid2) > rad2 * 0.9 and (phase % 2 == 1 or clock < 14.0)
		if far: m.goal = Vector3(mid2.x, 0, mid2.y) + Vector3(rng.randf_range(-1, 1), 0, rng.randf_range(-1, 1)) * rad2 * 0.5
		elif flat(p).distance_to(flat(m.goal)) < 1.5 or m.stuck > 2.0:
			m.stuck = 0.0
			m.goal = p + Vector3(rng.randf_range(-22, 22), 0, rng.randf_range(-22, 22))
			for l in loot:
				if l.p.distance_to(p) < 30.0 and (l.k == "kit" and m.kits < 2 or l.k == "armor" and m.armor < 10.0 or _worth(l.k) > _worth(m.gun)):
					m.goal = l.p
					break
	var d := m.goal - p; d.y = 0.0; var speed := 5.0; var look := atan2(d.x, d.z)
	if m.foe:
		var v := m.foe.b.global_position - p; look = atan2(v.x, v.z); var L := v.length(); var side := v.normalized().rotated(Vector3.UP, PI * 0.5) * signf(sin(time * 0.9 + m.skill * 40.0)); var want: float = {pistol = 14.0, rifle = 25.0, shotgun = 7.0, sniper = 45.0}[m.gun]; d = side + v.normalized() * clampf((L - want) * 0.2, -1.0, 1.0); speed = 3.6
		if absf(angle_difference(m.yaw, look)) < 0.15 and m.see > 2.2 - m.skill:
			_fire(m, (m.foe.b.global_position + Vector3(0, 1.1, 0) - eye(m)).normalized(), 1.0 + (1.0 - m.skill) * 4.0 + (1.5 if m.foe.b.velocity.length() > 4.0 else 0.0))
			if m.gun != "rifle":
				m.cd += 0.12
	m.stuck = m.stuck + dt if m.b.get_real_velocity().length() < 0.8 else maxf(0.0, m.stuck - dt); if m.stuck > 0.4: d = d.rotated(Vector3.UP, 1.3 * signf(sin(m.skill * 99.0 + floorf(time * 0.5))))      # something is in the way: try past it
	walk(m.b, d.normalized(), speed, dt); m.yaw = lerp_angle(m.yaw, look, 1.0 - exp(-dt * (4.0 + m.skill * 6.0))); m.f.rotation.y = m.yaw; m.f.aim = move_toward(m.f.aim, 1.0 if m.foe else 0.0, dt * 5.0); var rv := m.b.velocity; m.f.move(Vector2(rv.x, rv.z).length(), dt)
func bot(dt: float) -> void:                                                      # it plays with stick, turning and the fire button, not with a cheat
	var p := me.b.global_position
	var foe: Man = null
	var bd := 80.0
	if fmod(time, 0.25) < dt:
		for m in men:
			if m != me and not m.dead:
				var d := p.distance_to(m.b.global_position)
				if d < bd and not ray(eye(me), m.b.global_position + Vector3(0, 1.2, 0)):
					bd = d
					foe = m
	if foe: me.foe = foe; me.see = 1.0
	me.see -= dt; pad.held.erase("fire"); var goal := me.goal
	if me.see > 0.0 and me.foe and not me.foe.dead:
		var v := me.foe.b.global_position + Vector3(0, 1.1, 0) - cam.global_position
		var a := angle_difference(yaw, atan2(-v.x, -v.z))
		var b := atan2(v.y, Vector2(v.x, v.z).length()) - pit
		pad.look = Vector2(-clampf(a, -0.12, 0.12), -clampf(b, -0.08, 0.08)) / 0.0045
		if absf(a) < 0.04 and absf(b) < 0.05:
			pad.press("fire")
		pad.move = Vector2(sin(time * 2.0), 0.0); return
	if me.hp < 60.0 and me.kits > 0: pad.press("heal")
	if flat(p).distance_to(mid2) > rad2 * 0.8 and (phase % 2 == 1 or clock < 14.0): goal = Vector3(mid2.x, 0, mid2.y)
	elif flat(p).distance_to(flat(goal)) < 1.5 or goal == Vector3.ZERO or me.stuck > 1.5:
		me.stuck = 0.0
		goal = p + Vector3(rng.randf_range(-20, 20), 0, rng.randf_range(-20, 20))
		var ld := 40.0
		for l in loot:
			if l.p.distance_to(p) < ld and (l.k == "armor" and me.armor < 10 or l.k == "kit" and me.kits < 3 or _worth(l.k) > _worth(me.gun)):
				ld = l.p.distance_to(p)
				goal = l.p
	me.goal = goal; var d := goal - p; me.stuck = me.stuck + dt if me.b.get_real_velocity().length() < 0.8 else maxf(0.0, me.stuck - dt * 0.5); var a := angle_difference(yaw, atan2(-d.x, -d.z)); pad.look = Vector2(-clampf(a, -0.08, 0.08) / 0.0045, pit / 0.0045 * 0.1); pad.move = Vector2(0, -1) if me.stuck < 0.4 else Vector2(1, -0.3)
func overlay(c: Control) -> void:
	for t in trace: if not cam.is_position_behind(t[0]) and not cam.is_position_behind(t[1]): c.draw_line(cam.unproject_position(t[0]), cam.unproject_position(t[1]), Color(1, 0.9, 0.6, 0.6), 2.0)
	crosshair(c, Color.RED if mark > 0.0 else Color.WHITE); var o := Vector2(c.size.x * 0.5 - 150, c.size.y - 46); bar(c, Rect2(o, Vector2(300, 18)), me.hp / 100.0, Color(0.3, 0.8, 0.35)); bar(c, Rect2(o + Vector2(0, -14), Vector2(300, 11)), me.armor / 50.0, Color(0.35, 0.6, 0.95)); label(c, o + Vector2(150, -24), "%s  %d / %d     Medkits %d" % [me.gun.capitalize(), me.mag, GUNS[me.gun][4], me.kits], 22)
	var r := 78.0; var m := Vector2(c.size.x - r - 100, r + 20); c.draw_circle(m, r, Color(0, 0, 0, 0.45)); var s := r / 60.0; var here := flat(me.b.global_position)       # small map: 60 m round you, north is up
	var pt := func(q: Vector2): return m + (q - here).limit_length(56.0) * s
	for l in loot: if l.p.distance_to(me.b.global_position) < 50.0: c.draw_circle(pt.call(flat(l.p)), 2.0, Color.GOLD)
	for x in men: if not x.dead and x != me and x.cd > 0.0 and x.b.global_position.distance_to(me.b.global_position) < 70.0: c.draw_circle(pt.call(flat(x.b.global_position)), 4, Color.RED)       # who shoots shows on the map
	c.draw_line(m, pt.call(mid2), Color(0.5, 0.8, 1.0, 0.7), 2.0); c.draw_circle(m, 4, Color.WHITE); c.draw_line(m, m + Vector2(-sin(yaw), -cos(yaw)) * 14.0, Color.WHITE, 2.0)
	if flat(me.b.global_position).distance_to(mid) > rad: label(c, Vector2(c.size.x * 0.5, 200), "Return to the safe zone!", 30, Color.TOMATO)
```

#### file: kit/games/jump3d.gd
```gdscript
extends Game3D
## a hero seen from behind who runs, jumps twice and collects: platforms, moving platforms, springs, wandering enemies, checkpoints
const ROAD := [                  # where the next platform lies from the last one: [sideways, up, forward, width, length, kind]
	[0, 0, 0, 9, 9, ""], [0, 0.6, 9, 4, 4, "coin"], [3, 1.2, 6, 4, 4, "coin"], [0, 1.2, 7, 7, 7, "foe"], [-4, 1.0, 8, 3, 3, "move"], [-4, 0.5, 8, 4, 4, "save"], [0, 0, 7, 3, 6, "spring"], [0, 6.0, 6, 5, 5, "coin"], [4, 0.8, 6, 3, 3, "move"], [4, 0.5, 8, 8, 8, "foe"], [0, 1.2, 9, 3, 3, "fall"], [0, 1.2, 5, 3, 3, "fall"], [0, 1.2, 5, 4, 4, "save"], [-5, 1.0, 6, 3, 3, "move"], [-3, 1.5, 7, 3, 3, "coin"], [0, 1.0, 7, 9, 9, "end"]]
var plates := []                 # {b: body, p: place, k: kind, s: size, t: seconds stood on}
var coins := []; var foes := []
var me: CharacterBody3D
var hero: Figure
var jumps := 0
var air := 0.0
var lives := 3
var save_p := Vector3(0, 1, 0)
var safe := 0.0
var goal := Vector3.ZERO
var face := 0.0
var stand := {}                  # the plate under the feet
var top_i := 0

func title() -> String: return "Sky Trail"
func help() -> String: return "Reach the Golden Arch. Tap Jump in mid-air to double jump."
func info() -> String: return "Coins %d     Lives %d" % [score, lives]
func progress() -> float: return top_i * 10.0 + score
func setup() -> void:
	pad.setup(true, true, [["jump", "Jump", KEY_SPACE]]); var p := Vector3.ZERO; env.fog_density = 0.004; var kinds := {plain = Color(0.35, 0.50, 0.28), coin = Color(0.36, 0.52, 0.30), foe = Color(0.45, 0.42, 0.30), move = Color(0.30, 0.45, 0.65), save = Color(0.60, 0.60, 0.62), spring = Color(0.70, 0.35, 0.50), fall = Color(0.65, 0.45, 0.25), end = Color(0.70, 0.60, 0.25)}
	for r in ROAD:
		p += Vector3(r[0], r[1], -r[2]) - (Vector3(0, 0, r[4] * 0.5) if plates.size() > 0 else Vector3.ZERO); var s := Vector3(r[3], 1.0, r[4]); var b := AnimatableBody3D.new(); b.sync_to_physics = false; var cs := CollisionShape3D.new(); var x := BoxShape3D.new(); x.size = s; cs.shape = x; b.add_child(cs); b.position = p; var m := MeshInstance3D.new(); m.mesh = mesh([["box", Vector3(0, 0.35, 0), Vector3(s.x, 0.3, s.z), kinds[r[5] if r[5] != "" else "plain"]], ["box", Vector3(0, -0.3, 0), Vector3(s.x * 0.94, 1.0, s.z * 0.94), Color(0.42, 0.33, 0.25)], ["cone", Vector3(0, -1.6, 0), Vector3(s.x * 0.9, 1.8, s.z * 0.9), Color(0.38, 0.30, 0.23), Vector3(180, 0, 0)]]); b.add_child(m); add_child(b); plates.append({b = b, p = p, k = r[5], s = s, t = 0.0, i = plates.size()})
		match r[5]:
			"coin", "": for i in 3: _coin(p + Vector3((i - 1) * 1.1, 1.3, 0))
			"foe": var f := Figure.new(Color(0.6, 0.25, 0.25), Color(0.3, 0.15, 0.15), Color(0.5, 0.7, 0.4)); f.scale = Vector3.ONE * 0.8; add_child(f); foes.append({n = f, c = p + Vector3(0, 0.5, 0), r = s.x * 0.32, a = 0.0}); _coin(p + Vector3(0, 1.3, 0))
			"save": var f := show_mesh([["tube", Vector3(0, 1, 0), Vector3(0.1, 2, 0.1), Color.WHITE], ["box", Vector3(0.45, 1.75, 0), Vector3(0.8, 0.45, 0.05), Color(0.9, 0.3, 0.2)]], p + Vector3(-1.4, 0.5, 0)); f.name = "Flag"
			"end": goal = p + Vector3(0, 0.5, 0); show_mesh([["box", Vector3(-1.6, 1.6, 0), Vector3(0.4, 3.2, 0.4), Color.GOLD], ["box", Vector3(1.6, 1.6, 0), Vector3(0.4, 3.2, 0.4), Color.GOLD], ["box", Vector3(0, 3.3, 0), Vector3(4.0, 0.4, 0.5), Color.GOLD]], goal)
	me = walker(0.35, 1.7); hero = Figure.new(Color(0.85, 0.45, 0.15)); me.add_child(hero); me.position = save_p
func _coin(p: Vector3) -> void: coins.append(show_mesh([["tube", Vector3.ZERO, Vector3(0.6, 0.1, 0.6), Color(1.0, 0.80, 0.2), Vector3(90, 0, 0)]], p))
func step(dt: float) -> void:
	safe -= dt; stand = {}
	for q in plates:
		if q.k == "move": var o: Vector3 = q.b.position; q.b.position = q.p + Vector3(sin(time * 0.9 + q.i) * 3.0, 0, 0); q.v = q.b.position - o
		var d: Vector3 = me.position - q.b.position; if absf(d.x) < q.s.x * 0.5 + 0.3 and absf(d.z) < q.s.z * 0.5 + 0.3 and d.y > 0.3 and d.y < 0.8 and me.is_on_floor(): stand = q
		if q.k == "fall": q.t = q.t + dt if q == stand or q.t > 0.0 else 0.0; q.b.position.y = q.p.y - maxf(0.0, q.t - 0.7) * 9.0; if q.t > 3.5: q.t = 0.0
	if stand: top_i = maxi(top_i, stand.i); if stand.k == "move": me.position += stand.v
	turn_view(); var d := stick_dir(); var jump := 0.0; air = 0.0 if me.is_on_floor() else air + dt; if air == 0.0: jumps = 0
	if pad.just("jump") and (air < 0.12 or jumps < 2): jump = 9.2; jumps = 1 if air < 0.12 else 2; me.velocity.y = jump; Sfx.play("jump", 1.0 if jumps == 1 else 1.25); burst(me.position, Color(0.9, 0.9, 0.9), 6, 2.0)
	if stand and stand.k == "spring" and me.velocity.y <= 0.0: me.velocity.y = 17.0; jumps = 1; Sfx.play("jump", 0.7)
	walk(me, d, 6.5, dt, 0.0, 22.0 if me.velocity.y > 0.0 and pad.held.has("jump") else 28.0)
	if d.length() > 0.1: face = lerp_angle(face, atan2(d.x, d.z), 1.0 - exp(-dt * 14.0))
	hero.rotation.y = face; hero.move(Vector2(me.velocity.x, me.velocity.z).length(), dt, not me.is_on_floor()); hero.visible = safe <= 0.0 or fmod(safe, 0.2) > 0.1
	for c in coins.duplicate(): c.rotation.y += dt * 3.0; if c.position.distance_to(me.position + Vector3(0, 0.9, 0)) < 1.1: coins.erase(c); c.queue_free(); score += 1; Sfx.play("coin"); burst(c.position, Color.GOLD, 8, 2.5)
	for f in foes.duplicate():
		f.a += dt * 0.9; var p: Vector3 = f.c + Vector3(cos(f.a), 0, sin(f.a)) * f.r; f.n.position = p; f.n.rotation.y = -f.a; f.n.move(2.0, dt); var q := me.position - p
		if Vector2(q.x, q.z).length() < 0.8 and q.y < 1.6 and q.y > -0.5:
			if q.y > 0.8 and me.velocity.y < 0.0: foes.erase(f); f.n.queue_free(); me.velocity.y = 9.0; score += 5; Sfx.play("pop"); burst(p + Vector3(0, 0.8, 0), Color(0.5, 0.7, 0.4), 16)
			elif safe <= 0.0: _die()
	if stand and stand.k == "save" and save_p.distance_to(stand.p) > 2.0: save_p = stand.p + Vector3(0, 1, 0); say("Checkpoint Reached", 1.2); Sfx.play("win", 1.5, -6.0)
	if me.position.y < (stand.p.y if stand else plates[top_i].p.y) - 14.0: _die()
	if me.position.distance_to(goal) < 1.6: score += lives * 10; end(true)
	yaw = lerp_angle(yaw, yaw - pad.move.x * 0.5, dt); follow(me.position + Vector3(0, 1.5, 0), 6.5)
func _die() -> void:
	lives -= 1
	shake = 2.0
	Sfx.play("hurt")
	safe = 2.0
	me.position = save_p
	me.velocity = Vector3.ZERO
	top_i = plates.find(plates.filter(func(q): return q.p.distance_to(save_p) < 2.0)[0] if save_p.length() > 2.0 else plates[0])
	if lives <= 0:
		end(false)
func bot(dt: float) -> void:
	var here: int = stand.i if stand else -1; var to: Dictionary = plates[mini(top_i + 1, plates.size() - 1)] if here >= 0 or air > 0.0 else plates[0]; if here == plates.size() - 1: to = {b = {position = goal}, s = Vector3.ONE, k = "", p = goal}
	var t: Vector3 = to.b.position if to.b is Node3D else goal; var d := t - me.position; d.y = 0.0; var l := (Basis(Vector3.UP, -yaw) * d.normalized()); pad.look = Vector2(-clampf(angle_difference(yaw, 0.0), -0.05, 0.05), 0) / 0.0045; pad.move = Vector2(l.x, l.z).limit_length(1.0)
	if stand:
		var q := stand; var e: Vector3 = me.position + d.normalized() * 0.7 - q.b.position; var edge: bool = absf(e.x) > q.s.x * 0.5 or absf(e.z) > q.s.z * 0.5; if edge and here < plates.size() - 1:
			if to.k == "move" and absf(to.b.position.x - to.p.x) > 1.6: pad.move = Vector2.ZERO
			else: pad.press("jump")
	elif me.velocity.y < 0.5 and jumps == 1 and me.position.y < t.y + 1.6 and d.length() > to.s.z * 0.35: pad.press("jump")
	elif d.length() < 0.6: pad.move = Vector2.ZERO
```
