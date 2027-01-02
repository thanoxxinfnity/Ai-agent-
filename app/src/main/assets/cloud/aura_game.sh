#!/usr/bin/env bash
# aura-game: the empty frame of a new Godot game, real models to fill it with, and a test player. Runs on the 3D studio.
#
#   aura-game new <project> ["Title"]            an empty frame (menu, touch buttons, end screen, sounds, test); the game itself you write
#   aura-game real find <word> [models|textures|hdris]     scanned, realistic models, surfaces and skies (Poly Haven, CC0)
#   aura-game real add <project> <name>... [tris=8000]     puts them into the project (res://real/<name>/), made light enough for a phone
#   aura-game world <project> town|park [person or dinosaur]...     a whole realistic world: a town with streets at every angle, or a wild
#                                                island with dinosaurs; real people, light, sounds and the screen around it. You write the game
#   aura-game free find <word>                   thousands of free realistic models: cars, houses, trees, animals, machines, props (CC0)
#   aura-game free get <project> <name> height=1.8|long=4.5 [tris=5000] [turn=90]     one of them in real metres, light enough for a phone
#   aura-game packs                              cartoon model packs (only for a cartoon look)
#   aura-game models <pack> [word]               the models in a pack
#   aura-game add <project> <pack> <model>...    copies models into the project (res://models/<pack>/) and prints their sizes and animations
#   aura-game example <kind>                     code to read and learn from: city racing platformer shooter adventure
#   aura-game look <project> [seconds] [hold=forward,left] [level=2]     six pictures of the game while it is played, on one sheet
#   aura-game fresh <project>                    is it a game of its own, or an older one under a new name?
#   aura-game test <project>                     fresh, then a test player presses every button and plays; says what is broken (any Godot game)
#
# No finished game is handed out here: a game whose code comes from an example or from an older project is refused, also by aura-apk.
# Model packs come from public repositories, each tied to one commit: Kenney's starter kits (code MIT, models and sounds CC0) and the
# KayKit packs by Kay Lousberg (CC0). The worlds come from kits/ of the app's own repository. They are kept in ~/aura-studio/kits. The last line is AURA_GAME_OK or AURA_GAME_FAILED.
AURA_GAME_VERSION=7
set -u
S="$HOME/aura-studio"; KITS="$S/kits"; export PATH="$S/bin:$PATH"
say() { echo "[game] $*"; }
fail() { echo "AURA_GAME_FAILED $*"; exit 1; }
usage() { sed -n '4,17p' "$0" | sed 's/^#  *//'; }

PACKS="racing-kit|KenneyNL/Starter-Kit-Racing|2f2e5f2646dda89cb21d4e8539bab60c6e955dc8|models|trucks, a motorcycle, race track pieces, tents, forest
platformer-kit|KenneyNL/Starter-Kit-3D-Platformer|3fa8a04b1c01ab23db43123d4ce814a34c3fc7f0|models|a little robot hero, platforms, coin, flag, bricks, clouds
shooter-kit|KenneyNL/Starter-Kit-FPS|185fd2326d74a5cf858cffc616f87cf9696f9cc0|models|blasters, flying robots, platforms, walls
city|KayKit-Game-Assets/KayKit-City-Builder-Bits|63976910ca04d16f0fc531b9c614244be8128713|gltf|houses, roads, cars, street lights, traffic lights, bushes, benches
heroes|KayKit-Game-Assets/KayKit-Character-Pack-Adventures-1.0|672074b73ba276876a19e8816ecdc5241817ab47|gltf|Knight, Barbarian, Mage, Rogue with 76 animations each, and their weapons
skeletons|KayKit-Game-Assets/KayKit-Character-Pack-Skeletons-1.0|15b62b9bad122f72926c10fb14d622c73819fa54|gltf|four skeleton enemies with animations, and their weapons
dungeon|KayKit-Game-Assets/KayKit-Dungeon-Remastered-1.0|b0ca9bd96a8072ab36a3a5464f00ed1e06a16d07|gltf|walls, floors, stairs, torches, chests, barrels, tables, banners, coins, keys
medieval|KayKit-Game-Assets/KayKit-Medieval-Hexagon-Pack-1.0|84fa4e91af6a88989be7c99e0891cede11f2ca38|gltf|hexagon tiles, castles, houses, mills, trees, rocks, mountains
space|KayKit-Game-Assets/KayKit-Space-Base-Bits-1.0|6dfbcac9927d06283752c4defd4882cfe0d29666|gltf|space base modules, landing pads, rover, solar panels, terrain
halloween|KayKit-Game-Assets/KayKit-Halloween-Bits-1.0|6dc69bf6b2fa766a985754f35ec6a0324090e6c6|gltf|graves, crypt, pumpkins, dead trees, fences, lanterns
restaurant|KayKit-Game-Assets/KayKit-Restaurant-Bits-1.0|153c8a7535b48237854cb54ff6890679f8c574d1|gltf|kitchen counters, stoves, food, plates, tables
furniture|KayKit-Game-Assets/KayKit-Furniture-Bits-1.0|96d5930a8dbdb363409bbc2d3341718b00e17c9c|gltf|beds, sofas, shelves, lamps, tables, chairs"

row() { echo "$PACKS" | grep -m1 "^$1|" || true; }

# puts a pack in ~/aura-studio/kits and prints its folder
kit() {
  local r repo sha d t; r="$(row "$1")"; [ -n "$r" ] || { echo "there is no pack '$1' (see: aura-game packs)" >&2; return 1; }
  repo="$(echo "$r" | cut -d'|' -f2)"; sha="$(echo "$r" | cut -d'|' -f3)"; d="$KITS/$1-${sha:0:8}"
  if [ ! -f "$d/.done" ]; then
    echo "[game] fetching the pack $1 (once)..." >&2
    mkdir -p "$KITS"; t="$(mktemp -d "$KITS/.new-XXXXXX")" || return 1
    local only=(); [ "$(echo "$r" | cut -d'|' -f4)" = gltf ] && only=(--wildcards '*/gltf/*' '*LICENSE*')
    if ! curl -fsSL --retry 3 --connect-timeout 20 --max-time 600 "https://codeload.github.com/$repo/tar.gz/$sha" | tar -xz --strip-components=1 -C "$t" "${only[@]}"; then
      echo "the pack $1 could not be fetched from github.com" >&2; return 1
    fi
    touch "$t/.done"; mv "$t" "$d" 2>/dev/null || [ -f "$d/.done" ] || return 1
  fi
  echo "$d"
}

files() { find "$1" \( -name '*.glb' -o -name '*.gltf' \) -not -path '*/.godot/*' | sort; }
plain() { basename "$1" | sed -E 's/\.(gltf\.glb|glb|gltf)$//'; }

