# Making games with Godot 4 on the 3D studio

The studio runs Godot headless: there is no editor window. You do the editor's work with files and Godot's command line. Everything here was run on the studio's Godot 4.8. Follow it step by step and do not skip the checks.

## 1. Ground rules (read first)

- One folder per game: `~/aura-studio/projects/<name>` (letters, digits, `-`, `_`). Finished files go to `~/aura-studio/out/`.
- Write files with `studio_shell` and a quoted heredoc, `cat > file.gd <<'EOF' ... EOF`. The quotes around EOF keep `$` and `\` as written. Use one TAB per indent level in GDScript and never mix tabs and spaces in a file.
- Run Godot only with `studio_godot`, which adds `--headless`. Set `project` to the folder name. Give `timeout_seconds`:
  - 120 for checks and tool scripts;
  - 300 for `--import` and test runs;
  - 900 for an export.
- Read the whole output after every run. If you see `SCRIPT ERROR`, `Parse Error`, `Compile Error`, `Failed to load` or `ERROR:`, the step failed, even when the exit code is 0. Fix it before you go on.
- Never tell the user the game works until a test run (section 7) printed what you expected.
- This is Godot 4. Godot 3 code does not run; see section 9.
- Do one heavy thing at a time (one Godot or one Blender run). The studio may have only 8 GB of memory.
- For tile maps, animations, particles, shaders, UI themes, paths, lights, navigation, images made in code and screenshots of the game, load the skill godot-editor too.

## 2. Plan before you write

Decide these, in one short message to the user if they did not say:
- the genre and the goal (what wins, what loses);
- the screen: portrait 720x1280 for phones held upright, landscape 1280x720 otherwise;
- the controls: on a phone, on-screen buttons (section 6) or tap/drag;
- the screens: menu (optional), game, game over / win;
- the art: real models or drawings from the start, never bare boxes. **A 3D game starts in the empty frame of `aura-game new` (next section)**; the Coin Runner example below only shows how the files fit together.

Keep the first version small and playable, then add features one at a time, testing after each.

## 2b. 3D games: a game of its own, with real models

No ready-made game is handed out. `aura-game new <project> "Title"` (studio_shell, timeout 900) makes an **empty frame**: start menu, pause, end screen, touch buttons, sounds, best result, a test player. The game you design and write yourself, in `game/rules.gd` and as many further files as it needs. `aura-game test` and `aura-apk` compare it with every example and with the older games on the studio and refuse one that was only renamed, recoloured or given other numbers.

**1. Design first.** Write into `GAME.md`, before any code: the place (where, what time of day, what weather), what the player does, the camera, the controls, what works against the player, how one wins and loses, three levels that differ in place and task, three colours. Then three things that set it apart from the last games you made. "A racing game" may be a night rally in the rain, a hill climb on a mule track, a harbour chase by boat: choose, do not take the first thing that comes to mind. When the user names a place, a person or a vehicle, that is what the game is about.

**2. Realistic is the normal look** unless the user wants cartoon, low-poly or pixels. `aura-game real` brings scanned things from Poly Haven (free, also in sold games):
```bash
aura-game real find rock models        # also: tree, plant, barrel, crate, chair, lamp ... then textures (asphalt, sand, brick), hdris (sunset, overcast, night)
aura-game real add <project> rock_moss_set_01 aerial_asphalt_01 kloppenheim_06      # prints files, triangles and sizes in metres
```
`game/real.gd` puts them into the world:
```gdscript
Real.sky(self, "kloppenheim_06", Vector3(-35, 140, 0))                  # sky, its light, sun with shadows, film colours, fog
ground.material_override = Real.surface("aerial_asphalt_01", 4.0)       # one picture covers 4 m, no seams
Real.put(self, "wooden_crate_02", Vector3(3, 0, -5), 20)                # solid, true to size
Real.scatter(self, "rock_moss_set_01", spots, 0.6, 1.8)                 # hundreds at once; spots: Array[Vector3]
```
- Budget for a phone: about 300,000 triangles in view, 10 to 25 different models, 4 to 6 surfaces, one sky. `add` makes each model light by itself (8,000 triangles; `tris=20000` for the one thing the camera is close to, `tris=1500` for what is scattered by the hundred). Leafy trees lose their leaves that way: use small plants, stumps, dead trunks and rocks from the scans, and make trees with leaf cards in Blender.
- Ground is never one flat plane: heights (a noise in an ArrayMesh or HeightMapShape3D), two surfaces, a road or path, edges with rocks and plants, something large far away.
- Poly Haven has hardly any people, animals or cars. A car, a person, an animal: make it in Blender (skills blender-models, blender-vehicle-artist, blender-character-artist, and game-maker-models-people for a person with bones and walk cycles), with several parts, real proportions and materials (paint, glass, rubber). Tell the user honestly that a figure made that way does not look like a photograph.
- Then the effects of your skill realistic-graphics. A line "Models: Poly Haven" belongs into the menu or the credits (`CREDITS.md` is written for you).
- For a cartoon look: `aura-game packs`, `aura-game models <pack> [word]`, `aura-game add <project> <pack> <model>...` (cars, houses, heroes with 76 animations, skeletons, dungeon, medieval, space, halloween, restaurant, furniture). The heroes look along +Z: turn them with `model.look_at(model.global_position + way, Vector3.UP, true)`, so the camera behind sees their back. They carry all their weapons at once: hide those the game does not need (`find_children("*", "MeshInstance3D")`, look at the names), and switch the animation with what happens (idle, run, jump, land).

**3. Write the game.** What the frame asks of `game/rules.gd`: `ABOUT` (one line for the menu), `PAD` (stick or steer, up to four buttons, look), `LOOK` (colours, font, round corners and end texts that fit this game: every game its own), `player` (or `car`, `hero`: the thing the user moves), `begin()`, `look(v)`, and calls to `Shell.score()`, `goal()`, `flash()`, `sound()`, `win()`, `lose()`; `Shell.level` is the level. The world is built in `_ready()`. Delete the line `EMPTY_FRAME`. You may rewrite `shell.gd` as well, as long as Play, pause and the buttons go on working. Stuck on one thing (steering a car, a sword fight)? `aura-game example <city|racing|platformer|shooter|adventure>` prints code to read; learn how it is done and write your own.

**4. Look at it.** `aura-game look <project> 6 hold=forward` plays it and takes a picture. Open the picture and judge it as a stranger would: empty ground, floating things, too dark, wrong sizes, a hidden player? Repair, look again, in every level (`level=2`).

**5. Test it.** `aura-game test <project>`: a test player taps Play, presses every touch button, plays three levels, starts again and again, and names every bug. Repeat until the last line is `AURA_GAME_OK the test player found no bug`. It plays any other Godot project too (no `game/test.gd` needed): a minute of game time with every button, taps, drags, keys, the game's own actions and a phone call in between; it finds script errors, crashes, freezes and things that pile up, not wrong rules, so give a game of your own a robot that also wins and loses. `aura-apk` runs it too and makes no APK of a game with bugs. Never take the test out or make it easier.

A new version of a game that exists: change that project. A new game: a new project and new code.
Keep `licenses/` in the project.

What makes it a studio's game and not a trial. Go through this list before the APK, and do what is missing:
- the first ten seconds are fun: the player moves at once and sees where to go;
- every action answers with movement, sound and something to see (a bump, dust, a flash, a small camera shake);
- three levels at least that differ in place, not only in numbers; each one can be won and can be lost;
- the world is full where the player goes: ground with edges, houses or trees near and far, people, things that move by themselves, light with shadows;
- one style: scanned models with scanned ones, cartoon with cartoon, one palette, one font; the size of each thing fits the others;
- no text or button covers another; it all works on a long phone screen (the test uses one);
- after losing, one tap plays again; the best result is kept.
A known game as the wish ("like ...")? Build the same kind of play and controls, with your own name, characters, maps and logo.

## 3. Files of a working project (tested: "Coin Runner")

This complete 2D example builds, passes every check, collects a coin in its self-test and exports an APK. Read it to see how the files fit together; the rules, the level and the look of a new game are its own. Write each file with studio_shell.

project.godot. `window/handheld/orientation=1` is portrait, `0` is landscape. Swap the width and height for landscape. The `[autoload]` line makes game.gd always loaded at /root/Game.
```ini
config_version=5

