---
name: game-maker-kit
description: Shared base of the small game starters for Godot 4.7 (menus, touch input, sound from numbers, saving, 2D and 3D helpers, LAN play) with test robots and Android, web and Windows export. Part of the game-maker skill. Load it for every Godot game except the big open world.
---

# The kit: one base for all small games

Part of the skill `game-maker` (load that first). The games in the `games-*.md` files sit on top of this. Tested with Godot 4.7 stable.

## How it is put together

```
kit/
  project.godot  main.tscn  export_presets.cfg
  core/    g.gd (settings, saves)  sfx.gd (sound)  pad.gd (input)  game.gd  game2d.gd  game3d.gd  main.gd (pages)  net.gd (LAN)
  games/   one file for each game. The start page lists what is in this folder
  tools/   run.sh (robots, pictures)  apk.sh  pack_test.sh  make_icon.gd  net_test.gd
  assets/  icons. Your own sounds go to assets/snd/NAME.ogg
```

**One game is one file** that fills in a few functions:

| Function | Meaning |
|---|---|
| `setup()` | build the level, choose the controls with `pad.setup(stick, look, buttons)` |
| `step(dt)` | the rules, 60 times a second, `dt` is always the same |
| `paint(c)` (2D) | draw everything. End with `paint_fx(c)` |
| `overlay(c)` (3D) | marks and bars on top of the picture |
| `bot(dt)` | plays through `pad`, like a person. This is the test |
| `help()`, `info()`, `progress()` | line at the start, line at the top left, a number that grows when it goes well |
| `end(true)` or `end(false)` | won or lost. The pages come by themselves |

**Input** arrives in `pad`: `move` (stick or arrow keys), `look`, `held["fire"]`, `just("jump")`, `taps`, `swipe`, `pos` and `pressed`. Finger, mouse, keyboard and robot all write there, so a game never asks which one it was. A button is `["jump", "Jump", KEY_SPACE]`: name, sign, key. The first one is the big one in the corner.

**Helpers:** `say("text")`, `Sfx.play("coin")`, `burst(place, colour)`, `shake = 10`, `note(place, "+5")` in 2D; `block()`, `solid()`, `walker()`, `walk()`, `ray()`, `follow()`, `scatter()`, `Figure` in 3D. Use `rng`, not `randf()`, for everything that decides the game, then the same seed plays the same round again.

**Adding a game:** copy `games/blank.gd`, give it a new name, start it. Nothing else has to be registered.

**Saving:** `G.write("name", dictionary)` and `G.read("name")`. It writes to a second file first and then swaps, so a crash cannot destroy the old state. When the shape of the data changes, raise `VERSION` and repair old data after reading; never throw away somebody's progress.

**Own pictures in 2D:** load them once (`var tex := preload("res://assets/hero.png")`) and replace the circles in `paint()` by `c.draw_texture_rect(tex, rect, false)`. Draw them at twice the size they have on the screen.

**Own models in 3D:** replace `mesh([...])` by the mesh of a `.glb` (see `models-people.md`), and leave the collision shapes simple.

**Weak phones:** `G.cfg.low = true` switches the shadows off. Draw many equal things with `scatter()`: one draw for all.

## Test and export

```bash
tools/run.sh GAME bot 1      # robot, no picture, much faster than real time. MIN=2 stops after 2 game minutes
tools/run.sh GAME fuzz 1     # wild touches: no error may appear, and it should not win
tools/run.sh GAME pics 1     # /tmp/GAME0.png ... GAME5.png. GAP=3 seconds between them. Look at every one
tools/pack_test.sh           # the exported game with real clicks, TAP="x y" is the start button in the first picture
KEY_PASS=... ANDROID_HOME=... tools/apk.sh      # build/game.apk, signed and checked
```

What the robots reached when this was written (seeds 1 to 3): every game below was finished by its own robot at least once. Losing sometimes is normal and wanted: a robot that always wins means that the game is too easy.

## Project files

#### file: kit/project.godot
```ini
config_version=5

[application]
config/name="My Game"
run/main_scene="res://main.tscn"
config/features=PackedStringArray("4.7", "GL Compatibility")
config/quit_on_go_back=false

[autoload]
G="*res://core/g.gd"
Sfx="*res://core/sfx.gd"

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

[rendering]
renderer/rendering_method="gl_compatibility"
renderer/rendering_method.mobile="gl_compatibility"
textures/vram_compression/import_etc2_astc=true
```

#### file: kit/main.tscn
```ini
[gd_scene format=3]
[ext_resource type="Script" path="res://core/main.gd" id="1"]
[node name="Main" type="Node"]
script = ExtResource("1")
```

#### file: kit/export_presets.cfg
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
package/unique_name="com.example.mygame"
package/name="My Game"
package/signed=true
package/app_category=2
launcher_icons/main_192x192="res://assets/icon.png"
launcher_icons/adaptive_foreground_432x432="res://assets/icon_fg.png"
launcher_icons/adaptive_background_432x432="res://assets/icon_bg.png"
screen/immersive_mode=true
permissions/vibrate=true
permissions/internet=false

[preset.1]
name="Web"
platform="Web"
export_filter="all_resources"
include_filter="*.json,*.bin"
exclude_filter="tools/*,build/*"
export_path="build/web/index.html"

[preset.1.options]
variant/thread_support=false
vram_texture_compression/for_mobile=true
html/canvas_resize_policy=2

[preset.2]
name="Windows"
platform="Windows Desktop"
export_filter="all_resources"
include_filter="*.json,*.bin"
exclude_filter="tools/*,build/*"
export_path="build/game.exe"

[preset.2.options]
binary_format/embed_pck=true
```

## Core

#### file: kit/core/g.gd
```gdscript
extends Node
## autoload "G": settings, best scores, saved games
const VERSION := 1                                       # raise it when the shape of a saved game changes
var cfg := {vol = 0.8, shake = true, sens = 1.0, low = false}
var best := {}

func _ready() -> void:
	var d := read("settings")
	for k in cfg: if d.has(k): cfg[k] = d[k]
	best = read("best")

## written to a second file first: a crash in the middle never destroys the old one
func write(file: String, d: Dictionary) -> void:
	d.version = VERSION
	var f := FileAccess.open("user://%s.tmp" % file, FileAccess.WRITE)
	if f == null: return
	f.store_var(d); f.close()
	DirAccess.rename_absolute("user://%s.tmp" % file, "user://%s.dat" % file)
func read(file: String) -> Dictionary:
	if not FileAccess.file_exists("user://%s.dat" % file): return {}
	var v = FileAccess.open("user://%s.dat" % file, FileAccess.READ).get_var()
	return v if v is Dictionary else {}
