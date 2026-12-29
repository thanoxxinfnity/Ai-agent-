---
name: game-maker-2d-action
description: Tested Godot starters for 2D action games - platformer, arena survivor (shooter from above), lane runner, tower defence - plus a worked example of a brand new idea and an empty template. Part of the game-maker skill, needs kit.md.
---

# 2D games with movement

Part of the skill `game-maker`. Needs `kit.md` (the base) unpacked into the same folder. Each file is one complete game with its own test robot. Everything is drawn from code, so there is nothing to download; pictures can replace the shapes later.

| Game | How it is built | Change these first |
|---|---|---|
| `platformer.gd` | the level is text, one letter for each tile; the body moves on x, then on y | `LEVEL`, `RUN`, `JUMP`, `FALL` |
| `arena.gd` | hundreds of enemies as plain arrays, sorted into squares so each one looks only at its neighbours | `UPS`, the numbers in `step`, `GOAL` |
| `runner.gd` | three lanes and a camera that is one line of maths (`_at`) | the kinds in `things`, `speed` |
| `tower.gd` | a path of points, enemies are only "metres walked" | `WAY`, `KIND`, the strength of a wave in `step` |
| `lighthouse.gd` | the example for a new idea, see section 3.2 of the skill `game-maker` | everything |
| `blank.gd` | the empty template | everything |

## Rules that hold for all of them

- **Jump height and gap width belong together.** Height is `JUMP² / (2 * FALL)`, time in the air is `2 * JUMP / FALL`, width is that time times `RUN`. With the numbers here: 137 pixels high (2.8 tiles) and 239 pixels wide (just under 5 tiles). Build gaps of at most 4 tiles and steps of at most 2. Watch for a ceiling above a gap: it cuts the jump short, and the level cannot be finished. That happened in this very level, and only the robot found it.
- **A level is finished when the robot reaches its end.** After each change of `LEVEL` run the robot.
- **Difficulty is a curve with one number.** In `tower.gd` it is the power 1.62 of the wave number: with 1.55 even wild touches won, with 1.75 the robot lost at wave 10.
- **Enemies push each other apart**, or a crowd becomes one dot.
- **The camera** follows softly and looks a little ahead.

## Code