[application]
config/name="Coin Runner"
run/main_scene="res://main.tscn"
config/features=PackedStringArray("4.8", "Mobile")
config/icon="res://icon.svg"

[autoload]
Game="*res://game.gd"

[display]
window/size/viewport_width=720
window/size/viewport_height=1280
window/stretch/mode="canvas_items"
window/stretch/aspect="expand"
window/handheld/orientation=1

[rendering]
renderer/rendering_method="mobile"
textures/vram_compression/import_etc2_astc=true
```

icon.svg. Without an icon the export prints an error. Any small SVG works:
```xml
<svg xmlns="http://www.w3.org/2000/svg" width="192" height="192" viewBox="0 0 192 192"><rect width="192" height="192" rx="40" fill="#1e2a38"/><circle cx="96" cy="96" r="52" fill="#ffd54f"/><text x="96" y="114" font-size="56" text-anchor="middle" fill="#1e2a38" font-family="sans-serif" font-weight="bold">C</text></svg>
```

game.gd (autoload: score, best score saved on the phone, input actions):
```gdscript
extends Node
## Always loaded (autoload "Game"): score, best score on disk, and the input actions.

signal score_changed(value: int)

const SAVE_PATH := "user://save.cfg"
var score := 0
var best := 0


func _ready() -> void:
	_add_action("move_left", KEY_A)
	_add_action("move_right", KEY_D)
	_add_action("jump", KEY_SPACE)
	var cfg := ConfigFile.new()
	if cfg.load(SAVE_PATH) == OK:
		best = int(cfg.get_value("game", "best", 0))


