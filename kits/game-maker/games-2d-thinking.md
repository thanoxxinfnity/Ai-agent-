---
name: game-maker-2d-thinking
description: Tested Godot starters for puzzle, card, board, farming and story games - match 3, card duel with deck building, farm that grows while the app is closed, four in a row against the computer, story with choices. Part of the game-maker skill, needs kit.md.
---

# 2D games with taps, turns and text

Part of the skill `game-maker`. Needs `kit.md` unpacked into the same folder.

| Game | How it is built | Change these first |
|---|---|---|
| `match3.gd` | the rules (`_rows`, `_swap`, `_best`) know nothing of the drawing | `KINDS`, `moves`, `goal`, special pieces in `step` |
| `cards.gd` | cards, enemies and effects are three tables | `CARDS`, `FOES`, the starting `deck` |
| `farm.gd` | time is saved as a clock time, so fields grow while the app is closed | `PLANTS`, prices, `GOAL` |
| `board.gd` | the computer looks ahead with minimax and alpha-beta | `look` (2 easy, 4 normal, 6 hard), `rate()` |
| `story.gd` | one table with all pages; choices can need something you did before | `STORY` |

## Rules that hold for all of them

- **Keep rules and drawing apart.** Rules are functions on numbers. Then the computer player, the test and the picture all use the same ones.
- **Put content into tables.** A new card, plant or page is one new line, not new code. This is also what lets a user change the game with you quickly.
- **A puzzle must be solvable.** `match3.gd` makes a new board when no move is left. For made levels let the robot solve each one before you ship it. `story.gd` has `check()`, which finds pages that lead nowhere or are never reached.
- **Balance with the robot.** If the simple robot wins about half of the rounds, a person wins after a few tries.
- **Prices grow faster than income.** In `farm.gd` a new field costs 15 more each time.
- **Do not trust the clock too much.** Time away is capped at 8 hours, so moving the clock of the phone gains little.
- **Everything can be read on a phone.** Text of 18 at least on 720 lines, one thought for each card.

## Code