func save_cfg() -> void: write("settings", cfg.duplicate())
func score(game: String, n: int) -> bool:                # true when it is a new best
	if n <= int(best.get(game, 0)): return false
	best[game] = n; write("best", best); return true
```

#### file: kit/core/sfx.gd
```gdscript
extends Node
## autoload "Sfx": every sound is made here from numbers, so the game has sound from the first minute. Put a file res://assets/snd/NAME.ogg (or .wav) beside it and that one is used
const RATE := 22050
## name: [seconds, start pitch, end pitch, share of noise, loudness, shape: 0 round, 1 square]
const BANK := {
	tap = [0.05, 900, 700, 0.0, 0.4, 0], jump = [0.16, 300, 700, 0.0, 0.45, 1], coin = [0.18, 990, 1480, 0.0, 0.4, 1], hit = [0.12, 240, 90, 0.6, 0.8, 0],
	shoot = [0.16, 420, 70, 0.75, 0.8, 1], boom = [0.55, 120, 35, 0.8, 1.0, 0], hurt = [0.22, 300, 110, 0.35, 0.7, 1], pop = [0.09, 500, 1100, 0.0, 0.5, 0],
	step = [0.06, 140, 80, 0.7, 0.25, 0], win = [0.7, 520, 1040, 0.0, 0.45, 1], lose = [0.8, 330, 90, 0.05, 0.5, 1], place = [0.08, 220, 160, 0.4, 0.6, 0]}
var streams := {}
var players: Array[AudioStreamPlayer] = []
var next := 0

func _ready() -> void:
	for k in BANK: streams[k] = _load(k) if _load(k) else _make(BANK[k])
	for i in 12:
		var p := AudioStreamPlayer.new(); add_child(p); players.append(p)
	volume()
func volume() -> void: AudioServer.set_bus_volume_db(0, linear_to_db(maxf(G.cfg.vol, 0.0001)))
func _load(k: String) -> AudioStream:
	for e in ["ogg", "wav"]: if ResourceLoader.exists("res://assets/snd/%s.%s" % [k, e]): return load("res://assets/snd/%s.%s" % [k, e])
	return null
func _make(d: Array) -> AudioStreamWAV:
	var n := int(d[0] * RATE); var b := PackedByteArray(); b.resize(n * 2); var ph := 0.0; var noise := 0.0
	for i in n:
		var t := float(i) / n; ph += lerpf(d[1], d[2], t) / RATE; var w := sin(ph * TAU)
		if d[5] == 1: w = signf(w) * 0.6
		noise = lerpf(noise, randf_range(-1.0, 1.0), 0.5); var env := minf(1.0, t * 40.0) * pow(1.0 - t, 2.0)
		b.encode_s16(i * 2, int(clampf(lerpf(w, noise * 1.6, d[3]) * env * d[4], -1.0, 1.0) * 30000))
	var s := AudioStreamWAV.new(); s.format = AudioStreamWAV.FORMAT_16_BITS; s.mix_rate = RATE; s.data = b; return s
func play(k: String, pitch := 1.0, db := 0.0) -> void:   # a little different each time, or it sounds like a machine
	var p := players[next]; next = (next + 1) % players.size()
	p.stream = streams[k]; p.pitch_scale = pitch * randf_range(0.94, 1.06); p.volume_db = db; p.play()
```

#### file: kit/core/pad.gd
```gdscript
class_name Pad extends Control
## all input of a game. A thumb, the mouse, the keyboard and the test robot all end up in the same few values
var move := Vector2.ZERO         # stick, length 0..1. y is down
var held := {}                   # button name -> true while it is down
var hit := {}                    # button name -> true for one step after it went down
var taps: Array[Vector2] = []    # short touches of this step
var swipe := Vector2.ZERO        # a quick flick: (1,0), (-1,0), (0,1) or (0,-1), for one step
var pos := Vector2.ZERO          # the finger that is not on a control
var pressed := false
var released := false            # it was lifted in this step
var from := Vector2.ZERO
var look := Vector2.ZERO         # how far a finger turned the view in this step

var stick := false
var turns := false
var buttons: Array = []          # [name, sign to show, key]
var _touch := {}                 # finger number -> what it holds
var _joy := Vector2.ZERO
var _t := {}

func setup(use_stick: bool, use_look: bool, list: Array) -> void: stick = use_stick; turns = use_look; buttons = list; _touch.clear()
func _ready() -> void: set_anchors_and_offsets_preset(PRESET_FULL_RECT); mouse_filter = MOUSE_FILTER_IGNORE
func place(i: int) -> Vector2:   # the first button is the big one in the corner, the others lie in an arc round it
	if i == 0: return size - Vector2(120, 130)
	var a := PI + (i - 1) * 0.62 - 0.15; return size - Vector2(120, 130) + Vector2(cos(a), sin(a)) * 165.0
func radius(i: int) -> float: return 66.0 if i == 0 else 48.0
func press(k: String) -> void: held[k] = true; hit[k] = true
func let(k: String) -> void: held.erase(k)
func just(k: String) -> bool: return hit.has(k)
func end_step() -> void: hit.clear(); taps.clear(); swipe = Vector2.ZERO; released = false; look = Vector2.ZERO

func _unhandled_input(e: InputEvent) -> void:
	if e is InputEventScreenTouch:
		if e.pressed:
			for i in buttons.size(): if e.position.distance_to(place(i)) < radius(i) * 1.2: _touch[e.index] = buttons[i][0]; press(buttons[i][0]); return
			if stick and e.position.x < size.x * 0.45: _touch[e.index] = "_stick"; _joy = e.position
			else: _touch[e.index] = "_look"; pos = e.position; from = pos; pressed = true; _t[e.index] = Time.get_ticks_msec()
		elif _touch.has(e.index):
			var k: String = _touch[e.index]; _touch.erase(e.index)
			if k == "_stick": move = Vector2.ZERO
			elif k == "_look":
				pressed = false; released = true; pos = e.position; var d := pos - from; var quick: bool = Time.get_ticks_msec() - _t.get(e.index, 0) < 450
				if d.length() < 24.0: taps.append(pos)
				elif quick and d.length() > 50.0: swipe = Vector2(signf(d.x), 0) if absf(d.x) > absf(d.y) else Vector2(0, signf(d.y))
			else: let(k)
	elif e is InputEventScreenDrag and _touch.has(e.index):
		var k: String = _touch[e.index]
		if k == "_stick":
			move = ((e.position - _joy) / 80.0).limit_length(1.0)
			if move.length() < 0.15:
				move = Vector2.ZERO
		elif k == "_look": pos = e.position; look += e.relative
		elif turns: look += e.relative                   # the thumb on the fire button turns the view too
	elif e is InputEventKey and not e.echo:
		for b in buttons:
			if e.physical_keycode == b[2] and e.pressed: press(b[0])
			elif e.physical_keycode == b[2]: let(b[0])
		move = Vector2(_key(KEY_D) + _key(KEY_RIGHT) - _key(KEY_A) - _key(KEY_LEFT), _key(KEY_S) + _key(KEY_DOWN) - _key(KEY_W) - _key(KEY_UP)).limit_length(1.0)
		if e.pressed and not stick: match e.physical_keycode:
			KEY_LEFT, KEY_A: swipe = Vector2.LEFT
			KEY_RIGHT, KEY_D: swipe = Vector2.RIGHT
			KEY_UP, KEY_W: swipe = Vector2.UP
			KEY_DOWN, KEY_S: swipe = Vector2.DOWN