func _add_action(action: String, key: Key) -> void:
	if InputMap.has_action(action):
		return
	InputMap.add_action(action)
	var ev := InputEventKey.new()
	ev.physical_keycode = key
	InputMap.action_add_event(action, ev)


func add_score(points: int) -> void:
	score += points
	score_changed.emit(score)


func finish() -> void:
	if score > best:
		best = score
		var cfg := ConfigFile.new()
		cfg.set_value("game", "best", best)
		cfg.save(SAVE_PATH)


func reset() -> void:
	score = 0
	score_changed.emit(score)
```

player.gd:
```gdscript
extends CharacterBody2D

@export var speed := 320.0
@export var jump_velocity := -760.0
var gravity: float = ProjectSettings.get_setting("physics/2d/default_gravity")


func _physics_process(delta: float) -> void:
	if not is_on_floor():
		velocity.y += gravity * delta
	if Input.is_action_just_pressed("jump") and is_on_floor():
		velocity.y = jump_velocity
	velocity.x = Input.get_axis("move_left", "move_right") * speed
	move_and_slide()
	position.x = clampf(position.x, 24.0, 696.0)
```

coin.gd:
```gdscript
extends Area2D

@export var points := 1


func _ready() -> void:
	body_entered.connect(_on_body_entered)


func _on_body_entered(body: Node2D) -> void:
	if body.is_in_group("player"):
		get_node("/root/Game").add_score(points)
		queue_free()
```

main.gd (the game: spawns coins, HUD, touch buttons, 30-second round, game over, self-test):
```gdscript
extends Node2D

const COIN := preload("res://coin.tscn")
const ROUND_SECONDS := 30.0

