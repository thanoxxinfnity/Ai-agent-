class_name RealHero
extends CharacterBody3D
## A real person to play with, for Godot 4: the right clip at the right moment and speed (no sliding feet), a camera that never enters a wall, jump, sprint, crouch,
## swing on a rope, aim and shoot. Needs real_city.gd and real_air.gd beside it and a person: aura-game add <project> people hoodie_man
##   hero = RealHero.make(self, "hoodie_man", Vector3(0, 1, 0))            # in _ready; hero.cam is the camera
##   hero.move = Input.get_vector("left", "right", "up", "down")           # in _physics_process, before everything else
##   if Input.is_action_just_pressed("jump"): hero.jump()                  # look(v): hero.cam.turn(v)
##   hero.sprint = ...   hero.arm() then hero.aim = true, hero.fire()       # hits call hurt(points, from) on what they hit
##   hero.hold(Input.is_action_pressed("swing"))                           # a rope, only where there is a building
signal landed(speed: float)
signal hurt_by(points: float)
signal died

var move := Vector2.ZERO            # from the stick, -1..1; up on the screen = away from the camera
var sprint := false
var crouch := false
var aim := false
var run_speed := 5.0
var sprint_speed := 8.0
var jump_speed := 8.2
var gravity := 22.0
var health := 100.0
var heal := 0.0                     # points a second
var damage := 20.0
var rate := 0.16                    # seconds between two shots
var reach := 140.0
var model: Node3D
var anim: AnimationPlayer
var cam: RealCity.Cam
var rope: RealCity.Swing
var gun: Node3D
var skel: Skeleton3D
var _clip := ""; var _hold := 0.0; var _air := 0.0; var _wait := 0.0; var _fall := 0.0; var _face := 0.0; var _dead := false; var _lean := 0.0; var _flash: OmniLight3D; var _tracer: MeshInstance3D; var _seen := 0.0; var _foot := 0.0

static func make(parent: Node, who := "hoodie_man", at := Vector3.ZERO, folder := "res://models/people") -> RealHero:
	var h := RealHero.new(); var f := "%s/%s.glb" % [folder, who]; h.model = (load(f) as PackedScene).instantiate(); parent.add_child(h); h.global_position = at; return h

func _ready() -> void:
	add_to_group("player"); collision_mask = 1; floor_snap_length = 0.35; floor_max_angle = deg_to_rad(50); up_direction = Vector3.UP
	var c := CollisionShape3D.new(); var s := CapsuleShape3D.new(); s.radius = 0.32; s.height = 1.78; c.shape = s; c.position.y = 0.9; add_child(c); add_child(model)
	anim = model.find_child("AnimationPlayer", true, false); anim.playback_default_blend_time = 0.18; skel = model.find_child("Skeleton3D", true, false)
	for m: GeometryInstance3D in model.find_children("*", "GeometryInstance3D", true, false): m.extra_cull_margin = 2.0
	cam = RealCity.Cam.new(); cam.hero = self; cam.distance = 3.9; cam.head = 1.55; cam.side = 0.55; cam.fast = 20; get_parent().add_child.call_deferred(cam); cam.make_current.call_deferred(); rope = RealCity.Swing.new(); rope.hero = self; rope.hand = Vector3(-0.15, 2.1, 0); add_child(rope)
	_play("idle")

## a clip that plays once over everything else (punch, throw, land, or your own): seconds 0 = its own length
func once(clip: String, seconds := 0.0) -> void:
	if not anim.has_animation(clip): return
	_clip = clip; anim.play(clip, 0.1); anim.speed_scale = 1.0; _hold = seconds if seconds > 0 else anim.get_animation(clip).length * 0.92

func _play(clip: String, speed := 1.0) -> void:
	if _hold > 0: return
	if _clip != clip and anim.has_animation(clip): _clip = clip; anim.play(clip, 0.18)
	anim.speed_scale = clampf(speed, 0.4, 2.2)

func forward() -> Vector3: return Vector3(-sin(cam.yaw), 0, -cos(cam.yaw))
func way() -> Vector3: var v := Vector3(move.x, 0, move.y).rotated(Vector3.UP, cam.yaw); return v.limit_length(1.0)
func alive() -> bool: return not _dead
func jump() -> void:
	if _dead: return
	if rope.on: rope.let_go(); velocity = velocity * 1.12 + Vector3.UP * 5.0; _hold = 0; once("jump", 0.3); return
	if is_on_floor() or _air < 0.14: velocity.y = jump_speed; _air = 1.0; once("jump", 0.32)