func _key(k: int) -> float: return 1.0 if Input.is_physical_key_pressed(k) else 0.0

func _process(_dt: float) -> void: queue_redraw()
func _draw() -> void:
	if stick:
		var c := _joy if _touch.values().has("_stick") else Vector2(170, size.y - 150)
		draw_circle(c, 80, Color(1, 1, 1, 0.08)); draw_arc(c, 80, 0, TAU, 40, Color(1, 1, 1, 0.35), 3.0, true); draw_circle(c + move * 80.0, 34, Color(1, 1, 1, 0.35))
	for i in buttons.size():
		var p := place(i); var r := radius(i); var on := held.has(buttons[i][0])
		draw_circle(p, r, Color(0, 0, 0, 0.5 if on else 0.28)); draw_arc(p, r, 0, TAU, 40, Color(1, 1, 1, 0.7), 3.0, true)
		draw_string(ThemeDB.fallback_font, p + Vector2(-r, 8), buttons[i][1], HORIZONTAL_ALIGNMENT_CENTER, r * 2.0, 22, Color.WHITE)
```

#### file: kit/core/game.gd
```gdscript
class_name Game extends Node
## the base of every game. A game fills in: setup, step, bot, and paint (2D) or a 3D scene
signal finished(win: bool)
var pad: Pad
var over := false
var score := 0
var time := 0.0
var rng := RandomNumberGenerator.new()
var toast := ""                  # a line in the middle of the screen
var toast_t := 0.0

func title() -> String: return "Game"
func help() -> String: return ""            # one or two lines, shown at the start: what to do and how
func info() -> String: return "Score %d" % score        # the line at the top left
func setup() -> void: pass                  # build the level
func step(_dt: float) -> void: pass         # 60 times a second, always the same dt
func bot(_dt: float) -> void: pass          # play the game through the pad, like a person: this is the test
func progress() -> float: return float(score)           # a number that grows when the bot does well

func say(t: String, s := 2.0) -> void: toast = t; toast_t = s
func end(win: bool) -> void:
	if over: return
	over = true; Sfx.play("win" if win else "lose"); finished.emit(win)
func tick(dt: float) -> void:
	time += dt; toast_t -= dt
	if not over: step(dt)
	pad.end_step()
```

#### file: kit/core/game2d.gd
```gdscript
class_name Game2D extends Game
## a flat game: everything is drawn in paint(). Positions are in pixels of a 1280 x 720 screen that may be wider
class Board extends Node2D:
	var g: Game2D
	func _process(_dt: float) -> void: queue_redraw()
	func _draw() -> void: g.paint(self)
var board: Board
var cam := Vector2.ZERO          # the world point at the top left corner of the screen
var bits := []                   # flying bits: [place, speed, seconds left, colour, size]
var notes := []                  # numbers that float up: [place, text, seconds left, colour]
var shake := 0.0
var back := Color(0.12, 0.13, 0.18)

func _ready() -> void:
	RenderingServer.set_default_clear_color(back)
	board = Board.new(); board.g = self; add_child(board); setup()
func view() -> Vector2: return get_viewport().get_visible_rect().size
func paint(_c: CanvasItem) -> void: pass    # draw_rect, draw_circle, draw_texture_rect ... on c, in world places
func to_world(p: Vector2) -> Vector2: return p + cam
func _process(dt: float) -> void:
	shake = maxf(0.0, shake - dt * 30.0); board.position = -cam + (Vector2(randf_range(-1, 1), randf_range(-1, 1)) * shake if G.cfg.shake else Vector2.ZERO)
	for b in bits: b[0] += b[1] * dt; b[1].y += 500.0 * dt; b[2] -= dt
	for n in notes: n[0].y -= 50.0 * dt; n[2] -= dt
	bits = bits.filter(func(b): return b[2] > 0.0); notes = notes.filter(func(n): return n[2] > 0.0)

func burst(p: Vector2, k: Color, n := 12, speed := 220.0) -> void:
	for i in n: bits.append([p, Vector2.from_angle(randf() * TAU) * randf_range(0.3, 1.0) * speed, randf_range(0.25, 0.6), k, randf_range(3, 7)])
func note(p: Vector2, t: String, k := Color.WHITE) -> void: notes.append([p, t, 0.8, k])
func paint_fx(c: CanvasItem) -> void:       # call it at the end of paint
	for b in bits: c.draw_rect(Rect2(b[0] - Vector2.ONE * b[4] * 0.5, Vector2.ONE * b[4]), Color(b[3], clampf(b[2] * 3.0, 0, 1)))
	for n in notes: text(c, n[0], n[1], 24, n[3])
func text(c: CanvasItem, p: Vector2, t: String, s := 24, k := Color.WHITE, center := true) -> void:
	var f := ThemeDB.fallback_font; var q := p - Vector2(f.get_string_size(t, 0, -1, s).x * 0.5 if center else 0.0, -s * 0.35)
	c.draw_string_outline(f, q, t, 0, -1, s, 6, Color(0, 0, 0, 0.6)); c.draw_string(f, q, t, 0, -1, s, k)
func card(c: CanvasItem, r: Rect2, k: Color, line := Color(1, 1, 1, 0.25), round_ := 10) -> void:       # a box with round corners
	var s := StyleBoxFlat.new(); s.bg_color = k; s.set_corner_radius_all(round_); s.set_border_width_all(2); s.border_color = line; c.draw_style_box(s, r)