# copies one model with everything it needs into a folder
take() { local s; s="$(dirname "$1")"; mkdir -p "$2"; cp -f "$1" "$2/"; [ -f "${1%.gltf}.bin" ] && cp -f "${1%.gltf}.bin" "$2/"
  case "$1" in *.glb) [ -d "$s/Textures" ] && cp -rf "$s/Textures" "$2/";; *) cp -f "$s"/*.png "$2/" 2>/dev/null;; esac; return 0; }

project() { case "$1" in *[!A-Za-z0-9_-]*|"") fail "a project name has letters, digits, - and _ only";; esac; P="$S/projects/$1"; }

measure() {
  local w="$S/work/measure"; mkdir -p "$w"; printf 'config_version=5\n' >"$w/project.godot"
  cat >"$w/measure.gd" <<'GD'
extends SceneTree
func box(n: Node, t: Transform3D, o: Array):
	var x: Transform3D = t * n.transform if n is Node3D else t
	if n is MeshInstance3D and n.mesh:
		var b: AABB = x * n.mesh.get_aabb(); o[0] = b if o[0] == null else o[0].merge(b)
	for c in n.get_children(): box(c, x, o)
func _init():
	for f in OS.get_cmdline_user_args():
		var d := GLTFDocument.new(); var s := GLTFState.new()
		if d.append_from_file(f, s) != OK: continue
		var n := d.generate_scene(s); var o := [null]; box(n, Transform3D.IDENTITY, o)
		var a := n.find_children("*", "AnimationPlayer"); var b: AABB = o[0] if o[0] != null else AABB()
		print("MODEL ", f.get_file(), "  size ", b.size.snapped(Vector3.ONE * 0.01), "  lowest corner ", b.position.snapped(Vector3.ONE * 0.01), ("  animations: " + ", ".join(a[0].get_animation_list())) if a else "")
		n.free()
	quit()
GD
  timeout 120 godot --headless --path "$w" --script measure.gd -- "$@" 2>/dev/null | grep '^MODEL ' | cut -c7-
}

# a picture of the running game; the words after the seconds go to the game (see game/shell.gd)
look() {
  local p="$S/projects/$1" secs="$2" d="$S/work/shot-$1"; shift 2
  command -v xvfb-run >/dev/null 2>&1 || { say "no picture: xvfb-run is not installed on the studio"; return 1; }
  mkdir -p "$d"; rm -f "$d"/f*.png "$d"/f*.wav
  timeout 900 godot --headless --path "$p" --import >/dev/null 2>&1
  cat >"$d/eye.gd" <<'GD'
extends SceneTree
# plays the project's own first scene; of all pictures only six are drawn (each after one to warm up), the rest of the time the game just runs
var dir := ""; var all := 90; var n := 0; var due := 1
func _initialize():
	for a in OS.get_cmdline_user_args():
		if a.begins_with("eye="): dir = a.substr(4)
		if a.begins_with("frames="): all = int(a.substr(7))
	change_scene_to_file(ProjectSettings.get_setting("application/run/main_scene"))
func _process(_d) -> bool:
	n += 1; var at := maxi(12 + 3 * due, all * due / 6)
	if n == at + 1: root.get_texture().get_image().save_png("%s/f%d.png" % [dir, due]); due += 1
	root.scaling_3d_scale = 1.0 if n == at else 0.25
	RenderingServer.render_loop_enabled = n < 12 or n >= at - 1 and n <= at     # the sky needs a few pictures before its light is there
	return due > 6
GD
  timeout 420 xvfb-run -a -s "-screen 0 2400x2400x24" godot --path "$p" --rendering-driver opengl3 --rendering-method gl_compatibility --resolution 960x540 --audio-driver Dummy \
    --fixed-fps 15 -s "$d/eye.gd" -- play "$@" "eye=$d" "frames=$((secs * 15))" >"$S/work/look-$(basename "$p").log" 2>&1
  grep -E 'SCRIPT ERROR|Parse Error|Compile Error|Failed to load' -A2 "$S/work/look-$(basename "$p").log" | head -20
  local last n all pick=() i; all="$(ls "$d"/f*.png 2>/dev/null)"; last="$(echo "$all" | tail -1)"; [ -n "$last" ] || { say "no picture could be taken"; return 1; }
  n="$(echo "$all" | wc -l)"; for i in 1 2 3 4 5 6; do pick+=("$(echo "$all" | sed -n "$((n * i / 6 > 0 ? n * i / 6 : 1))p")"); done
  mkdir -p "$S/out"; cp -f "$last" "$S/out/$(basename "$p")-play.png"
  cat >"$d/sheet.gd" <<'GD'
extends SceneTree
func _init():
	var a := OS.get_cmdline_user_args(); var one := Image.load_from_file(a[1]); var w := 640; var h := maxi(1, one.get_height() * w / one.get_width())
	var out := Image.create(w * 2, h * 3, false, Image.FORMAT_RGB8)
	var before: Image; var black := 0; var moves := 0
	for i in 6:
		var p := Image.load_from_file(a[i + 1]); p.convert(Image.FORMAT_RGB8); p.resize(w, h); out.blit_rect(p, Rect2i(0, 0, w, h), Vector2i(i % 2 * w, i / 2 * h))
		# what numbers can see: a black screen, and a game that stands still
		p.resize(64, 36); var dark := 0; var diff := 0.0
		for y in 36:
			for x in 64:
				var c := p.get_pixel(x, y); dark += int(maxf(c.r, maxf(c.g, c.b)) < 0.07)
				if before: var b := before.get_pixel(x, y); diff += absf(c.r - b.r) + absf(c.g - b.g) + absf(c.b - b.b)
		black += int(dark > 64 * 36 * 0.55)
		if i > 0 and diff / (64 * 36 * 3) > 0.004: moves = i
		before = p
	out.save_png(a[0])
	if black >= 3: print("SEE WARNING: ", black, " of 6 pictures are mostly black. Give the world a sky, light and fog, a ground that goes on to the horizon, and turn the camera to what matters.")
	if moves < 4: print("SEE WARNING: after picture ", moves + 1, " nothing changes any more: the game ended, froze, or the hero stands still. Look why; the first ten seconds must be safe for a new player.")
	quit()
GD
  timeout 60 godot --headless --script "$d/sheet.gd" -- "$S/out/$(basename "$p")-play.tmp.png" "${pick[@]}" 2>/dev/null | grep '^SEE ' | cut -c5-
  [ -s "$S/out/$(basename "$p")-play.tmp.png" ] && mv -f "$S/out/$(basename "$p")-play.tmp.png" "$S/out/$(basename "$p")-play.png"
  rm -f "$d"/f*.png "$d"/f*.wav
  say "six pictures from $secs seconds of play, on one sheet: $S/out/$(basename "$p")-play.png"
}

wavs() {
  python3 -I - "$1" <<'PY'
import math, random, struct, sys, wave
R = 22050
def put(name, parts):
    n = int(R * max(a + d for a, d, *_ in parts)); out = [0.0] * n
    for at, long, f0, f1, vol, noise in parts:
        ph = 0.0
        for i in range(int(R * long)):
            k = i / (R * long); ph += 2 * math.pi * (f0 + (f1 - f0) * k) / R; j = int(R * at) + i
            if j < n: out[j] += vol * (1 - k) ** 1.6 * min(1, i / 90) * (random.uniform(-1, 1) if noise else math.sin(ph) + 0.3 * math.sin(2 * ph))
    with wave.open("%s/%s.wav" % (sys.argv[1], name), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, v)) * 30000)) for v in out))
random.seed(3)
put("click", [(0, .07, 700, 500, .4, False)])
put("pick", [(0, .1, 520, 640, .4, False), (.08, .16, 780, 900, .4, False)])
put("win", [(i * .12, .4, f, f, .32, False) for i, f in enumerate((523, 659, 784, 1047))])
put("lose", [(i * .2, .45, f, f * .92, .35, False) for i, f in enumerate((392, 330, 262))])
put("swing", [(0, .16, 0, 0, .3, True)])
PY
}

kit_gd() { case "$1" in
shell) cat <<'GD'
extends CanvasLayer
## The frame around the game (autoload "Shell"): start menu, pause, end screen, touch controls, sounds, best result and level.
## It adds res://game/rules.gd to the running scene; the rules say what the controls are (PAD), and call goal(), score(), win(), lose().

## The look comes from LOOK in the rules: {ink, tint, font, round, size}. Give every game its own.
var LOOK: Dictionary = load("res://game/rules.gd").get_script_constant_map().get("LOOK", {})
var INK: Color = LOOK.get("ink", Color(0.09, 0.1, 0.16))
var TINT: Color = LOOK.get("tint", Color(1, 0.72, 0.2))

var running := false
var level := 1
var best := 0
var rules: Node
var title := str(ProjectSettings.get_setting("application/config/name"))

var _scene: Node
var _ours := true
var _direct := false
var _auto := false      # test pictures without "hold=": somebody plays, so the pictures show movement
var _test := false
var _hold: PackedStringArray = []
var _save := ConfigFile.new()
var _pads := Control.new()
var _goal := Label.new()
var _score := Label.new()
var _big := Label.new()
var _pause := Button.new()
var _panel := PanelContainer.new()
var _box := VBoxContainer.new()
var _stick := -1
var _from := Vector2.ZERO
var _at := Vector2.ZERO
var _look := -1
var _held := {}
var _font: Font

func _ready():
	layer = 50
	process_mode = Node.PROCESS_MODE_ALWAYS
	for p in [LOOK.get("font", ""), "res://game/font.ttf"]: if _font == null and p != "" and ResourceLoader.exists(p): _font = load(p)
	if _save.load("user://save.cfg") == OK:
		level = _save.get_value("game", "level", 1); best = _save.get_value("game", "best", 0)
	for a in OS.get_cmdline_user_args():     # "-- play hold=forward,left level=2" starts at once and holds keys: for test pictures
		if a == "play": _direct = true; _auto = not OS.get_cmdline_user_args().has("still")
		if a == "test" and ResourceLoader.exists("res://game/test.gd"): _test = true; add_child(load("res://game/test.gd").new())
		if a.begins_with("hold="): _hold = a.substr(5).split(",")
		if a.begins_with("level="): level = int(a.substr(6))
	_pads.set_anchors_preset(Control.PRESET_FULL_RECT); _pads.mouse_filter = Control.MOUSE_FILTER_IGNORE; _pads.draw.connect(_draw_pads); add_child(_pads)
	_label(_goal, 26, HORIZONTAL_ALIGNMENT_LEFT); _goal.position = Vector2(28, 20); add_child(_goal)
	_label(_score, 38, HORIZONTAL_ALIGNMENT_CENTER); _score.set_anchors_and_offsets_preset(Control.PRESET_CENTER_TOP); _score.grow_horizontal = Control.GROW_DIRECTION_BOTH; _score.offset_top = 14; add_child(_score)
	_label(_big, 110, HORIZONTAL_ALIGNMENT_CENTER); _big.set_anchors_and_offsets_preset(Control.PRESET_CENTER); _big.grow_horizontal = Control.GROW_DIRECTION_BOTH; _big.grow_vertical = Control.GROW_DIRECTION_BOTH; add_child(_big)
	_button(_pause, "II", Color(1, 1, 1, 0.85), INK); _pause.custom_minimum_size = Vector2(72, 64); _pause.set_anchors_and_offsets_preset(Control.PRESET_TOP_RIGHT)
	_pause.offset_left = -108; _pause.offset_right = -32; _pause.offset_top = 18; _pause.offset_bottom = 82; _pause.pressed.connect(func(): show_panel("Paused", "", [["Resume", _resume], ["Restart", again], ["Main Menu", menu]])); add_child(_pause)
	var s := StyleBoxFlat.new(); s.bg_color = Color(INK, 0.86); s.set_corner_radius_all(int(LOOK.get("round", 26))); s.set_content_margin_all(38)
	_panel.add_theme_stylebox_override("panel", s); _panel.set_anchors_and_offsets_preset(Control.PRESET_CENTER)
	_panel.grow_horizontal = Control.GROW_DIRECTION_BOTH; _panel.grow_vertical = Control.GROW_DIRECTION_BOTH; add_child(_panel)
	_box.add_theme_constant_override("separation", 16); _panel.add_child(_box); _panel.hide()

func _label(l: Label, size: int, align: int):
	l.add_theme_font_size_override("font_size", size); l.add_theme_color_override("font_outline_color", INK); l.add_theme_constant_override("outline_size", max(8, size / 6))
	if _font: l.add_theme_font_override("font", _font)
	l.horizontal_alignment = align as HorizontalAlignment; l.mouse_filter = Control.MOUSE_FILTER_IGNORE

func _button(b: Button, text: String, back: Color, ink: Color):
	b.text = text; b.focus_mode = Control.FOCUS_NONE; b.custom_minimum_size = Vector2(340, 78)
	if _font: b.add_theme_font_override("font", _font)
	b.add_theme_font_size_override("font_size", 32)
	for c in ["font_color", "font_hover_color", "font_pressed_color"]: b.add_theme_color_override(c, ink)
	for n in ["normal", "hover", "pressed"]:
		var s := StyleBoxFlat.new(); s.bg_color = back.darkened(0.15) if n == "pressed" else back; s.set_corner_radius_all(int(LOOK.get("round", 26))); s.border_width_bottom = 6; s.border_color = back.darkened(0.3); b.add_theme_stylebox_override(n, s)

## What the rules use

func goal(text: String): _goal.text = text; _place()
func score(text: String): _score.text = text; _place()

## the goal stands left of the score; where that is too narrow (a phone held upright) it goes under it
func _place():
	var wide := get_viewport().get_visible_rect().size.x; var left := (wide - _score.get_minimum_size().x) / 2 - 56
	var beside := _score.text == "" or left >= minf(300, _goal.get_theme_font("font").get_string_size(_goal.text, 0, -1, 26).x + 12)
	_goal.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART; _goal.position = Vector2(28, 20 if beside else 82)
	_goal.size = Vector2(minf(left, 560) if beside and _score.text != "" else wide - 160, 10)

## a big word in the middle for a moment (3, 2, 1, GO)
func flash(text: String, seconds := 0.8):
	_big.text = text; _big.modulate.a = 1.0
	create_tween().tween_property(_big, "modulate:a", 0.0, seconds)

func sound(name: String, db := 0.0):
	var f := "res://sounds/%s.ogg" % name
	if not ResourceLoader.exists(f): f = "res://sounds/%s.wav" % name
	if not ResourceLoader.exists(f): return
	var p := AudioStreamPlayer.new(); p.stream = load(f); p.volume_db = db; add_child(p); p.finished.connect(p.queue_free); p.play()

## points counts for the best result; the next level opens
func win(text: String, points := 0):
	if not running: return
	sound("win"); level += 1; _end(LOOK.get("won", "Objective Complete"), text, points, "Next Level")

func lose(text: String, points := 0):
	if not running: return
	sound("lose"); _end(LOOK.get("lost", "Game Over"), text, points, "Restart")

## The screens

func _end(head: String, text: String, points: int, go: String):
	running = false; best = maxi(best, points); _save.set_value("game", "level", level); _save.set_value("game", "best", best)
	if not _test: _save.save("user://save.cfg")
	if best > 0: text += "\nBest: %d" % best
	show_panel(head, text, [[go, again], ["Main Menu", menu]])

func menu(): _direct = false; _reload()
func again(): _direct = true; _reload()
func _reload(): running = false; _ours = true; _release(); get_tree().paused = false; get_tree().reload_current_scene()
func _resume(): _panel.hide(); running = true; get_tree().paused = false

func show_panel(head: String, text: String, buttons: Array):
	running = false; get_tree().paused = true; _release()
	for c in _box.get_children(): _box.remove_child(c); c.queue_free()
	for t in [[head, 62], [text, 28]]:
		if t[0] == "": continue
		var l := Label.new(); _label(l, t[1], HORIZONTAL_ALIGNMENT_CENTER); l.text = t[0]; _box.add_child(l)
	for i in buttons.size():
		var b := Button.new(); _button(b, buttons[i][0], TINT if i == 0 else Color(1, 1, 1, 0.92), INK); b.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		b.pressed.connect(func(): sound("click"); buttons[i][1].call()); _box.add_child(b)
	_panel.reset_size(); _panel.show()

func _play():
	_panel.hide(); running = true; get_tree().paused = false
	if rules.has_method("begin"): rules.begin()

func _process(_d):
	var now := get_tree().current_scene
	if now and now != _scene:
		var fell := running and not _ours
		_scene = now; _ours = false; _goal.text = ""; _score.text = ""
		rules = load("res://game/rules.gd").new(); rules.name = "Rules"; now.add_child(rules)
		_keys(); rules.process_mode = Node.PROCESS_MODE_PAUSABLE
		if fell: lose("You fell")
		elif _direct: _play()
		else: show_panel(title, "%s\nLevel %d" % [rules.ABOUT, level], [["Play", _play]])
	if running:
		for a in _hold: Input.action_press(a)
		if _auto and _hold.is_empty() and Engine.get_process_frames() % 12 == 0:
			var keys := _actions(); var n := Engine.get_process_frames() / 12
			for a in keys: Input.action_release(a)
			for i in keys.size(): if keys[i] in ["forward", "up"] and n % 6 < 5 or keys[i] not in ["forward", "up", "back", "down", "left", "right"] and n % 4 < 2 or keys[i] in ["left", "right"] and (n / 3 + i) % 5 == 0: Input.action_press(keys[i])
	_pads.visible = running; _pause.visible = running; _pads.queue_redraw()

## Touch controls: PAD = {stick = [left, right, up, down], steer = [left, right], buttons = [[text, action], ...], look = true}

func _keys():
	var keys := {left = KEY_LEFT, right = KEY_RIGHT, up = KEY_UP, down = KEY_DOWN, forward = KEY_UP, back = KEY_DOWN, jump = KEY_SPACE, attack = KEY_SPACE, dodge = KEY_SHIFT}
	for a in _actions():
		if not InputMap.has_action(a):
			InputMap.add_action(a)
			if a in keys: var e := InputEventKey.new(); e.physical_keycode = keys[a]; InputMap.action_add_event(a, e)

func _actions() -> Array:
	return rules.PAD.get("stick", []) + rules.PAD.get("steer", []) + rules.PAD.get("buttons", []).map(func(b): return b[1])

func _spots() -> Array:      # [text, action, centre, radius]
	var s := _pads.size; var o := []; var bs: Array = rules.PAD.get("buttons", []); var places := [Vector2(120, 130), Vector2(290, 105), Vector2(130, 300), Vector2(300, 265)]
	for i in bs.size(): o.append([bs[i][0], bs[i][1], s - places[i], 82.0 if i == 0 else 66.0])
	var st: Array = rules.PAD.get("steer", [])
	if st: o.append(["<", st[0], Vector2(120, s.y - 125), 82.0]); o.append([">", st[1], Vector2(310, s.y - 125), 82.0])
	return o

func _input(e):
	if not running or not rules: return
	if e is InputEventScreenTouch:
		if not e.pressed:
			if e.index == _stick: _stick = -1; _push(Vector2.ZERO)
			if e.index == _look: _look = -1
			if e.index in _held: Input.action_release(_held[e.index]); _held.erase(e.index)
			return
		for b in _spots():
			if e.position.distance_to(b[2]) < b[3] * 1.2: _held[e.index] = b[1]; Input.action_press(b[1]); return
		if rules.PAD.has("stick") and e.position.x < _pads.size.x * 0.45 and _stick < 0: _stick = e.index; _from = e.position; _at = e.position
		elif rules.PAD.get("look", false): _look = e.index
	elif e is InputEventScreenDrag:
		if e.index == _stick: _at = e.position; _push((_at - _from).limit_length(95) / 95)
		elif e.index == _look and rules.has_method("look"): rules.look(e.relative)
		elif e.index in _held and rules.PAD.has("steer"):      # the thumb slides from one steering button to the other
			for b in _spots():
				if e.position.distance_to(b[2]) < b[3] and b[1] != _held[e.index] and b[1] in rules.PAD.steer and _held[e.index] in rules.PAD.steer:
					Input.action_release(_held[e.index]); _held[e.index] = b[1]; Input.action_press(b[1])

func _push(v: Vector2):
	var st: Array = rules.PAD.stick
	for p in [[st[0], -v.x], [st[1], v.x], [st[2], -v.y], [st[3], v.y]]:
		if p[1] > 0.12: Input.action_press(p[0], p[1])
		else: Input.action_release(p[0])

func _release():
	_stick = -1; _look = -1; _held.clear()
	if rules and is_instance_valid(rules): for a in _actions(): if InputMap.has_action(a): Input.action_release(a)

func _draw_pads():
	if not running or not is_instance_valid(rules): return
	var f: Font = _font if _font else ThemeDB.fallback_font
	for b in _spots():
		var on := Input.is_action_pressed(b[1])
		_pads.draw_circle(b[2], b[3], Color(INK, 0.35 if not on else 0.6)); _pads.draw_arc(b[2], b[3], 0, TAU, 48, Color(1, 1, 1, 0.75), 4.0, true)
		if b[0] in ["<", ">"]:
			var k := -1.0 if b[0] == "<" else 1.0
			_pads.draw_colored_polygon(PackedVector2Array([b[2] + Vector2(34 * k, 0), b[2] + Vector2(-20 * k, -32), b[2] + Vector2(-20 * k, 32)]), Color(1, 1, 1, 0.95))
		else:
			var w := f.get_string_size(b[0], HORIZONTAL_ALIGNMENT_CENTER, -1, 28).x; var z := clampi(int(28 * (b[3] * 2 - 22) / maxf(w, 1)), 15, 28); w *= z / 28.0      # long words stay inside the circle
			_pads.draw_string(f, b[2] + Vector2(-w / 2, z * 0.36), b[0], HORIZONTAL_ALIGNMENT_LEFT, -1, z, Color.WHITE)
	if rules.PAD.has("stick"):
		var c := _from if _stick >= 0 else Vector2(175, _pads.size.y - 165)
		var k := c + ((_at - _from).limit_length(95) if _stick >= 0 else Vector2.ZERO)
		_pads.draw_circle(c, 105, Color(INK, 0.28)); _pads.draw_arc(c, 105, 0, TAU, 48, Color(1, 1, 1, 0.6), 4.0, true); _pads.draw_circle(k, 48, Color(1, 1, 1, 0.8))
GD
;;
frame) cat <<'GD'
extends Node3D
## The game. This is only an empty frame: design the game for what the user asked, then write its world, movement, camera, goal and
## levels here (split it into more files when it grows). Delete the line EMPTY_FRAME when a real game is there.
const EMPTY_FRAME := true
const ABOUT := "One line: what the player does and why"
const PAD := {stick = ["left", "right", "up", "down"], buttons = [["Action", "act"]], look = true}      # or steer = ["left", "right"]; up to 4 buttons
const LOOK := {ink = Color("@INK@"), tint = Color("@TINT@"), round = @ROUND@}      # choose colours, font = "res://...", won and lost texts that fit this game

var player: CharacterBody3D      # keep the name: the test player follows it

func _ready(): pass            # build the place: ground, light, sky, things, player, camera
func begin(): pass             # Play was tapped
func look(_v: Vector2): pass   # a finger drags over the right side: turn the camera
func _physics_process(_delta): pass      # move, then Shell.score("..."), Shell.goal("..."), Shell.win("...", points), Shell.lose("...", points)
GD
;;
real) cat <<'GD'
class_name Real
## Puts scanned things of "aura-game real add" into the world. Sizes are metres; the scans are true to size.

## the sky lights everything; sun: the angles of the sunlight, choose them so that it comes from where the sun stands in the picture
static func sky(parent: Node, name: String, sun := Vector3(-40, 30, 0), light := 1.3, fog := 0.0006) -> DirectionalLight3D:
	var m := PanoramaSkyMaterial.new(); m.panorama = load("res://real/%s/%s.hdr" % [name, name]); var s := Sky.new(); s.sky_material = m
	var e := Environment.new(); e.background_mode = Environment.BG_SKY; e.sky = s; e.ambient_light_source = Environment.AMBIENT_SOURCE_SKY; e.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	e.tonemap_mode = Environment.TONE_MAPPER_ACES; e.tonemap_white = 6.0; e.tonemap_exposure = 1.5; e.glow_enabled = true; e.glow_hdr_threshold = 1.2; e.glow_intensity = 0.4
	e.fog_enabled = fog > 0; e.fog_density = fog; e.fog_aerial_perspective = 0.8; e.fog_sky_affect = 0.0
	var w := WorldEnvironment.new(); w.environment = e; parent.add_child(w)
	var d := DirectionalLight3D.new(); d.rotation_degrees = sun; d.light_energy = light; d.light_color = Color(1, 0.95, 0.87); d.shadow_enabled = true; d.directional_shadow_max_distance = 70; d.shadow_blur = 1.5; parent.add_child(d)
	return d

## a scanned surface for ground, walls, roads: one picture covers so many metres, without seams on any shape
static func surface(name: String, metres := 2.0, tint := Color.WHITE) -> ORMMaterial3D:
	var m := ORMMaterial3D.new(); var at := "res://real/%s/" % name
	m.albedo_texture = load(at + "color.jpg"); m.albedo_color = tint
	if ResourceLoader.exists(at + "normal.jpg"): m.normal_enabled = true; m.normal_texture = load(at + "normal.jpg")
	if ResourceLoader.exists(at + "arm.jpg"): m.orm_texture = load(at + "arm.jpg")
	m.uv1_triplanar = true; m.uv1_world_triplanar = true; m.uv1_scale = Vector3.ONE / metres; m.texture_filter = BaseMaterial3D.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS_ANISOTROPIC
	return m

static func _file(name: String) -> String:
	for f in ResourceLoader.list_directory("res://real/" + name): if f.ends_with(".gltf"): return "res://real/%s/%s" % [name, f]
	return ""

## one scanned model, solid by default
static func put(parent: Node, name: String, at: Vector3, angle := 0.0, size := 1.0, solid := true) -> Node3D:
	var n: Node3D = load(_file(name)).instantiate(); n.position = at; n.rotation_degrees.y = angle; n.scale = Vector3.ONE * size; parent.add_child(n)
	if solid: for m in n.find_children("*", "MeshInstance3D", true, false): m.create_convex_collision()
	return n

## hundreds of the same model (stones, plants, trees) at the cost of a few: spots are the places, sizes lie between small and big
static func scatter(parent: Node, name: String, spots: Array[Vector3], small := 0.8, big := 1.3, seed := 1, far := 90.0) -> void:
	var n: Node3D = load(_file(name)).instantiate(); var rng := RandomNumberGenerator.new(); rng.seed = seed; var turns: Array[Transform3D] = []
	for p in spots: turns.append(Transform3D(Basis(Vector3.UP, rng.randf() * TAU).scaled(Vector3.ONE * rng.randf_range(small, big)), p))
	for m: MeshInstance3D in n.find_children("*", "MeshInstance3D", true, false):
		var own := m.transform; var up := m.get_parent()
		while up is Node3D: own = up.transform * own; up = up.get_parent()
		var q := MultiMesh.new(); q.transform_format = MultiMesh.TRANSFORM_3D; q.mesh = m.mesh; q.instance_count = turns.size()
		for i in turns.size(): q.set_instance_transform(i, turns[i] * own)
		var o := MultiMeshInstance3D.new(); o.multimesh = q; o.visibility_range_end = 0.0 if far <= 0 else far * 3; parent.add_child(o)
	n.free()
GD
;;
city) cat <<'GD'
extends Node3D
## A town to drive in: streets, houses, parks, traffic, and passengers who want to get somewhere. The town is built from the numbers below.
const ABOUT := "Take passengers where they want to go"
const PAD := {steer = ["left", "right"], buttons = [["Gas", "forward"], ["Brake", "back"]]}
const CAR := "car_taxi"         # car_sedan, car_hatchback, car_police, car_stationwagon or your own model in models/
const TRAFFIC := ["car_sedan", "car_hatchback", "car_police", "car_stationwagon"]
const BLOCKS := 4               # blocks along each side
const SEED := 7                 # another number, another town
const SECONDS := 75.0           # time at the start; each ride adds RIDE_SECONDS
const RIDE_SECONDS := 22.0
const RIDES := 4                # rides on level 1; each level asks for one more
const TOP_SPEED := 24.0
const K := 5.0                  # the models are small: 1 unit becomes 5 metres
const TILE := 2.0 * K
const LANE := 0.24 * TILE
const FLOOR := 0.05 * K
const PEOPLE := ["Rogue", "Mage", "Barbarian"]

var rng := RandomNumberGenerator.new()
var car := CharacterBody3D.new()
var body: Node3D
var camera := Camera3D.new()
var arrow := MeshInstance3D.new()
var ring := MeshInstance3D.new()
var person: Node3D
var traffic: Array[Dictionary] = []
var speed := 0.0
var turn := 0.0
var time := SECONDS
var rides := 0
var money := 0
var riding := false
var target := Vector3.ZERO
var engine := AudioStreamPlayer.new()

func model(name: String, at: Vector3, angle := 0.0, k := K, parent: Node = self) -> Node3D:
	var n: Node3D = load("res://models/%s" % name).instantiate(); n.scale = Vector3.ONE * k; n.position = at; n.rotation_degrees.y = angle; parent.add_child(n); return n

func solid(at: Vector3, size: Vector3):
	var b := StaticBody3D.new(); var c := CollisionShape3D.new(); c.shape = BoxShape3D.new(); c.shape.size = size; b.position = at; b.add_child(c); add_child(b)

func spot(i: float, j: float) -> Vector3: return Vector3(i, 0, j) * TILE

func _ready():
	rng.seed = SEED
	var sun := DirectionalLight3D.new(); sun.rotation_degrees = Vector3(-48, 38, 0); sun.light_color = Color(1, 0.95, 0.85); sun.light_energy = 0.95; sun.shadow_enabled = true; sun.directional_shadow_max_distance = 110; add_child(sun)
	var env := Environment.new(); var sky := Sky.new(); var m := ProceduralSkyMaterial.new(); m.sky_top_color = Color(0.25, 0.55, 0.95); m.sky_horizon_color = Color(0.8, 0.9, 1); m.ground_horizon_color = Color(0.8, 0.9, 1); m.ground_bottom_color = Color(0.45, 0.6, 0.45)
	sky.sky_material = m; env.background_mode = Environment.BG_SKY; env.sky = sky; env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; env.ambient_light_color = Color(0.72, 0.8, 0.95); env.ambient_light_energy = 0.55; env.reflected_light_source = Environment.REFLECTION_SOURCE_DISABLED; env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env.fog_enabled = true; env.fog_light_color = Color(0.8, 0.9, 1); env.fog_density = 0.0008; env.fog_sky_affect = 0.0
	var we := WorldEnvironment.new(); we.environment = env; add_child(we)
	var grass := MeshInstance3D.new(); grass.mesh = PlaneMesh.new(); grass.mesh.size = Vector2.ONE * 900; var gm := StandardMaterial3D.new(); gm.albedo_color = Color(0.43, 0.68, 0.36); gm.roughness = 1; grass.material_override = gm; grass.position.y = -0.05; add_child(grass)
	var end := BLOCKS * 3
	solid(Vector3(end * TILE / 2, FLOOR - 1, end * TILE / 2), Vector3(end * TILE + 90, 2, end * TILE + 90))
	for i in range(-1, end + 2):
		for j in range(-1, end + 2): _tile(i, j, end)
	for s in [-1, 1]:      # nobody leaves the town
		solid(spot(end / 2.0 + s * (end / 2.0 + 0.6), end / 2.0) + Vector3.UP * 5, Vector3(1, 10, end * TILE + 20)); solid(spot(end / 2.0, end / 2.0 + s * (end / 2.0 + 0.6)) + Vector3.UP * 5, Vector3(end * TILE + 20, 10, 1))
	_cars(); _me(); _next()

## roads run on every third row and column; the four tiles between them are a block
func _tile(i: int, j: int, end: int):
	var out := i < 0 or j < 0 or i > end or j > end; var a := posmod(i, 3) == 0 and not out; var b := posmod(j, 3) == 0 and not out; var p := spot(i, j)
	if a and b:
		var e := [i == 0, i == end, j == 0, j == end]
		if (e[0] or e[1]) and (e[2] or e[3]): model("road_corner_curved.gltf", p, 90 if e[0] and e[2] else 0 if e[1] and e[2] else 180 if e[0] else 270)
		elif true in e: model("road_tsplit.gltf", p, 0 if e[0] else 180 if e[1] else 270 if e[2] else 90)
		else: model("road_junction.gltf", p); model("trafficlight_B.gltf", p + Vector3(1, 0.02, 1) * TILE * 0.42 + Vector3.UP * FLOOR, 180)
	elif a or b:
		var c := posmod(i if b else j, 3) == 1 and rng.randf() < 0.4
		model("road_straight_crossing.gltf" if c else "road_straight.gltf", p, 90 if b else 0)
		var side := (Vector3(1, 0, 0) if a else Vector3(0, 0, 1)) * TILE * 0.44 * (1 if rng.randf() < 0.5 else -1)
		var lamp := model("streetlight.gltf", p + side + Vector3.UP * FLOOR); lamp.rotation.y = atan2(side.z, -side.x) + PI
	else:
		if out and rng.randf() < 0.15: return
		var face := 0.0      # the front looks at the street next to it
		if posmod(j, 3) == 1: face = 180.0
		if out: face = 0.0 if j < 0 else 180.0 if j > end else 90.0 if i < 0 else 270.0
		if rng.randf() < 0.16 and not out: _park(p)
		else: model("building_%s.gltf" % "ABCDEFGH"[rng.randi() % 8], p, face); solid(p + Vector3(0, 6, 0), Vector3(TILE * 0.86, 12, TILE * 0.86))

func _park(p: Vector3):
	model("base.gltf", p)
	var g := MeshInstance3D.new(); g.mesh = BoxMesh.new(); g.mesh.size = Vector3(TILE * 0.84, 0.12, TILE * 0.84); var m := StandardMaterial3D.new(); m.albedo_color = Color(0.4, 0.7, 0.33); g.material_override = m; g.position = p + Vector3.UP * 0.5; add_child(g)
	for n in 5: var t := model("bush.gltf", p + Vector3(rng.randf_range(-3.4, 3.4), 0.5, rng.randf_range(-3.4, 3.4)), rng.randf() * 360, rng.randf_range(6, 12)); solid(t.position + Vector3.UP, Vector3(0.8, 2, 0.8))
	model("bench.gltf", p + Vector3(0, 0.5, 0), 90 * rng.randi_range(0, 3), 7)

func _wheels(n: Node3D, way: float):
	for w in n.find_children("*wheel*", "Node3D", true, false): w.rotate_object_local(Vector3.RIGHT, way / 0.3)

## each car drives round one block, on its own side of the street
func _cars():
	for i in BLOCKS:
		for j in BLOCKS:
			if rng.randf() < 0.3: continue
			var o := spot(i * 3, j * 3); var n := LANE; var f := 3 * TILE - LANE; var way := [Vector3(n, 0, n), Vector3(f, 0, n), Vector3(f, 0, f), Vector3(n, 0, f)].map(func(v): return o + v + Vector3.UP * FLOOR)
			var b := AnimatableBody3D.new(); b.sync_to_physics = false; var c := CollisionShape3D.new(); c.shape = BoxShape3D.new(); c.shape.size = Vector3(2, 1.8, 4.6); c.position.y = 1; b.add_child(c); add_child(b)
			model(TRAFFIC[rng.randi() % TRAFFIC.size()] + ".gltf", Vector3.UP * 0.3, 0, K, b)
			b.position = way[0].lerp(way[1], 0.5); traffic.append({node = b, way = way, to = 1, speed = 0.0, top = rng.randf_range(6, 9)}); b.look_at(way[1], Vector3.UP, true)

func _me():
	var c := CollisionShape3D.new(); c.shape = CapsuleShape3D.new(); c.shape.radius = 1.05; c.shape.height = 4.6; c.rotation_degrees.x = 90; c.position.y = 1.25; car.add_child(c)
	body = model(CAR + ".gltf", Vector3.UP * 0.3, 0, K, car); car.position = spot(3, 4) + Vector3(-LANE, FLOOR, 0); car.motion_mode = CharacterBody3D.MOTION_MODE_FLOATING; add_child(car)
	add_child(camera); camera.fov = 70; camera.far = 500; camera.make_current()
	var glow := StandardMaterial3D.new(); glow.albedo_color = Color(1, 0.75, 0.1); glow.emission_enabled = true; glow.emission = Color(1, 0.6, 0); glow.emission_energy_multiplier = 0.6
	arrow.mesh = PrismMesh.new(); arrow.mesh.size = Vector3(1.3, 1.8, 0.35); arrow.material_override = glow; arrow.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(arrow)
	var see := glow.duplicate(); see.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA; see.albedo_color.a = 0.4; see.cull_mode = BaseMaterial3D.CULL_DISABLED
	ring.mesh = CylinderMesh.new(); ring.mesh.top_radius = 3.4; ring.mesh.bottom_radius = 3.4; ring.mesh.height = 5; ring.mesh.cap_top = false; ring.mesh.cap_bottom = false; ring.material_override = see; ring.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(ring)
	if ResourceLoader.exists("res://sounds/engine.ogg"): engine.stream = load("res://sounds/engine.ogg"); engine.volume_db = -16; add_child(engine); engine.finished.connect(engine.play)
	_view(1.0)

func begin(): engine.play(); Shell.flash("GO!")

## the next place: a passenger who waits, or where the passenger wants to go
func _next():
	var old := target
	while target.distance_to(old) < 35 or target.distance_to(car.position) < 25:
		var i := rng.randi_range(0, BLOCKS); var j := rng.randi_range(0, BLOCKS * 3); if j % 3 == 0: j += 1 if j < BLOCKS * 3 else -1
		target = spot(i * 3, j) if rng.randf() < 0.5 else spot(j, i * 3)
	ring.position = target + Vector3.UP * 2.4
	if person: person.queue_free(); person = null
	if not riding:
		var side := Vector3(1, 0, 0) if posmod(roundi(target.x / TILE), 3) == 0 else Vector3(0, 0, 1)
		person = model("people/%s.glb" % PEOPLE[rng.randi() % PEOPLE.size()], target + side * TILE * 0.43 + Vector3.UP * FLOOR * 2, 0, 0.95); person.look_at(target + Vector3.UP * FLOOR * 2, Vector3.UP, true)
		for n in person.find_children("*", "Node3D", true, false): if n.get_parent() is BoneAttachment3D and n.get_parent().name.begins_with("handslot"): n.hide()
		var a: AnimationPlayer = person.find_children("*", "AnimationPlayer")[0]; a.get_animation("Cheer").loop_mode = Animation.LOOP_LINEAR; a.play("Cheer")

func _view(k: float):
	var f := car.basis.z
	camera.position = camera.position.lerp(car.position - f * 9.5 + Vector3.UP * 4.6, k)
	var seat := car.position + Vector3.UP * 1.6; var h := get_world_3d().direct_space_state.intersect_ray(PhysicsRayQueryParameters3D.create(seat, camera.position, 0xFFFFFFFF, [car.get_rid()]))
	if h: camera.position = h.position + (seat - h.position).limit_length(0.5)      # a wall in between: in front of it, never inside
	camera.look_at(car.position + f * 6 + Vector3.UP * 1.2); camera.fov = 66 + absf(speed) * 0.5

func _physics_process(delta):
	time -= delta
	var gas := Input.get_axis("back", "forward"); var top := TOP_SPEED if gas > 0 else 8.0
	speed = move_toward(speed, gas * top, (14.0 if gas * speed >= 0 else 34.0) * delta) if gas else move_toward(speed, 0, 7 * delta)
	turn = lerpf(turn, Input.get_axis("right", "left"), 1 - exp(-8 * delta))
	car.rotate_y(turn * 1.9 * delta * clampf(speed / 7, -1, 1))
	car.velocity = car.basis.z * speed; car.move_and_slide(); car.position.y = FLOOR
	if car.get_slide_collision_count():
		var hit := absf(speed) - Vector2(car.velocity.x, car.velocity.z).length()
		if hit > 5: Shell.sound("impact", -4)
		speed = signf(speed) * minf(absf(speed), Vector2(car.velocity.x, car.velocity.z).length() + 1)
	_wheels(body, speed * delta * 0.2); body.rotation.z = turn * speed * 0.004; body.rotation.x = lerpf(body.rotation.x, -gas * 0.03, 0.1)
	engine.pitch_scale = 0.6 + absf(speed) / TOP_SPEED * 1.5
	for t in traffic: _drive(t, delta)
	_view(1 - exp(-6 * delta))
	var away := target - car.position; away.y = 0
	arrow.position = car.position + Vector3.UP * 4.2; if away.length() > 0.5: arrow.look_at(arrow.position + away, Vector3.UP); arrow.rotate_object_local(Vector3.RIGHT, -PI / 2); ring.rotate_y(delta)
	var want := RIDES + Shell.level - 1
	Shell.score("%d" % ceili(maxf(time, 0))); Shell.goal("Rides %d/%d\n%d coins\n%s %d m" % [rides, want, money, "To" if riding else "Pick up", int(away.length())])
	if away.length() < 5.5 and absf(speed) < 7:
		riding = not riding
		if riding: Shell.sound("pick"); Shell.flash("Let's go!")
		else: rides += 1; money += 20 + int(time / 5); time += RIDE_SECONDS; Shell.sound("coin"); Shell.flash("+%d" % (20 + int(time / 5)))
		if rides >= want: Shell.win("%d rides, %d coins" % [rides, money], money); return
		_next()
	if time <= 0: Shell.lose("The time is up after %d rides" % rides, money)

func _drive(t: Dictionary, delta: float):
	var n: Node3D = t.node; var to: Vector3 = t.way[t.to] - n.position; var f := n.basis.z
	var free := true
	for o in traffic.map(func(x): return x.node) + [car]:
		if o == n: continue
		var d: Vector3 = o.position - n.position
		if d.length() < 9 and d.dot(f) > 0 and absf(d.dot(n.basis.x)) < 2.2: free = false
	t.speed = move_toward(t.speed, (t.top if to.length() > 8 else 4.5) if free else 0.0, (6 if free else 20) * delta)
	if to.length() < 2.5: t.to = (t.to + 1) % 4
	n.rotation.y = rotate_toward(n.rotation.y, atan2(to.x, to.z), t.speed * 0.45 * delta); n.position += n.basis.z * t.speed * delta; _wheels(n, t.speed * delta * 0.2)
GD
;;
racing) cat <<'GD'
extends Node
## Race against three trucks on the track drawn in the GridMap of scenes/main.tscn. Change the track there, the rest follows it.
const ABOUT := "Win the race: 3 laps, 3 rivals"
const PAD := {steer = ["left", "right"], buttons = [["Gas", "forward"], ["Brake", "back"]]}
const LAPS := 3
const RIVAL_SPEED := 6.6       # metres a second on level 1; each level adds LEVEL_SPEED
const LEVEL_SPEED := 0.4
const TRACK := [3, 4, 5, 6]     # the items of the mesh library that are road

var path := Curve3D.new()
var size := 0.0
var car: Node3D
var camera := Camera3D.new()
var rivals: Array[Dictionary] = []
var bodies: Array[RID] = []
var done := 0.0
var last := 0.0
var time := 0.0
var go := false

func _ready():
	var main := get_parent(); car = main.get_node("Vehicle")
	_trace(main.get_node("GridMap"))
	var env: Environment = main.get_node("Environment").environment; env.glow_enabled = false; env.background_mode = Environment.BG_COLOR; env.background_color = Color(0.55, 0.8, 0.98)
	last = path.get_closest_offset(car.position)
	var i := 0
	for n in ["vehicle-truck-red", "vehicle-truck-green", "vehicle-truck-purple"]:
		var t: Node3D = main.get_node(n); var b := AnimatableBody3D.new(); var c := CollisionShape3D.new(); c.shape = BoxShape3D.new(); c.shape.size = Vector3(0.9, 1, 1.5); c.position.y = 0.5
		b.sync_to_physics = false; b.collision_layer = 9; b.add_child(c); t.add_child(b); bodies.append(b.get_rid())
		rivals.append({node = t, at = last + 1.5 + i * 2.2, from = last, side = [-1.3, 1.3, -1.3][i], speed = RIVAL_SPEED + Shell.level * LEVEL_SPEED - i * 0.35}); i += 1
	add_child(camera); camera.fov = 68; camera.make_current()
	_place(0.0); _follow(1.0); car.set_physics_process(false)

## walks the road from the cell under the car, all the way round
func _trace(map: GridMap):
	var cells := map.get_used_cells().filter(func(c): return map.get_cell_item(c) in TRACK)
	var pos := func(c): return map.to_global(map.map_to_local(c))
	var here: Vector3i = cells[0]
	for c in cells: if pos.call(c).distance_to(car.position) < pos.call(here).distance_to(car.position): here = c
	var way := [here]; var dir := Vector3i(0, 0, 1)
	while way.size() <= cells.size():
		var next = null
		for d in [dir, Vector3i(dir.z, 0, dir.x), Vector3i(-dir.z, 0, -dir.x)]:
			if here + d in cells and (not (here + d) in way or here + d == way[0]): next = d; break
		if next == null or here + next == way[0]: break
		here += next; dir = next; way.append(here)
	var n := way.size()
	for i in n + 1:
		var p: Vector3 = pos.call(way[i % n]); var h: Vector3 = (pos.call(way[(i + 1) % n]) - pos.call(way[(i - 1 + n) % n])) / 5.5
		p.y = 0; h.y = 0; path.add_point(p, -h, h)
	size = path.get_baked_length()

func begin():
	for w in ["3", "2", "1"]: Shell.flash(w); Shell.sound("click"); await get_tree().create_timer(0.8, false).timeout
	Shell.flash("GO!"); Shell.sound("win"); go = true; car.set_physics_process(true)

func _place(delta: float):
	for r in rivals:
		r.at += r.speed * delta
		var a := path.sample_baked(fposmod(r.at, size)); var f := (path.sample_baked(fposmod(r.at + 1.2, size)) - a).normalized()
		var p: Vector3 = a + Vector3(-f.z, 0, f.x) * r.side
		var q := PhysicsRayQueryParameters3D.create(p + Vector3.UP * 4, p + Vector3.DOWN * 3, 1); q.exclude = bodies; var hit := car.get_world_3d().direct_space_state.intersect_ray(q) if delta > 0 else {}
		p.y = lerpf(r.node.position.y, hit.position.y, 0.3) if hit else r.node.position.y if delta > 0 else -0.15
		r.node.position = p; r.node.rotation.y = lerp_angle(r.node.rotation.y, atan2(f.x, f.z), 0.15 if delta > 0 else 1.0)
		for w in r.node.find_children("wheel*", "Node3D", true, false): w.rotation.x += r.speed * delta * 3

func _follow(k: float):
	var m: Node3D = car.get_node("Container"); var b := m.global_basis.z; b.y = 0; b = b.normalized()
	camera.global_position = camera.global_position.lerp(m.global_position - b * 4.6 + Vector3.UP * 2.3, k)
	camera.look_at(m.global_position + b * 3.0 + Vector3.UP * 0.4)

func _physics_process(delta):
	_follow(1 - exp(-7 * delta))
	if not go: return
	time += delta; _place(delta)
	var here := path.get_closest_offset(car.get_node("Container").global_position); var d := wrapf(here - last, -size / 2, size / 2)
	if absf(d) < size / 6: done += d
	last = here
	var ahead := rivals.filter(func(r): return r.at - r.from > done).size(); var lap := clampi(int(done / size) + 1, 1, LAPS)
	Shell.score("Lap %d/%d" % [lap, LAPS]); Shell.goal("Place %d/%d\n%d:%04.1f" % [ahead + 1, rivals.size() + 1, int(time) / 60, fmod(time, 60)])
	if done >= size * LAPS:
		if ahead == 0: Shell.win("First place in %.1f seconds" % time, int(10000 / time))
		else: Shell.lose("Place %d. The first one wins the race." % (ahead + 1))
GD
;;
platformer) cat <<'GD'
extends Node
## Collect every coin of scenes/main.tscn, then reach the flag, before the time is up. New places and coins go into that scene.
const ABOUT := "Collect all coins, then reach the flag"
const PAD := {stick = ["move_left", "move_right", "move_forward", "move_back"], buttons = [["Jump", "jump"]], look = true}
const SECONDS := 150.0

var player: Node3D
var flag: Node3D
var view: Node3D
var coins := 0
var got := 0
var time := 0.0

func _ready():
	var main := get_parent(); player = main.get_node("Player"); view = main.get_node("View"); flag = main.get_node("World/flag")
	coins = main.get_node("World").get_children().filter(func(n): return n.name.begins_with("coin")).size()
	time = maxf(60, SECONDS - 10 * Shell.level)
	player.coin_collected.connect(func(n): got = n)

func look(v: Vector2): view.camera_rotation += Vector3(-v.y, -v.x, 0) * 0.25; view.camera_rotation.x = clampf(view.camera_rotation.x, -80, -10)

func _process(delta):
	if not player.is_inside_tree(): return
	time -= delta; Shell.score("%d" % ceili(maxf(time, 0)))
	Shell.goal("\n\nCoins %d/%d" % [got, coins] if got < coins else "\n\nNow to the flag!")
	if time <= 0: Shell.lose("The time is up", got * 10)
	elif got >= coins and player.global_position.distance_to(flag.global_position) < 2.2: Shell.win("All %d coins, %d seconds left" % [coins, int(time)], coins * 10 + int(time))
GD
;;
shooter) cat <<'GD'
extends Node
## Shoot every enemy of scenes/main.tscn. New enemies go under "Enemies" in that scene; each level makes them tougher.
const ABOUT := "Shoot down every robot"
const PAD := {stick = ["move_left", "move_right", "move_forward", "move_back"], buttons = [["Fire", "shoot"], ["Jump", "jump"], ["Swap", "weapon_toggle"]], look = true}

var player: Node3D
var enemies: Node
var all := 0
var time := 0.0

func _ready():
	player = get_parent().get_node("Player"); enemies = get_parent().get_node("Enemies"); all = enemies.get_child_count()
	for e in enemies.get_children(): e.health = 80 + 20 * Shell.level
	player.mouse_captured = false; Input.mouse_mode = Input.MOUSE_MODE_VISIBLE      # the finger looks around, not the mouse

func look(v: Vector2): player.handle_rotation(v.x * 1.8, v.y * 1.8, false)

func _process(delta):
	time += delta; var left := enemies.get_child_count()
	Shell.score("Robots %d/%d" % [all - left, all])
	if left == 0: Shell.win("All robots down in %d seconds" % int(time), int(5000 / maxf(time, 5)))
	elif player.health <= 0: Shell.lose("Your health is gone", (all - left) * 10)
GD
;;
adventure) cat <<'GD'
extends Node3D
## Sword fights in a dungeon: beat every skeleton, then open the golden chest. The dungeons are the maps below.
## . floor  P you  s skeleton  w strong skeleton  m mage  o coin  b barrels  t table  c column  C golden chest  (a space is rock)
const ABOUT := "Beat all skeletons, then open the golden chest"
const PAD := {stick = ["left", "right", "up", "down"], buttons = [["Hit", "attack"], ["Dodge", "dodge"]]}
const HERO := "Knight"           # Knight, Barbarian, Mage, Rogue
const WEAPONS := ["1H_Sword", "Round_Shield", "1H_Axe", "Barbarian_Round_Shield", "2H_Staff", "Knife"]
const MAPS := [
	["b.P.b   ", "..o..   ", "..s..  b", "..t..o.s", "  .. ..o", " cs.o...", " b..o.wC"],
	["P.o b.o ", "...s..s ", "c.o.c.. ", " ..  .. ", "b.s..w.o", "o....t.C"],
	["b.o.....b", ".s.c.c.s.", "o...P...o", ".w.c.c.w.", "b...m...b", "   ...   ", "  bs.sb  ", "  ..C..  "]]
const T := 4.0
const SPEED := 6.5
const WALLS := ["wall", "wall", "wall_cracked", "wall_arched", "wall_shelves", "wall_window_closed"]

var rng := RandomNumberGenerator.new()
var map: Array
var hero := CharacterBody3D.new()
var act: AnimationPlayer
var camera := Camera3D.new()
var foes: Array[Dictionary] = []
var coins: Array[Node3D] = []
var chest: Node3D
var hp := 100.0
var gold := 0
var busy := 0.0
var safe := 0.0
var shake := 0.0

func model(name: String, at: Vector3, angle := 0.0, parent: Node = self) -> Node3D:
	var n: Node3D = load("res://models/%s" % name).instantiate(); n.position = at; n.rotation_degrees.y = angle; parent.add_child(n); return n

func solid(at: Vector3, size: Vector3):
	var b := StaticBody3D.new(); var c := CollisionShape3D.new(); c.shape = BoxShape3D.new(); c.shape.size = size; b.position = at; b.add_child(c); add_child(b)

func cell(x: int, y: int) -> String:
	return map[y][x] if y >= 0 and y < map.size() and x >= 0 and x < map[y].length() else " "

func _ready():
	map = MAPS[(Shell.level - 1) % MAPS.size()]; rng.seed = Shell.level
	var env := Environment.new(); env.background_mode = Environment.BG_COLOR; env.background_color = Color(0.02, 0.02, 0.04); env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; env.ambient_light_color = Color(0.6, 0.62, 0.95); env.ambient_light_energy = 0.38
	env.glow_enabled = true; env.tonemap_mode = Environment.TONE_MAPPER_FILMIC; var we := WorldEnvironment.new(); we.environment = env; add_child(we)
	var moon := DirectionalLight3D.new(); moon.rotation_degrees = Vector3(-58, 28, 0); moon.light_color = Color(0.8, 0.85, 1); moon.light_energy = 0.5; moon.shadow_enabled = true; moon.directional_shadow_max_distance = 45; add_child(moon)
	solid(Vector3(20, -1, 20), Vector3(200, 2, 200))
	var lamps := 0
	for y in map.size():
		for x in map[y].length():
			var c := cell(x, y); if c == " ": continue
			var p := Vector3(x, 0, y) * T
			model("floor_tile_large.gltf.glb" if rng.randf() < 0.8 else "floor_tile_large_rocks.gltf.glb" if c == "." else "floor_dirt_large.gltf.glb", p, 90 * rng.randi_range(0, 3))
			for d in [[0, -1, 0], [-1, 0, 90], [1, 0, 270], [0, 1, 180]]:
				if cell(x + d[0], y + d[1]) != " ": continue
				var v := Vector3(d[0], 0, d[1]); solid(p + v * (T / 2 + 0.5) + Vector3.UP * 2, Vector3(T + 1 if d[1] else 1.0, 4, T + 1 if d[0] else 1.0))
				if d[1] == 1: model("barrier.gltf.glb", p + v * (T / 2 + 0.2)); continue      # low in front, so the room stays in view
				model(WALLS[rng.randi() % WALLS.size()] + ".gltf.glb", p + v * (T / 2 + 0.4), d[2])
				if d[1] == -1 and (x + y) % 2 == 0:
					model("torch_mounted.gltf.glb", p + v * (T / 2 - 0.15) + Vector3.UP * 2.3); lamps += 1
					var l := OmniLight3D.new(); l.position = p + v * (T / 2 - 0.9) + Vector3.UP * 3; l.light_color = Color(1, 0.6, 0.25); l.light_energy = 1.7; l.omni_range = 8; add_child(l)
				elif d[1] == -1 and rng.randf() < 0.6: model("banner_%s.gltf.glb" % ["red", "blue", "green"][rng.randi() % 3], p + v * (T / 2 + 0.35))
			match c:
				"P": _hero(p)
				"s": _foe("Skeleton_Minion", p, 40, 8)
				"w": _foe("Skeleton_Warrior", p, 90, 12)
				"m": _foe("Skeleton_Mage", p, 140, 15)
				"o": coins.append(model("coin.gltf.glb", p + Vector3.UP * 0.8)); coins[-1].scale = Vector3.ONE * 1.8
				"b": model(["barrel_large", "barrel_small_stack", "crates_stacked", "box_stacked"][rng.randi() % 4] + ".gltf.glb", p + Vector3(-0.5, 0.05, -0.5), rng.randf() * 90); solid(p + Vector3.UP, Vector3(2, 2, 2))
				"t": model("table_long_decorated_A.gltf.glb", p + Vector3.UP * 0.05, 90); solid(p + Vector3.UP * 0.5, Vector3(4, 1, 2))
				"c": model("pillar_decorated.gltf.glb", p).scale = Vector3.ONE * 0.6; solid(p + Vector3.UP * 2, Vector3(1.5, 4, 1.5))
				"C": chest = model("chest_gold.glb", p + Vector3.UP * 0.05); solid(p + Vector3.UP * 0.6, Vector3(1.7, 1.2, 1.4))
	add_child(camera); camera.fov = 50; camera.make_current(); _view(1.0)

func _figure(b: CharacterBody3D, name: String, p: Vector3) -> AnimationPlayer:
	var c := CollisionShape3D.new(); c.shape = CapsuleShape3D.new(); c.shape.radius = 0.55; c.shape.height = 2; c.position.y = 1; b.add_child(c); b.position = p + Vector3.UP * 0.05; add_child(b)
	var m := model("people/%s.glb" % name, Vector3.ZERO, 0, b); m.name = "Model"
	for n in m.find_children("*", "Node3D", true, false):
		if n.get_parent() is BoneAttachment3D and n.get_parent().name.begins_with("handslot"): n.visible = str(n.name) in WEAPONS
	var a: AnimationPlayer = m.find_children("*", "AnimationPlayer")[0]
	for w in ["Idle", "Running_A", "Walking_A", "Walking_D_Skeletons"]: if a.has_animation(w): a.get_animation(w).loop_mode = Animation.LOOP_LINEAR
	a.play("Idle"); return a

func _hero(p: Vector3): act = _figure(hero, HERO, p); hero.collision_layer = 2

func _foe(name: String, p: Vector3, life: int, bite: int):
	var b := CharacterBody3D.new(); b.collision_layer = 4; b.collision_mask = 5; var a := _figure(b, name, p); var hand := b.find_children("handslot*r", "BoneAttachment3D", true, false)
	if hand: model("Skeleton_Staff.gltf" if name == "Skeleton_Mage" else "Skeleton_Blade.gltf", Vector3.ZERO, 0, hand[0])
	var bar := Sprite3D.new(); bar.texture = GradientTexture2D.new(); bar.texture.width = 64; bar.texture.height = 7; bar.texture.gradient = Gradient.new(); bar.texture.gradient.colors = [Color(1, 0.25, 0.25), Color(1, 0.4, 0.2)]
	bar.billboard = BaseMaterial3D.BILLBOARD_ENABLED; bar.pixel_size = 0.025; bar.position.y = 3; bar.no_depth_test = true; bar.hide(); b.add_child(bar)
	foes.append({node = b, act = a, hp = life * (1 + 0.15 * (Shell.level - 1)), full = life * (1 + 0.15 * (Shell.level - 1)), bite = bite, wait = 0.0, bar = bar})

func _view(k: float):
	camera.position = camera.position.lerp(hero.position + Vector3(0, 11.5, 9.5), k); camera.look_at(camera.position + Vector3(0, -10.6, -9.5))
	camera.h_offset = rng.randf_range(-shake, shake); camera.v_offset = rng.randf_range(-shake, shake)

func _face(n: Node3D, d: Vector3, k := 0.25): n.rotation.y = lerp_angle(n.rotation.y, atan2(d.x, d.z), k)

func _physics_process(delta):
	busy -= delta; safe -= delta; shake = move_toward(shake, 0, delta); _view(1 - exp(-6 * delta))
	var v := Input.get_vector("left", "right", "up", "down"); var go := Vector3(v.x, 0, v.y)
	if busy <= 0:
		if Input.is_action_just_pressed("dodge"): busy = 0.45; safe = 0.45; act.play("Dodge_Forward", 0.1, 1.4); hero.velocity = hero.basis.z * 13; Shell.sound("jump")
		elif Input.is_action_pressed("attack"): _hit()
		else:
			hero.velocity = go * SPEED
			if go: _face(hero, go)
			act.play("Running_A" if go else "Idle", 0.15)
	else: hero.velocity = hero.velocity.move_toward(Vector3.ZERO, 22 * delta)
	hero.velocity.y = -4; hero.move_and_slide()
	for f in foes: _hunt(f, delta)
	for c in coins.duplicate():
		c.rotate_y(3 * delta)
		if c.position.distance_to(hero.position) < 1.9: coins.erase(c); c.queue_free(); gold += 10; Shell.sound("coin")
	var left := foes.filter(func(f): return f.hp > 0).size()
	Shell.score("Health %d" % maxf(hp, 0)); Shell.goal("Gold %d\n%s" % [gold, "Skeletons %d" % left if left else "Open the golden chest!"])
	if left == 0 and hero.position.distance_to(chest.position) < 2.6: _open()

func _hit():
	busy = 0.55; var near = null
	for f in foes: if f.hp > 0 and (near == null or f.node.position.distance_to(hero.position) < near.node.position.distance_to(hero.position)): near = f
	if near and near.node.position.distance_to(hero.position) < 4.5: _face(hero, near.node.position - hero.position, 1.0)
	act.stop(); act.play(["1H_Melee_Attack_Slice_Diagonal", "1H_Melee_Attack_Chop", "1H_Melee_Attack_Slice_Horizontal"][rng.randi() % 3], 0.05, 1.7); hero.velocity = hero.basis.z * 5; Shell.sound("swing", -6)
	await get_tree().create_timer(0.22, false).timeout
	for f in foes:
		var d: Vector3 = f.node.position - hero.position
		if f.hp <= 0 or d.length() > 3.3 or d.normalized().dot(hero.basis.z) < 0.2: continue
		f.hp -= 25; f.wait = 0.7; f.node.velocity = d.normalized() * 9; f.bar.show(); f.bar.scale.x = maxf(f.hp / f.full, 0.01); shake = 0.12; Shell.sound("impact", -4)
		f.act.stop(); f.act.play("Hit_A" if f.hp > 0 else "Death_A", 0.05)
		if f.hp <= 0: gold += 15; hp = minf(hp + 10, 100); f.node.collision_layer = 0; f.bar.hide()

func _hunt(f: Dictionary, delta: float):
	var n: CharacterBody3D = f.node; f.wait -= delta; var d := hero.position - n.position; d.y = 0
	if f.hp <= 0: return
	if f.wait > 0: n.velocity = n.velocity.move_toward(Vector3.ZERO, 30 * delta)
	elif d.length() < 2.1:
		_face(n, d, 1.0); n.velocity = Vector3.ZERO; f.wait = 1.5; f.act.play("1H_Melee_Attack_Chop", 0.1, 1.1); _bite(f)
	elif d.length() < 9: _face(n, d); n.velocity = d.normalized() * 3.4; f.act.play("Walking_D_Skeletons", 0.2, 1.5)
	else: n.velocity = Vector3.ZERO; f.act.play("Idle", 0.2)
	n.velocity.y = -4; n.move_and_slide()

func _bite(f: Dictionary):
	await get_tree().create_timer(0.45, false).timeout
	if f.hp <= 0 or safe > 0 or hp <= 0 or f.node.position.distance_to(hero.position) > 2.8: return
	hp -= f.bite; shake = 0.25; Shell.sound("impact")
	if busy <= 0: act.play("Hit_A", 0.05); busy = 0.25
	if hp <= 0:
		busy = 9; act.play("Death_A", 0.1); await get_tree().create_timer(1.3, false).timeout; Shell.lose("The skeletons got you", gold)

func _open():
	set_physics_process(false); act.play("Cheer", 0.2); Shell.sound("pick")
	var lid: Node3D = chest.find_child("*lid*", true, false); if lid: create_tween().tween_property(lid, "rotation:x", -1.7, 0.6)
	await get_tree().create_timer(1.6, false).timeout; Shell.win("%d gold, %d health left" % [gold, hp], gold + int(hp))
GD
;;
test) cat <<'GD'
extends Node
## A test player: aura-game test <project> starts the game with it. It taps Play and every touch button (screen), then plays three
## levels with changing keys, starts again and again, and looks for what players would call a bug. Lines: "TEST ok ..." / "TEST bad ...".
var screen := false
var f := 0
var level := 0
var begun := 0
var ends := 0
var far := 0.0
var from := Vector3.INF
var spot := Vector2.ZERO
var nodes: Array[int] = []
var rng := RandomNumberGenerator.new()

func _ready(): process_mode = Node.PROCESS_MODE_ALWAYS; rng.seed = 11; screen = DisplayServer.get_name() != "headless"

func check(good: bool, what: String): print("TEST ", "ok " if good else "bad ", what)

## a hero made of a pill, or of a few bare blocks, is a stand-in that was forgotten
func _hero():
	var h: Node
	for n in ["hero", "player", "car"]: if h == null and n in Shell.rules and Shell.rules.get(n) is Node3D: h = Shell.rules.get(n)
	if h == null: h = Shell.rules.find_children("*", "CharacterBody3D", true, false).front() if Shell.rules.find_children("*", "CharacterBody3D", true, false) else null
	if h == null: return
	var all := h.find_children("*", "MeshInstance3D", true, false).filter(func(m): return m.mesh and m.is_visible_in_tree()); var bare := all.filter(func(m): return m.mesh is PrimitiveMesh and not m.mesh is SphereMesh)
	var pill := all.any(func(m): return m.mesh is CapsuleMesh)
	if all.size() == bare.size() and bare and (pill or bare.size() < 6): check(false, "the hero is only a plain %s, a stand-in. Put in a real figure or vehicle with its own animations (aura-game world <project> town hoodie_man with RealHero; for a cartoon look aura-game add <project> heroes <name>), and play run, jump and idle" % ("pill" if pill else "block"))

func tap(p: Vector2, down: bool, i := 0):
	var e := InputEventScreenTouch.new(); e.index = i; e.pressed = down; e.position = get_viewport().get_screen_transform() * p; Input.parse_input_event(e)

func _process(_d):
	f += 1
	if not is_instance_valid(Shell.rules) or not Shell.rules.is_inside_tree(): return
	if screen: RenderingServer.render_loop_enabled = f < 3; _fingers()      # fingers need a window, not pictures: a rich world would take minutes
	else: _levels()

func _fingers():
	var spots: Array = Shell._spots()
	match f:
		20: spot = Shell._box.get_children().filter(func(c): return c is Button)[0].get_global_rect().get_center(); tap(spot, true)
		24: tap(spot, false)
		40: check(Shell.running, "a tap on Play starts the game")
		44: for i in spots.size(): if i == 0 or not spots[i][1] in ["back", "right"]: tap(spots[i][2], true, i + 1)
		48: for i in spots.size(): if i == 0 or not spots[i][1] in ["back", "right"]: check(Input.is_action_pressed(spots[i][1]), "the button %s answers to a finger" % spots[i][0])
		50:
			for i in 9: tap(Vector2.ZERO, false, i)
			var all := get_viewport().get_visible_rect().size
			for s in spots: if s[2].x - s[3] < 0 or s[2].y - s[3] < 0 or s[2].x + s[3] > all.x or s[2].y + s[3] > all.y: check(false, "the button %s hangs over the edge of the screen" % s[0])
		56: check(not spots.any(func(s): return Input.is_action_pressed(s[1])), "the buttons let go again")
		60: spot = Shell._pause.get_global_rect().get_center(); tap(spot, true)
		64: tap(spot, false)
		72: check(get_tree().paused and Shell._panel.visible, "the pause button works"); get_tree().quit()

func _levels():
	if f == 5 or f - begun > 1500:
		if level: check(far > 2.0 or from == Vector3.INF, "level %d: the player can move (%.0f m)" % [level, far])
		if level == 3:
			check(nodes.max() < nodes.min() * 3 + 200, "nothing piles up when a level starts again"); _tell(); print("TEST ok played three levels, %d times to an end" % ends); get_tree().quit(); return
		level += 1; begun = f; far = 0; from = Vector3.INF; Shell.level = level; Shell.again(); return
	if f - begun < 10: return
	if f - begun == 10: nodes.append(int(Performance.get_monitor(Performance.OBJECT_NODE_COUNT)))
	if f - begun == 40 and level == 1: _hero()
	if not Shell.running:
		if Shell._panel.visible: ends += 1; Shell.level = level; Shell.again()
		return
	for n in ["car", "hero", "player"]:
		if n in Shell.rules and Shell.rules.get(n) is Node3D:
			var b: Node3D = Shell.rules.get(n); if b.has_node("Container") and b.get_node("Container") is Node3D: b = b.get_node("Container")
			var p := b.global_position
			if not p.is_finite() or p.y < -60: check(false, "level %d: the player fell out of the world" % level); begun = f - 1501; return
			if from != Vector3.INF: far = maxf(far, p.distance_to(from))
			else: from = p
			break
	if f % 15 == 0: _eyes(get_window())
	if f % 24 == 0:
		var all: Array = Shell._actions()
		for a in all: Input.action_release(a)
		for i in 2: Input.action_press(all[rng.randi() % all.size()])
		if "forward" in all and rng.randf() < 0.7:
			if "back" in all: Input.action_release("back")
			Input.action_press("forward")
	if Shell.rules.has_method("look") and f % 7 == 0: Shell.rules.look(Vector2(rng.randf_range(-30, 30), rng.randf_range(-6, 6)))
GD
;;
esac; }

KINDS="city racing platformer shooter adventure"

new() {
  local name="${1:-}" title="${2:-}" t c; project "$name"
  # older instructions named a kind here; there are no finished games any more
  case " $KINDS " in *" ${title:--} "*) title="${3:-$name}"; say "there is no ready-made game: this is an empty frame, you design and write the game";; esac
  [ -e "$P" ] && fail "there is already a project $name. Take another name, or change that one."
  command -v godot >/dev/null 2>&1 || fail "Godot is not installed on the studio: run the setup in Zauric (Settings > Headless Blender & Godot Studio)."
  command -v python3 >/dev/null 2>&1 || fail "python3 is missing on the studio"
  title="$(printf '%s' "${title:-$name}" | tr -d '"\\\n' | cut -c1-40)"
  mkdir -p "$S/projects" "$S/work"; t="$(mktemp -d "$S/work/new-XXXXXX")"; mkdir -p "$t/game" "$t/sounds" "$t/scenes"
  wavs "$t/sounds" || fail "the sounds could not be made"
  c="$(printf '%s' "$name$title" | cksum | cut -d' ' -f1)"      # no two games start with the same colours
  local inks=(14181f 1b120e 0d1a17 1a1020 101826 20140f 151515 0f1c24) tints=(d8b26a c8452f 6fb98f e07a3f 5fa8d3 b9c4c9 d94f70 a3b86c 8f7fd6 e3c04b c96f4a) rounds=(4 10 18 28)
  kit_gd shell >"$t/game/shell.gd"; { kit_gd test; eyes; } >"$t/game/test.gd"; kit_gd real >"$t/game/real.gd"
  kit_gd frame | sed "s/@INK@/${inks[c % 8]}/; s/@TINT@/${tints[c % 11]}/; s/@ROUND@/${rounds[c % 4]}/" >"$t/game/rules.gd"
  local g="$t/project.godot"
  printf 'config_version=5\n\n[application]\n\nconfig/name=""\nrun/main_scene="res://scenes/main.tscn"\n\n[display]\n\nwindow/size/viewport_width=1280\nwindow/size/viewport_height=720\n\n[rendering]\n\nanti_aliasing/quality/msaa_3d=1\n' >"$g"
  printf '[gd_scene load_steps=2 format=3]\n\n[ext_resource type="Script" path="res://scenes/main.gd" id="1"]\n\n[node name="Main" type="Node3D"]\nscript = ExtResource("1")\n' >"$t/scenes/main.tscn"
  printf 'extends Node3D\n## The world is built by res://game/rules.gd; what you place here by hand is there too.\n' >"$t/scenes/main.gd"
  python3 -I - "$g" "$title" <<'PY'
import re, sys
p, title = sys.argv[1:]; s = open(p, encoding="utf-8").read()
def put(sec, key, val):
    global s
    s = re.sub(r"(?m)^%s=.*\n" % re.escape(key), "", s); line = "%s=%s\n" % (key, val)
    s = s.replace("[%s]\n" % sec, "[%s]\n\n%s" % (sec, line), 1) if "[%s]\n" % sec in s else s.rstrip("\n") + "\n\n[%s]\n\n%s" % (sec, line)
put("application", "config/name", '"%s"' % title); put("application", "config/icon", '"res://icon.png"')
put("importer_defaults", "texture", '{"mipmaps/generate": true}')
put("autoload", "Shell", '"*res://game/shell.gd"')
put("display", "window/stretch/mode", '"canvas_items"'); put("display", "window/stretch/aspect", '"expand"'); put("display", "window/handheld/orientation", "4")
put("input_devices", "pointing/emulate_touch_from_mouse", "true")
put("rendering", "renderer/rendering_method", '"mobile"'); put("rendering", "textures/vram_compression/import_etc2_astc", "true")
open(p, "w", encoding="utf-8").write(s)
PY
  # a plain icon until the first picture of the game is there
  printf 'extends SceneTree\nfunc _init():\n\tvar a := OS.get_cmdline_user_args(); var i := Image.new()\n\tif i.load(a[0]) != OK: i = Image.create(512, 512, false, Image.FORMAT_RGB8); i.fill(Color(0.98, 0.7, 0.2))\n\tvar n := mini(i.get_width(), i.get_height()) * 7 / 10; i = i.get_region(Rect2i((i.get_width() - n) / 2, (i.get_height() - n) / 2, n, n)); i.resize(512, 512, Image.INTERPOLATE_LANCZOS); i.save_png(a[1]); quit()\n' >"$S/work/icon.gd"
  mkdir -p "$S/work/measure"; printf 'config_version=5\n' >"$S/work/measure/project.godot"
  timeout 60 godot --headless --path "$S/work/measure" --script "$S/work/icon.gd" -- none "$t/icon.png" >/dev/null 2>&1
  mv "$t" "$P" && chmod 755 "$P" || fail "could not write $P"
  timeout 900 godot --headless --path "$P" --import >"$S/work/new-$name.log" 2>&1
  if grep -E 'Parse Error:|Compile Error:|SCRIPT ERROR' -A2 "$S/work/new-$name.log" | head -20 | grep .; then fail "the frame does not run with this Godot (errors above)"; fi
  echo "$name" >>"$S/.games"
  say "an EMPTY frame. Write the game in game/rules.gd: its own idea, world, camera and controls. Menu, touch buttons, end screen and sounds are in game/shell.gd."
  say "realistic models, surfaces and skies: aura-game real find <word>, aura-game real add $name <name>...; game/real.gd puts them into the world (Real.sky, Real.surface, Real.put, Real.scatter). Then: aura-game look $name, aura-game test $name."
  echo "AURA_GAME_OK $P"
}

# the projects in the order they were first seen. Those from before this check are marked: only a plain copy is refused there.
known() {
  [ -f "$S/.games" ] && return; mkdir -p "$S"; local d
  for d in "$S"/projects/*/; do [ -f "$d/project.godot" ] && echo "$(basename "$d") old"; done >"$S/.games"
}