func hold(down: bool) -> void:
	if down and not rope.on and not _dead and not is_on_floor(): if rope.grab(way() if move.length() > 0.2 else forward()): RealAir.play(self, "rope", -4)
	elif down and not rope.on and is_on_floor() and not _dead and not rope.find(forward()).is_empty() and _air == 0.0: jump()
	elif not down and rope.on: rope.let_go(); velocity = velocity * 1.08 + Vector3.UP * 4.0
func hurt(points: float, _from := Vector3.ZERO) -> void:
	if _dead: return
	health -= points; _seen = 0.0; RealAir.play(self, "hurt"); hurt_by.emit(points)
	if health <= 0: _dead = true; health = 0; rope.let_go(); _hold = 0; once("die", 99); died.emit()

func _physics_process(dt: float) -> void:
	_hold -= dt; _wait -= dt; _seen += dt; if heal > 0 and _seen > 4 and not _dead: health = minf(100, health + heal * dt)
	var w := way() if not _dead else Vector3.ZERO; var top := (1.7 if crouch else 3.4 if aim else sprint_speed if sprint else run_speed); var flat := Vector3(velocity.x, 0, velocity.z); var was := velocity.y
	velocity.y -= gravity * dt
	if rope.on: rope.step(w, dt)
	else: flat = flat.move_toward(w * top, (38.0 if is_on_floor() else 11.0) * dt) if is_on_floor() or w.length() > 0.1 or flat.length() < top else flat * (1 - 0.15 * dt); velocity.x = flat.x; velocity.z = flat.z
	var air := not is_on_floor(); move_and_slide()
	if is_on_floor():
		if air and _fall > 0.25: landed.emit(-was); RealAir.play(self, "step", 2, 0.8); if was < -11: once("land", 0.28)
		_air = 0.0; _fall = 0.0; if rope.on and velocity.length() < 2: rope.let_go()
	else: _air += dt; _fall += dt
	# where the body looks, and what it does
	flat = Vector3(velocity.x, 0, velocity.z); var go := flat.length(); var turn := _face
	if aim or _wait > -0.35 and gun: _face = lerp_angle(_face, cam.yaw + PI, 1 - exp(-18 * dt))
	elif go > 0.6: _face = lerp_angle(_face, atan2(flat.x, flat.z), 1 - exp(-11 * dt))
	_lean = lerpf(_lean, clampf(angle_difference(turn, _face) / dt * 0.035 * clampf(go / 6, 0, 1), -0.22, 0.22) if is_on_floor() else 0.0, 1 - exp(-8 * dt)); model.rotation = Vector3(0, _face, -_lean)
	if _dead: return
	var ready := gun and (aim or _wait > -0.35); var g := func(a: String, b: String) -> String: return a if anim.has_animation(a) else b
	if rope.on: _hold = 0; _play("swing", 0.6 + go * 0.03); model.rotation.x = clampf(velocity.y * 0.012, -0.35, 0.35)
	elif not is_on_floor() and _air > 0.12: _play("fall")
	elif crouch and go < 0.5: _play("crouch")
	elif ready: _play("aim" if go < 0.4 else "aim_walk" if go < 1.8 else "aim_run", 1.0 if go < 0.4 else go / (1.05 if go < 1.8 else 2.85))
	elif go < 0.35: _play("idle")
	elif go < 1.9: _play("walk", go / 1.1)
	elif go < 4.1: _play("run", go / 2.85)
	else: _play("sprint", go / 5.6)
	if is_on_floor() and go > 1: _foot -= go * dt; if _foot < 0: _foot = lerpf(0.75, 1.9, clampf(go / 7, 0, 1)); RealAir.play(self, "step", -16 if crouch else -9)