## a box that meets solid boxes. Moves on x, then on y: it never gets stuck on an edge. Returns the box, the speed and what it touched
static func slide(r: Rect2, v: Vector2, dt: float, near: Callable) -> Dictionary:
	var hit := {floor = false, wall = 0, roof = false}
	r.position.x += v.x * dt
	for s: Rect2 in near.call(r):
		if r.intersects(s): r.position.x = s.position.x - r.size.x if v.x > 0.0 else s.end.x; hit.wall = 1 if v.x > 0.0 else -1; v.x = 0.0
	r.position.y += v.y * dt
	for s: Rect2 in near.call(r):
		if r.intersects(s): hit.floor = hit.floor or v.y > 0.0; hit.roof = hit.roof or v.y < 0.0; r.position.y = s.position.y - r.size.y if v.y > 0.0 else s.end.y; v.y = 0.0
	return {r = r, v = v, hit = hit}
```

#### file: kit/core/game3d.gd
```gdscript
class_name Game3D extends Game
## a game in space: sun, sky, camera, solid blocks, people made of simple parts, flying bits, and a flat layer on top for marks and bars
class Over extends Control:
	var g: Game3D
	func _process(_dt: float) -> void: queue_redraw()
	func _draw() -> void: g.overlay(self)
## a person from boxes and balls. Parts hang on nodes at the joints, so a walk is a few turns. Swap it for a model with bones later
class Figure extends Node3D:
	var arm := []; var leg := []; var fore := []; var shin := []; var top: Node3D; var held: MeshInstance3D; var ph := 0.0; var aim := 0.0; var fall := 0.0
	func _init(shirt: Color, pants := Color(0.22, 0.25, 0.33), skin := Color(0.80, 0.60, 0.46)) -> void:
		top = Node3D.new(); top.position.y = 0.92; add_child(top)
		_part(top, [["box", Vector3(0, 0.29, 0), Vector3(0.42, 0.56, 0.24), shirt], ["ball", Vector3(0, 0.74, 0), Vector3(0.25, 0.29, 0.27), skin], ["ball", Vector3(0, 0.81, -0.03), Vector3(0.28, 0.22, 0.29), Color(0.17, 0.12, 0.09)], ["box", Vector3(0, 0.0, 0), Vector3(0.36, 0.14, 0.22), pants]])
		for s in [1.0, -1.0]:
			var a := Node3D.new(); a.position = Vector3(0.27 * s, 0.52, 0); top.add_child(a); arm.append(a); _part(a, [["box", Vector3(0, -0.13, 0), Vector3(0.13, 0.32, 0.14), shirt]])
			var f := Node3D.new(); f.position.y = -0.28; a.add_child(f); fore.append(f); _part(f, [["box", Vector3(0, -0.13, 0), Vector3(0.10, 0.28, 0.11), skin]])
			var l := Node3D.new(); l.position = Vector3(0.10 * s, 0.92, 0); add_child(l); leg.append(l); _part(l, [["box", Vector3(0, -0.22, 0), Vector3(0.16, 0.46, 0.18), pants]])
			var k := Node3D.new(); k.position.y = -0.44; l.add_child(k); shin.append(k); _part(k, [["box", Vector3(0, -0.22, 0), Vector3(0.13, 0.44, 0.15), pants.darkened(0.1)], ["box", Vector3(0, -0.44, 0.05), Vector3(0.14, 0.09, 0.27), Color(0.12, 0.10, 0.09)]])
	func _part(n: Node3D, parts: Array) -> void: var m := MeshInstance3D.new(); m.mesh = Game3D.mesh(parts); n.add_child(m)
	func hold(parts: Array) -> void:
		if held:
			held.queue_free()
		held = MeshInstance3D.new(); held.mesh = Game3D.mesh(parts); held.position = Vector3(0, -0.28, 0.06); held.rotation.x = PI * 0.5; fore[1].add_child(held)
	## speed in m/s. The step length decides how fast the legs swing, so the feet stay on the ground
	func move(speed: float, dt: float, air := false) -> void:
		var run := clampf(speed / 6.0, 0.0, 1.0); ph = fmod(ph + dt * speed / lerpf(1.3, 2.6, run) * TAU, TAU); var amp := minf(1.0, speed) * lerpf(0.45, 0.95, run)
		for i in 2:
			var w := sin(ph + PI * i) * amp; leg[i].rotation.x = -w if not air else -0.5 + i * 0.7; shin[i].rotation.x = maxf(0.0, cos(ph + PI * i)) * amp * 1.4 if not air else 0.9
			arm[i].rotation.x = lerp_angle(w * 0.8, -PI * 0.5 + (0.15 if i == 0 else 0.0), aim); arm[i].rotation.y = lerpf(0.0, -0.6 if i == 0 else 0.0, aim); fore[i].rotation.x = -lerpf(0.25 + run * 0.9, 0.0, aim)
		top.rotation.x = run * 0.16; top.position.y = 0.92 + absf(cos(ph)) * amp * 0.05; rotation.x = -PI * 0.5 * minf(fall, 1.0)
static var mat: StandardMaterial3D
var cam: Camera3D
var sun: DirectionalLight3D
var env: Environment
var over_: Over
var yaw := 0.0
var pit := -0.2
var bits: MultiMeshInstance3D
var _bit := []
var shake := 0.0

func _ready() -> void:
	mat = StandardMaterial3D.new(); mat.vertex_color_use_as_albedo = true; mat.vertex_color_is_srgb = true; mat.roughness = 0.9; mat.metallic_specular = 0.2
	cam = Camera3D.new(); cam.far = 400.0; cam.fov = 70.0; add_child(cam); cam.make_current()
	sun = DirectionalLight3D.new(); sun.rotation = Vector3(-0.95, 0.7, 0); sun.light_color = Color(1.0, 0.95, 0.86); sun.light_energy = 0.95; sun.shadow_enabled = not G.cfg.low; sun.directional_shadow_max_distance = 60.0; sun.directional_shadow_mode = DirectionalLight3D.SHADOW_ORTHOGONAL; add_child(sun)
	env = Environment.new(); var s := Sky.new(); var k := ProceduralSkyMaterial.new(); k.sky_top_color = Color(0.25, 0.48, 0.80); k.sky_horizon_color = Color(0.72, 0.82, 0.90); k.ground_horizon_color = Color(0.72, 0.82, 0.90); k.ground_bottom_color = Color(0.45, 0.5, 0.5); s.sky_material = k; env.sky = s; env.background_mode = Environment.BG_SKY
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; env.ambient_light_color = Color(0.62, 0.70, 0.82); env.ambient_light_energy = 0.45; env.fog_enabled = true; env.fog_light_color = Color(0.72, 0.82, 0.90); env.fog_density = 0.002; env.tonemap_mode = Environment.TONE_MAPPER_ACES; env.tonemap_white = 6.0
	var w := WorldEnvironment.new(); w.environment = env; add_child(w)
	var layer := CanvasLayer.new(); layer.layer = 0; add_child(layer); over_ = Over.new(); over_.g = self; over_.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT); over_.mouse_filter = Control.MOUSE_FILTER_IGNORE; layer.add_child(over_)
	var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.use_colors = true; mm.mesh = mesh([["box", Vector3.ZERO, Vector3.ONE * 0.1, Color.WHITE]]); mm.instance_count = 160; mm.visible_instance_count = 0; bits = MultiMeshInstance3D.new(); bits.multimesh = mm; bits.custom_aabb = AABB(Vector3.ONE * -1000, Vector3.ONE * 2000); add_child(bits)
	setup()