fresh() {
  local name="$1" p="$2"
  if grep -qsE '^const EMPTY_FRAME *:?= *true' "$p/game/rules.gd"; then fail "game/rules.gd is still the empty frame: write the game first"; fi
  python3 -I - "$0" "$S" "$name" "$p" <<'PY' || fail "this is not a new game. Design and write the one the user asked for: its own world, movement, camera, goal and levels. Example games that lie in the project unused are taken out. A newer version of an old game is made in that game's own project, not in a copy."
import glob, os, re, sys
me, S, name, p = sys.argv[1:]
SKIP = {"shell.gd", "test.gd", "real.gd", "real_look.gd", "real_road.gd", "real_city.gd", "real_air.gd", "real_hero.gd", "real_hud.gd", "real_town.gd", "real_park.gd", "terrain.gd", "sfx.gd", "skins.gd"}
def lines(t):      # what a line does: without notes, names of things in quotes, numbers and spaces
    out = []
    for l in t.splitlines():
        l = re.sub(r'"(\\.|[^"\\])*"', '""', l); l = re.sub(r"#.*", "", l); l = re.sub(r"\d+(\.\d+)?", "0", re.sub(r"\s+", "", l))
        if len(l) >= 12: out.append(l)
    return out
def read(f): return open(f, encoding="utf-8", errors="replace").read()
def code(d):
    out = []
    for r, ds, fs in os.walk(d):
        ds[:] = [x for x in ds if x not in (".godot", "addons", "core", "tools", ".git")]
        out += [x for f in sorted(fs) if f.endswith(".gd") and f not in SKIP for x in lines(read(os.path.join(r, f)))]
    return out
mine = code(p)
if len(mine) < 8: sys.exit(0)
rows = [l.split() for l in read(S + "/.games").splitlines() if l.strip()]; names = [r[0] for r in rows]
old = any(r[0] == name and len(r) > 1 for r in rows)
refs = {"the example " + k: lines(b) for k, b in re.findall(r"(?m)^(city|racing|platformer|shooter|adventure)\) cat <<'GD'\n(.*?)\nGD$", read(me), re.S)}
for f in glob.glob(S + "/kits/*-kit-*/scripts/**/*.gd", recursive=True): refs.setdefault("the example " + f[len(S) + 6:].split("-kit-")[0], []).extend(lines(read(f)))      # the rules and the scripts of its kit are one game
for f in glob.glob(os.path.expanduser("~/.game-maker/kit/games/*.gd")): refs["the example " + os.path.basename(f)] = lines(read(f))
refs["the example openworld"] = [x for f in glob.glob(os.path.expanduser("~/.game-maker/openworld/scripts/*.gd")) if os.path.basename(f) not in SKIP for x in lines(read(f))]
if not old:
    for n in names[:names.index(name)] if name in names else names:
        if os.path.realpath(S + "/projects/" + n) != os.path.realpath(p) and os.path.isdir(S + "/projects/" + n): refs["your project " + n] = code(S + "/projects/" + n)
best, who = max((100.0 * sum(x in s for x in mine) / len(mine), k) for k, s in ((k, set(v)) for k, v in refs.items()))
print("[game] %d of 100 lines are the same as in %s" % (best, who))
sys.exit(1 if best >= (90 if old else 45) else 0)
PY
  grep -qE "^$name( |$)" "$S/.games" || echo "$name" >>"$S/.games"
}