# the autoload, reached by its path: a bare "Game" fails in --check-only and in tool scripts
@onready var game: Node = get_node("/root/Game")
@onready var player: CharacterBody2D = $Player
@onready var score_label: Label = $HUD/Score
@onready var message: Label = $HUD/Message
@onready var restart: Button = $HUD/Restart
@onready var spawn_timer: Timer = $SpawnTimer
var time_left := ROUND_SECONDS
var playing := true


func _ready() -> void:
	player.add_to_group("player")
	game.reset()
	game.score_changed.connect(_on_score_changed)
	spawn_timer.timeout.connect(_spawn_coin)
	restart.pressed.connect(func() -> void: get_tree().reload_current_scene())
	# touch buttons press the same actions as the keys
	_hold($HUD/Left, "move_left")
	_hold($HUD/Right, "move_right")
	_hold($HUD/Jump, "jump")
	message.hide()
	restart.hide()
	_on_score_changed(0)
	if "--autotest" in OS.get_cmdline_user_args():
		_autotest()


func _hold(button: Button, action: String) -> void:
	button.button_down.connect(func() -> void: Input.action_press(action))
	button.button_up.connect(func() -> void: Input.action_release(action))


func _process(delta: float) -> void:
	if not playing:
		return
	time_left -= delta
	if time_left <= 0.0:
		_game_over()


func _spawn_coin() -> void:
	var coin := COIN.instantiate()
	coin.position = Vector2(randf_range(60.0, 660.0), randf_range(600.0, 920.0))
	add_child(coin)


func _on_score_changed(value: int) -> void:
	score_label.text = "Score %d   Best %d" % [value, game.best]


func _game_over() -> void:
	playing = false
	spawn_timer.stop()
	game.finish()
	message.text = "Time up! Score %d" % game.score
	message.show()
	restart.show()


func _autotest() -> void:
	# a quick check the studio can run headless: walk right, jump, collect a coin placed in the way
	var coin := COIN.instantiate()
	coin.position = player.position + Vector2(120, 0)
	add_child(coin)
	Input.action_press("move_right")
	await get_tree().create_timer(1.0).timeout
	Input.action_release("move_right")
	Input.action_press("jump")
	await get_tree().physics_frame
	Input.action_release("jump")
	await get_tree().create_timer(1.0).timeout
	print("AUTOTEST score=%d on_floor=%s x=%d" % [game.score, player.is_on_floor(), int(player.position.x)])
	get_tree().quit(0 if game.score >= 1 else 1)
```

## 4. Scenes: build them with a tool script

Writing .tscn files by hand is where most mistakes happen. Build the scenes with a script that creates the nodes and saves them, the same way the editor saves them. build.gd for the example:
```gdscript
extends SceneTree
## Builds coin.tscn and main.tscn the way the editor would save them. Run: godot --headless --path P --script res://build.gd


var failed := false


func script_at(path: String) -> Script:
	# a script with an error loads as null and the scene would be saved without it: stop instead
	var s: Script = load(path)
	if s == null:
		push_error("cannot load " + path)
		failed = true
	return s


func own(node: Node, owner_node: Node) -> void:
	# the #1 rule: a node is saved in the .tscn only when its owner is the scene's root
	for child in node.get_children():
		child.owner = owner_node
		own(child, owner_node)


func box(size: Vector2, color: Color) -> ColorRect:
	var r := ColorRect.new()
	r.size = size
	r.position = -size / 2.0
	r.color = color
	return r


func shape(size: Vector2) -> CollisionShape2D:
	var s := CollisionShape2D.new()
	var rect := RectangleShape2D.new()
	rect.size = size
	s.shape = rect
	return s


func save(root: Node, path: String) -> bool:
	own(root, root)
	var packed := PackedScene.new()
	var err := packed.pack(root)
	if err == OK:
		err = ResourceSaver.save(packed, path)
	print("SAVED " if err == OK else "FAILED ", path, " ", err)
	root.free()
	return err == OK