func overlay(_c: Control) -> void: pass     # marks and bars on top of the picture. cam.unproject_position(p) gives the place of a point
func _process(dt: float) -> void:
	shake = maxf(0.0, shake - dt * 4.0); cam.h_offset = randf_range(-1, 1) * shake * 0.05; cam.v_offset = randf_range(-1, 1) * shake * 0.05
	for b in _bit: b[0] += b[1] * dt; b[1].y -= 12.0 * dt; b[2] -= dt
	_bit = _bit.filter(func(b): return b[2] > 0.0); var n := mini(_bit.size(), 160); bits.multimesh.visible_instance_count = n
	for i in n: bits.multimesh.set_instance_transform(i, Transform3D(Basis().scaled(Vector3.ONE * minf(1.0, _bit[i][2] * 3.0)), _bit[i][0])); bits.multimesh.set_instance_color(i, _bit[i][3])
func burst(p: Vector3, k: Color, n := 10, speed := 4.0) -> void:
	for i in n: _bit.append([p, Vector3(randf_range(-1, 1), randf_range(-0.2, 1.2), randf_range(-1, 1)) * speed, randf_range(0.3, 0.7), k])

## one mesh from many parts: [shape, middle, size, colour, turn in degrees (may be left out)]. shapes: box, ball, tube, cone, wedge. Everything in one mesh is one draw
static func mesh(parts: Array) -> ArrayMesh:
	var v := PackedVector3Array(); var n := PackedVector3Array(); var c := PackedColorArray(); var ix := PackedInt32Array()
	for p in parts:
		var m: PrimitiveMesh
		match p[0]:
			"box": m = BoxMesh.new()
			"ball": m = SphereMesh.new(); m.radius = 0.5; m.height = 1.0; m.radial_segments = 10; m.rings = 5
			"tube": m = CylinderMesh.new(); m.top_radius = 0.5; m.bottom_radius = 0.5; m.height = 1.0; m.radial_segments = 10; m.rings = 0
			"cone": m = CylinderMesh.new(); m.top_radius = 0.0; m.bottom_radius = 0.5; m.height = 1.0; m.radial_segments = 8; m.rings = 0
			"wedge": m = PrismMesh.new()
		var t := Transform3D(Basis.from_euler((p[4] if p.size() > 4 else Vector3.ZERO) * PI / 180.0) * Basis.from_scale(p[2]), p[1]); var nb := t.basis.inverse().transposed(); var a := m.get_mesh_arrays(); var o := v.size()
		for q in a[Mesh.ARRAY_VERTEX]: v.append(t * q); c.append(p[3])
		for q in a[Mesh.ARRAY_NORMAL]: n.append((nb * q).normalized())
		for i in a[Mesh.ARRAY_INDEX]: ix.append(o + i)
	var r := []; r.resize(Mesh.ARRAY_MAX); r[Mesh.ARRAY_VERTEX] = v; r[Mesh.ARRAY_NORMAL] = n; r[Mesh.ARRAY_COLOR] = c; r[Mesh.ARRAY_INDEX] = ix; var out := ArrayMesh.new(); out.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, r); out.surface_set_material(0, mat); return out
func show_mesh(parts: Array, p := Vector3.ZERO) -> MeshInstance3D: var m := MeshInstance3D.new(); m.mesh = mesh(parts); m.position = p; add_child(m); return m
## the same thing many times: one draw for all of them
func scatter(parts: Array, places: Array) -> void:
	var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.mesh = mesh(parts); mm.instance_count = places.size(); for i in places.size(): mm.set_instance_transform(i, places[i])
	var m := MultiMeshInstance3D.new(); m.multimesh = mm; add_child(m)
func solid(p: Vector3, size: Vector3, parent: Node = self) -> StaticBody3D:      # an invisible wall. layer 1 = world
	var b := StaticBody3D.new(); var s := CollisionShape3D.new(); var x := BoxShape3D.new(); x.size = size; s.shape = x; b.add_child(s); b.position = p; parent.add_child(b); return b
func block(p: Vector3, size: Vector3, k: Color) -> StaticBody3D: var b := solid(p, size); var m := MeshInstance3D.new(); m.mesh = mesh([["box", Vector3.ZERO, size, k]]); b.add_child(m); return b
func walker(r := 0.32, h := 1.75) -> CharacterBody3D:                             # layer 2 = people. The feet are at its origin
	var b := CharacterBody3D.new(); var s := CollisionShape3D.new(); var x := CapsuleShape3D.new(); x.radius = r; x.height = h; s.shape = x; s.position.y = h * 0.5; b.add_child(s); b.collision_layer = 2; b.collision_mask = 1; b.floor_snap_length = 0.3; add_child(b); return b
func walk(b: CharacterBody3D, dir: Vector3, speed: float, dt: float, jump := 0.0, g := 20.0) -> void:
	var v := b.velocity; var f := Vector2(v.x, v.z).move_toward(Vector2(dir.x, dir.z) * speed, dt * (45.0 if b.is_on_floor() else 16.0)); v = Vector3(f.x, v.y - g * dt, f.y)
	if jump > 0.0 and b.is_on_floor(): v.y = jump
	b.velocity = v; b.move_and_slide()
func ray(a: Vector3, b: Vector3, mask := 1, skip: Array = []) -> Dictionary: var q := PhysicsRayQueryParameters3D.create(a, b, mask, skip); return get_viewport().world_3d.direct_space_state.intersect_ray(q)
func turn_view(k := 0.0045) -> void: yaw -= pad.look.x * k * G.cfg.sens; pit = clampf(pit - pad.look.y * k * G.cfg.sens, -1.5, 1.4)
func forward() -> Vector3: return Vector3(-sin(yaw), 0, -cos(yaw))
func stick_dir() -> Vector3: return Basis(Vector3.UP, yaw) * Vector3(pad.move.x, 0, pad.move.y)      # the stick, seen from the camera
func follow(p: Vector3, far: float, side := 0.0) -> void:                         # camera behind and above the point p. It comes closer when a wall is in between
	var b := Basis.from_euler(Vector3(pit, yaw, 0)); var from := p + b.x * side; var to := from + b.z * far; var h := ray(p, to + b.z * 0.3) if far > 0.0 else {}
	if h: to = p.lerp(to, clampf((h.position.distance_to(p) - 0.3) / maxf(0.1, to.distance_to(p)), 0.05, 1.0))
	cam.global_transform = Transform3D(b, to)