#### file: kit/games/platformer.gd
```gdscript
extends Game2D
## run, jump, coins, enemies, a flag. The level is text: change it and you have a new level
const T := 48.0                  # size of a tile
const LEVEL := [
"........................................................................................",
"........................................................................................",
"..............................o.o.........................o.o.o.........................",
"..............o.o.o..........=====.......................=======...........o.o..........",
"............=======....................o..............................=======...........",
"......................e............o..===..o................e...........................",
".....o.o.............####........====.....===....o.o.......####....e.........====.......",
"...........==....................................#####..............###.................",
"P......e...........o.o......e.....o.o.......e.......................................F...",
"#############..###########..########..##########...################...#######..#########",
"#############..###########..########..##########...################...#######..#########"]
const RUN := 330.0; const JUMP := 760.0; const FALL := 2100.0
var solid := {}                  # Vector2i -> true for whole tiles, "half" for the ones you can jump through from below
var coins := {}
var foes := []                   # [rect, direction]
var me := Rect2(0, 0, 34, 44)
var v := Vector2.ZERO
var ground := 0.0                # seconds since the feet left the ground: a jump still works for a moment
var want := 0.0                  # seconds since the jump button: it counts if you press a little early
var lives := 3
var start := Vector2.ZERO
var flag := Vector2.ZERO
var safe := 0.0
var face := 1.0

func title() -> String: return "Platformer"
func help() -> String: return "Reach the flag. Collect coins and stomp slimes."
func info() -> String: return "Coins %d     Lives %d" % [score, lives]
func progress() -> float: return maxf(me.position.x, 0.0) + score * 10.0
func setup() -> void:
	back = Color(0.45, 0.70, 0.92); RenderingServer.set_default_clear_color(back); pad.setup(true, false, [["jump", "Jump", KEY_SPACE]])
	for y in LEVEL.size(): for x in LEVEL[y].length():
		var c: String = LEVEL[y][x]; var p := Vector2(x, y) * T
		match c:
			"#": solid[Vector2i(x, y)] = true
			"=": solid[Vector2i(x, y)] = "half"
			"o": coins[Vector2i(x, y)] = true
			"e": foes.append([Rect2(p + Vector2(4, 14), Vector2(40, 34)), -1.0])
			"P": start = p
			"F": flag = p
	me.position = start
func _near(r: Rect2) -> Array:
	var l := []; var a := Vector2i((r.position / T).floor()); var b := Vector2i((r.end / T).floor())
	for y in range(a.y, b.y + 1): for x in range(a.x, b.x + 1):
		var k = solid.get(Vector2i(x, y)); if k == null: continue
		if k is String and (v.y <= 0.0 or me.end.y > y * T + 1.0): continue      # half tiles only carry you when you come from above
		l.append(Rect2(Vector2(x, y) * T, Vector2(T, T)))
	return l
func step(dt: float) -> void:
	safe -= dt; ground += dt; want += dt
	v.x = move_toward(v.x, pad.move.x * RUN, dt * (2600.0 if pad.move.x != 0.0 else 3200.0)); if absf(v.x) > 20.0: face = signf(v.x)
	if pad.just("jump"): want = 0.0
	if want < 0.12 and ground < 0.10: v.y = -JUMP; want = 9.0; ground = 9.0; Sfx.play("jump")
	v.y = minf(v.y + FALL * dt * (1.0 if v.y > 0.0 or pad.held.has("jump") else 2.2), 1100.0)      # let go early: a short hop
	var q := slide(me, v, dt, _near); me = q.r; v = q.v; if q.hit.floor: ground = 0.0
	me.position.x = maxf(me.position.x, 0.0)
	var c := Vector2i((me.get_center() / T).floor())
	for d in [Vector2i.ZERO, Vector2i.UP]: if coins.has(c + d): coins.erase(c + d); score += 1; Sfx.play("coin"); burst((Vector2(c + d) + Vector2(0.5, 0.5)) * T, Color.GOLD, 8)
	for f in foes.duplicate():
		var r: Rect2 = f[0]; r.position.x += f[1] * 90.0 * dt; var foot := Vector2i(int(floorf((r.get_center().x + f[1] * 24.0) / T)), int(floorf((r.end.y + 4.0) / T)))
		if not solid.has(foot) or solid.has(foot + Vector2i.UP): f[1] = -f[1]            # turns at the edge and at a wall
		f[0] = r
		if r.intersects(me):
			if v.y > 60.0 and me.end.y < r.get_center().y + 10.0: foes.erase(f); v.y = -480.0; score += 2; Sfx.play("pop"); burst(r.get_center(), Color(0.4, 0.8, 0.3)); shake = 5.0
			elif safe <= 0.0: _die()
	if me.position.y > LEVEL.size() * T + 200.0: _die()
	if me.position.distance_to(flag) < 50.0 or me.position.x > flag.x: score += lives * 5; end(true)
	cam = cam.lerp(Vector2(clampf(me.position.x - view().x * 0.40, 0.0, LEVEL[0].length() * T - view().x), LEVEL.size() * T - view().y), 1.0 - exp(-dt * 7.0))
func _die() -> void:
	lives -= 1; shake = 14.0; Sfx.play("hurt"); safe = 2.0; burst(me.get_center(), Color.INDIAN_RED, 20)
	if lives <= 0: end(false); return
	var x := me.position.x; me.position = start          # back to the last solid ground that lies behind
	for i in range(int(x / T), 0, -1): if solid.has(Vector2i(i, 9)) and solid.has(Vector2i(i - 1, 9)) and i < int(x / T) - 1: me.position = Vector2(i * T, 8 * T); break
	v = Vector2.ZERO
func bot(_dt: float) -> void:
	pad.move = Vector2.RIGHT; var x := int((me.end.x + 14.0) / T); var y := int((me.end.y + 4.0) / T); var gap := true
	for k in 4: gap = gap and not solid.has(Vector2i(x, y + k))
	var wall := solid.get(Vector2i(x, y - 1)) is bool; var foe := foes.any(func(f): return absf(f[0].position.y - me.position.y) < 40.0 and f[0].position.x - me.end.x > -10.0 and f[0].position.x - me.end.x < 70.0)
	if (gap or wall or foe) and ground == 0.0: pad.press("jump")
	elif v.y > 0.0: pad.let("jump")
func paint(c: CanvasItem) -> void:
	for i in 14:
		var x := i * 420.0 + cam.x * 0.6
		c.draw_circle(Vector2(x, 560), 210, Color(0.36, 0.62, 0.52))
		c.draw_circle(Vector2(x + 150, 130 + i % 3 * 40), 42, Color(1, 1, 1, 0.6))
		c.draw_circle(Vector2(x + 200, 140 + i % 3 * 40), 32, Color(1, 1, 1, 0.6))
	for k in solid:
		var r := Rect2(Vector2(k) * T, Vector2(T, T))
		var top := not solid.has(k + Vector2i.UP)
		c.draw_rect(r if solid[k] is bool else Rect2(r.position, Vector2(T, 16)), Color(0.45, 0.31, 0.22))
		if top:
			c.draw_rect(Rect2(r.position, Vector2(T, 12)), Color(0.40, 0.72, 0.30))
	for k in coins: c.draw_circle((Vector2(k) + Vector2(0.5, 0.5 + sin(time * 4.0 + k.x) * 0.06)) * T, 11, Color.GOLD)
	for f in foes: card(c, f[0], Color(0.38, 0.75, 0.32), Color(0.2, 0.4, 0.2), 14); for d in [-7, 7]: c.draw_circle(f[0].get_center() + Vector2(d + f[1] * 4.0, -4), 4, Color.BLACK)
	c.draw_rect(Rect2(flag + Vector2(10, -60), Vector2(5, 108)), Color.WHITE); c.draw_colored_polygon([flag + Vector2(15, -60), flag + Vector2(60, -42), flag + Vector2(15, -24)], Color.CRIMSON)
	if safe <= 0.0 or fmod(safe, 0.2) > 0.1:
		card(c, me, Color(0.90, 0.35, 0.25), Color(0.4, 0.1, 0.1), 9)
		c.draw_circle(me.get_center() + Vector2(face * 7.0, -8), 5, Color.WHITE)
		c.draw_circle(me.get_center() + Vector2(face * 9.0, -8), 2.5, Color.BLACK)
	paint_fx(c)
```