# scans have far too many triangles for a phone: Blender takes the surplus away, the pictures on them keep the detail
lighter() {
  command -v blender >/dev/null 2>&1 || { say "Blender is not installed: the models keep all their triangles"; return 0; }
  cat >"$S/work/lighter.py" <<'PY'
import bmesh, bpy, json, os, sys
a = sys.argv[sys.argv.index("--") + 1:]; most = max(200, int(a[0]))
for f in a[1:]:
    bpy.ops.wm.read_factory_settings(use_empty=True); bpy.ops.import_scene.gltf(filepath=f)
    ms = [o for o in bpy.data.objects if o.type == "MESH"]
    def count(): return sum(len(p.vertices) - 2 for o in ms for p in o.data.polygons)
    was = count()
    if was <= most: continue
    # a set of several things keeps the full number for each of them
    share = max(1.0 / len(ms), 0.12) if len(ms) > 1 else 1.0
    for o in ms:
        n = sum(len(p.vertices) - 2 for p in o.data.polygons); goal = max(150, most * share)
        if n <= goal: continue
        if o.data.users > 1: o.data = o.data.copy()
        # the scan is torn along the edges of its picture: sew it first, or the pieces fly apart
        b = bmesh.new(); b.from_mesh(o.data); bmesh.ops.remove_doubles(b, verts=b.verts, dist=max(o.data.vertices[i].co.length for i in range(0, len(o.data.vertices), 50)) * 1e-4)
        b.to_mesh(o.data); b.free()
        bpy.context.view_layer.objects.active = o; o.data.free_normals_split() if hasattr(o.data, "free_normals_split") else None
        if o.data.has_custom_normals: bpy.ops.mesh.customdata_custom_splitnormals_clear()
        o.data.shade_smooth(); m = o.modifiers.new("less", "DECIMATE"); m.ratio = goal / n; m.use_collapse_triangulate = True; bpy.ops.object.modifier_apply(modifier=m.name)
    old = os.path.join(os.path.dirname(f), json.load(open(f))["buffers"][0].get("uri", ""))
    bpy.ops.export_scene.gltf(filepath=f, export_format="GLTF_SEPARATE", export_keep_originals=True, export_apply=False)
    if os.path.basename(old) != os.path.basename(f)[:-5] + ".bin" and os.path.isfile(old): os.remove(old)
    print("LIGHTER %s: %d -> %d triangles" % (os.path.basename(f), was, count()))
PY
  timeout 1500 blender -b --factory-startup --python "$S/work/lighter.py" -- "$@" 2>&1 | grep -E '^LIGHTER|Error' | sed 's/^LIGHTER/[game] lighter:/'
}