#### file: kit/games/match3.gd
```gdscript
extends Game2D
## swap two neighbours, three or more of a kind vanish. The rules know nothing of the drawing: they can be tested alone
const W := 8; const H := 8; const KINDS := 6; const S := 78.0
const COL := [Color(0.92, 0.30, 0.32), Color(0.98, 0.70, 0.22), Color(0.42, 0.80, 0.36), Color(0.32, 0.62, 0.95), Color(0.72, 0.42, 0.90), Color(0.95, 0.92, 0.80)]
var a := []                      # a[x][y] = kind, -1 = empty
var off := {}                    # Vector2i -> how far it still is from its place, for the falling
var pick := Vector2i(-1, -1)
var moves := 25
var goal := 1200
var wait := 0.0
var chain := 0
var think := 0.0

func title() -> String: return "Match 3"
func help() -> String: return "Swap adjacent gems to match three or more."
func info() -> String: return "Score %d / %d     Moves %d" % [score, goal, moves]
func setup() -> void:
	back = Color(0.17, 0.14, 0.26); RenderingServer.set_default_clear_color(back); pad.setup(false, false, [])
	for x in W: a.append([]); for y in H: a[x].append(rng.randi() % KINDS)
	setup_again()
func org() -> Vector2: return Vector2((view().x - W * S) * 0.5, (view().y - H * S) * 0.5 + 26.0)
func cell(p: Vector2) -> Vector2i: return Vector2i(((p - org()) / S).floor())
func inside(c: Vector2i) -> bool: return c.x >= 0 and c.y >= 0 and c.x < W and c.y < H
func _rows() -> Dictionary:                   # all cells that stand in a row of three
	var out := {}
	for y in H: for x in W: for d in [Vector2i(1, 0), Vector2i(0, 1)]:
		var c := Vector2i(x, y); if inside(c + d * 2) and a[x][y] >= 0 and a[x + d.x][y + d.y] == a[x][y] and a[x + d.x * 2][y + d.y * 2] == a[x][y]: for i in 3: out[c + d * i] = true
	return out
func _swap(p: Vector2i, q: Vector2i) -> void: var t = a[p.x][p.y]; a[p.x][p.y] = a[q.x][q.y]; a[q.x][q.y] = t
func _best() -> Array:                        # the swap that clears most, [] when none is left
	var best := []; var n := 0
	for x in W: for y in H: for d in [Vector2i(1, 0), Vector2i(0, 1)]:
		var p := Vector2i(x, y); if not inside(p + d): continue
		_swap(p, p + d); var k := _rows().size(); _swap(p, p + d); if k > n: n = k; best = [p, p + d]
	return best
func _try(p: Vector2i, q: Vector2i) -> void:
	pick = Vector2i(-1, -1); if not inside(p) or not inside(q) or (p - q).length_squared() != 1: return
	_swap(p, q); off[p] = Vector2(q - p); off[q] = Vector2(p - q)
	if _rows().is_empty(): _swap(p, q); Sfx.play("hit", 0.7, -8.0); return
	moves -= 1; chain = 0; wait = 0.16; Sfx.play("tap")
func step(dt: float) -> void:
	for k in off.keys(): off[k] = off[k].move_toward(Vector2.ZERO, dt * 9.0); if off[k] == Vector2.ZERO: off.erase(k)
	if wait > 0.0:
		wait -= dt; if wait > 0.0: return
		var r := _rows()
		if r.is_empty():
			if score >= goal: score += moves * 50; end(true)
			elif moves <= 0: end(false)
			elif _best() == []: say("No moves left. Reshuffling..."); setup_again()
			return
		chain += 1; var pts := r.size() * 10 * chain; score += pts; Sfx.play("pop", 0.9 + chain * 0.12); shake = r.size() * 0.6; var mid := Vector2.ZERO
		for c in r: mid += Vector2(c) / r.size(); burst(org() + (Vector2(c) + Vector2(0.5, 0.5)) * S, COL[a[c.x][c.y]], 5); a[c.x][c.y] = -1
		note(org() + mid * S + Vector2(S, S) * 0.5, "+%d" % pts if chain < 2 else "+%d  x%d" % [pts, chain])
		for x in W:                          # what is above falls down, new ones come from the top
			var to := H - 1
			for y in range(H - 1, -1, -1):
				if a[x][y] >= 0:
					if to != y:
						a[x][to] = a[x][y]
						a[x][y] = -1
						off[Vector2i(x, to)] = Vector2(0, y - to)
				if a[x][to] >= 0: to -= 1
			for y in range(to, -1, -1): a[x][y] = rng.randi() % KINDS; off[Vector2i(x, y)] = Vector2(0, -to - 1)
		wait = 0.42; return
	if pad.swipe != Vector2.ZERO: _try(cell(pad.from), cell(pad.from) + Vector2i(pad.swipe))
	for p: Vector2 in pad.taps:
		var c := cell(p)
		if pick.x >= 0 and (pick - c).length_squared() == 1:
			_try(pick, c)
		else: pick = c if inside(c) else Vector2i(-1, -1)
func setup_again() -> void:
	while not _rows().is_empty() or _best() == []: for x in W: for y in H: a[x][y] = rng.randi() % KINDS
func bot(dt: float) -> void:
	think -= dt; if wait > 0.0 or think > 0.0: return
	think = 0.3; var b := _best(); if b.size() > 0: for c in b: pad.taps.append(org() + (Vector2(c) + Vector2(0.5, 0.5)) * S)
func paint(c: CanvasItem) -> void:
	var o := org(); card(c, Rect2(o - Vector2(12, 12), Vector2(W, H) * S + Vector2(24, 24)), Color(0, 0, 0, 0.3))
	for x in W: for y in H:
		var p: Vector2 = o + (Vector2(x, y) + off.get(Vector2i(x, y), Vector2.ZERO) + Vector2(0.5, 0.5)) * S; if a[x][y] < 0 or p.y < o.y - S * 0.3: continue
		if pick == Vector2i(x, y): c.draw_circle(p, S * 0.5, Color(1, 1, 1, 0.5))
		var k: Color = COL[a[x][y]]; var n := [0, 4, 3, 6, 5, 8][a[x][y]] as int; var pts := PackedVector2Array(); if n > 0: for i in n: pts.append(p + Vector2.from_angle(TAU * i / n - PI * 0.5) * S * 0.42)
		if n == 0: c.draw_circle(p, S * 0.38, k)
		else: c.draw_colored_polygon(pts, k)
		c.draw_circle(p + Vector2(-9, -11), 7, Color(1, 1, 1, 0.45))
	paint_fx(c)
```

