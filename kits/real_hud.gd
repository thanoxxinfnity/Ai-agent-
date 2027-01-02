class_name RealHud
extends CanvasLayer
## What the player reads at a glance, for Godot 4: health, a mark with metres on the goal (an arrow at the edge when it is out of sight), a round map with streets
## or trails and red dots for enemies, a cross to aim with and a mark for hits, red edges when hurt, a line of text. Colours from the game's own LOOK.
##   hud = RealHud.new(); hud.hero = hero; hud.map = town; add_child(hud)      # map: a RealTown or a RealPark, or nothing
##   hud.target = Vector3(...)  or a Node3D, or null;  hud.say("Radio is back");  hud.note = "12 / 90";  hud.hit()
var hero: Node3D
var map: Node
var target: Variant = null
var note := ""                      # small text beside the health: ammunition, parcels
var tint := Color(1, 0.75, 0.3)
var foe := "enemy"                  # group shown as red dots
var zoom := 75.0                    # metres from the middle of the map to its rim
var _c := Control.new(); var _say := ""; var _t := 0.0; var _hit := 0.0; var _red := 0.0; var _bar := 1.0; var _lines: Array = []; var _font: Font

func _ready() -> void:
	layer = 20; _c.set_anchors_preset(Control.PRESET_FULL_RECT); _c.mouse_filter = Control.MOUSE_FILTER_IGNORE; add_child(_c); _c.draw.connect(_draw_all); _font = load("res://game/font.ttf") if ResourceLoader.exists("res://game/font.ttf") else ThemeDB.fallback_font
	if map and map.has_method("map_lines"): _lines = map.map_lines()
	if hero and hero.has_signal("hurt_by"): hero.hurt_by.connect(func(p): _red = clampf(_red + p / 30.0, 0.35, 1.0))
func say(text: String, seconds := 3.5) -> void: _say = text; _t = seconds
func hit() -> void: _hit = 0.18
func _process(d: float) -> void: _t -= d; _hit -= d; _red = maxf(0, _red - d * 1.1); _c.visible = get_tree().get_root().get_node_or_null("Shell") == null or get_tree().get_root().get_node("Shell").running; _c.queue_redraw()
func _text(p: Vector2, s: String, size: int, c: Color, mid := true) -> void:
	var w := _font.get_string_size(s, 0, -1, size).x; var q := p - Vector2(w / 2 if mid else 0.0, 0); _c.draw_string_outline(_font, q, s, 0, -1, size, 6, Color(0, 0, 0, 0.55 * c.a)); _c.draw_string(_font, q, s, 0, -1, size, c)