# scanned models, surfaces and skies of Poly Haven (CC0), through its public interface
real() {
  local what="${1:-}"; shift
  case "$what" in
    find) [ -n "${1:-}" ] || fail "usage: aura-game real find <word> [models|textures|hdris]";;
    add) project "${1:-}"; [ -f "$P/project.godot" ] || fail "there is no project ${1:-}"; [ $# -ge 2 ] || fail "usage: aura-game real add <project> <name>..."; shift; set -- "$P" "$@";;
    *) fail "usage: aura-game real find <word> [models|textures|hdris], or: aura-game real add <project> <name>...";;
  esac
  mkdir -p "$S/work"
  python3 -I - "$S/work" "$what" "$@" <<'PY' || fail "nothing was found or added (see above)"
import hashlib, json, os, sys, time, urllib.request
work, what, *a = sys.argv[1:]; API = os.environ.get("AURA_REAL_API") or "https://api.polyhaven.com"
def get(u):
    for i in range(3):
        try: return urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "AuraStudio/1.0 (game assets)"}), timeout=60).read()
        except Exception as e:
            if i == 2: raise SystemExit("[game] polyhaven could not be reached: %s" % e)
            time.sleep(2)
KIND = {0: "hdris", 1: "textures", 2: "models"}
def assets():
    f = work + "/polyhaven.json"
    if not os.path.isfile(f) or time.time() - os.path.getmtime(f) > 7 * 86400:
        d = get(API + "/assets"); json.loads(d); open(f, "wb").write(d)
    return json.load(open(f))