func _init() -> void:
	var ok := true
	# coin.tscn
	var coin := Area2D.new()
	coin.name = "Coin"
	coin.set_script(script_at("res://coin.gd"))
	var cs := shape(Vector2(36, 36)); cs.name = "Shape"; coin.add_child(cs)
	var cb := box(Vector2(36, 36), Color("ffd54f")); cb.name = "Look"; coin.add_child(cb)
	ok = save(coin, "res://coin.tscn") and ok
	# main.tscn
	var main := Node2D.new()
	main.name = "Main"
	main.set_script(script_at("res://main.gd"))
	var bg := ColorRect.new(); bg.name = "Sky"; bg.size = Vector2(720, 1280); bg.color = Color("1e2a38"); main.add_child(bg)
	# the controls get their own strip under the ground, so they never cover the player
	var pad := ColorRect.new(); pad.name = "Pad"; pad.position = Vector2(0, 1040); pad.size = Vector2(720, 240); pad.color = Color("141c26"); main.add_child(pad)
	var ground := StaticBody2D.new(); ground.name = "Ground"; ground.position = Vector2(360, 1000)
	var gs := shape(Vector2(720, 80)); gs.name = "Shape"; ground.add_child(gs)
	var gl := box(Vector2(720, 80), Color("3e7d4a")); gl.name = "Look"; ground.add_child(gl)
	main.add_child(ground)
	var player := CharacterBody2D.new(); player.name = "Player"; player.position = Vector2(200, 900)
	player.set_script(script_at("res://player.gd"))
	var ps := shape(Vector2(48, 72)); ps.name = "Shape"; player.add_child(ps)
	var pl := box(Vector2(48, 72), Color("4fc3f7")); pl.name = "Look"; player.add_child(pl)
	main.add_child(player)
	var timer := Timer.new(); timer.name = "SpawnTimer"; timer.wait_time = 1.2; timer.autostart = true; main.add_child(timer)
	var hud := CanvasLayer.new(); hud.name = "HUD"; main.add_child(hud)
	var score := Label.new(); score.name = "Score"; score.position = Vector2(24, 24); score.add_theme_font_size_override("font_size", 36); hud.add_child(score)
	var msg := Label.new(); msg.name = "Message"; msg.position = Vector2(140, 520); msg.add_theme_font_size_override("font_size", 48); hud.add_child(msg)
	var again := Button.new(); again.name = "Restart"; again.text = "Play again"; again.position = Vector2(260, 620); again.size = Vector2(200, 80); hud.add_child(again)
	for b in [["Left", "<", 24], ["Right", ">", 184], ["Jump", "Jump", 536]]:
		var btn := Button.new(); btn.name = b[0]; btn.text = b[1]
		btn.position = Vector2(b[2], 1105); btn.size = Vector2(150, 110)
		btn.add_theme_font_size_override("font_size", 40)
		hud.add_child(btn)
	ok = save(main, "res://main.tscn") and ok
	if failed:
		print("FAILED: a script did not load, the scenes are not usable")
	quit(0 if ok and not failed else 1)
```
Run it: `studio_godot` with args `--script res://build.gd`, project `coin-runner`, timeout 120. It must print `SAVED` for each scene and no `FAILED`.

The rules this script follows. Each one fixes a real failure:
- **Every node under the root needs `owner = root`**, or it is silently left out of the saved scene. Call `own()` before packing.
- **Write the .gd files first, then build.** A script with an error loads as null, and the scene would be saved without it (no error at save time). `script_at()` stops the build instead.
- A tool script must end with `quit()`. If it crashes before `quit()`, Godot keeps running until the timeout, so keep the timeout small.
- Signals are connected in the scripts' `_ready()` (as in main.gd), not in the build script, because a signal connected in a tool script is not saved.
- Change a scene by editing build.gd and running it again. Do not patch the .tscn by hand.