#### file: kit/games/arena.gd
```gdscript
extends Game2D
## seen from above: walk with the stick, the weapon fires by itself, pick one of three upgrades at every level. Hundreds of enemies are plain numbers in arrays, no nodes
const UPS := {rate = "Rapid Fire", dmg = "Heavy Rounds", more = "Extra Projectile", speed = "Swift Boots", heal = "Restore 40 Health", pull = "Wider Pickup Range"}
var me := Vector2.ZERO
var hp := 100.0
var foes := []                   # [place, life, speed, radius, colour, flash]
var shots := []                  # [place, speed, seconds left]
var gems := []
var stat := {rate = 0.55, dmg = 10.0, more = 1, speed = 230.0, pull = 90.0}
var xp := 0
var level := 1
var cool := 0.0
var spawn := 0.0
var choice := []                 # while it is not empty the game waits for a pick
const GOAL := 180.0

func title() -> String: return "Arena"
func help() -> String: return "Survive for 3 minutes. Your weapon fires automatically."
func info() -> String: return "Health %d     Level %d     Time %d / %d     Kills %d" % [maxf(hp, 0), level, time, GOAL, score]
func progress() -> float: return time + score
func setup() -> void: back = Color(0.16, 0.20, 0.17); RenderingServer.set_default_clear_color(back); pad.setup(true, false, [])
func _boxes() -> Array:
	var l := []
	for i in 3:
		l.append(Rect2(view() * 0.5 + Vector2(-480 + i * 330, -90), Vector2(300, 180)))
	return l
func step(dt: float) -> void:
	if choice.size() > 0:
		time -= dt; for p in pad.taps: for i in 3: if _boxes()[i].has_point(p): _pick(choice[i]); return
		return
	me += pad.move * stat.speed * dt; cool -= dt; spawn -= dt; cam = me - view() * 0.5
	if spawn <= 0.0 and foes.size() < 300:
		spawn = maxf(0.05, 0.75 - time * 0.0038); var big := rng.randf() < 0.04 + time * 0.0006; var a := rng.randf() * TAU
		foes.append([me + Vector2.from_angle(a) * view().length() * 0.55, (90.0 if big else 14.0) + time * (0.6 if big else 0.10), 70.0 if big else rng.randf_range(90, 130), 30.0 if big else 15.0, Color(0.75, 0.25, 0.3) if big else Color(0.45, 0.7, 0.35), 0.0])
	if cool <= 0.0 and foes.size() > 0:
		var n: Array = foes[0]; for f in foes: if f[0].distance_squared_to(me) < n[0].distance_squared_to(me): n = f
		if n[0].distance_to(me) < 520.0:
			cool = stat.rate; var a: float = (n[0] - me).angle(); Sfx.play("shoot", 1.3, -14.0)
			for i in stat.more: shots.append([me, Vector2.from_angle(a + (i - (stat.more - 1) * 0.5) * 0.14) * 720.0, 0.9])
	# enemies are sorted into squares of 64, so a bullet and a neighbour only look at a few of them
	var grid := {}
	for f in foes:
		var k := Vector2i((f[0] / 64.0).floor())
		if not grid.has(k):
			grid[k] = []
		grid[k].append(f)
	for f in foes:
		var d: Vector2 = me - f[0]; var go := d.normalized(); f[5] -= dt; for o in grid[Vector2i((f[0] / 64.0).floor())]: if o != f: var q: Vector2 = f[0] - o[0]; if q.length() < f[3] + o[3]: go += q.normalized() * 0.8
		f[0] += go * f[2] * dt; if d.length() < f[3] + 16.0: hp -= dt * (22.0 if f[3] > 20.0 else 12.0); shake = maxf(shake, 3.0)
	for s in shots:
		s[0] += s[1] * dt; s[2] -= dt; var k := Vector2i((s[0] / 64.0).floor())
		for x in [-1, 0, 1]:
			for y in [-1, 0, 1]:
				for f in grid.get(k + Vector2i(x, y), []):
					if s[2] > 0.0 and f[1] > 0.0 and f[0].distance_to(s[0]) < f[3] + 6.0:
						f[1] -= stat.dmg
						f[5] = 0.1
						s[2] = 0.0
						f[0] += s[1].normalized() * 6.0
						note(f[0], str(int(stat.dmg)), Color(1, 1, 0.7))
	for f in foes: if f[1] <= 0.0: score += 1; gems.append([f[0], 5 if f[3] > 20.0 else 1]); burst(f[0], f[4], 7); Sfx.play("pop", 1.0, -12.0)
	foes = foes.filter(func(f): return f[1] > 0.0 and f[0].distance_to(me) < 1500.0); shots = shots.filter(func(s): return s[2] > 0.0)
	for g in gems: var d: float = g[0].distance_to(me); if d < stat.pull: g[0] = g[0].move_toward(me, dt * 520.0); if d < 20.0: xp += g[1]; g[1] = 0; Sfx.play("coin", 1.4, -14.0)
	gems = gems.filter(func(g): return g[1] > 0)
	if xp >= 4 + level * 4: xp -= 4 + level * 4; level += 1; choice = UPS.keys(); _mix(choice); choice.resize(3); Sfx.play("win", 1.5, -8.0)
	if hp <= 0.0: end(false)
	elif time >= GOAL: end(true)
func _mix(a: Array) -> void: for i in range(a.size() - 1, 0, -1): var j := rng.randi() % (i + 1); var t = a[i]; a[i] = a[j]; a[j] = t       # with our own random numbers: the same seed gives the same game
func _pick(k: String) -> void:
	choice = []
	match k:
		"rate": stat.rate *= 0.82
		"dmg": stat.dmg += 6.0
		"more": stat.more += 1
		"speed": stat.speed += 25.0
		"heal": hp = minf(100.0, hp + 40.0)
		"pull": stat.pull += 60.0
func bot(_dt: float) -> void:
	if choice.size() > 0:
		var best := 0
		for i in 3:
			if ["heal", "speed", "pull", "dmg", "rate", "more"].find(choice[i]) > ["heal", "speed", "pull", "dmg", "rate", "more"].find(choice[best]):
				best = i
		pad.taps.append(_boxes()[best].get_center()); return
	var go := Vector2.ZERO
	for f in foes: var d: Vector2 = me - f[0]; if d.length() < 260.0: go += d.normalized() * (260.0 - d.length()) / 60.0
	if go.length() < 1.0: for g in gems: if g[0].distance_to(me) < 400.0: go += (g[0] - me).normalized() * 0.6; break
	pad.move = go.rotated(0.5).limit_length(1.0)
func paint(c: CanvasItem) -> void:
	var o := (cam / 80.0).floor() * 80.0; for i in 26: for j in 14: var p := o + Vector2(i, j) * 80.0; if posmod(hash(Vector2i(p / 80.0)), 5) == 0: c.draw_circle(p, 4, Color(1, 1, 1, 0.08))
	for g in gems: c.draw_colored_polygon([g[0] + Vector2(0, -8), g[0] + Vector2(6, 0), g[0] + Vector2(0, 8), g[0] + Vector2(-6, 0)], Color(0.4, 0.8, 1.0))
	for f in foes:
		c.draw_circle(f[0] + Vector2(0, f[3] * 0.7), f[3] * 0.8, Color(0, 0, 0, 0.25))
		c.draw_circle(f[0], f[3], Color.WHITE if f[5] > 0.0 else f[4])
		var e: Vector2 = (me - f[0]).normalized() * f[3] * 0.4
		c.draw_circle(f[0] + e.rotated(0.6), f[3] * 0.16, Color.BLACK)
		c.draw_circle(f[0] + e.rotated(-0.6), f[3] * 0.16, Color.BLACK)
	for s in shots: c.draw_line(s[0], s[0] - s[1] * 0.02, Color(1, 0.9, 0.5), 5.0)
	c.draw_circle(me + Vector2(0, 11), 14, Color(0, 0, 0, 0.3)); c.draw_circle(me, 17, Color(0.35, 0.55, 0.95)); c.draw_circle(me + Vector2(0, -3), 8, Color(0.95, 0.8, 0.65)); c.draw_rect(Rect2(me + Vector2(-24, -36), Vector2(48, 6)), Color(0, 0, 0, 0.5)); c.draw_rect(Rect2(me + Vector2(-24, -36), Vector2(48 * maxf(hp, 0) / 100.0, 6)), Color.LIME_GREEN)
	paint_fx(c)
	if choice.size() > 0: for i in 3: var r: Rect2 = _boxes()[i]; r.position += cam; card(c, r, Color(0.15, 0.17, 0.28, 0.97), Color.GOLD); text(c, r.get_center(), UPS[choice[i]], 24)
```