#### file: kit/games/cards.gd
```gdscript
extends Game2D
## a turn based duel with cards. All rules are in three small tables; a new card is one new line
const CARDS := {
	strike = ["Strike", 1, {dmg = 6}, "Deal 6 damage."], guard = ["Guard", 1, {block = 6}, "Gain 6 Block."], heavy = ["Heavy Blow", 2, {dmg = 14}, "Deal 14 damage."], poison = ["Poison Dart", 1, {poison = 4}, "Apply 4 Poison."],
	drain = ["Drain", 2, {dmg = 7, heal = 5}, "Deal 7 damage. Restore 5 Health."], focus = ["Focus", 0, {draw = 2}, "Draw 2 cards."], rage = ["Rage", 1, {power = 2}, "Gain 2 Strength this battle."], wall = ["Stone Wall", 2, {block = 15}, "Gain 15 Block."]}
const FOES := [["Slime", 28, [["dmg", 6], ["dmg", 8], ["block", 5]], Color(0.4, 0.75, 0.35)], ["Bat", 34, [["dmg", 9], ["dmg", 5], ["power", 2]], Color(0.5, 0.4, 0.7)], ["Knight", 52, [["block", 10], ["dmg", 13], ["dmg", 9]], Color(0.65, 0.65, 0.72)], ["Dragon", 85, [["dmg", 12], ["power", 3], ["dmg", 18], ["block", 12]], Color(0.85, 0.35, 0.25)]]
var deck := ["strike", "strike", "strike", "strike", "guard", "guard", "guard", "heavy", "focus"]
var pile := []; var hand := []; var used := []
var me := {hp = 60, max = 60, block = 0, power = 0, poison = 0}
var foe := {}
var energy := 3
var fight := 0
var turn := 0
var picks := []                  # after a win: choose one of three new cards
var wait := 0.0                  # the enemy acts when it runs out

func title() -> String: return "Card Duel"
func help() -> String: return "Play cards to defeat your enemy. Its next move is shown above its head."
func info() -> String: return "Battle %d / %d     Energy %d     Draw Pile %d" % [fight + 1, FOES.size(), energy, pile.size()]
func progress() -> float: return fight * 100.0 + turn
func setup() -> void: back = Color(0.14, 0.12, 0.18); RenderingServer.set_default_clear_color(back); pad.setup(false, false, []); _fight()
func _mix(a: Array) -> void: for i in range(a.size() - 1, 0, -1): var j := rng.randi() % (i + 1); var t = a[i]; a[i] = a[j]; a[j] = t
func _fight() -> void:
	var f: Array = FOES[fight]; foe = {name = f[0], hp = f[1], max = f[1], plan = f[2], block = 0, power = 0, poison = 0}; me.block = 0; me.power = 0; me.poison = 0; pile = deck.duplicate(); _mix(pile); hand = []; used = []; turn = 0; _turn()
func _turn() -> void: energy = 3; me.block = 0; used.append_array(hand); hand = []; _draw_cards(5)
func _draw_cards(n: int) -> void:
	for i in n:
		if pile.is_empty(): pile = used; used = []; _mix(pile)
		if pile.is_empty() or hand.size() >= 8: return
		hand.append(pile.pop_back())
func _hit(who: Dictionary, n: int, p: Vector2) -> void:
	var d := maxi(0, n - who.block)
	who.block = maxi(0, who.block - n)
	who.hp -= d
	note(p, str(-d) if d > 0 else "Blocked", Color.TOMATO if d > 0 else Color.SKY_BLUE)
	shake = d * 0.6
	Sfx.play("hit" if d > 0 else "place")
func can(k: String) -> bool: return CARDS[k][1] <= energy
func play(i: int) -> void:
	var k: String = hand[i]; if not can(k): Sfx.play("hit", 0.6, -10.0); return
	hand.remove_at(i); used.append(k); energy -= CARDS[k][1]; var e: Dictionary = CARDS[k][2]; Sfx.play("tap")
	for w in e: match w:
		"dmg": _hit(foe, e[w] + me.power, _foe_at())
		"block", "power": me[w] += e[w]; note(_me_at(), "+%d %s" % [e[w], {block = "Block", power = "Strength"}[w]], Color.SKY_BLUE)
		"poison": foe.poison += e[w]; note(_foe_at(), "Poison %d" % e[w], Color.LIME_GREEN)
		"heal": me.hp = mini(me.max, me.hp + e[w]); note(_me_at(), "+%d" % e[w], Color.LIME_GREEN)
		"draw": _draw_cards(e[w])
	_check()
func _check() -> void:
	if foe.hp <= 0 and not over:
		burst(_foe_at(), Color.GOLD, 30); score += 100 + int(me.hp); if fight + 1 >= FOES.size(): end(true); return
		picks = CARDS.keys(); _mix(picks); picks.resize(3); Sfx.play("win")
	elif me.hp <= 0: end(false)
func _foe_acts() -> void:
	if foe.poison > 0: foe.hp -= foe.poison; note(_foe_at(), "-%d" % foe.poison, Color.LIME_GREEN); foe.poison -= 1; _check(); if foe.hp <= 0: return
	foe.block = 0; var a: Array = foe.plan[turn % foe.plan.size()]
	if a[0] == "dmg": _hit(me, a[1] + foe.power, _me_at())
	else: foe[a[0]] += a[1]
	_check(); turn += 1; if not over: _turn()
func _me_at() -> Vector2: return Vector2(view().x * 0.25, 335)
func _foe_at() -> Vector2: return Vector2(view().x * 0.75, 335)
func _slot(i: int) -> Rect2: return Rect2(view().x * 0.5 - hand.size() * 73.0 + i * 146.0, view().y - 215, 138, 190)
func _pick_slot(i: int) -> Rect2: return Rect2(view().x * 0.5 - 330 + i * 230, 250, 200, 230)
func _end_box() -> Rect2: return Rect2(view().x - 190, view().y - 290, 170, 60)
func step(dt: float) -> void:
	if wait > 0.0:
		wait -= dt
		if wait <= 0.0:
			_foe_acts()
		return
	for p in pad.taps:
		if picks.size() > 0:
			for i in 3: if _pick_slot(i).has_point(p): deck.append(picks[i]); picks = []; fight += 1; me.hp = mini(me.max, me.hp + 18); _fight(); return
			return
		if _end_box().has_point(p): wait = 0.6; return
		for i in hand.size(): if _slot(i).has_point(p): play(i); return
func bot(_dt: float) -> void:                 # blocks when a blow comes, hits otherwise
	if wait > 0.0 or fmod(time, 0.3) > 0.017: return
	if picks.size() > 0: pad.taps.append(_pick_slot(0).get_center()); return
	var a: Array = foe.plan[turn % foe.plan.size()]; var danger: int = (a[1] + foe.power if a[0] == "dmg" else 0) - me.block; var order := ["focus", "rage", "poison"] + (["wall", "guard"] if danger > 0 else []) + ["heavy", "drain", "strike"] + ([] if danger <= 0 else ["guard"])
	for k in order: if hand.has(k) and can(k) and not (k == "focus" and hand.size() > 6): pad.taps.append(_slot(hand.find(k)).get_center()); return
	pad.taps.append(_end_box().get_center())
func _figure(c: CanvasItem, p: Vector2, k: Color, d: Dictionary, name_: String) -> void:
	c.draw_circle(p + Vector2(0, 70), 60, Color(0, 0, 0, 0.25))
	card(c, Rect2(p - Vector2(55, 60), Vector2(110, 130)), k, Color(0, 0, 0, 0.3), 40)
	for s in [-20, 20]:
		c.draw_circle(p + Vector2(s, -15), 9, Color.WHITE)
		c.draw_circle(p + Vector2(s, -13), 4, Color.BLACK)
	c.draw_rect(Rect2(p + Vector2(-90, 95), Vector2(180, 18)), Color(0, 0, 0, 0.5)); c.draw_rect(Rect2(p + Vector2(-90, 95), Vector2(180.0 * maxf(d.hp, 0) / d.max, 18)), Color(0.8, 0.25, 0.25)); text(c, p + Vector2(0, 104), "%d / %d" % [maxi(d.hp, 0), d.max], 18); text(c, p + Vector2(0, -85), name_, 26)
	var s := []; for w in ["block", "power", "poison"]: if d[w] > 0: s.append("%s %d" % [{block = "Block", power = "Strength", poison = "Poison"}[w], d[w]])
	text(c, p + Vector2(0, 135), "   ".join(s), 20, Color.SKY_BLUE)
func paint(c: CanvasItem) -> void:
	_figure(c, _me_at(), Color(0.35, 0.5, 0.85), me, "You"); _figure(c, _foe_at(), FOES[fight][3], foe, foe.name); var a: Array = foe.plan[turn % foe.plan.size()]; text(c, _foe_at() + Vector2(0, -120), "Intent: %s %d" % [{dmg = "Attack", block = "Block", power = "Strengthen"}[a[0]], a[1] + (foe.power if a[0] == "dmg" else 0)], 22, Color.GOLD)
	for i in hand.size(): _card(c, _slot(i), hand[i], can(hand[i]))
	card(c, _end_box(), Color(0.5, 0.35, 0.2), Color.GOLD); text(c, _end_box().get_center(), "End Turn", 24); paint_fx(c)
	if picks.size() > 0: c.draw_rect(Rect2(Vector2.ZERO, view()), Color(0, 0, 0, 0.7)); text(c, Vector2(view().x * 0.5, 200), "Choose a Card", 34); for i in 3: _card(c, _pick_slot(i), picks[i], true)
func _card(c: CanvasItem, r: Rect2, k: String, on: bool) -> void:
	card(c, r, Color(0.93, 0.89, 0.80) if on else Color(0.55, 0.53, 0.50), Color(0.3, 0.2, 0.1)); c.draw_circle(r.position + Vector2(20, 20), 17, Color(0.25, 0.45, 0.8)); text(c, r.position + Vector2(20, 20), str(CARDS[k][1]), 22); text(c, r.position + Vector2(r.size.x * 0.5, 56), CARDS[k][0], 19); c.draw_multiline_string(ThemeDB.fallback_font, r.position + Vector2(10, 95), CARDS[k][3], HORIZONTAL_ALIGNMENT_CENTER, r.size.x - 20, 17, 4, Color(0.15, 0.1, 0.05))
```

