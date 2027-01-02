# 2D platformers in Godot 4

The parts a 2D jump and run needs, as code that was run on Godot 4.8. Project, touch controls, testing and the APK: skill `godot-games`; tile maps and animations written without the editor window: `godot-editor`. This page is only about how the game plays.

## 1. Project

- Folders: `assets/`, `scenes/` (levels, menu, end), `prefabs/` (player, coin, spike, enemy, portal), `scripts/`. One scene per thing that appears twice.
- Pixel art: `rendering/textures/canvas_textures/default_texture_filter=0` in project.godot, whole-number camera zoom (3 or 4). Phones: renderer `mobile` or `gl_compatibility`.
- Use `TileMapLayer` (not `TileMap`) and `Parallax2D` (not `ParallaxBackground`). Parallax: `repeat_size.x` = width of the picture on screen, `scroll_scale` 0.3 far to 0.6 near, drawn first. An atlas with gaps between tiles needs `separation` set. Collision only on tiles one can stand on or bump into.
- Name the physics layers: 1 world, 2 player, 3 enemies, 4 things to touch. An `Area2D` has only the player in its mask; then the ground never sets off a spike in the first frame.

## 2. The player

`CharacterBody2D` with `AnimatedSprite2D` (idle, run, jump, fall, hit; hit does not loop) and a `CollisionShape2D`: a capsule a little smaller than the picture, flush with the feet.

What makes it feel right: a jump still counts 0.1 s after leaving an edge, a press 0.1 s before landing is remembered, letting go early makes a low jump, falling is faster than rising, and speed builds up quickly instead of at once.

```gdscript
extends CharacterBody2D
signal died

@export var speed := 200.0
@export var jump_velocity := -350.0
@export var air_jumps := 1          # 0 = no double jump
@export var coyote := 0.1
@export var buffer := 0.1
@export var max_fall := 600.0
@onready var sprite: AnimatedSprite2D = $AnimatedSprite2D

var start := Vector2.ZERO
var left := 0
var edge := 0.0
var wish := 0.0
var dead := false

func _ready() -> void:
	start = global_position

func _physics_process(delta: float) -> void:
	if dead:
		return
	wish = buffer if Input.is_action_just_pressed("jump") else wish - delta
	if is_on_floor():
		edge = coyote
		left = air_jumps
	else:
		edge -= delta
		velocity += get_gravity() * (1.0 if velocity.y < 0.0 else 1.5) * delta
		velocity.y = minf(velocity.y, max_fall)
	if wish > 0.0 and (edge > 0.0 or left > 0):
		if edge <= 0.0:
			left -= 1               # a jump from the ground or the edge is not an air jump
		velocity.y = jump_velocity
		wish = 0.0
		edge = 0.0
		_sound("JumpSound")
	if Input.is_action_just_released("jump") and velocity.y < jump_velocity * 0.4:
		velocity.y = jump_velocity * 0.4
	var dir := Input.get_axis("move_left", "move_right")
	velocity.x = move_toward(velocity.x, dir * speed, speed * (8.0 if is_on_floor() else 5.0) * delta)
	if dir != 0.0:
		sprite.flip_h = dir < 0.0
	move_and_slide()
	if not is_on_floor():
		sprite.play("jump" if velocity.y < 0.0 else "fall")
	else:
		sprite.play("run" if absf(velocity.x) > 10.0 else "idle")

func _sound(n: String) -> void:
	var s := get_node_or_null(n) as AudioStreamPlayer
	if s:
		s.play()

func die() -> void:
	if dead:
		return
	dead = true
	velocity = Vector2.ZERO
	_sound("HurtSound")
	sprite.play("hit")
	await get_tree().create_timer(0.6).timeout     # not animation_finished: that never comes when the animation loops
	died.emit()
	global_position = start
	dead = false
```
Checkpoint: set `start` to its place. The level listens to `died` for lives and the count.

## 3. Enemy that turns at walls and edges

`CharacterBody2D`, collision mask only the world, with two `RayCast2D` children (mask: world): `Wall` points ahead, `Ledge` starts ahead at the feet and points down.

```gdscript
extends CharacterBody2D
@export var speed := 60.0
@onready var wall: RayCast2D = $Wall
@onready var ledge: RayCast2D = $Ledge
var dir := 1
var reach := 0.0
var ahead := 0.0

func _ready() -> void:
	reach = absf(wall.target_position.x)
	ahead = absf(ledge.position.x)
	_face()

func _face() -> void:
	wall.target_position.x = reach * dir
	ledge.position.x = ahead * dir
	wall.force_raycast_update()
	ledge.force_raycast_update()
	var s := get_node_or_null("AnimatedSprite2D") as AnimatedSprite2D
	if s:
		s.flip_h = dir < 0

func _physics_process(delta: float) -> void:
	if is_on_floor():
		if wall.is_colliding() or not ledge.is_colliding():
			dir = -dir
			_face()
		velocity.x = dir * speed
	else:
		velocity += get_gravity() * delta
	move_and_slide()
```
Hurting the player: an `Area2D` child; `body_entered` calls `body.die()` when `body.has_method("die")`. Stomping: when the player falls (`velocity.y > 0`) and its feet are above the enemy's middle, the enemy goes and the player bounces.

## 4. Moving platform

`AnimatableBody2D` is the root of its scene and is moved itself, in `_physics_process` or by an AnimationPlayer with physics callback, with `sync_to_physics` on. Do not move a parent node and expect the body to carry the player.

```gdscript
extends AnimatableBody2D
@export var way := Vector2(160, 0)
@export var seconds := 3.0
var from := Vector2.ZERO
var t := 0.0
func _ready() -> void:
	from = position
func _physics_process(delta: float) -> void:
	t += delta
	position = from + way * (0.5 - 0.5 * cos(t / seconds * TAU))
```

## 5. The rest of the game

- Falling out of the world: an `Area2D` with `WorldBoundaryShape2D` under the level, or `global_position.y > limit`. Camera limits on all four sides, `position_smoothing_enabled`.
- Score, lives and touch buttons in a `CanvasLayer`, or they scroll away. `label.text = "Coins: %d" % n`.
- Buses `Music` and `SFX` with a slider each. `AudioStreamPlayer` for jumps and menus, `AudioStreamPlayer2D` for things with a place.
- Levels teach one new thing at a time: first where nothing can happen, then with danger, then mixed with what is known. The widest gap is at most 80 % of what a full jump reaches; measure it in a test.
- Juice, small: dust on landing, a squash of 10 %, 0.05 s of stillness on a hit, a camera shake of 2 to 4 pixels.

## 6. Test before you hand over

Press the actions in a headless script and check: two jumps from the ground and no third, one jump after walking off an edge, the enemy still on its floor after a minute, the player stays on the platform, dying puts it back once, every coin can be reached, each level can be won. Then `aura-game test` and pictures, as in `godot-games`.