func crosshair(c: Control, k := Color.WHITE) -> void: var m := c.size * 0.5; for d in [Vector2.UP, Vector2.DOWN, Vector2.LEFT, Vector2.RIGHT]: c.draw_line(m + d * 6.0, m + d * 14.0, k, 2.0)
func bar(c: Control, r: Rect2, f: float, k: Color) -> void: c.draw_rect(r, Color(0, 0, 0, 0.5)); c.draw_rect(Rect2(r.position + Vector2(2, 2), Vector2((r.size.x - 4) * clampf(f, 0, 1), r.size.y - 4)), k)
func label(c: Control, p: Vector2, t: String, s := 20, k := Color.WHITE) -> void:
	var f := ThemeDB.fallback_font
	p.x -= f.get_string_size(t, 0, -1, s).x * 0.5
	c.draw_string_outline(f, p, t, 0, -1, s, 6, Color(0, 0, 0, 0.7))
	c.draw_string(f, p, t, 0, -1, s, k)
```

#### file: kit/core/main.gd
```gdscript
extends Node
## start page, pause, end page. ONLY = "" lists every game of the folder; put one name there and the app is that game
const ONLY := ""
var game: Game
var kind := ""
var ui: CanvasLayer
var pad: Pad
var line: Label
var mid: Label
var page: Control
var stopped := false
var auto := false                # the test drives the game by itself

func _ready() -> void:
	ui = CanvasLayer.new(); add_child(ui); pad = Pad.new(); ui.add_child(pad)
	line = _label(22); line.position = Vector2(24, 16); ui.add_child(line)
	mid = _label(30); mid.set_anchors_and_offsets_preset(Control.PRESET_TOP_WIDE); mid.offset_top = 104; mid.offset_left = 330; mid.offset_right = -330; mid.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART; mid.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; ui.add_child(mid)
	menu()
static func names() -> Array:
	var l := []
	for f in ResourceLoader.list_directory("res://games"): if f.ends_with(".gd"): l.append(f.trim_suffix(".gd"))
	return l
func start(name_: String, seed_ := 0) -> void:
	_clear(); kind = name_; stopped = false; pad.visible = true; pad.end_step(); pad.held.clear(); pad.move = Vector2.ZERO; pad.setup(false, false, [])
	game = load("res://games/%s.gd" % name_).new(); game.pad = pad; game.rng.randomize(); if seed_ > 0: game.rng.seed = seed_
	game.finished.connect(_end); add_child(game); game.say(game.help(), 6.0)
	_bar()
func _physics_process(dt: float) -> void:
	if game == null or stopped: return
	if auto and not game.over: game.bot(dt)
	game.tick(dt); line.text = game.info(); mid.text = game.toast if game.toast_t > 0.0 else ""
func _clear() -> void:
	if page: page.queue_free(); page = null
	if game: remove_child(game); game.queue_free(); game = null
	line.text = ""; mid.text = ""; pad.visible = false
func menu() -> void:
	_clear(); var l := [ONLY] if ONLY != "" else names(); var items := []
	for n in l: items.append(["Play" if ONLY != "" else n.capitalize(), start.bind(n)])
	items.append(["Volume: %d%%" % roundi(G.cfg.vol * 100), func(): G.cfg.vol = 0.0 if G.cfg.vol > 0.95 else G.cfg.vol + 0.2; G.save_cfg(); Sfx.volume(); menu()])
	_page(ProjectSettings.get_setting("application/config/name"), "", items, 1 if l.size() < 5 else 3)
func pause() -> void:
	if game == null or stopped or game.over: return
	stopped = true; page.queue_free(); _page("Paused", game.help(), [["Resume", _go_on], ["Restart", start.bind(kind)], ["Main Menu", menu]])
func _go_on() -> void: page.queue_free(); stopped = false; _bar()
func _bar() -> void:             # while playing: only the pause button
	page = Control.new(); page.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT); page.mouse_filter = Control.MOUSE_FILTER_IGNORE; ui.add_child(page)
	var b := Button.new(); b.text = "II"; b.focus_mode = Control.FOCUS_NONE; b.set_anchors_and_offsets_preset(Control.PRESET_TOP_RIGHT); b.offset_left = -84; b.offset_top = 14; b.offset_right = -20; b.offset_bottom = 74; b.pressed.connect(pause); page.add_child(b)
func _end(win: bool) -> void:
	var new_best := G.score(kind, game.score); page.queue_free()
	_page("Victory" if win else "Game Over", "Score %d%s" % [game.score, "   New Best!" if new_best else "   Best %d" % G.best.get(kind, 0)], [["Play Again", start.bind(kind)], ["Main Menu", menu]])
func _notification(w: int) -> void:
	if w == NOTIFICATION_WM_GO_BACK_REQUEST:                 # the back key of the phone
		if game and game.over: menu()
		elif game and stopped: _go_on()
		elif game: pause()
		else: get_tree().quit()
	elif w == NOTIFICATION_APPLICATION_PAUSED: pause()

func _label(s: int) -> Label:
	var l := Label.new()
	l.add_theme_font_size_override("font_size", s)
	l.add_theme_constant_override("outline_size", 8)
	l.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0.7))
	l.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return l
func _style(b: Button) -> void:  # the look of all buttons: change it here
	for q in [["normal", Color(0.22, 0.26, 0.38)], ["hover", Color(0.28, 0.33, 0.48)], ["pressed", Color(0.90, 0.45, 0.25)]]:
		var s := StyleBoxFlat.new(); s.bg_color = q[1]; s.set_corner_radius_all(12); b.add_theme_stylebox_override(q[0], s)