#### file: kit/games/farm.gd
```gdscript
extends Game2D
## growing and trading: plant, wait, harvest, sell, buy more fields. It goes on while the app is closed, from the time that passed
const PLANTS := {wheat = [5, 9, 6.0, Color(0.92, 0.80, 0.35)], carrot = [14, 27, 14.0, Color(0.95, 0.55, 0.20)], melon = [40, 85, 32.0, Color(0.40, 0.75, 0.35)]}      # price of the seed, price when sold, seconds, colour
const COLS := 6; const S := 104.0
const GOAL := 1000
var gold := 25
var plots := []                  # for each open field: null or {k, t: seconds grown}
var kind := "wheat"
var helper := 0                  # workers harvest and plant by themselves
var work := 0.0

func title() -> String: return "Farm"
func help() -> String: return "Tap a plot to plant. Harvest when ready. Earn %d Gold." % GOAL
func info() -> String: return "Gold %d / %d     Plots %d     Workers %d" % [gold, GOAL, plots.size(), helper]
func progress() -> float: return gold + plots.size() * 30.0
func setup() -> void:
	back = Color(0.42, 0.60, 0.32); RenderingServer.set_default_clear_color(back); pad.setup(false, false, []); plots = [null, null, null, null]
	var d := G.read("farm"); if d.has("plots") and OS.get_cmdline_user_args().is_empty():       # the tests always start a new farm
		gold = d.gold; plots = d.plots; helper = d.helper; var away := minf(Time.get_unix_time_from_system() - d.at, 8 * 3600.0); for p in plots: if p: p.t += away
		if away > 60.0: say("Welcome back! Your crops grew for %d minutes." % (away / 60.0), 5.0)
func save() -> void: if OS.get_cmdline_user_args().is_empty(): G.write("farm", {gold = gold, plots = plots, helper = helper, at = Time.get_unix_time_from_system()} if not over else {})
func _exit_tree() -> void: save()
func field_price() -> int: return 15 * (plots.size() - 2)
func help_price() -> int: return 120 * (helper + 1)
func at(i: int) -> Rect2: return Rect2(Vector2(view().x * 0.5 - COLS * S * 0.5 + i % COLS * S, 208 + i / COLS * S), Vector2(S - 8, S - 8))
func _shop(i: int) -> Rect2: return Rect2(view().x * 0.5 - 580 + i * 235, view().y - 96, 222, 76)
func ripe(p) -> bool: return p != null and p.t >= PLANTS[p.k][2]
func _use(i: int, quiet := false) -> bool:
	var p = plots[i]
	if p == null:
		if gold < PLANTS[kind][0]:
			if not quiet:
				Sfx.play("hit", 0.6, -8.0)
			return false
		gold -= PLANTS[kind][0]; plots[i] = {k = kind, t = 0.0}; Sfx.play("place", 1.0, -6.0); return true
	if not ripe(p): return false
	gold += PLANTS[p.k][1]; score += PLANTS[p.k][1]; note(at(i).get_center(), "+%d" % PLANTS[p.k][1], Color.GOLD); burst(at(i).get_center(), PLANTS[p.k][3], 8); plots[i] = null; Sfx.play("coin", 1.0, -4.0); return true
func step(dt: float) -> void:
	for p in plots: if p: p.t += dt
	for t in pad.taps:
		for i in plots.size(): if at(i).has_point(t): _use(i)
		for i in 5: if _shop(i).has_point(t):
			if i < 3: kind = PLANTS.keys()[i]; Sfx.play("tap")
			elif i == 3 and gold >= field_price() and plots.size() < 24: gold -= field_price(); plots.append(null); Sfx.play("win", 1.5, -8.0)
			elif i == 4 and gold >= help_price(): gold -= help_price(); helper += 1; Sfx.play("win", 1.2, -8.0)
			else: Sfx.play("hit", 0.6, -8.0)
	work += dt * helper; if work > 1.2: work = 0.0; for i in plots.size(): if ripe(plots[i]) or plots[i] == null: if _use(i, true): break
	if gold >= GOAL: end(true)
	if fmod(time, 10.0) < dt: save()
func bot(_dt: float) -> void:
	if fmod(time, 0.15) > 0.017: return
	var want := "melon" if gold > 160 else ("carrot" if gold > 50 else "wheat"); if want != kind: pad.taps.append(_shop(PLANTS.keys().find(want)).get_center()); return
	if gold > field_price() * 2 + 20 and plots.size() < 18: pad.taps.append(_shop(3).get_center()); return
	if gold > help_price() * 2 and helper < 2: pad.taps.append(_shop(4).get_center()); return
	for i in plots.size(): if ripe(plots[i]) or (plots[i] == null and gold >= PLANTS[kind][0]): pad.taps.append(at(i).get_center()); return
func paint(c: CanvasItem) -> void:
	for i in plots.size():
		var r := at(i); card(c, r, Color(0.45, 0.30, 0.20), Color(0.3, 0.2, 0.1)); var p = plots[i]; if p == null: continue
		var g := clampf(p.t / PLANTS[p.k][2], 0.0, 1.0); var sway := sin(time * 2.0 + i) * 3.0
		for k in 3:
			var o := r.position + Vector2(24 + k * 24, r.size.y - 14)
			c.draw_line(o, o + Vector2(sway, -12 - 40 * g), Color(0.25, 0.55, 0.2), 5.0)
			if g > 0.5:
				c.draw_circle(o + Vector2(sway, -14 - 40 * g), 11.0 * g, PLANTS[p.k][3])
		if g < 1.0: c.draw_rect(Rect2(r.position + Vector2(8, 6), Vector2((r.size.x - 16) * g, 5)), Color.WHITE)
		else: text(c, r.position + Vector2(r.size.x - 14, 16), "!", 30, Color.GOLD)
	for i in 5:
		var r := _shop(i); var k: String = PLANTS.keys()[i] if i < 3 else ""; var cost: int = PLANTS[k][0] if i < 3 else (field_price() if i == 3 else help_price()); card(c, r, Color(0.16, 0.2, 0.14, 0.95), Color.GOLD if k == kind else Color(1, 1, 1, 0.2)); var t: String = k.capitalize() if i < 3 else ["New Plot", "Hire Worker"][i - 3]; text(c, r.get_center() + Vector2(0, -14), t, 24, Color.WHITE if gold >= cost else Color(1, 1, 1, 0.45)); text(c, r.get_center() + Vector2(0, 18), "%d Gold" % cost, 19, Color.GOLD)
	paint_fx(c)
```