all_ = assets()
if what == "find":
    word, kind = a[0].lower(), (a[1] if len(a) > 1 else ""); hits = []
    for k, v in all_.items():
        t = KIND.get(v.get("type"), "?")
        if kind and t != kind: continue
        tags = [x.lower() for x in v.get("tags") or []]; cats = [x.lower() for x in v.get("categories") or []]
        s = 3 * (word in k.lower() or word in (v.get("name") or "").lower()) + 2 * (word in tags) + 2 * (word in cats) + any(word in x for x in tags + cats)
        if (v.get("polycount") or 0) > 600000: continue      # hundreds of megabytes, nothing for a phone
        if s: hits.append((-s, -(v.get("download_count") or 0), k, t, v))
    for s, _, k, t, v in sorted(hits, key=lambda h: h[:3])[:24]:
        print("%s  [%s]  %s%s" % (k, t, v.get("name"), "  %d triangles" % v["polycount"] if v.get("polycount") else ""))
    if not hits: raise SystemExit("[game] nothing for '%s'. Try one plain English word: rock, tree, chair, barrel, brick, sand, street, sunset" % word)
    sys.exit(0)
p, names = a[0], a[1:]; ok = 0
for n in names:
    if n.startswith("tris="): continue
    v = all_.get(n)
    if not v: print("[game] there is no '%s' (see: aura-game real find <word>)" % n); continue
    d = os.path.join(p, "real", n); f = json.loads(get(API + "/files/" + n)); todo = {}; t = KIND.get(v.get("type"))
    if t == "models":
        g = f["gltf"]["1k"]["gltf"]; todo[os.path.basename(g["url"])] = g; todo.update(g.get("include") or {})
    elif t == "hdris": todo[n + ".hdr"] = f["hdri"]["2k"]["hdr"]
    else:
        for m, out in (("Diffuse", "color"), ("diffuse", "color"), ("nor_gl", "normal"), ("arm", "arm"), ("Rough", "rough"), ("AO", "ao")):
            x = ((f.get(m) or {}).get("1k") or {}).get("jpg")
            if x and not (out in ("rough", "ao") and "arm.jpg" in todo): todo[out + ".jpg"] = x
    size = sum(x.get("size", 0) for x in todo.values())
    if size > 60e6: print("[game] %s is too large for a phone game (%d MB)" % (n, size / 1e6)); continue
    for path, x in todo.items():
        path = os.path.normpath(path)
        if path.startswith(("/", "..")): raise SystemExit("[game] a strange file name: " + path)
        b = get(x["url"])
        if x.get("md5") and hashlib.md5(b).hexdigest() != x["md5"]: raise SystemExit("[game] %s arrived damaged, run it again" % path)
        q = os.path.join(d, path); os.makedirs(os.path.dirname(q), exist_ok=True); open(q, "wb").write(b)
    c = os.path.join(p, "CREDITS.md"); line = "- %s: Poly Haven (polyhaven.com), CC0" % v.get("name", n); had = open(c, encoding="utf-8").read() if os.path.isfile(c) else "# Credits\n\n"
    if line not in had: open(c, "w", encoding="utf-8").write(had.rstrip("\n") + "\n" + line + "\n")
    print("ADDED res://real/%s/: %s (%.1f MB)%s" % (n, ", ".join(sorted(x for x in todo if "/" not in x)), size / 1e6, ", %d triangles" % v["polycount"] if v.get("polycount") else "")); ok += 1