# ---------------------------------------------------------------- a long gun in both hands, or on the back
func arm(colour := Color(0.11, 0.115, 0.12), wood := Color(0.3, 0.19, 0.11)) -> void:
	gun = Node3D.new(); gun.top_level = true; add_child(gun); var dark := StandardMaterial3D.new(); dark.albedo_color = colour; dark.metallic = 0.6; dark.roughness = 0.42; var brown := StandardMaterial3D.new(); brown.albedo_color = wood; brown.roughness = 0.65
	for p: Array in [[Vector3(0, 0.03, -0.12), Vector3(0.05, 0.085, 0.46), dark], [Vector3(0, 0.045, -0.56), Vector3(0.024, 0.024, 0.5), dark], [Vector3(0, 0.01, -0.42), Vector3(0.05, 0.06, 0.26), brown], [Vector3(0, -0.01, 0.24), Vector3(0.042, 0.11, 0.3), brown], [Vector3(0, -0.1, -0.16), Vector3(0.035, 0.17, 0.075), dark], [Vector3(0, -0.07, 0.03), Vector3(0.035, 0.11, 0.05), brown], [Vector3(0, 0.115, -0.1), Vector3(0.035, 0.035, 0.24), dark], [Vector3(0, 0.085, -0.1), Vector3(0.015, 0.04, 0.1), dark]]:
		var b := BoxMesh.new(); b.size = p[1]; var m := MeshInstance3D.new(); m.mesh = b; m.position = p[0]; m.material_override = p[2]; gun.add_child(m)
	_flash = OmniLight3D.new(); _flash.light_color = Color(1, 0.75, 0.4); _flash.omni_range = 7; _flash.light_energy = 0; _flash.position = Vector3(0, 0.05, -0.9); gun.add_child(_flash)
	_tracer = MeshInstance3D.new(); var c := BoxMesh.new(); c.size = Vector3(0.018, 0.018, 1); _tracer.mesh = c; var t := StandardMaterial3D.new(); t.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; t.albedo_color = Color(1, 0.86, 0.55); t.emission_enabled = true; t.emission = t.albedo_color; t.emission_energy_multiplier = 3; _tracer.material_override = t; _tracer.top_level = true; _tracer.hide(); add_child(_tracer)

func _bone(n: String) -> Transform3D: var i := skel.find_bone(n); return skel.global_transform * skel.get_bone_global_pose(i) if i >= 0 else global_transform

func _process(dt: float) -> void:
	if rope.on: rope.hand = to_local(_bone("R_Hand").origin)
	if gun == null: return
	_flash.light_energy = move_toward(_flash.light_energy, 0, dt * 60); if _flash.light_energy < 1: _tracer.hide()
	var r := _bone("R_Hand"); var l := _bone("L_Hand")
	if not _dead and (aim or _wait > -0.35) and not rope.on: var a := -cam.global_basis.z.lerp((l.origin - r.origin).normalized(), 0.25 if aim else 0.6).normalized(); gun.global_transform = Transform3D(Basis.looking_at(a, Vector3.UP), r.origin + Vector3.UP * 0.07)
	else: var s := _bone("Spine2"); var back := -model.global_basis.z; gun.global_transform = Transform3D(Basis.looking_at((Vector3.UP + model.global_basis.x * 0.45).normalized(), back), s.origin + back * 0.19 + Vector3.DOWN * 0.1)

## may it shoot now? For counting rounds: if hero.loaded(): rounds -= 1; hero.fire()
func loaded() -> bool: return gun != null and not _dead and _wait <= 0 and not rope.on
## one shot to the middle of the picture; near misses on the group "enemy" are helped a little, as thumbs need it. Returns what it hit ({} = nothing)
func fire() -> Dictionary:
	if gun == null or _dead or _wait > 0 or rope.on: return {}
	_wait = rate; var from := cam.global_position; var dir := -cam.global_basis.z; var space := get_world_3d().direct_space_state; var best := 0.09
	for e in get_tree().get_nodes_in_group("enemy"):
		if not e is Node3D or e.has_method("alive") and not e.alive(): continue
		var at: Vector3 = e.global_position + Vector3.UP * (e.tall * 0.55 if "tall" in e else 1.1); var v := at - from; var k := v.normalized().angle_to(dir)
		if v.length() < reach and k < best and space.intersect_ray(PhysicsRayQueryParameters3D.create(from, at, 1, [get_rid(), e.get_rid()] if e is CollisionObject3D else [get_rid()])).is_empty(): best = k; dir = v.normalized()
	var q := PhysicsRayQueryParameters3D.create(from + dir * cam.distance * 0.8, from + dir * reach, 0xFFFFFFFF, [get_rid()]); var hit := space.intersect_ray(q); var end: Vector3 = hit.position if hit else q.to
	var mouth := gun.global_transform * Vector3(0, 0.05, -0.85); _flash.light_energy = 6; RealAir.play(self, "shot", -4); var d := end - mouth; _tracer.show(); if d.length() > 1: _tracer.global_transform = Transform3D(Basis.looking_at(d.normalized(), Vector3.UP if absf(d.normalized().y) < 0.98 else Vector3.RIGHT).scaled_local(Vector3(1, 1, minf(d.length(), 60))), mouth + d.normalized() * minf(d.length(), 60) / 2)
	cam.pitch = minf(cam.pitch + 0.006, 0.7); if hit and hit.collider.has_method("hurt"): hit.collider.hurt(damage, global_position)
	return hit