If you must write a .tscn by hand, copy the format Godot itself writes:
```
[gd_scene format=3]

[ext_resource type="Script" path="res://player.gd" id="1_a"]

[sub_resource type="RectangleShape2D" id="RectangleShape2D_a"]
size = Vector2(48, 72)

[node name="Main" type="Node2D"]

[node name="Player" type="CharacterBody2D" parent="."]
position = Vector2(200, 1080)
script = ExtResource("1_a")

[node name="Shape" type="CollisionShape2D" parent="Player"]
shape = SubResource("RectangleShape2D_a")
```
In that format:
- The root node has no `parent`.
- Direct children use `parent="."`; deeper nodes use a path such as `parent="Player"` or `parent="HUD/Buttons"`.
- Every id is declared once, above where it is used.
- An instanced scene is declared as `[ext_resource type="PackedScene" path="res://coin.tscn" id="2_b"]` and placed with `[node name="Coin" parent="." instance=ExtResource("2_b")]`.

## 5. GDScript 4 essentials

- **Autoloads: reach them by path.** Write `get_node("/root/Game")`, for example `@onready var game: Node = get_node("/root/Game")`. The bare name `Game` works when the game runs, but it fails with "Identifier not found" in `--check-only` and in tool scripts, so your checks would fail.
- `@export var speed := 320.0`, `@onready var label: Label = $HUD/Score`, `signal died(points: int)`, `died.emit(5)`.
- Connect signals with `button.pressed.connect(_on_pressed)` or a lambda: `func() -> void: ...`.
- Movement: set `velocity`, then call `move_and_slide()` with no arguments. Use `is_on_floor()` for jumping. Gravity is `ProjectSettings.get_setting("physics/2d/default_gravity")`.
- Waiting: `await get_tree().create_timer(1.0).timeout`. Next physics step: `await get_tree().physics_frame`.
- Scenes:
  - instance with `preload("res://coin.tscn").instantiate()` and then `add_child()`;
  - switch with `get_tree().change_scene_to_file("res://menu.tscn")`;
  - restart with `get_tree().reload_current_scene()`.
- Groups: `add_to_group("enemies")`, `get_tree().get_nodes_in_group("enemies")`, `body.is_in_group("player")`.
- Collisions:
  - Area2D: `body_entered.connect(...)`;
  - CharacterBody2D: after `move_and_slide()`, loop over `get_slide_collision(i)` for `i` in `get_slide_collision_count()`.
- Random: `randf_range(a, b)`, `randi_range(a, b)`, `[1, 2, 3].pick_random()`. No `randomize()` call is needed.
- Saving on the phone (`user://`):
  - `ConfigFile`, as in game.gd;
  - or `FileAccess.open("user://save.json", FileAccess.WRITE)` with `JSON.stringify(data)`, read back with `JSON.parse_string(text)`.
- Text: `"Score %d" % score`, `"%s: %d" % [name, n]`, `str(x)`.
- Types: prefer typed code. `:=` only works when the type is known; `get_node()` returns `Node`, so write `var p: CharacterBody2D = $Player`.
- Every script starts with `extends <NodeType>`, matching the node it sits on.

## 6. Input on phones

- The input actions are added in game.gd (`InputMap.add_action` and `action_add_event`), so project.godot needs no input section.
- Keys are for testing on a computer. On a phone, Buttons call `Input.action_press` / `Input.action_release`, as in `_hold()` in main.gd. Touches act as mouse clicks on Buttons by default.
- For tap or drag gameplay, handle `InputEventScreenTouch` / `InputEventScreenDrag` in `_unhandled_input(event)`. Use `event.position` in screen pixels.
- Place buttons in a CanvasLayer (the HUD) so the camera does not move them. Make them big, at least 110 px, and away from the screen edges.

## 7. Check and test (do all of these)