sys.exit(0 if ok else 1)
PY
  if [ "$what" = add ]; then
    shift; local n f g=() tris=8000; for n in "$@"; do case "$n" in tris=[0-9]*) tris="${n#tris=}"; continue;; esac; for f in "$P/real/$n"/*.gltf; do [ -f "$f" ] && g+=("$f"); done; done
    [ ${#g[@]} -eq 0 ] || lighter "$tris" "${g[@]}"
    [ ${#g[@]} -eq 0 ] || measure "${g[@]}"
    timeout 900 godot --headless --path "$P" --import >/dev/null 2>&1
  fi
  echo "AURA_GAME_OK"
}

# a whole realistic world. The parts lie in the app's own repository, tied to one commit, each file with its checksum
WORLDS="${AURA_WORLDS:-https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/d1f017494b94bf8bfd91864be0a0b1f139ccdce9/kits}"; WORLDS_ID="d1f017494b94bf8bfd91864be0a0b1f139ccdce9"
world() {
  [ $# -ge 2 ] || fail "usage: aura-game world <project> town|park [person or dinosaur]..."
  project "$1"; local name="$1" kind="$2" d="$KITS/worlds-${WORLDS_ID:0:8}" who=() want=() f x gd; shift 2
  [ -f "$P/project.godot" ] || fail "there is no project $name: aura-game new $name \"Title\" comes first"
  case "$kind" in town) gd="city air hero hud town";; park) gd="city air hero hud park";; *) fail "the world is town or park";; esac
  mkdir -p "$d/packs"
  for x in packs/SUMS $(for f in $gd; do echo "real_$f.gd"; done); do
    [ -s "$d/$x" ] || { curl -fsSL --retry 3 --connect-timeout 20 --max-time 120 "$WORLDS/$x" -o "$d/$x.new" && mv "$d/$x.new" "$d/$x"; } || fail "$x could not be fetched from github.com"
  done
  local sums="$d/packs/SUMS" people dinos; people="$(sed -n 's/.* people\/\(.*\)\.glb$/\1/p' "$sums")"; dinos="$(sed -n 's/.* dinos\/\(.*\)\.glb$/\1/p' "$sums")"
  for x in "$@"; do
    if echo "$people" | grep -qx -- "$x"; then who+=("people/$x.glb"); elif echo "$dinos" | grep -qx -- "$x"; then want+=("dinos/$x.glb")
    else fail "there is no '$x'. People: $(echo $people). Dinosaurs: $(echo $dinos)"; fi
  done
  if [ "$kind" = town ]; then [ ${#who[@]} -gt 0 ] || who=(people/hoodie_man.glb people/city_man.glb people/city_woman.glb people/office_man.glb people/office_woman.glb people/older_man.glb people/street_woman.glb people/police_man.glb)
  else [ ${#who[@]} -gt 0 ] || who=(people/ranger_man.glb people/soldier_woman.glb); [ ${#want[@]} -gt 0 ] || want=($(grep -o 'dinos/.*' "$sums")); fi
  local all=("${who[@]}" "${want[@]+"${want[@]}"}" $(grep -o 'sounds/.*' "$sums") $(if [ "$kind" = town ]; then grep -o ' town/.*' "$sums"; else grep -o ' jungle/.*' "$sums"; fi)) need=()
  for x in "${all[@]}"; do [ -s "$d/packs/$x" ] || { need+=(--create-dirs -o "$d/packs/$x" "$WORLDS/packs/$x"); }; done
  if [ ${#need[@]} -gt 0 ]; then say "fetching $((${#need[@]} / 4)) models and sounds (once)..."; curl -fsSL --retry 3 --connect-timeout 20 --max-time 900 -Z --parallel-max 8 "${need[@]}" || say "some files did not arrive, trying them again"; fi
  for x in "${all[@]}"; do
    f="$(grep -F " $x" "$sums" | cut -d' ' -f1)"
    [ "$(sha256sum "$d/packs/$x" 2>/dev/null | cut -d' ' -f1)" = "$f" ] && continue
    curl -fsSL --retry 3 --max-time 300 --create-dirs -o "$d/packs/$x" "$WORLDS/packs/$x"; [ "$(sha256sum "$d/packs/$x" 2>/dev/null | cut -d' ' -f1)" = "$f" ] || fail "$x arrived damaged: run it again"
  done
  mkdir -p "$P/sounds" "$P/game"; for x in "${all[@]}"; do case "$x" in sounds/*) cp -f "$d/packs/$x" "$P/sounds/";; *) mkdir -p "$P/models/${x%/*}"; cp -f "$d/packs/$x" "$P/models/$x";; esac; done
  for x in $gd; do cp -f "$d/real_$x.gd" "$P/game/"; done
  local c="$P/CREDITS.md"; [ -f "$c" ] || printf '# Credits\n\n' >"$c"
  grep -q 'Rocketbox' "$c" || echo "- People: Microsoft Rocketbox Avatar Library, MIT licence, Copyright (c) Microsoft Corporation" >>"$c"
  grep -q 'mint.gg' "$c" || echo "- Houses, vehicles, props and animals: Mint free 3D library (mint.gg), CC0" >>"$c"
  timeout 900 godot --headless --path "$P" --import >"$S/work/world-$name.log" 2>&1; ! grep -E 'Parse Error:|Compile Error:' -A2 "$S/work/world-$name.log" | head -12 | grep . || fail "the world does not run with this Godot (errors above)"
  say "the parts of the world are in res://game; how they are used, and what each one can do:"
  for x in $gd; do echo; echo "== real_$x.gd"; sed -n '/^##/p' "$P/game/real_$x.gd" | sed 's/^##* //'; grep -E '^(static func|func [a-z]|signal|var [a-z]|@export|class )' "$P/game/real_$x.gd" | sed -E 's/^(static func|func)([^:]*\)( -> [A-Za-z0-9_.\[\]]+)?):.*/\1\2/' | cut -c1-170; done
  echo; say "people here: $(ls "$P/models/people" | sed -n 's/\.glb$//p' | paste -sd' ' -). In all: $(echo $people)"
  [ "$kind" = town ] || say "dinosaurs here: $(ls "$P/models/dinos" | sed -n 's/\.glb$//p' | paste -sd' ' -)"
  say "sounds (RealAir.play, RealAir.air): $(ls "$P/sounds" | sed -n 's/\.ogg$//p' | paste -sd' ' -)"
  say "this is the stage, not the game: take a seed of your own, and write the idea, the goals, the enemies and the levels in game/rules.gd."
  echo "AURA_GAME_OK $P"
}

# realistic models that anyone may use (CC0), one by one: found by word, then made the right size and light enough for a phone
free() {
  local what="${1:-}"; [ $# -eq 0 ] || shift
  case "$what" in
    find) [ -n "${1:-}" ] || fail "usage: aura-game free find <word> [word]";;
    get) project "${1:-}"; [ -f "$P/project.godot" ] || fail "there is no project ${1:-}"; [ $# -ge 3 ] || fail "usage: aura-game free get <project> <name> height=<metres> or long=<metres> [tris=5000] [turn=degrees]"
      case " $* " in *" height="*|*" long="*) ;; *) fail "say how big it is in real life: height=<metres> or long=<metres>";; esac
      command -v blender >/dev/null 2>&1 || fail "Blender is not installed on the studio: run the setup in Zauric (Settings > Headless Blender & Godot Studio)."; shift;;
    *) fail "usage: aura-game free find <word>, or: aura-game free get <project> <name> height=<metres>";;
  esac
  mkdir -p "$S/work/free"
  python3 -I - "$S/work/free" "$what" "$@" <<'PY' || fail "nothing was found (see above)"
import os, re, sys, time, urllib.request
work, what, *a = sys.argv[1:]; SITE = os.environ.get("AURA_FREE_SITE") or "https://mint.gg"
def get(u):
    for i in range(3):
        try: return urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "AuraStudio/1.0 (game assets)"}), timeout=120).read()
        except Exception as e:
            if getattr(e, "code", 0) == 404 or i == 2: raise SystemExit("[game] %s: %s" % (u, e))
            time.sleep(2)
f = work + "/names.txt"
if not os.path.isfile(f) or time.time() - os.path.getmtime(f) > 7 * 86400:
    names = sorted(set(re.findall(r"<loc>[^<]*/free-3d-models/([a-z0-9-]+)</loc>", get(SITE + "/sitemap/sitemap/free-3d-models.xml").decode("utf-8", "replace"))))
    if len(names) < 1: raise SystemExit("[game] the list of free models could not be read")
    open(f, "w").write("\n".join(names))
names = open(f).read().split()
if what == "find":
    words = [w.lower().rstrip("s") for w in " ".join(a).split()]
    hits = [n for n in names if all(any(p.startswith(w) for p in n.split("-")) for w in words)]
    if not hits: hits = [n for n in names if any(p.startswith(w) for w in words for p in n.split("-"))]
    if not hits: raise SystemExit("[game] nothing for '%s'. Try one plain English word: truck, wolf, temple, palm, robot, boat" % " ".join(a))
    hits.sort(key=lambda n: (-("realistic" in n), "low-poly" in n or "cartoon" in n, len(n))); print("\n".join(hits[:40])); print("[game] %d found. Nothing that copies a known film, game or brand." % len(hits)); sys.exit(0)
n = a[0]
if n not in names: raise SystemExit("[game] there is no '%s' (see: aura-game free find <word>)" % n)
if b"CC0" not in get(SITE + "/free-3d-models/" + n): raise SystemExit("[game] the page of %s does not say that it is free (CC0)" % n)
b = get(SITE + "/free-3d-models/download/" + n)
if b[:4] != b"glTF": raise SystemExit("[game] %s is no GLB file" % n)
open("%s/%s.glb" % (work, n), "wb").write(b)
PY
  if [ "$what" = get ]; then
    local n="$1" out="$P/models/free"; shift; mkdir -p "$out"
    cat >"$S/work/size.py" <<'PY'
import bpy, math, os, sys
from mathutils import Matrix as M, Vector as V
a = sys.argv[sys.argv.index("--") + 1:]; src, out = a[:2]; o = dict(x.split("=", 1) for x in a[2:] if "=" in x)
bpy.ops.wm.read_factory_settings(use_empty=True); bpy.ops.import_scene.gltf(filepath=src); bpy.context.view_layer.update()
ms = [x for x in bpy.data.objects if x.type == "MESH"]
for x in ms: w = x.matrix_world.copy(); x.parent = None; x.matrix_world = w
for x in list(bpy.data.objects):
    if x not in ms: bpy.data.objects.remove(x)
for x in ms: x.select_set(True)
bpy.context.view_layer.objects.active = ms[0]
if len(ms) > 1: bpy.ops.object.join()
b = bpy.context.view_layer.objects.active; bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
b.data.transform(M.Rotation(math.radians(float(o.get("turn", 0))), 4, "Z"))
c = [v.co for v in b.data.vertices]; lo = V([min(v[i] for v in c) for i in range(3)]); hi = V([max(v[i] for v in c) for i in range(3)]); d = hi - lo
k = float(o["height"]) / d.z if "height" in o else float(o["long"]) / max(d.x, d.y)
b.data.transform(M.Scale(k, 4) @ M.Translation(-V(((lo.x + hi.x) / 2, (lo.y + hi.y) / 2, lo.z))))
count = lambda: sum(len(p.vertices) - 2 for p in b.data.polygons); was = count(); most = max(100, int(o.get("tris", 5000)))
if was > most:
    bpy.ops.object.mode_set(mode="EDIT"); bpy.ops.mesh.select_all(action="SELECT"); bpy.ops.mesh.remove_doubles(threshold=k * 2e-4); bpy.ops.object.mode_set(mode="OBJECT")
    m = b.modifiers.new("less", "DECIMATE"); m.ratio = most / was; m.use_collapse_triangulate = True; bpy.ops.object.modifier_apply(modifier="less")
t = int(o.get("tex", 1024))
for im in bpy.data.images:
    if im.size[0] > t: im.scale(t, max(1, int(t * im.size[1] / im.size[0])))
b.name = os.path.basename(out)[:-4]
bpy.ops.export_scene.gltf(filepath=out, export_format="GLB", export_image_format="JPEG", export_jpeg_quality=85, export_animations=False)
print("LIGHTER %d -> %d triangles" % (was, count()))
PY
    timeout 300 blender -b --factory-startup --python-exit-code 3 --python "$S/work/size.py" -- "$S/work/free/$n.glb" "$out/$n.glb" "$@" 2>&1 | grep -E '^LIGHTER|Error' | sed 's/^LIGHTER/[game] lighter:/'
    [ -s "$out/$n.glb" ] || fail "$n could not be made the right size"
    [ -f "$P/CREDITS.md" ] || printf '# Credits\n\n' >"$P/CREDITS.md"; grep -q "^- $n:" "$P/CREDITS.md" || echo "- $n: Mint free 3D library (mint.gg), CC0" >>"$P/CREDITS.md"
    measure "$out/$n.glb"; timeout 900 godot --headless --path "$P" --import >/dev/null 2>&1; say "res://models/free/$n.glb stands on the ground, its middle at 0. Look at it once: turn=90 if its front is not at -Z."
  fi
  echo "AURA_GAME_OK"
}

# plays the game as a tester would; every "TEST bad" and every error the game prints is a bug
# what a person would see at once, for both test players: a camera in a wall, a hero who is hidden or tiny, a world that ends
eyes() { cat <<'GD'

var _seen := {"n": 0, "wall": 0, "hidden": 0, "tiny": 0, "edge": 0}
func _eyes(top: Window):
	var c := top.get_camera_3d(); if c == null or top.get_tree().paused: return
	var space := c.get_world_3d().direct_space_state; if space == null: return
	_seen.n += 1; if _seen.n == 20: _town(top)
	var q := PhysicsPointQueryParameters3D.new(); q.position = c.global_position
	for h in space.intersect_point(q): if h.collider is StaticBody3D: _seen.wall += 1; break
	var hero: Node3D = null
	for n in top.find_children("*", "CharacterBody3D", true, false) + top.find_children("*", "VehicleBody3D", true, false):
		if hero == null or n.is_in_group("player") or n.global_position.distance_to(c.global_position) < hero.global_position.distance_to(c.global_position) and not hero.is_in_group("player"): hero = n
	if hero == null or hero.global_position.distance_to(c.global_position) < 1.0 or hero.global_position.distance_to(c.global_position) > 80.0: return
	var at := hero.global_position
	if not c.is_position_behind(at):
		if absf(c.unproject_position(at).y - c.unproject_position(at + Vector3.UP * 1.8).y) < top.get_visible_rect().size.y * 0.06: _seen.tiny += 1
		var ray := PhysicsRayQueryParameters3D.create(c.global_position, at + Vector3.UP * 1.2, 0xFFFFFFFF, [hero.get_rid()]); var hit := space.intersect_ray(ray)
		if not hit.is_empty() and hit.collider is StaticBody3D and hit.position.distance_to(at) > 1.5: _seen.hidden += 1
	var open := 0
	for i in 8:
		var d := at + Vector3.FORWARD.rotated(Vector3.UP, i * TAU / 8) * 45.0
		if space.intersect_ray(PhysicsRayQueryParameters3D.create(d + Vector3.UP * 150, d + Vector3.DOWN * 150)).is_empty(): open += 1
	var fog := c.get_world_3d().environment; if open >= 3 and not (fog and fog.fog_enabled): _seen.edge += 1

# houses that are bare boxes, and a town on a ruler
func _town(top: Window):
	var bare := 0; var square := 0; var all := 0
	for m: MeshInstance3D in top.find_children("*", "MeshInstance3D", true, false):
		if not m.is_visible_in_tree() or not m.mesh: continue
		var b := m.get_aabb().size * m.global_basis.get_scale()
		if b.y < 5.0 or minf(b.x, b.z) < 3.0 or maxf(b.x, b.z) > 60.0 or b.y < 0.4 * maxf(b.x, b.z): continue      # not a hill or a piece of ground
		all += 1; if absf(wrapf(m.global_rotation.y, -PI / 4, PI / 4)) < 0.03: square += 1
		var a := m.get_active_material(0)
		if m.mesh is BoxMesh and (a == null or a is StandardMaterial3D and a.albedo_texture == null and a.detail_albedo == null): bare += 1
	if bare >= 8: print("TEST bad %d houses or blocks are bare boxes of one colour. Take a real town (aura-game world <project> town) or real models (aura-game free find house), or RealCity from your skill realistic-graphics" % bare)
	elif all >= 16 and square == all and bare == 0 and top.find_children("*", "RealTown", true, false).is_empty() and not top.find_children("*", "", true, false).any(func(n): return n.get_script() and n.get_script().get_global_name() in ["RealTown", "RealPark"]): print("TEST note all %d large things stand square to each other like on a ruler: a grown place has streets and houses at many angles (aura-game world <project> town)" % all)

func _tell():
	var n := float(maxi(_seen.n, 1)); if _seen.n < 20: return
	if _seen.wall / n > 0.03: print("TEST bad the camera is inside a wall in %d of 100 pictures: let a ball (cast_motion) feel the way from the hero's head to the camera, or use RealCity.Cam" % (_seen.wall * 100 / n))
	if _seen.hidden / n > 0.3: print("TEST bad something stands between the camera and the player in %d of 100 pictures" % (_seen.hidden * 100 / n))
	if _seen.tiny / n > 0.5: print("TEST note the player is very small on the screen most of the time: bring the camera closer")
	if _seen.edge / n > 0.5: print("TEST note one can see where the ground ends: build on around the player (RealCity does) or hide the end with fog, hills or water")
GD
}