func _page(head: String, sub: String, items: Array, cols := 1) -> void:
	page = ColorRect.new(); page.color = Color(0.05, 0.06, 0.09, 0.82); page.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT); ui.add_child(page)
	var v := VBoxContainer.new(); v.set_anchors_and_offsets_preset(Control.PRESET_CENTER); v.grow_horizontal = Control.GROW_DIRECTION_BOTH; v.grow_vertical = Control.GROW_DIRECTION_BOTH; v.add_theme_constant_override("separation", 14); page.add_child(v)
	for t in [[head, 48], [sub, 24]]: if t[0] != "": var l := _label(t[1]); l.text = t[0]; l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; v.add_child(l)
	var g := GridContainer.new(); g.columns = cols; g.add_theme_constant_override("h_separation", 12); g.add_theme_constant_override("v_separation", 12); v.add_child(g)
	g.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	for i in items:
		var b := Button.new(); _style(b)
		b.text = i[0]
		b.focus_mode = Control.FOCUS_NONE
		b.custom_minimum_size = Vector2(300, 62)
		b.add_theme_font_size_override("font_size", 26)
		b.pressed.connect(func(): Sfx.play("tap"); i[1].call())
		g.add_child(b)
```

## Playing together in one Wi-Fi

`net.gd` sends each player's place, turn and state 15 times a second and smooths what arrives. Hits, pickups and the end of the round are decided by the host only: a guest sends `net.send("hit", {who = 3, dmg = 20})`, the host checks whether that is possible and tells everybody. Hook it into a game in three steps: add `net` in `setup()`, write `net.mine.p`, `net.mine.r`, `net.mine.s` in `step()`, and draw one `Figure` for each entry in `net.others`. Set `permissions/internet=true` in the Android preset. Tested with two copies on one computer, not with two phones. Some routers keep phones apart; then only typing the address of the host helps, and in some networks not even that.

#### file: kit/core/net.gd
```gdscript
class_name Net extends Node
## play together in one Wi-Fi: one phone hosts, the others find it by themselves. Every player sends what the others must see (place, turn, state) 15 times a second; hits and pickups go to the host, who decides
signal joined(id: int)
signal left(id: int)
signal event(from: int, name_: String, data)
const PORT := 24680; const FIND := 24681; const MOST := 8
var others := {}                 # id -> {p, r, s, to, tr}: place and turn, already smoothed
var mine := {p = Vector3.ZERO, r = 0.0, s = ""}      # the game writes its own player here
var found := {}                  # address -> name of the hosts that were heard
var _call := PacketPeerUDP.new()
var _t := 0.0

func _ready() -> void:
	name = "Net"                                      # the same name in every copy, or the calls do not find each other
	multiplayer.peer_connected.connect(func(id): others[id] = {p = Vector3.ZERO, r = 0.0, s = "", to = Vector3.ZERO, tr = 0.0}; joined.emit(id))
	multiplayer.peer_disconnected.connect(func(id): others.erase(id); left.emit(id))
func host() -> int:
	var e := ENetMultiplayerPeer.new()
	var r := e.create_server(PORT, MOST)
	if r == OK:
		multiplayer.multiplayer_peer = e
		_call.set_broadcast_enabled(true)
		_call.set_dest_address("255.255.255.255", FIND)
	return r
func search() -> void: _call.bind(FIND)
func join(ip: String) -> int:
	_call.close()
	var e := ENetMultiplayerPeer.new()
	var r := e.create_client(ip, PORT)
	if r == OK:
		multiplayer.multiplayer_peer = e
	return r
func stop() -> void: _call.close(); multiplayer.multiplayer_peer = null; others.clear()
func live() -> bool: return multiplayer.multiplayer_peer is ENetMultiplayerPeer and multiplayer.multiplayer_peer.get_connection_status() == MultiplayerPeer.CONNECTION_CONNECTED
func send(name_: String, data = null) -> void: if live(): _event.rpc(name_, data)
func _process(dt: float) -> void:
	_t += dt; for o in others.values(): o.p = o.p.lerp(o.to, 1.0 - exp(-dt * 12.0)); o.r = lerp_angle(o.r, o.tr, 1.0 - exp(-dt * 12.0))
	while _call.is_bound() and _call.get_available_packet_count() > 0: var w := _call.get_packet().get_string_from_utf8(); if w.begins_with("GAME:"): found[_call.get_packet_ip()] = w.substr(5, 20)
	if _t < 1.0 / 15.0 or not live(): return
	_t = 0.0; _state.rpc(mine.p, mine.r, mine.s)
	if multiplayer.is_server() and Engine.get_process_frames() % 15 == 0: _call.put_packet(("GAME:" + OS.get_model_name()).to_utf8_buffer())
@rpc("any_peer", "unreliable_ordered") func _state(p: Vector3, r: float, s: String) -> void:
	var o = others.get(multiplayer.get_remote_sender_id()); if o == null or not p.is_finite(): return      # never trust what comes over the line
	o.to = p; o.tr = r; o.s = s.left(20); if o.p == Vector3.ZERO or o.p.distance_to(p) > 8.0: o.p = p
@rpc("any_peer", "reliable") func _event(name_: String, data) -> void: event.emit(multiplayer.get_remote_sender_id(), name_.left(20), data)
```

#### file: kit/tools/net_test.gd
```gdscript
extends SceneTree
## two copies on one computer: godot --headless --path . -s tools/net_test.gd -- host   and   ... -- join
func _init() -> void: _go.call_deferred()
func _go() -> void:
	var host := OS.get_cmdline_user_args()[0] == "host"; var n = load("res://core/net.gd").new(); get_root().add_child(n); var got := []; n.event.connect(func(_id, k, d): got.append([k, d]))
	print("TEST ", "host " if host else "join ", "open: ", n.host() if host else n.join("127.0.0.1"))
	for i in 200:
		n.mine.p = Vector3(i * 0.1, 0, 1 if host else 2); n.mine.s = "run"
		if i == 150: n.send("hit", 25)
		await process_frame; OS.delay_msec(16)
	await create_timer(0.1).timeout; print("TEST ", "host" if host else "join", " sees ", n.others.size(), " player at ", n.others.values()[0].p if n.others.size() > 0 else "nowhere", ", events ", got)
	if host: await create_timer(2.0).timeout                 # stay until the other one has counted
	quit()