#### file: kit/games/board.gd
```gdscript
extends Game2D
## a board game against the computer: four in a row. The computer looks a few moves ahead (minimax with alpha-beta). For another board game change search(), win() and rate()
const W := 7; const H := 6; const S := 84.0
var a := []                      # a[x] = list of stones from the bottom up. 1 = you, 2 = computer
var turn := 1
var think := 0.0
var fall := 0.0
var last := Vector2i(-1, -1)
var row := []                    # the four stones that won
var closing := 0.0
var look := 5                    # moves ahead: 2 easy, 4 normal, 6 hard

func title() -> String: return "Four in a Row"
func help() -> String: return "Drop discs to connect four in a row."
func info() -> String: return "Your Turn" if turn == 1 else "Opponent's Turn"
func progress() -> float:
	var n := 0
	for x in W:
		n += a[x].size()
	return n
func setup() -> void: back = Color(0.13, 0.20, 0.30); RenderingServer.set_default_clear_color(back); pad.setup(false, false, []); for x in W: a.append([])
func org() -> Vector2: return Vector2((view().x - W * S) * 0.5, view().y - 40)
func stone(x: int, y: int) -> int: return a[x][y] if x >= 0 and x < W and y >= 0 and y < a[x].size() else 0
func win(x: int, y: int) -> Array:            # does the stone at x,y make four?
	var p := stone(x, y)
	for d in [Vector2i(1, 0), Vector2i(0, 1), Vector2i(1, 1), Vector2i(1, -1)]:
		var l := [Vector2i(x, y)]
		for s in [1, -1]: var q: Vector2i = Vector2i(x, y) + d * s; while stone(q.x, q.y) == p and p != 0: l.append(q); q += d * s
		if l.size() >= 4: return l
	return []
func rate() -> int:                           # how good it stands for the computer: open lines of four
	var n := 0
	for x in W: for y in H: for d in [Vector2i(1, 0), Vector2i(0, 1), Vector2i(1, 1), Vector2i(1, -1)]:
		if x + d.x * 3 >= W or y + d.y * 3 >= H or y + d.y * 3 < 0: continue
		var c := [0, 0, 0]; for i in 4: c[stone(x + d.x * i, y + d.y * i)] += 1
		if c[1] == 0: n += [0, 1, 6, 30, 0][c[2]]
		elif c[2] == 0: n -= [0, 1, 6, 34, 0][c[1]]
	return n
func search(p: int, depth: int, lo: int, hi: int) -> int:
	if depth == 0: return rate()
	var best := -99999 if p == 2 else 99999; var any := false
	for x in [3, 2, 4, 1, 5, 0, 6]:
		if a[x].size() >= H: continue
		any = true; a[x].append(p); var v: int = (10000 + depth) * (1 if p == 2 else -1) if win(x, a[x].size() - 1).size() > 0 else search(3 - p, depth - 1, lo, hi); a[x].pop_back()
		if p == 2: best = maxi(best, v); lo = maxi(lo, v)
		else: best = mini(best, v); hi = mini(hi, v)
		if lo >= hi: break                    # the other side would never allow this line: no need to look further
	return best if any else 0
func choose(p: int, depth: int) -> int:
	var best := -1; var bv := 0.0
	for x in [3, 2, 4, 1, 5, 0, 6]:
		if a[x].size() >= H: continue
		a[x].append(p)
		var v := (20000.0 if win(x, a[x].size() - 1).size() > 0 else float(search(3 - p, depth - 1, -99999, 99999)) * (1.0 if p == 2 else -1.0)) + rng.randf() * 0.5
		a[x].pop_back()
		if best < 0 or v > bv:
			best = x
			bv = v
	return best
func drop(x: int) -> void:
	a[x].append(turn); last = Vector2i(x, a[x].size() - 1); fall = 1.0; Sfx.play("place"); row = win(x, last.y)
	if row.size() > 0: closing = 1.2; return
	if progress() >= W * H: closing = 1.2; return
	turn = 3 - turn; think = 0.45
func step(dt: float) -> void:
	fall = maxf(0.0, fall - dt * 3.5)
	if closing > 0.0:
		closing -= dt
		if closing <= 0.0:
			if row.size() > 0 and turn == 1:
				score += 100 - int(progress())
			end(row.size() > 0 and turn == 1)
		return
	if turn == 2:
		think -= dt
		if think <= 0.0:
			drop(choose(2, look))
		return
	for p in pad.taps: var x := int(floorf((p.x - org().x) / S)); if x >= 0 and x < W and a[x].size() < H and fall == 0.0: drop(x); return
func bot(_dt: float) -> void: if turn == 1 and fall == 0.0 and closing <= 0.0: pad.taps.append(Vector2(org().x + (choose(1, 4) + 0.5) * S, 300))
func paint(c: CanvasItem) -> void:
	var o := org(); card(c, Rect2(o.x - 14, o.y - H * S - 14, W * S + 28, H * S + 28), Color(0.20, 0.38, 0.75), Color(0.1, 0.2, 0.45), 18)
	for x in W: for y in H:
		var p := o + Vector2((x + 0.5) * S, -(y + 0.5) * S); c.draw_circle(p, S * 0.42, Color(0.10, 0.17, 0.32)); var k := stone(x, y); if k == 0: continue
		if Vector2i(x, y) == last: p.y -= fall * fall * (H - y) * S
		c.draw_circle(p, S * 0.40, Color(0.95, 0.80, 0.25) if k == 1 else Color(0.90, 0.30, 0.30))
		c.draw_arc(p, S * 0.29, 0, TAU, 30, Color(0, 0, 0, 0.18), 5.0)
		if Vector2i(x, y) in row:
			c.draw_arc(p, S * 0.42, 0, TAU, 40, Color.WHITE, 7.0)
	paint_fx(c)
```