player() { cat <<'GD'
extends SceneTree
## A player for any Godot game: it presses every button it finds, holds the game's own actions, drags and taps for a minute of
## game time, goes back and forth between the screens, and leaves the errors to the log. Lines: "TEST ok|bad|note ...".
var f := 0
var seen := {}
var pressed := 0
var held := ""
var acts: Array[String] = []
var finger := Vector2.INF
var button: Control
var low := 0
var rng := RandomNumberGenerator.new()
const LEAVE := ["quit", "exit", "leave game", "delete", "reset", "buy", "rate", "share"]

func _initialize():
	rng.seed = 7
	auto_accept_quit = false
	var main := str(ProjectSettings.get_setting("application/run/main_scene", ""))
	if main == "" or change_scene_to_file(main) != OK: print("TEST bad the first scene cannot be opened: ", main); quit(); return
	for a in InputMap.get_actions():
		var n := str(a)
		if not n.begins_with("ui_") or n in ["ui_left", "ui_right", "ui_up", "ui_down", "ui_accept"]: acts.append(n)

func touch(p: Vector2, down: bool):
	var q := root.get_screen_transform() * p
	var e := InputEventScreenTouch.new(); e.pressed = down; e.position = q; Input.parse_input_event(e)
	if Input.emulate_mouse_from_touch: return   # Godot makes the mouse press itself
	var m := InputEventMouseButton.new(); m.button_index = MOUSE_BUTTON_LEFT; m.pressed = down; m.position = q; m.global_position = q
	m.button_mask = MOUSE_BUTTON_MASK_LEFT if down else 0; Input.parse_input_event(m)

func drag(p: Vector2, by: Vector2):
	var q := root.get_screen_transform() * p
	var e := InputEventScreenDrag.new(); e.position = q; e.relative = by; Input.parse_input_event(e)
	if Input.emulate_mouse_from_touch: return
	var m := InputEventMouseMotion.new(); m.position = q; m.global_position = q; m.relative = by; m.button_mask = MOUSE_BUTTON_MASK_LEFT; Input.parse_input_event(m)

func key(code: Key, down: bool):
	var e := InputEventKey.new(); e.keycode = code; e.physical_keycode = code; e.pressed = down; Input.parse_input_event(e)

func named(b: Control) -> String:
	var t: String = b.text if "text" in b else ""
	return (t if t.strip_edges() != "" else str(b.name)).strip_edges().left(40)

func buttons(n: Node, out: Array):
	if n is BaseButton and n.is_visible_in_tree() and not n.disabled and n.mouse_filter != Control.MOUSE_FILTER_IGNORE: out.append(n)
	for c in n.get_children(true): buttons(c, out)

func _process(_d) -> bool:
	f += 1
	if f == 2 and DisplayServer.get_name() == "headless":   # it has no window: give it the size the game was made for
		root.size = Vector2i(ProjectSettings.get_setting("display/window/size/viewport_width", 1152), ProjectSettings.get_setting("display/window/size/viewport_height", 648))
	if f == 30:
		if current_scene == null: print("TEST bad there is no scene on the screen after the start"); quit(); return false
		low = int(Performance.get_monitor(Performance.OBJECT_NODE_COUNT))
	if f < 30: return false
	var all := root.get_visible_rect().size
	match f % 40:
		0:
			var list := []; buttons(root, list)
			list = list.filter(func(b): return not LEAVE.any(func(w): return named(b).to_lower().contains(w)))
			for b in list:
				var c: Vector2 = b.get_global_rect().get_center()
				var id := named(b)
				if not seen.has(id):
					seen[id] = 0
					if not Rect2(Vector2.ZERO, all).has_point(c) and b.get_canvas_layer_node() == null and not inside_scroll(b): print("TEST note the button \"%s\" is outside the screen" % id)
			list.sort_custom(func(a, b): return seen[named(a)] < seen[named(b)])
			button = list[0] if list.size() and (seen[named(list[0])] == 0 or rng.randf() < 0.35) else null
			if button:
				seen[named(button)] += 1; pressed += 1; finger = button.get_global_transform_with_canvas() * (button.size / 2)
			else: finger = Vector2(rng.randf_range(0.05, 0.95), rng.randf_range(0.1, 0.95)) * all
			touch(finger, true)
		4: if button: touch(finger, false); finger = Vector2.INF
		8, 14, 20, 26:
			if finger != Vector2.INF:
				var by := Vector2(rng.randf_range(-60, 60), rng.randf_range(-60, 60)); finger += by; drag(finger, by)
			if f % 40 == 8 and acts.size():
				held = acts[rng.randi() % acts.size()]; Input.action_press(held)
				var e := InputEventAction.new(); e.action = held; e.pressed = true; Input.parse_input_event(e)
			if f % 40 == 14: key([KEY_W, KEY_A, KEY_S, KEY_D, KEY_SPACE, KEY_LEFT, KEY_RIGHT, KEY_UP, KEY_DOWN, KEY_ENTER][(f / 40) % 10], true)
		34:
			if finger != Vector2.INF: touch(finger, false); finger = Vector2.INF
			key([KEY_W, KEY_A, KEY_S, KEY_D, KEY_SPACE, KEY_LEFT, KEY_RIGHT, KEY_UP, KEY_DOWN, KEY_ENTER][(f / 40) % 10], false)
			if held != "":
				Input.action_release(held); var e := InputEventAction.new(); e.action = held; e.pressed = false; Input.parse_input_event(e); held = ""
	if f == 1800:   # the phone rings: the app goes to the background and comes back
		root.propagate_notification(Node.NOTIFICATION_APPLICATION_PAUSED); root.propagate_notification(Node.NOTIFICATION_APPLICATION_FOCUS_OUT)
	if f == 1830:
		root.propagate_notification(Node.NOTIFICATION_APPLICATION_RESUMED); root.propagate_notification(Node.NOTIFICATION_APPLICATION_FOCUS_IN)
	if f % 15 == 0: _eyes(root)
	if f >= 3600:
		_tell()
		var n := int(Performance.get_monitor(Performance.OBJECT_NODE_COUNT))
		if n > low * 6 + 4000: print("TEST bad things pile up while playing: %d nodes at the start, %d after a minute" % [low, n])
		if current_scene == null: print("TEST bad the screen is empty after a minute")
		print("TEST ok played a minute of game time, %d presses on %d buttons: %s" % [pressed, seen.size(), ", ".join(seen.keys()).left(200)]); quit()
	return false

func inside_scroll(n: Node) -> bool:
	while n: if n is ScrollContainer: return true
	else: n = n.get_parent()
	return false
GD
eyes; }

# any Godot game that did not start from aura-game: AURA_ANY_GAME
play_any() {
  local name="$1" p="$2" l="$S/work/test-$1.log" t code bugs
  mkdir -p "$S/work"; player >"$S/work/play.gd"
  timeout 900 godot --headless --path "$p" --import >/dev/null 2>&1
  say "the test player presses every button and plays for a minute of game time..."
  t="$(mktemp -d)"   # its own save files, so the test never touches the user's
  XDG_DATA_HOME="$t" timeout "${AURA_TEST_SECONDS:-240}" godot --headless --path "$p" --fixed-fps 60 -s "$S/work/play.gd" >"$l" 2>&1; code=$?
  rm -rf "$t"
  grep '^TEST ' "$l" | sort -u
  # a line like "ERROR: ..." counts when the game's own script caused it
  bugs="$(awk '/^TEST bad|SCRIPT ERROR|Parse Error|Compile Error|Failed to load script/ { print; next } /^ERROR: / { e = $0; next } e != "" && /res:\/\// { print e; e = "" }' "$l" | sort | uniq -c | sort -rn | head -12)"
  case "$code" in
    124) bugs="$bugs
the game froze or is far too slow: a minute of game time was not over after ${AURA_TEST_SECONDS:-240} seconds";;
    13[0-9]) bugs="$bugs
the game crashed (exit $code)";;
  esac
  if [ -n "$bugs" ]; then
    echo "$bugs"; grep -A6 -E 'SCRIPT ERROR|^ERROR: ' "$l" | grep -oE 'res://[^ )]+' | sort | uniq -c | sort -rn | head -8
    fail "the test player found bugs (above, with how often and where). Repair the cause and run: aura-game test $name"
  fi
  grep -q '^TEST ok' "$l" || say "note: the game ended by itself before the minute was over"
  echo "AURA_GAME_OK the test player found no bug"
}

tests() {
  local name="$1" p="$2" l="$S/work/test-$1.log" bugs
  [ -f "$p/game/shell.gd" ] || { play_any "$name" "$p"; return; }
  [ ! -f "$p/game/test.gd" ] || { kit_gd test; eyes; } >"$p/game/test.gd"      # always the newest test player
  if [ ! -f "$p/game/test.gd" ] || ! grep -q 'game/test.gd' "$p/game/shell.gd"; then fail "game/test.gd or its line in game/shell.gd is gone: put them back"; fi
  timeout 900 godot --headless --path "$p" --import >/dev/null 2>&1      # files that came in since the last run
  say "the test player plays three levels and presses every button..."
  timeout 280 godot --headless --path "$p" --fixed-fps 60 --quit-after 6000 -- test >"$l" 2>&1 & local a=$!
  if command -v xvfb-run >/dev/null 2>&1; then
    timeout 200 xvfb-run -a -s "-screen 0 1600x1000x24" godot --path "$p" --resolution 1280x576 --rendering-driver opengl3 --rendering-method gl_compatibility --audio-driver Dummy --fixed-fps 60 --quit-after 120 -- test >"$l.touch" 2>&1
  else : >"$l.touch"; say "the touch buttons were not tried: xvfb-run is not installed"; fi
  wait "$a"
  grep -h '^TEST ' "$l" "$l.touch" | sort -u
  ! command -v xvfb-run >/dev/null 2>&1 || grep -q '^TEST .*button' "$l.touch" || say "note: the touch buttons could not be tried in time on this machine"
  bugs="$(grep -hE '^TEST bad|SCRIPT ERROR|SHADER ERROR|Parse Error|Compile Error|Failed to load|^ERROR: ' "$l" "$l.touch" | grep -vE 'resources still in use|ObjectDB|RID allocations|Compatibility renderer|only (available|supported)|leaked|V-Sync|Pages in use|never freed|Unreferenced static string' | sort | uniq -c | sort -rn | head -12)"
  ! grep -q 'played three levels, 0 times to an end' "$l" || grep -v '^[[:space:]]*#' "$p/game/rules.gd" "$p"/scripts/*.gd 2>/dev/null | grep -qE 'Shell\.(win|lose)\(' || bugs="$bugs
the game never ends: nothing calls Shell.win(text, points) or Shell.lose(text, points), so the player can neither win nor lose"
  grep -q 'TEST ok played three levels' "$l" || bugs="$bugs
the game did not get through three levels"
  if [ -n "$bugs" ]; then echo "$bugs"; grep -hE -A2 'SCRIPT ERROR' "$l" "$l.touch" | grep 'at:' | sort -u | head -8; fail "the test player found bugs (above). Repair them and run: aura-game test $name"; fi
  echo "AURA_GAME_OK the test player found no bug"
}

add() {
  local name="${1:-}" pack="${2:-}" d m f got=(); project "$name"; [ -f "$P/project.godot" ] || fail "there is no project $name"
  [ $# -ge 3 ] || fail "usage: aura-game add <project> <pack> <model>..."
  shift 2; d="$(kit "$pack")" || fail "no pack $pack"
  for m in "$@"; do
    f="$(files "$d" | while read -r x; do [ "$(plain "$x")" = "$(plain "$m")" ] && echo "$x"; done | head -1)"
    [ -n "$f" ] || { say "there is no model '$m' in $pack (see: aura-game models $pack)"; continue; }
    take "$f" "$P/models/$pack"; got+=("$P/models/$pack/$(basename "$f")")
  done
  [ ${#got[@]} -gt 0 ] || fail "nothing was added"
  measure "${got[@]}"; timeout 600 godot --headless --path "$P" --import >/dev/null 2>&1
  echo "AURA_GAME_OK added ${#got[@]} to $P/models/$pack (load with res://models/$pack/<file name>)"
}

known
case "${1:-}" in
  new) shift; new "$@";;
  real) shift; real "$@";;
  world) shift; world "$@";;
  free) shift; free "$@";;
  example) case " $KINDS " in *" ${2:--} "*) echo "# To learn from only. A game made of these lines is refused."; kit_gd "$2"; echo "AURA_GAME_OK";; *) fail "the kind is one of: $KINDS";; esac;;
  fresh) shift; [ -n "${1:-}" ] || fail "name the project"; case "$1" in /*) P="$1";; *) project "$1";; esac; [ -f "$P/project.godot" ] || fail "there is no project $1"; fresh "$(basename "$P")" "$P"; echo "AURA_GAME_OK a game of its own";;
  add) shift; add "$@";;
  test) shift; [ -n "${1:-}" ] || fail "name the project"; case "$1" in /*) P="$1";; *) project "$1";; esac; [ -f "$P/project.godot" ] || fail "there is no project $1"; fresh "$(basename "$P")" "$P"; tests "$(basename "$P")" "$P";;
  look) shift; project "${1:-}"; [ -f "$P/project.godot" ] || fail "there is no project ${1:-}"; n="$1"; shift; s=6; case "${1:-}" in [1-9]|[1-9][0-9]) s="$1"; shift;; esac; [ "$s" -le 60 ] || s=60
    look "$n" "$s" "$@" && echo "AURA_GAME_OK $S/out/$n-play.png" || fail "no picture";;
  packs) echo "$PACKS" | awk -F'|' '{ print $1 ": " $5 }'; echo "AURA_GAME_OK";;
  models) d="$(kit "${2:-}")" || fail "no pack ${2:-}"; files "$d" | while read -r x; do plain "$x"; done | grep -i -- "${3:-}" | sort -u | paste -sd' ' -; echo "AURA_GAME_OK";;
  *) usage; fail "say what to do (see above)";;
esac