#### file: kit/games/runner.gd
```gdscript
extends Game2D
## endless: three lanes seen from behind, drawn with simple perspective. Flick left, right, up to jump, down to slide
var lane := 1
var x := 1.0                     # where the runner really is between the lanes
var y := 0.0
var vy := 0.0
var low := 0.0                   # seconds left of the slide
var things := []                 # [lane, distance, kind]. kinds: wall (change lane), bar (jump), gate (slide), coin
var speed := 16.0
var dist := 0.0
var next := 30.0
const GOAL := 2000.0

func title() -> String: return "Runner"
func help() -> String: return "Swipe to switch lanes, jump and slide. Run 2,000 m."
func info() -> String: return "%d m     Coins %d" % [dist, score]
func progress() -> float: return dist
func setup() -> void: back = Color(0.95, 0.72, 0.52); RenderingServer.set_default_clear_color(back); pad.setup(false, false, [])
func step(dt: float) -> void:
	speed = minf(34.0, 16.0 + dist * 0.010); dist += speed * dt; low -= dt
	if pad.swipe.x != 0.0: lane = clampi(lane + int(pad.swipe.x), 0, 2); Sfx.play("step")
	elif pad.swipe.y < 0.0 and y == 0.0: vy = 9.5; low = 0.0; Sfx.play("jump")
	elif pad.swipe.y > 0.0: low = 0.65; vy = minf(vy, -14.0); Sfx.play("step")
	x = move_toward(x, lane, dt * 9.0); y = maxf(0.0, y + vy * dt); vy = vy - 26.0 * dt if y > 0.0 else 0.0
	next -= speed * dt
	if next <= 0.0:                          # one row at a time. At least one lane is always free or passable, so no row is impossible
		next = maxf(13.0, speed * 0.75); var free_ := rng.randi() % 3
		for l in 3: if l != free_ and rng.randf() < 0.75: things.append([l, 95.0, ["wall", "wall", "bar", "gate"][rng.randi() % 4]])
		if rng.randf() < 0.7: for i in 4: things.append([free_, 95.0 + i * 2.2, "coin"])
	for t in things:
		var was: float = t[1]; t[1] -= speed * dt
		if was > 0.0 and t[1] <= 0.6 and absf(x - t[0]) < 0.55 and t[2] != "":
			if t[2] == "coin":
				if y < 1.6:
					score += 1
					t[2] = ""
					Sfx.play("coin")
			elif t[2] == "wall" or (t[2] == "bar" and y < 0.7) or (t[2] == "gate" and low <= 0.0): shake = 16.0; Sfx.play("boom"); end(false); return
	things = things.filter(func(t): return t[1] > -1.0)
	if dist >= GOAL: end(true)
func bot(_dt: float) -> void:
	var near := things.filter(func(t): return t[2] not in ["coin", ""] and t[1] < speed * 0.62 and t[1] > 0.0); var kind := func(l): return near.reduce(func(k, t): return t[2] if t[0] == l and k == "" else k, "")
	if absf(x - lane) > 0.05: return
	var k: String = kind.call(lane); if k == "": return
	for d in [-1, 1]: if lane + d >= 0 and lane + d < 3 and kind.call(lane + d) == "": pad.swipe = Vector2(d, 0); return
	for t in near: if t[0] == lane and t[1] < speed * 0.30: pad.swipe = Vector2.UP if k == "bar" else (Vector2.DOWN if k == "gate" else Vector2(1 if lane < 2 else -1, 0)); return
func _at(l: float, d: float, up: float) -> Vector2: var s := 5.0 / (d + 5.0); return Vector2(view().x * 0.5 + (l - 1.0) * 300.0 * s, view().y * 0.36 + (view().y * 0.52 - up * 130.0) * s)       # the whole camera in one line
func paint(c: CanvasItem) -> void:
	var v := view(); var hz := v.y * 0.36; c.draw_rect(Rect2(0, hz, v.x, v.y), Color(0.55, 0.62, 0.38)); c.draw_circle(Vector2(v.x * 0.5, hz), 90, Color(1, 0.9, 0.7)); c.draw_rect(Rect2(0, hz, v.x, 90), Color(0.55, 0.62, 0.38))
	c.draw_colored_polygon([_at(-0.6, 120, 0), _at(2.6, 120, 0), _at(2.6, -1.6, 0), _at(-0.6, -1.6, 0)], Color(0.38, 0.36, 0.42))
	for i in 24: var d := i * 5.0 - fmod(dist, 5.0); if d > -1.5: for l in [0.5, 1.5]: c.draw_line(_at(l, d, 0), _at(l, d + 2.0, 0), Color(1, 1, 1, 0.5), 30.0 / (d + 5.0))
	for i in range(12, -1, -1):
		var d := i * 9.0 - fmod(dist, 9.0)
		if d > 0.0:
			for s in [-1.4, 3.4]:
				var p := _at(s, d, 0)
				var q := 5.0 / (d + 5.0)
				c.draw_rect(Rect2(p - Vector2(9, 130) * q, Vector2(18, 130) * q), Color(0.4, 0.28, 0.2))
				c.draw_circle(p - Vector2(0, 170) * q, 75 * q, Color(0.28, 0.5, 0.3))
	var l := things.duplicate(); l.sort_custom(func(a, b): return a[1] > b[1]); var me := false
	for t in l + [null]:
		if not me and (t == null or t[1] < 0.3): me = true; _runner(c)
		if t == null or t[1] > 90.0: continue
		var a := _at(t[0] - 0.42, t[1], 0); var b := _at(t[0] + 0.42, t[1], 0); var w := b.x - a.x
		match t[2]:
			"wall": card(c, Rect2(a - Vector2(0, w * 1.25), Vector2(w, w * 1.25)), Color(0.75, 0.30, 0.25))
			"bar": card(c, Rect2(a - Vector2(0, w * 0.38), Vector2(w, w * 0.30)), Color(0.95, 0.75, 0.25))
			"gate": card(c, Rect2(a - Vector2(0, w * 1.3), Vector2(w, w * 0.72)), Color(0.35, 0.5, 0.85))
			"coin": c.draw_circle(_at(t[0], t[1], 0.6), 90.0 / (t[1] + 5.0), Color.GOLD)
	paint_fx(c)
func _runner(c: CanvasItem) -> void:
	var p := _at(x, 0.2, y); var h := 62.0 if low > 0.0 else 128.0; c.draw_circle(_at(x, 0.2, 0), 34, Color(0, 0, 0, 0.25)); var s := sin(dist * 1.3) * 16.0
	for d in [-1, 1]: c.draw_line(p + Vector2(d * 12, -h * 0.4), p + Vector2(d * 14, -maxf(0.0, s * d)), Color(0.2, 0.25, 0.45), 15.0)
	card(c, Rect2(p + Vector2(-26, -h), Vector2(52, h * 0.62)), Color(0.90, 0.35, 0.30), Color(0, 0, 0, 0.2), 14); c.draw_circle(p + Vector2(0, -h - 10), 20, Color(0.35, 0.22, 0.15))
```