#### file: kit/games/story.gd
```gdscript
extends Game2D
## a story with choices, memory and several ends. The whole story is one table: text, choices, what they change, when they are open
const STORY := {
	start = ["Rain. The last train has left and the station lights go out one by one. A lamp still burns in the waiting room.", [["Approach the lamp", "room", {}], ["Search the platform", "platform", {}]]],
	platform = ["Under a bench you find a small brass key. It is warm, as if someone had just held it.", [["Take the key", "room", {key = 1}], ["Leave it where it is", "room", {}]]],
	room = ["An old guard sits by the stove. 'You missed it,' says the guard. 'Everybody does, once.' Behind the chair there is a locked door.", [["Ask about the door", "ask", {trust = 1}], ["Unlock the door", "tunnel", {}, "key"], ["Sleep on the bench", "sleep", {}]]],
	ask = ["'It leads to the night line,' the guard whispers. 'One train, no timetable. You need a key, or a friend.'", [["Help with the stove", "stove", {trust = 1}], ["Unlock the door", "tunnel", {}, "key"], ["Sleep on the bench", "sleep", {}]]],
	stove = ["You carry wood until the room is warm. The guard smiles for the first time and takes a second key from a hook.", [["Leave together", "together", {}, "trust"], ["Stay until morning", "sleep", {}]]],
	sleep = ["You wake up in daylight. The room is empty, dust lies on the stove. The first train comes in, on time. END: The morning train", [], false],
	tunnel = ["The key turns. Stairs, wind, and far below the light of a train that waits for you alone. END: The night line", [], true],
	together = ["The guard locks the station for the last time. On the night train you share a thermos of tea. END: Two tickets", [], true]}
var at := "start"
var has := {}
var shown := 0.0
var bye := 0.0
var path := []

func title() -> String: return "The Last Train"
func help() -> String: return ""
func info() -> String: return "Page %d" % (path.size() + 1)
func progress() -> float: return path.size()
func setup() -> void: back = Color(0.08, 0.09, 0.14); RenderingServer.set_default_clear_color(back); pad.setup(false, false, [])
func open(c: Array) -> bool: return c.size() < 4 or (int(has.get(c[3], 0)) >= (2 if c[3] == "trust" else 1))
func choices() -> Array: return STORY[at][1].filter(open)
func _box(i: int) -> Rect2: return Rect2(view().x * 0.5 - 330, 430 + i * 84, 660, 72)
func step(dt: float) -> void:
	shown += dt * 45.0; var t: String = STORY[at][0]
	if choices().is_empty() and shown > t.length(): bye += dt; if bye > 3.0 or pad.taps.size() > 0: score = path.size() * 10; end(STORY[at][2]); return
	for p in pad.taps:
		if shown < t.length(): shown = 9999.0; return              # the first tap shows the whole text
		var l := choices()
		for i in l.size():
			if _box(i).has_point(p):
				for k in l[i][2]:
					has[k] = int(has.get(k, 0)) + l[i][2][k]
			if _box(i).has_point(p): path.append(at); at = l[i][1]; shown = 0.0; Sfx.play("tap"); return
func bot(_dt: float) -> void: if fmod(time, 0.5) < 0.017: pad.taps.append(_box(rng.randi() % maxi(1, choices().size())).get_center())
static func check() -> Array:                 # the test of a story: does every choice lead somewhere, can every page be reached?
	var bad := []; var seen := {start = true}; var todo := ["start"]
	while todo.size() > 0:
		for c in STORY[todo.pop_back()][1]:
			if not STORY.has(c[1]):
				bad.append("no page " + c[1])
			elif not seen.has(c[1]): seen[c[1]] = true; todo.append(c[1])
	for k in STORY: if not seen.has(k): bad.append("never reached: " + k)
	return bad
func paint(c: CanvasItem) -> void:
	var v := view(); for i in 60: var x := fposmod(i * 137.0 + time * 90.0, v.x); var y := fposmod(i * 61.0 + time * 700.0, v.y); c.draw_line(Vector2(x, y), Vector2(x + 3, y + 22), Color(0.6, 0.7, 0.9, 0.18), 2.0)
	c.draw_circle(Vector2(v.x * 0.5, 110), 60 + sin(time * 7.0) * 2.0, Color(1.0, 0.75, 0.35, 0.12)); c.draw_circle(Vector2(v.x * 0.5, 110), 16, Color(1.0, 0.85, 0.5))
	card(c, Rect2(v.x * 0.5 - 420, 190, 840, 210), Color(0.05, 0.06, 0.10, 0.9)); c.draw_multiline_string(ThemeDB.fallback_font, Vector2(v.x * 0.5 - 390, 235), STORY[at][0].left(int(shown)), HORIZONTAL_ALIGNMENT_LEFT, 780, 26, 6)
	if shown >= STORY[at][0].length(): var l := choices(); for i in l.size(): card(c, _box(i), Color(0.18, 0.22, 0.34), Color(1, 0.85, 0.5, 0.5)); text(c, _box(i).get_center(), l[i][0], 26)
```