1. Check each script: `--check-only --script res://player.gd` (timeout 120). Good prints nothing; a mistake prints `Parse Error` with the line. Check main scripts after build.gd ran, because they preload scenes.
2. Build the scenes: `--script res://build.gd`.
3. Import once after adding or changing assets (images, sounds, .glb), and always before the first run or export: `--import` (timeout 300).
4. Self-test: `--fixed-fps 60 --quit-after 900 -- --autotest` (timeout 300).
   - `--fixed-fps 60` makes game time run like a real phone. Without it, headless frames fly by and physics barely moves.
   - `--quit-after N` stops after N frames (600 = 10 s of game time).
   - Words after `--` reach the game in `OS.get_cmdline_user_args()`.
   - The example prints `AUTOTEST score=1 ...` and quits with code 0 on success. Give every game a small self-test like it: press actions, wait, print the result, quit with 0 or 1.
5. Plain run: `--fixed-fps 60 --quit-after 600` must print no errors.
6. Look at it: take a screenshot (skill godot-editor, section 6) and send it to the user. Tested: the Coin Runner screenshot shows the HUD at the top, the player on the ground and the buttons below the ground.

## 8. Export an APK

One command on the studio builds the whole APK: `aura-apk`. Run `studio_shell` with the command `aura-apk coin-runner`, output `~/aura-studio/out/coin-runner.apk` and timeout 900. The user gets the APK in the chat. Tested on the studio: Coin Runner built in about 10 seconds (27 MB).