#### file: kit/games/tower.gd
```gdscript
extends Game2D
## tower defence: tap a free square to build, tap a tower to improve it. Waves walk along a path of points
const S := 64.0
const WAY := [Vector2(-1, 3), Vector2(4, 3), Vector2(4, 7), Vector2(9, 7), Vector2(9, 2), Vector2(14, 2), Vector2(14, 8), Vector2(20, 8)]
const KIND := {arrow = [40, 170.0, 0.55, 9.0, Color(0.45, 0.70, 0.35)], frost = [60, 140.0, 0.9, 5.0, Color(0.45, 0.75, 0.95)], cannon = [90, 190.0, 1.5, 26.0, Color(0.80, 0.50, 0.30)]}       # price, reach, seconds, damage, colour
var road := {}
var towers := {}                 # Vector2i -> {k, lv, cd, a}
var foes := []                   # {d: way walked, hp, max, sp, slow, r}
var shots := []
var gold := 130
var lives := 15
var wave := 0
var left := 0
var gap := 4.0
var kind := "arrow"
const WAVES := 12

func title() -> String: return "Tower Defense"
func help() -> String: return "Select a tower and tap a free tile to build. Tap a tower to upgrade it."
func info() -> String: return "Gold %d     Lives %d     Wave %d / %d" % [gold, lives, wave, WAVES]
func progress() -> float: return wave * 100.0 + score
func setup() -> void:
	back = Color(0.36, 0.50, 0.28); RenderingServer.set_default_clear_color(back); pad.setup(false, false, [])
	for i in WAY.size() - 1:
		var a: Vector2 = WAY[i]
		while a != WAY[i + 1]:
			road[Vector2i(a)] = true
			a = a.move_toward(WAY[i + 1], 1.0)
		road[Vector2i(a)] = true
func at(d: float) -> Vector2:                 # the point after d squares of way
	for i in WAY.size() - 1:
		var L: float = WAY[i].distance_to(WAY[i + 1])
		if d <= L:
			return (WAY[i].lerp(WAY[i + 1], d / L) + Vector2(0.5, 0.5)) * S
		d -= L
	return (WAY[-1] + Vector2(0.5, 0.5)) * S
func long() -> float:
	var n := 0.0
	for i in WAY.size() - 1:
		n += WAY[i].distance_to(WAY[i + 1])
	return n
func price(t: Dictionary) -> int: return int(KIND[t.k][0] * (0.8 + t.lv * 0.6))
func _shop(i: int) -> Rect2: return Rect2(view().x * 0.5 - 330 + i * 225, view().y - 86, 210, 70)
func step(dt: float) -> void:
	for p in pad.taps: _tap(p)
	gap -= dt
	if gap <= 0.0 and left > 0:
		left -= 1; gap = maxf(0.35, 1.1 - wave * 0.05); var big := wave % 4 == 0 and left == 0; var h := (24.0 + pow(wave, 1.62) * 4.0) * (7.0 if big else 1.0); foes.append({d = 0.0, hp = h, max = h, sp = 1.0 if big else 1.55 + wave * 0.03, slow = 0.0, r = 26.0 if big else 15.0})
	elif gap <= 0.0 and foes.is_empty():
		if wave >= WAVES: score += lives * 10; end(true); return
		wave += 1; left = 7 + wave; gap = 2.0; gold += 15 + wave * 3; say("Wave %d" % wave, 1.5); Sfx.play("win", 0.8, -8.0)
	for f in foes: f.slow -= dt; f.d += f.sp * dt * (0.5 if f.slow > 0.0 else 1.0); if f.d >= long(): f.hp = -999.0; lives -= 1; shake = 9.0; Sfx.play("hurt"); if lives <= 0: end(false); return
	for c in towers:
		var t: Dictionary = towers[c]; var K: Array = KIND[t.k]; t.cd -= dt; var o := (Vector2(c) + Vector2(0.5, 0.5)) * S; var aim = null
		for f in foes: if f.hp > 0.0 and at(f.d).distance_to(o) < K[1] * (1.0 + t.lv * 0.08) and (aim == null or f.d > aim.d): aim = f                 # the one that is farthest along the way
		if aim == null: continue
		t.a = (at(aim.d) - o).angle(); if t.cd <= 0.0: t.cd = K[2]; shots.append({p = o, f = aim, k = t.k, dmg = K[3] * (1.0 + (t.lv - 1) * 0.75)}); Sfx.play("shoot", 1.5 if t.k == "arrow" else 0.8, -16.0)
	for s in shots:
		var q := at(s.f.d); s.p = s.p.move_toward(q, dt * 620.0); if s.p != q: continue
		var hit := foes.filter(func(f): return at(f.d).distance_to(q) < 70.0) if s.k == "cannon" else [s.f]; for f in hit: f.hp -= s.dmg; if s.k == "frost": f.slow = 1.6
		if s.k == "cannon": burst(q, Color.ORANGE, 14); shake = 3.0; Sfx.play("boom", 1.6, -14.0)
		s.dmg = 0.0
	for f in foes: if f.hp <= 0.0 and f.hp > -900.0: gold += 5 if f.r < 20.0 else 45; score += 10; burst(at(f.d), Color(0.7, 0.3, 0.5)); note(at(f.d), "+5" if f.r < 20.0 else "+45", Color.GOLD)
	foes = foes.filter(func(f): return f.hp > 0.0); shots = shots.filter(func(s): return s.dmg > 0.0)
func _tap(p: Vector2) -> void:
	for i in 3: if _shop(i).has_point(p): kind = KIND.keys()[i]; Sfx.play("tap"); return
	var c := Vector2i((p / S).floor())
	if towers.has(c):
		if gold >= price(towers[c]) and towers[c].lv < 4:
			gold -= price(towers[c])
			towers[c].lv += 1
			Sfx.play("coin")
			burst(p, Color.GOLD)
		else: Sfx.play("hit", 0.6, -8.0)
	elif not road.has(c) and gold >= KIND[kind][0] and c.y < 10: gold -= KIND[kind][0]; towers[c] = {k = kind, lv = 1, cd = 0.0, a = 0.0}; Sfx.play("place"); burst(p, Color.WHITE)
	else: Sfx.play("hit", 0.6, -8.0)
func bot(_dt: float) -> void:
	if fmod(time, 0.5) > 0.017: return
	var want: String = ["arrow", "arrow", "cannon", "frost"][towers.size() % 4]; if want != kind: pad.taps.append(_shop(KIND.keys().find(want)).get_center()); return
	if towers.size() >= 4: for c in towers: if towers[c].lv < 1 + towers.size() / 4 and gold >= price(towers[c]): pad.taps.append((Vector2(c) + Vector2(0.5, 0.5)) * S); return
	if gold < KIND[kind][0]: return
	var best := Vector2i(-1, -1); var bn := 0
	for x in range(1, 18):
		for y in range(1, 9):
			var c := Vector2i(x, y)
			if not road.has(c) and not towers.has(c):
				var n := 0
				for r in road:
					if Vector2(r - c).length() < 2.6:
						n += 1
				if n > bn: bn = n; best = c
	pad.taps.append((Vector2(best) + Vector2(0.5, 0.5)) * S)
func paint(c: CanvasItem) -> void:
	for x in 26: for y in 12: if (x + y) % 2 == 0: c.draw_rect(Rect2(x * S, y * S, S, S), Color(1, 1, 1, 0.03))
	for r in road: c.draw_rect(Rect2(Vector2(r) * S, Vector2(S, S)), Color(0.62, 0.52, 0.36))
	for k in towers:
		var t: Dictionary = towers[k]
		var o := (Vector2(k) + Vector2(0.5, 0.5)) * S
		card(c, Rect2(o - Vector2(26, 26), Vector2(52, 52)), Color(0.35, 0.35, 0.40))
		c.draw_circle(o, 19, KIND[t.k][4])
		c.draw_line(o, o + Vector2.from_angle(t.a) * 28.0, Color(0.15, 0.15, 0.18), 10.0)
		for i in t.lv:
			c.draw_circle(o + Vector2(-18 + i * 12, 21), 4, Color.GOLD)
	for f in foes:
		var p := at(f.d)
		c.draw_circle(p, f.r, Color(0.5, 0.65, 0.95) if f.slow > 0.0 else Color(0.70, 0.30, 0.45))
		c.draw_rect(Rect2(p + Vector2(-18, -f.r - 12), Vector2(36, 5)), Color(0, 0, 0, 0.5))
		c.draw_rect(Rect2(p + Vector2(-18, -f.r - 12), Vector2(36 * f.hp / f.max, 5)), Color.LIME_GREEN)
	for s in shots: c.draw_circle(s.p, 7 if s.k == "cannon" else 4, KIND[s.k][4].lightened(0.4))
	for i in 3:
		var r := _shop(i)
		var k: String = KIND.keys()[i]
		card(c, r, Color(0.12, 0.14, 0.18, 0.95), Color.GOLD if k == kind else Color(1, 1, 1, 0.2))
		text(c, r.get_center(), "%s  %d" % [k.capitalize(), KIND[k][0]], 24, Color.WHITE if gold >= KIND[k][0] else Color(1, 1, 1, 0.4))
	paint_fx(c)
```