func _draw_all() -> void:
	var z := _c.size; var cam := get_viewport().get_camera_3d(); if not is_instance_valid(hero) or cam == null or z.x < 420 or z.y < 320: return
	if typeof(target) == TYPE_OBJECT and not is_instance_valid(target): target = null
	if _red > 0:                                                         # red edges
		for i in 10: var k := i * 9.0; _c.draw_rect(Rect2(Vector2(k, k), z - Vector2(k, k) * 2), Color(0.75, 0.05, 0.03, _red * 0.34 * (1 - i / 10.0)), false, 10)
	var goal: Variant = target.global_position if target is Node3D else target if target is Vector3 else null
	if "health" in hero:                                                 # health, in the middle below
		var h := clampf(hero.health / 100.0, 0, 1); _bar = move_toward(_bar, h, 0.006); var r := Rect2(z.x / 2 - 150, z.y - 44, 300, 13); _c.draw_rect(r.grow(3), Color(0, 0, 0, 0.5)); _c.draw_rect(Rect2(r.position, Vector2(300 * _bar, 13)), Color(0.9, 0.35, 0.2)); _c.draw_rect(Rect2(r.position, Vector2(300 * h, 13)), Color(0.93, 0.95, 0.93) if h > 0.3 else Color(0.95, 0.25, 0.15))
		if note != "": _text(Vector2(z.x / 2, z.y - 58), note, 22, Color.WHITE)
	if "gun" in hero and hero.gun:                                       # the cross
		var m := z / 2; var on: bool = hero.aim; var g := 9.0 if on else 15.0; var col := Color(1, 1, 1, 0.9 if on else 0.55)
		for d: Vector2 in [Vector2.UP, Vector2.DOWN, Vector2.LEFT, Vector2.RIGHT]: _c.draw_line(m + d * g, m + d * (g + 9), Color(0, 0, 0, 0.5), 4); _c.draw_line(m + d * g, m + d * (g + 9), col, 2)
		_c.draw_circle(m, 1.8, col)
		if _hit > 0: for d: Vector2 in [Vector2(1, 1), Vector2(-1, 1), Vector2(1, -1), Vector2(-1, -1)]: _c.draw_line(m + d * 7, m + d * 15, Color(1, 0.35, 0.25), 3)
	if goal != null:                                                     # the goal in the picture
		var p: Vector3 = goal + Vector3.UP * 2.4; var behind := cam.is_position_behind(p); var q := cam.unproject_position(p); var m := z / 2; if behind: q = m - (q - m)
		var far := hero.global_position.distance_to(goal); var box := Rect2(Vector2(70, 110), z - Vector2(140, 210))
		if behind or not box.has_point(q):
			var v := (q - m); if behind and v.length() < 1: v = Vector2.DOWN
			v = v.normalized(); var k := minf((box.size.x / 2) / maxf(absf(v.x), 0.001), (box.size.y / 2) / maxf(absf(v.y), 0.001)); q = m + v * k; var n := v.orthogonal(); _c.draw_colored_polygon(PackedVector2Array([q + v * 22, q - v * 6 + n * 14, q - v * 6 - n * 14]), tint); q -= v * 24
		else: var s := 10.0 + sin(Time.get_ticks_msec() * 0.005) * 2; _c.draw_colored_polygon(PackedVector2Array([q + Vector2(0, -s), q + Vector2(s, 0), q + Vector2(0, s), q + Vector2(-s, 0)]), tint)
		_text(q + Vector2(0, 32), "%d m" % roundi(far), 20, Color.WHITE)
	if _t > 0: _text(Vector2(z.x / 2, z.y * 0.24), _say, 30, Color(1, 1, 1, clampf(_t, 0, 1)))
	if map == null: return                                               # the map: what lies ahead is above
	var o := Vector2(z.x - 210, 104); var R := 82.0; var a := hero.global_position; var yaw: float = cam.global_rotation.y; var f := func(x: Vector2) -> Vector2: return (x - Vector2(a.x, a.z)).rotated(yaw) * R / zoom
	_c.draw_circle(o, R + 4, Color(0, 0, 0, 0.55)); _c.draw_circle(o, R, Color(0.1, 0.12, 0.12, 0.62))
	for l: PackedVector2Array in _lines:
		for i in l.size() - 1:
			var p: Vector2 = f.call(l[i]); var q: Vector2 = f.call(l[i + 1]); var d := q - p; var A := d.length_squared(); if A < 0.01: continue
			var b := p.dot(d); var D := b * b - A * (p.length_squared() - R * R); if D <= 0: continue
			D = sqrt(D); var s := clampf((-b - D) / A, 0, 1); var e := clampf((-b + D) / A, 0, 1); if e > s: _c.draw_line(o + p + d * s, o + p + d * e, Color(0.85, 0.87, 0.84, 0.75), 5.0 if R / zoom > 0.8 else 3.0)
	for e in get_tree().get_nodes_in_group(foe):
		if e is Node3D and e != hero: var q: Vector2 = f.call(Vector2(e.global_position.x, e.global_position.z)); if q.length() < R: _c.draw_circle(o + q, 4.5, Color(0.95, 0.25, 0.15))
	if goal != null: var q: Vector2 = f.call(Vector2(goal.x, goal.z)); _c.draw_circle(o + q.limit_length(R - 6), 6.5, tint)
	_c.draw_arc(o, R + 2, 0, TAU, 48, Color(1, 1, 1, 0.7), 2.5, true); _c.draw_colored_polygon(PackedVector2Array([o + Vector2(0, -9), o + Vector2(6.5, 7), o + Vector2(0, 3.5), o + Vector2(-6.5, 7)]), Color.WHITE)