What it does, in order:
1. checks the studio's APK kit (Java 17, the Android SDK, Godot's export templates, the debug key);
2. turns on `textures/vram_compression/import_etc2_astc=true` in project.godot (Android needs it);
3. adds an Android preset to export_presets.cfg when there is none (package `com.aura.<folder>`);
4. imports the project (`--import`);
5. runs the game for 5 seconds and stops if it prints `SCRIPT ERROR`, `Parse Error` or `Failed to load script`;
6. exports; when Godot asks for a missing "Android SDK package", it adds it and exports again;
7. checks the APK (AndroidManifest.xml, classes.dex, the engine for arm64-v8a, the game's files) and verifies its signature;
8. replaces the old APK only with a good one, and leaves no `.idsig` file.

Its last line is one of:
- `AURA_APK_OK path=... size=... package=... version=1.0(1) mode=debug abis=arm64-v8a min_sdk=24 target_sdk=36 signer=...`
- `AURA_APK_FAILED <why>`, with the errors above it. Fix what it names and run it again. Never send an APK after a FAILED line.

Ways to run it:
- `aura-apk <project>`: a debug APK, signed with the studio's debug key. It installs on any phone that allows "install unknown apps".
- `aura-apk <project> release`: a release APK (smaller and faster). It is signed with the studio's own release key, made once in `~/aura-studio/keys`. Every update of a published game must be signed with the same key: tell the user to keep that folder. Never put the key or its `release.pass` in the chat or in a repository unless the user asks for them. If the preset names a keystore of its own, that one is used.
- `aura-apk <project> debug ~/aura-studio/out/other-name.apk`: another file name (give the same path as output).
- `AURA_APK_CHECK=0 aura-apk <project>`: skips the 5-second run. Use it only for a game that cannot run headless, and tell the user it was not run.

Set your own package name and version in export_presets.cfg before the first build. This preset is tested; use lower case for package/unique_name, like com.yourname.gamename:
```ini
[preset.0]

name="Android"
platform="Android"
runnable=true
export_filter="all_resources"
include_filter=""
exclude_filter=""
export_path="../../out/coin-runner.apk"

[preset.0.options]

gradle_build/use_gradle_build=false
architectures/arm64-v8a=true
architectures/armeabi-v7a=false
package/unique_name="com.example.coinrunner"
package/name="Coin Runner"
version/code=1
version/name="1.0"
screen/immersive_mode=true
```
- A new version of the game: raise `version/code` by 1 and set `version/name`, or the phone refuses to update it.
- If the output says the APK kit is not set up, tell the user to open Settings > Headless Blender & Godot Studio, turn on APK export and run the setup.
- The same by hand, for a closer look at an error: `studio_godot` with `--import`, then `--export-debug "Android" ~/aura-studio/out/coin-runner.apk` (timeout 900).
- A Play Store upload needs an AAB, which needs a Gradle build: see the godot-ads skill for what a Gradle build needs.

## 9. Godot 3 habits that break in Godot 4

| Godot 3 | Godot 4 |
|---|---|
| `KinematicBody2D`, `move_and_slide(velocity)` | `CharacterBody2D`, set `velocity`, then `move_and_slide()` |
| `export var`, `onready var`, `tool` | `@export var`, `@onready var`, `@tool` |
| `yield(get_tree().create_timer(1), "timeout")` | `await get_tree().create_timer(1).timeout` |
| `connect("pressed", self, "_on")` | `pressed.connect(_on)` |
| `instance()` | `instantiate()` |
| `change_scene("res://x.tscn")` | `change_scene_to_file("res://x.tscn")` |
| `Spatial`, `Sprite`, `Position2D` | `Node3D`, `Sprite2D`, `Marker2D` |
| `File`, `Directory` | `FileAccess`, `DirAccess` |
| `rand_range`, `stepify`, `deg2rad` | `randf_range`, `snapped`, `deg_to_rad` |
| `OS.get_ticks_msec()` | `Time.get_ticks_msec()` |
| `.empty()` | `.is_empty()` |
| `setget` | `var x: int: set = _set_x` (or a `set(value):` block) |

## 10. 3D games

- Nodes:
  - `Node3D` root;
  - `Camera3D`;
  - `DirectionalLight3D`;
  - `WorldEnvironment` with an `Environment` (`background_mode = Environment.BG_COLOR`);
  - models as scenes (`load("res://models/car_taxi.gltf").instantiate()`), from `aura-game add` or Blender; `BoxMesh` and the like only for things nobody looks at;
  - `CharacterBody3D` + `CollisionShape3D` (`CapsuleShape3D`);
  - `StaticBody3D` floors.
- Gravity is `ProjectSettings.get_setting("physics/3d/default_gravity")`. Godot is Y-up and 1 unit = 1 metre.
- Models from Blender:
  1. Copy the .glb into the project, for example `res://models/tree.glb`.
  2. Run `--import`.
  3. Use it with `load("res://models/tree.glb").instantiate()`, or as `instance=ExtResource(...)` with type "PackedScene" in a scene.
  4. Its animations are in the AnimationPlayer inside it: `$Tree/AnimationPlayer.play("Sway")`. Tested: a Blender model with two actions shows the animations "Sway" and "Swing".
- Keep phones in mind: `renderer/rendering_method="mobile"` (as in the example), few lights, low-poly models, textures up to 1024 px.

## 11. Sound, images, fonts

- Put files in the project (`res://sounds/hit.ogg`, `res://art/ship.png`) and run `--import` before using them.
- Play sounds with an `AudioStreamPlayer` node: `$Hit.stream = preload("res://sounds/hit.ogg")`, `$Hit.play()`. The studio has no speakers, which is fine.
- Draw images with `Sprite2D` (`texture = preload("res://art/ship.png")`).
- 3D models: `aura-game add` (section 2b). The studio cannot download art from most other websites: draw 2D art with `_draw()` or as PNGs in code (skill godot-editor, section 2), or make models in Blender.

## 12. When you finish

- Send the APK (the `output` of `aura-apk`), plus a screenshot of the game, and a 3D model or a preview image if you made one.
- Tell the user in a few lines: how to install it, the controls, what the game does, and what could come next.
- Keep the project folder. The next change starts from it: edit, check, build, test, export.