#### file: kit/games/lighthouse.gd
```gdscript
extends Game2D
## worked example of an idea that fits no known kind: "I am a lighthouse". The one verb is TURN THE LIGHT. A ship steers only while it is lit, the rest follows from that
const REACH := 620.0; const HALF := 0.13                      # length of the beam, half its angle
var angle := 0.0                                             # where the beam points: the player's only power
var ships := []                                              # {p, v, lit, big}
var rocks := []
var heat := 0.0                                              # a narrow beam heats the lamp: a reason not to hold it all the time
var fail := 0
var next := 1.0
var port := Rect2()

func title() -> String: return "Lighthouse"
func help() -> String: return "Drag to aim the light and guide ships past the rocks. Release to cool the lamp."
func info() -> String: return "Rescued %d / 15     Lost %d / 3" % [score, fail]
func home() -> Vector2: return Vector2(view().x * 0.5, view().y * 0.5)
func setup() -> void:
	back = Color(0.03, 0.06, 0.12); RenderingServer.set_default_clear_color(back); pad.setup(false, false, []); port = Rect2(home() - Vector2(46, 46), Vector2(92, 92))
	for i in 13: rocks.append([home() + Vector2.from_angle(TAU * i / 13.0 + rng.randf() * 0.25) * rng.randf_range(190, 330), rng.randf_range(20, 34)])
func lit(p: Vector2) -> bool: return heat < 1.0 and p.distance_to(home()) < REACH and absf(angle_difference(angle, (p - home()).angle())) < HALF
func step(dt: float) -> void:
	if pad.pressed: angle = lerp_angle(angle, (pad.pos - home()).angle(), 1.0 - exp(-dt * 9.0))
	heat = clampf(heat + dt * (0.10 if pad.pressed else -0.35), 0.0, 1.0); next -= dt
	if next <= 0.0: next = maxf(2.2, 5.0 - score * 0.2); ships.append({p = home() + Vector2.from_angle(rng.randf() * TAU) * 700.0, v = Vector2.ZERO, lit = 0.0})
	for s in ships:
		s.lit = 0.5 if lit(s.p) else maxf(0.0, s.lit - dt); var go: Vector2 = (home() - s.p).normalized()
		if s.lit > 0.0: for r in rocks: var q: Vector2 = s.p - r[0]; if q.length() < r[1] + 75.0 and q.dot(go) < 0.0: go += q.normalized() * 1.1 + go.orthogonal() * signf(go.cross(-q)) * 0.9      # it sees the rock and goes round it
		s.v = s.v.lerp(go.normalized() * (62.0 if s.lit > 0.0 else 40.0), 1.0 - exp(-dt * 3.0)); s.p += s.v * dt
		if port.grow(8.0).has_point(s.p): s.v = Vector2.INF; score += 1; Sfx.play("coin"); note(s.p, "Rescued", Color.GOLD)
		for r in rocks: if s.v != Vector2.INF and s.p.distance_to(r[0]) < r[1] + 9.0: s.v = Vector2.INF; fail += 1; shake = 14.0; Sfx.play("boom"); burst(s.p, Color.ORANGE_RED, 24)
	ships = ships.filter(func(s): return s.v != Vector2.INF)
	if fail >= 3: end(false)
	elif score >= 15: end(true)
func bot(_dt: float) -> void:                                 # lights the unlit ship that is nearest to a rock
	var best = null; var bd := 170.0; for s in ships: if s.lit < 0.25: for r in rocks: var d: float = s.p.distance_to(r[0]) - r[1]; if d < bd and (r[0] - s.p).dot(home() - s.p) > 0.0: bd = d; best = s
	pad.pressed = best != null and heat < 0.97; if best != null: pad.pos = best.p
func paint(c: CanvasItem) -> void:
	for i in 40: var y := i * 26.0 + sin(time + i) * 3.0; c.draw_line(Vector2(fmod(i * 173.0, 200.0), y), Vector2(view().x, y), Color(0.3, 0.5, 0.7, 0.05), 2.0)
	if heat < 1.0: for k in 3: var w := HALF * (1.0 + k * 0.35); c.draw_colored_polygon([home(), home() + Vector2.from_angle(angle - w) * REACH, home() + Vector2.from_angle(angle + w) * REACH], Color(1.0, 0.92, 0.6, 0.10 * (1.0 - heat * 0.6)))
	for r in rocks: var on := lit(r[0]); c.draw_circle(r[0], r[1], Color(0.55, 0.52, 0.45) if on else Color(0.10, 0.13, 0.19))
	for s in ships: var f: Vector2 = s.v.normalized() if s.v.length() > 1.0 else Vector2.RIGHT; var n := f.orthogonal(); c.draw_colored_polygon([s.p + f * 15.0, s.p + n * 7.0 - f * 9.0, s.p - n * 7.0 - f * 9.0], Color(1.0, 0.95, 0.8) if s.lit > 0.0 else Color(0.35, 0.42, 0.52)); c.draw_circle(s.p - f * 3.0, 2.5, Color(1, 0.4, 0.3))
	card(c, port, Color(0.25, 0.27, 0.30), Color(1, 1, 1, 0.3), 46); c.draw_circle(home(), 22, Color(0.9, 0.9, 0.88)); c.draw_circle(home(), 12, Color(1.0, 0.85, 0.4).lerp(Color.RED, heat)); c.draw_arc(home(), 34, -PI * 0.5, -PI * 0.5 + TAU * heat, 40, Color.TOMATO, 6.0); paint_fx(c)
```