```

## Tools

#### file: kit/tools/play.tscn
```ini
[gd_scene format=3]
[ext_resource type="Script" path="res://tools/play.gd" id="1"]
[node name="Play" type="Node"]
script = ExtResource("1")
```

#### file: kit/tools/play.gd
```gdscript
extends Node
## tests: godot --path . res://tools/play.tscn -- GAME bot|fuzz|pics [seed]. Every line of a result starts with TEST
var m: Node
func _ready() -> void:
	var a := OS.get_cmdline_user_args(); var kind := a[0]; var how := a[1]; var sd := int(a[2]) if a.size() > 2 else 1; seed(sd)
	for d in ["core", "games"]:                          # a script with a mistake stops the test at once, instead of hanging
		for f in ResourceLoader.list_directory("res://" + d):
			if f.ends_with(".gd") and not load("res://%s/%s" % [d, f]).can_instantiate(): print("TEST BROKEN SCRIPT ", f); get_tree().quit(1); return
	m = load("res://main.tscn").instantiate(); add_child(m); await get_tree().process_frame
	m.start(kind, sd); var g: Game = m.game
	m.auto = how != "fuzz"; var limit := 60.0 * (float(OS.get_environment("MIN")) if OS.has_environment("MIN") else 6.0); var mark := 0.0; var top := g.progress(); var won := [0]
	g.finished.connect(func(w): won[0] = 1 if w else -1)
	if how == "pics":                                    # six pictures, spread over the game
		for i in 6:
			await _run(float(OS.get_environment("GAP")) if OS.has_environment("GAP") else (0.6 if i == 0 else 4.0)); await RenderingServer.frame_post_draw; get_viewport().get_texture().get_image().save_png("/tmp/%s%d.png" % [kind, i])
		print("TEST pics ", kind); get_tree().quit(); return
	while g.time < limit and won[0] == 0:
		await get_tree().physics_frame
		if how == "fuzz": _fuzz(g)                       # wild input: nothing may break
		if g.progress() > top: top = g.progress(); mark = g.time
	print("TEST %s %s seed %d: %s after %.0f s, score %d, progress %.1f, last progress at %.0f s" % [kind, how, sd, ["still playing", "won", "lost"][won[0]], g.time, g.score, top, mark]); get_tree().quit()
func _run(s: float) -> void:
	var t: float = m.game.time + s
	while m.game.time < t and not m.game.over: await get_tree().physics_frame
func _fuzz(g: Game) -> void:
	var p := g.pad; var s := p.size
	if randf() < 0.05: p.move = Vector2.from_angle(randf() * TAU) * randf()
	if randf() < 0.10 and p.buttons.size() > 0: p.press(p.buttons[randi() % p.buttons.size()][0])
	if randf() < 0.10: p.held.clear()
	if randf() < 0.08: p.taps.append(Vector2(randf() * s.x, randf() * s.y))
	if randf() < 0.03: p.swipe = [Vector2.LEFT, Vector2.RIGHT, Vector2.UP, Vector2.DOWN].pick_random()
	if randf() < 0.05: p.pressed = not p.pressed; p.released = not p.pressed; p.from = p.pos
	p.pos = (p.pos + Vector2(randf_range(-30, 30), randf_range(-30, 30))).clamp(Vector2.ZERO, s); p.look += Vector2(randf_range(-20, 20), randf_range(-8, 8))
```

#### file: kit/tools/run.sh
```bash
#!/bin/bash
# tools/run.sh GAME bot|fuzz|pics [seed]     bot and fuzz run without a picture and faster than real time. pics needs a screen or xvfb. GODOT = path of the engine
cd "$(dirname "$0")/.."; O="${GODOT:-godot} --path . --audio-driver Dummy"; A="res://tools/play.tscn -- $1 $2 ${3:-1}"; export XDG_DATA_HOME=$(mktemp -d)
if [ "$2" = pics ]; then C="$O --resolution 1280x720 $A"; [ -z "$DISPLAY" ] && C="xvfb-run -a -s '-screen 0 1280x720x24' $C"; else C="$O --headless --fixed-fps 60 $A"; fi
eval "timeout ${SECS:-90} $C" 2>&1 | grep -A4 -E "^TEST|SCRIPT ERROR|Parse Error|SHADER ERROR|^ERROR" | grep -vE "ALSA|still in use|leaked|^--|at: (cleanup|clear)" | head -40
```

#### file: kit/tools/pack_test.sh
```bash
#!/bin/bash
# tools/pack_test.sh   starts the exported pack on this computer and really taps on it. Finds what only breaks in the export. Needs xvfb, xdotool, imagemagick
cd "$(dirname "$0")/.."; G=$(readlink -f "$(which "${GODOT:-godot}")"); $G --headless --path . --export-pack Android /tmp/game.pck >/dev/null 2>&1
export XDG_DATA_HOME=$(mktemp -d); Xvfb :77 -screen 0 1280x720x24 >/dev/null 2>&1 & X=$!; export DISPLAY=:77; sleep 1; cd /tmp; timeout 60 $G --main-pack /tmp/game.pck --audio-driver Dummy --resolution 1280x720 > /tmp/pack.log 2>&1 & P=$!
shot(){ import -window root /tmp/pack$1.png; }; tap(){ xdotool mousemove $1 $2 sleep .1 mousedown 1 sleep .2 mouseup 1; }
sleep 6; tap 60 700; sleep .5; shot 0                      # the first click only gives the window the focus
tap ${TAP:-640 400}; sleep 3; shot 1                        # TAP = place of the start button in picture 0
xdotool mousemove 170 570 sleep .1 mousedown 1 sleep .1 mousemove 245 570; sleep 2; shot 2; xdotool mouseup 1       # push the stick to the right
tap 1160 590; sleep .3; shot 3; tap 1228 44; sleep 1; shot 4     # the big button, then pause
kill $P $X; grep -A2 "ERROR" /tmp/pack.log | grep -vE "ALSA|vsync|Unreferenced|string_name|^--" | head; montage /tmp/pack[0-4].png -tile 3x -geometry 640x+3+3 /tmp/pack.jpg; echo "look at /tmp/pack.jpg"
```

#### file: kit/tools/apk.sh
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
echo "apk ok"
```

#### file: kit/tools/make_icon.gd
```gdscript
extends SceneTree
## a simple icon until you have a drawn one: godot --headless --path . -s tools/make_icon.gd
func _init() -> void:
	DirAccess.make_dir_recursive_absolute("res://assets")
	for q in [["icon", 192, true, true], ["icon_fg", 432, false, true], ["icon_bg", 432, true, false]]:
		var n: int = q[1]; var im := Image.create(n, n, false, Image.FORMAT_RGBA8); var k := 1.0 if q[0] == "icon" else 0.62        # Android cuts the outer third of the two layers away
		for y in n: for x in n:
			var u := (Vector2(x, y) / n * 2.0 - Vector2.ONE) / k; var c := Color(0.98, 0.55, 0.25).lerp(Color(0.72, 0.16, 0.38), y / float(n)) if q[2] else Color(0, 0, 0, 0)
			if q[3]:
				if u.length() < 0.62: c = Color(1, 1, 1)
				if u.x > -0.22 and absf(u.y) < 0.34 - (u.x + 0.22) * 0.62: c = Color(0.86, 0.24, 0.30)
			im.set_pixel(x, y, c)
		im.save_png("res://assets/%s.png" % q[0])
	print("icon done"); quit()
```