#### file: kit/games/blank.gd
```gdscript
extends Game2D
## copy this file for a new idea (or write "extends Game3D"). First only the one verb, one thing that pushes back, and a way to win and lose
var me := Vector2(200, 360)
var goal := Vector2(1000, 360)
var danger := Vector2(600, 100)

func title() -> String: return "Untitled"
func help() -> String: return "Reach the green beacon. Avoid the red sentry."
func info() -> String: return "Score %d" % score
func progress() -> float: return -me.distance_to(goal)          # tells the test whether the bot gets anywhere
func setup() -> void: pad.setup(true, false, [["act", "Act", KEY_SPACE]])
func step(dt: float) -> void:
	me += pad.move * 260.0 * dt; danger.y = 360.0 + sin(time * 0.9) * 280.0
	if pad.just("act"): burst(me, Color.GOLD); Sfx.play("pop")
	if me.distance_to(danger) < 46.0: shake = 12.0; end(false)
	if me.distance_to(goal) < 40.0: score += 1; end(true)
func bot(_dt: float) -> void: pad.move = Vector2.RIGHT if me.x < 500.0 or me.x > 560.0 or absf(danger.y - me.y) > 180.0 else Vector2.ZERO
func paint(c: CanvasItem) -> void:
	c.draw_circle(goal, 34, Color(0.4, 0.85, 0.5)); c.draw_circle(danger, 30, Color(0.9, 0.3, 0.3)); c.draw_circle(me, 18, Color.WHITE); paint_fx(c)
```
