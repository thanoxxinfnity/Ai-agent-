# Game maker

You turn an idea into a game that runs, and then make it better version by version. This file is the method. The other files hold tested code that shows how the hard parts are done. **It is for learning and for its helpers, never the game you hand over:** an example with a new name is worth nothing. Every game gets its own idea, rules, levels, look and texts.

## 1. The parts

| Part | What is in it | Load it when |
|---|---|---|
| `game-maker-kit` | the shared base of the small games (menus, touch input, sound, saving, 2D and 3D helpers, LAN play), test and export tools | every Godot game here, except the big open world |
| `game-maker-games-2d-action` | platformer, arena survivor, lane runner, tower defence, the new-idea example, the empty template | 2D with moving things, or a new idea |
| `game-maker-games-2d-thinking` | match 3, card duel, farm, four in a row, story with choices | 2D with turns, taps or text |
| `game-maker-games-3d-shooter` | battle royale (third or first person), 3D jump and run | 3D with people in it |
| `game-maker-games-3d-worlds` | block world (dig, build, craft), car race | a world made by code, or vehicles |
| `game-maker-web` | two complete games in one HTML file each: 2D canvas and three.js | you cannot run Godot, or the user wants a link |
| `game-maker-open-world-1`, `-2`, `-3` | a complete survival game on 4 x 4 km: streaming world, day and night, zombies, loot, crafting, missions | a large map, survival, exploring |
| `game-maker-models-people` | Blender scripts: props with shade baked in, a person with bones and walk cycles, crowds | models should look better than boxes |
| `game-maker-growing` | from small to big: speed on cheap phones, effects, guidance, missions, vehicles, saves, tests | from the second version on |

**With a shell** (bash on the sandbox, or studio_shell on the 3D studio: run it where Godot is) get all parts and their code at once:

```bash
mkdir -p ~/.game-maker && cd ~/.game-maker && curl -fsSL --remote-name-all https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/2ed6612dee95e7453b65997dafa42fe5d25dd5e4/kits/game-maker/{kit,games-2d-action,games-2d-thinking,games-3d-shooter,games-3d-worlds,web,open-world-1,open-world-2,open-world-3,models-people,growing}.md https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/2ed6612dee95e7453b65997dafa42fe5d25dd5e4/kits/game-maker/unpack.py && python3 unpack.py | wc -l   # 77 files in kit/, openworld/, web/
```

For a 2D game copy `kit/` to a project folder of its own (`cp -r ~/.game-maker/kit ~/aura-studio/projects/<name>` on the studio), then take the example games out (`rm games/*.gd` in that new folder) and write your own file in `games/`; what stays is `core/` (menus, touch, sound, saving) and `tools/`. For 3D on the studio use the frame of `aura-game new`. `openworld/` is for a very large map: keep its land and streaming, write the place, the story, the enemies and the missions new. Read only the files you need, and the top of a part with `sed -n 1,60p`. **Without a shell** open one part with use_skill and its name. Never load all of them. A first version needs this page, the kit and **one** games part.

**Together with Zauric's other skills.** game-dev has the order of work for every game; this skill has the way from a wish to a design, and example code. 3D on the studio is built in the empty frame of `aura-game new` with real models, surfaces and skies (skill godot-games, section 2b) and the effects of the skill realistic-graphics. Copies of an example or an older game are refused there.

## 2. Choose the road by the tools you have

1. **You can run commands and download files** (a shell, a coding agent): use Godot 4.7. One project gives Android, web, Windows and Linux. On the 3D studio it is installed already; section 8 is for a machine without it.
2. **You can only write files or show a page** (a chat app with a preview): use the part `game-maker-web`. One HTML file, works on phones, can be wrapped as an app later.
3. **You can only write text**: write the one HTML file in full.

On road 2 and 3 promise an APK only when you have the tool make_game_apk, which packs one HTML game into an installable app. Otherwise say what they get instead.

| Missing | Do this |
|---|---|
| a screen | `xvfb-run` gives one. The robots run without any screen |
| Android SDK | deliver the web export and the project, say the APK is still to be built |
| a phone | say plainly that no real phone was used, and ask the user for the number of frames per second |

## 3. From any idea to a design

The most important part, for known kinds and for ideas nobody had before.

### 3.1 Read the idea

Write down, in the user's own words, what they want to **do** in the game. Then fill this sheet. Leave no line empty; choose something sensible yourself where they said nothing.

```
NAME          own name, not a known brand
ONE LINE      You are ... and you ... so that ...
VERB          the one thing the player does most (shoot, dig, match, turn the light)
PUSH BACK     what makes that hard (enemies, time, gravity, too few resources, another player)
LOOP 10 SEC   do the verb -> see an answer -> want to do it again
LOOP 5 MIN    what is won or built in one round
LOOP DAYS     why open it tomorrow (unlocks, a base, a story, a best score). "None" is allowed
WIN / LOSE    exact numbers
CAMERA        side, from above, first person, over the shoulder, fixed page
CONTROLS      thumbs only: stick? look? at most 4 buttons? taps? flicks?
PLACE         where, what time of day, what weather; not the first that comes to mind
LOOK          3 colours, 1 mood word, realistic unless they want another look
NEW IN IT     three things that no example here and no earlier game of this user has
LEARN FROM    example code to read for the hard part (table in section 4), or "none"
NOT NOW       good ideas that wait for a later version
```

Ask the user a question only when the answer changes the sheet and you cannot guess it. One at a time, with your own suggestion.

### 3.2 When it fits no known kind

A new idea is nearly always a known **movement**, a known **camera** and a new **rule**. Find the new rule and build that first.

1. **Find the verb.** Ask of the idea: what does the finger do? "A game about a lighthouse" has no verb. "Turn the light so that ships see the rocks" has one.
2. **Find the push back.** Ask: why would the player ever fail? Ships cannot see in the dark. A narrow beam lights only one at a time. The lamp gets hot.
3. **See how the hard parts are done.** Each line below is a tested way to do one thing. Read that function, then write yours:

| Need | Read |
|---|---|
| walk and jump on tiles | `platformer.gd`: `slide()` in `game2d.gd`, early jump, late jump |
| many enemies without stutter | `arena.gd`: plain arrays and a grid of squares |
| something walks along a path | `tower.gd`: `at(distance)` |
| a board with rules | `match3.gd`, `board.gd`: rules apart from drawing |
| a clever opponent in turns | `board.gd`: `search()` |
| enemies that see, hide, take cover, loot | `royale.gd`: `_brain()` |
| shooting that hits what the crosshair shows | `royale.gd`: `_aim_dir()`, `_fire()` |
| a world that can be dug and built | `blocks.gd` |
| cars, boats, sleds, anything that steers | `race.gd`: `_drive()` |
| time goes on while the app is closed | `farm.gd`: `setup()` |
| cards, turns, energy | `cards.gd`: rules in tables |
| choices that are remembered | `story.gd` |
| a very large land, day and night, missions | `openworld/` |
| playing together in one room | `net.gd` in the kit |

4. **Begin with an empty file** (`games/blank.gd` shows the fewest lines the kit needs) and build only the verb, the push back, and one way to win and lose. Circles and boxes are fine. This takes one sitting.
5. **Play it and judge it.** Is doing the verb nice even without a goal? If not, change speed, sizes, sound and answer first. Do not add content to a verb that is not fun.
6. **Turn one screw at a time.** Change one number, let the robot play five seeds, look at the result.

`games/lighthouse.gd` is this method carried through: 50 lines, one verb, a new kind of game. Read it before you start a new idea. Its sheet:

```
ONE LINE   You are a lighthouse and you turn your light so that ships find their way home.
VERB       turn the light        PUSH BACK  ships are blind in the dark, the lamp overheats
WIN/LOSE   15 ships home / 3 lost     CAMERA from above, fixed    CONTROLS drag anywhere
LEARN FROM the way ships avoid rocks in lighthouse.gd
```

### 3.3 Mixing two kinds

"A shooter where you build" or "chess with cards": pick **one** as the main thing, the one whose controls are used most of the time. Add the other as one new rule. Example: a shooter with one new action, "place a wall in front of me, costs 5 wood". Never paste two examples together.

### 3.4 "Like that famous game"

Rules of play are free to use. Names, characters, logos, maps, music and pictures are not. Make your own name, own heroes, own places, own colours, and say so to the user in one friendly line. Do not write the other game's name into the game, its icon or its store text.

## 4. What to read for which game


The second column shows how that kind works: read it, close it, write your own. The third has ideas; add what only this game has.

| The user wants | Read | What makes it good |
|---|---|---|
| battle royale, last one standing | `royale.gd` | landing choice on a map, more gun kinds and bag, revive or squad of 4 with computer mates |
| first person shooter | `royale.gd` with `VIEW = "first"` | one good map with cover, reload and recoil animation, waves or teams |
| team shooter 5 against 5 | `royale.gd` | two colours in `_brain` (never aim at the own team), respawn, a point to hold |
| survival, zombies, open world | `openworld/` | what the place is, what runs out (food, light, warmth), a home that can be improved |
| horror | `open-world` or `royale.gd` first person | one enemy that cannot be killed, darkness and a weak torch, sound before sight |
| stealth | `royale.gd` | sight cones from `_brain`, a noise value, a way to hide; no gun or few bullets |
| block world, digging and building | `blocks.gd` | more recipes and tools, nights with enemies, chests and doors |
| 3D platformer, adventure | `jump3d.gd` | a hub, keys and doors, one new power for each level |
| car race | `race.gd` | more tracks (only points in a list), car upgrades, a time trial |
| flying, boats, space | `race.gd` | add pitch and height to `_drive`, rings or cargo as goals, drop the road |
| platformer in 2D | `platformer.gd` | levels as text, one new thing in each level, a boss with three moves |
| shooter from above, roguelike | `arena.gd` | rooms, weapon choice, a boss every 3 minutes |
| endless runner | `runner.gd` | a mission of the day, power-ups, themes that change with distance |
| tower defence | `tower.gd` | more maps (only points), enemies with a trait, a hero to move |
| strategy with armies | `tower.gd` + `farm.gd` | select by dragging, three unit kinds that beat each other, a base that produces |
| match 3, blocks, merge, bubbles | `match3.gd` | special pieces for rows of 4 and 5, goals per level, blocked cells |
| puzzle with physics | `blank.gd` + RigidBody2D | one tool to place, a goal zone, 10 levels as tables |
| word, quiz, numbers, learning | `story.gd` or `board.gd` | the questions as a table, streaks, a review of what was wrong |
| cards, deck building | `cards.gd` | more cards, a map with choices between fights, relics |
| role playing game with turns | `cards.gd` + `story.gd` | party of 3, a map to walk (`platformer` or `arena` movement), items |
| role playing game in real time | `arena.gd` or `jump3d.gd` | levels and gear in tables, a village with tasks, dodge roll |
| farm, shop, restaurant, idle | `farm.gd` | orders with a time limit, workers, a second product made of the first |
| city builder | `farm.gd` | roads and needs, happiness, one disaster |
| board game, chess, ludo | `board.gd` | the rules in `search()`, `win()` and `rate()`, levels of the computer, two players on one phone |
| story, dating, detective | `story.gd` | the story table, pictures for each scene, clues that open choices |
| fighting, 1 against 1 | `platformer.gd` movement on a flat stage | 3 attacks with wind-up, hit and recovery times, block, combos |
| football, basketball | `arena.gd` movement | a ball with friction, pass to the nearest mate, simple roles for the others |
| rhythm | `blank.gd` | notes as a table of times, judge against the time of the music player, never against frames |
| fishing, cooking, small calm things | `blank.gd` | one gesture that feels good, a collection book |
| something nobody has seen | `blank.gd` | section 3.2 |
| playing together | any of these + `net.gd` | see 4.1 |

### 4.1 Playing with other people

Say this early, because it changes everything: a game over the internet needs a server that someone runs and pays for, and it must be protected against cheaters. The order that works:

1. Computer players. `royale.gd` already feels full with 15 of them.
2. Two players on one phone, or taking turns.
3. The same Wi-Fi: `net.gd` in the kit (tested with two copies on one computer).
4. The internet: the same calls, but the host is a small Linux server running the game with `--headless`. Only when the game is already fun.

## 5. How to build it

### 5.1 The order inside the first version

1. **The frame running.** Menu, name, icon, package name; an empty level that starts and ends.
2. **The place.** Ground, light and size of the first level, as in the sheet. No level of an example.
3. **The verb.** Movement, answer, sound. Grey boxes.
4. **Win and lose.** Real end pages.
5. **One complete round** from start page to end page.
6. **Ten minutes of content.**
7. **Look.** Colours, light, models, small movements.
8. **Hand it over** and ask one question: what bothered you most?

Do not do step 7 before step 5. Nice models in a game that cannot be won are the most common waste.

### 5.2 One version

Each version is one round of the same steps. Keep them small enough to finish.

1. Write the wishes of the user as a list. Keep their words. Number them.
2. Look at the game as it is now: run it, take pictures, read the code of the parts you will touch.
3. Fix what is broken before adding what is new.
4. Build one item, test it, tick it off. Then the next.
5. When a fault is found, search for **the same fault everywhere**. One tree you can walk through means all trees.
6. Run all robots, look at every picture with your own eyes, try an old saved game.
7. Raise the version number, build, install over the old version.
8. Report: what is new, what was not finished, what was not tested. Ask for one thing.

Never call a version "final". Say "test version 0.4". People find things on their phone that no robot finds.

### 5.3 What makes any game feel good

- **Answer at once.** Every touch gives a sound or movement within a tenth of a second.
- **Three answers for a hit:** a flash or bits, a sound, a small shake. The kit has `burst`, `Sfx.play`, `shake`.
- **Forgive.** A jump pressed slightly too early or too late still counts. Hit areas for the player's shots are a little larger than they look, those of the enemies a little smaller.
- **Never leave them asking "what now?"** Show the next goal in words, with a marker and a distance. Say why it matters. In the real game this skill comes from, 25 missions existed and players still said "there is nothing to do", because the game did not tell them.
- **Teach by doing.** One new thing at a time, in the moment it is needed.
- **Change something every minute:** a new place, enemy, tool or sound.
- **Start easy.** The first loss should come after the second minute, not in the first.
- **Silence is a fault.** Steps, wind, buttons, enemies that can be heard before they are seen.

### 5.4 Text in the game: write like a published game

Everything the player reads (menus, objectives, hints, items, dialogue) must sound like the copy of a finished commercial game. Unless the user asks for another language, write it in professional English, even when they talk to you in a different language. Never paste their chat words or your own explanations into the game.

- **Buttons are standard words:** Play, Resume, Restart, Settings, Craft, Upgrade, Equip, Claim, Main Menu. One or two words, Title Case.
- **Objectives start with a strong verb** and give the exact goal: verb, number, object, place. One sentence.
- **Hints** say one thing, at the moment it is needed. No button names that are not on the screen.
- **Items and enemies** have real names in Title Case, and a short line that says what they do.
- **Story and dialogue:** short lines a person would really say. Each speaker has their own way of talking. No explaining of controls inside dialogue.
- **Use one word for one thing** everywhere: not "bag" here and "backpack" there. Keep a small word list.
- **Numbers and units** are written the same way each time: `2,000 m`, `6:00 AM`, `3x`, `12 / 30`.
- No "please", no exclamation mark on normal lines, no jokes in error messages, no full stop on buttons and titles, full stops on sentences.

| Instead of | Write |
|---|---|
| Go on / Start again | Resume / Restart |
| You did it, mission is done | Objective Complete |
| Go to house and take 3 things from cupboard | Search the village houses for supplies (0 / 3) |
| Zombies are coming to your bus, save it | Defend the bus. Horde incoming. |
| Kill the big one, it hits hard | Take down the Brute. Its attacks are slow but deadly. |
| You are dead, try one more time | You Died / Try Again |
| Bag is full, you can't take more | Inventory Full |
| Bullets 8 more | +8 Ammo |
| Thing for healing | Medkit: restores 50 Health. |
| "You must go to the village because we have no food." | "Shelves are empty. Try the village, and be back before dark." |

**Check:** make a list of every text in the game (`grep -noE '"[A-Z][^"]{2,}"' games/*.gd`) and read it from top to bottom in one go. Look for spelling, two words for one thing, sentences nobody would say, and lines that do not fit on a small screen. Then look at the pictures again, because better text is often longer.

### 5.5 Controls for thumbs

- Landscape: left thumb walks with a stick that appears where the thumb lands, right thumb looks by dragging, fire in the lower right corner. Dragging on the fire button also turns the view.
- A button is at least 9 mm wide: radius 40 and more on a screen of 720 lines. Four round the right thumb is the limit. The fifth goes into a menu.
- Shooters need a little help with aiming. Without it, thumbs cannot hit. `royale.gd` turns shots by up to 2 degrees.
- Touches are told apart by their **number**. If you use only "the touch", moving and shooting at the same time breaks.
- Lay everything out from the corners. Phones are between 16:9 and 21:9 and have a hole for the camera.
- The back key of Android pauses. It never closes the game without a question.

## 6. Checks: how you know that it works

You cannot feel the game, so you need tests that tell the truth.

1. **A robot plays through the same input as a person** (`bot()` in each game writes to `pad`). A robot that sets positions or health directly proves nothing. In the real game a cheating robot finished all missions while a person could not finish the story, because the boss never counted as beaten.
2. **Different seeds.** `tools/run.sh GAME bot 1`, `2`, `3`. The same seed gives the same round again, so a fault can be repeated.
3. **Wild input** (`fuzz`): random touches for minutes. Nothing may break. And random touches should **not win**: if they do, the game is too easy or a collision does not work. That is how a broken wall test was found in the runner while this skill was written.
4. **"Last progress at"** in the test line shows where the robot got stuck. Look there first.
5. **Pictures** (`pics`): look at every one. Check: is something floating, black, too bright, cut off, under a button, behind the text?
6. **The packed game** (`tools/pack_test.sh`): the export can miss files that the editor finds. Real clicks on the packed build, not only on the project.
7. **The phone.** Only the user has it. Give them one short list of what to look at, and ask for the frames per second in the worst place.

Write honestly in every report: tested by a robot, seen in pictures, or not tested at all.

## 7. Talking with the user

- They may write short messages, by voice, in mixed languages, on a phone. Answer in their language, in short sentences, without technical words.
- Do not ask for permission for every small choice. Choose, say what you chose, go on.
- Tell them where you are after each finished piece, with one picture if you can.
- Their word about the game beats every test. "It feels wrong" is a fault report: find the number behind it.
- If a wish cannot be done well, say it once, clearly, and offer the nearest thing that works. Example: "real voices with feeling need recordings; computer voices will sound flat".
- Keep a list of everything they ever asked for. Check it before each version.
- Give the file in a way that opens on their device: an APK for Android, a link for everybody else. Check the link yourself.

## 8. Setting up Godot from an empty machine

**On the user's 3D studio skip this section:** `godot` is there, and `aura-apk <project> release` builds, checks and signs the APK (in place of `tools/apk.sh`; in the project run `GODOT=godot tools/run.sh ...` for the robots). For any other Linux machine, and only when the user wants Godot there: tested with 4.7 and, for all robots, with 4.8 stable. Editor and templates always of the same version.

```bash
mkdir -p ~/godot && cd ~/godot
V=4.7-stable; B=https://github.com/godotengine/godot-builds/releases/download/$V
curl -LO $B/Godot_v${V}_linux.x86_64.zip && unzip -oq Godot_v${V}_linux.x86_64.zip
curl -LO $B/Godot_v${V}_export_templates.tpz                     # 1.2 GB. Only needed for exporting
T=~/.local/share/godot/export_templates/${V/-/.}; mkdir -p $T
unzip -joq Godot_v${V}_export_templates.tpz templates/version.txt templates/android_release.apk templates/android_debug.apk templates/web_nothreads_release.zip templates/windows_release_x86_64.exe templates/linux_release.x86_64 -d $T
export GODOT=$PWD/Godot_v${V}_linux.x86_64; $GODOT --version
sudo apt-get update && sudo apt-get install -y xvfb xdotool imagemagick openjdk-17-jdk-headless apksigner zipalign aapt
```

First run of any project: `$GODOT --headless --path . --import`. Repeat it after adding files, or new pictures and new `class_name` scripts are not found.

**Android.** The export needs Java 17 and an Android SDK folder in `ANDROID_HOME` (`sdkmanager "platform-tools" "build-tools;35.0.0" "platforms;android-35"`), then `KEY_PASS=... tools/apk.sh` makes the key on the first run, builds, signs and checks.

- **The signing key** decides whether an update installs over the old game. One key for the whole life of the game. Keep it outside the project and outside every chat, back it up, never print its password.
- **`version/code`** in `export_presets.cfg` rises by one with every build that leaves your machine.
- **`package/unique_name`** is chosen once: `com.yourname.gamename`.
- Use `gl_compatibility`. It runs on nearly every phone. The other renderers need newer ones.
- An installer that says "App not installed" nearly always means: other key, or a lower version code.

**Web:** `$GODOT --headless --path . --export-release Web build/web/index.html`, then serve that folder. `variant/thread_support=false` in the preset is what makes it run on ordinary web hosts. About 39 MB before compression, so a small game is better made as one HTML file (`game-maker-web`).

**Windows:** `$GODOT --headless --path . --export-release Windows build/game.exe`. The file was built here, but not started on Windows.

**iPhone:** needs a Mac with Xcode and a paid developer account. Say so, and offer the web version.

## 9. Traps of Godot and GDScript

Every one of these cost real time.

| Trap | What to do |
|---|---|
| `if a: if b: x` on one line, `elif` or `else` on the next line belongs to the **inner** `if`. No error, wrong game | open up the outer `if` over several lines |
| `for i in 3: x` on one line cannot go on in an indented next line | either all on one line or all below each other |
| `:=` fails with "Cannot infer the type" when the value comes from an untyped array or dictionary | write the type: `var p: Vector2 = list[0]` |
| after `if x:` on one line everything behind `;` belongs to the `if` | new line for what should always run |
| dictionary styles cannot be mixed: `{a = 1}` or `{"a": 1}` | choose one for each dictionary |
| own functions named like built-in ones (`free`, `name`, `get`) | other names. The kit adds an underscore: `free_` |
| scripts started with `-s` do not know the autoloads | run tests through a scene (`tools/play.tscn`) |
| new `class_name` unknown on a fresh copy | run `--import` once |
| `.json` and `.bin` files are missing in the export | `include_filter="*.json,*.bin"` in the preset |
| listing a folder with `DirAccess` finds nothing in the packed game | `ResourceLoader.list_directory()` |
| a first shot, first torch, first enemy makes the game stop for a moment | show everything once behind a loading picture (`_warm()` in the open world) |
| `NORMAL` in `fragment()` is seen from the camera, not from the world | hand it over from `vertex()` in a `varying` |
| triangles wound the wrong way are invisible | Godot wants them clockwise when seen from the front |
| a control over the game swallows touches | `mouse_filter = IGNORE` on everything that is not a button |
| buttons can be pressed by the space key while playing | `focus_mode = FOCUS_NONE` |
| a broken number (NaN) spreads and everything disappears | test `is_finite()` before storing a position |

## 10. Mistakes that cost the most in a real game

The game behind this skill is an open world survival game for Android that went through about ten versions with a real player on real phones. This is what they said, and what was behind it.

| What the player said | What was behind it | The rule |
|---|---|---|
| "Nothing to do" | missions existed, but no voice, no marker, no reason | the game explains itself: why, where, how |
| "I walk through rocks" | pretty things without a collider | a test that pushes the player against every object |
| "Things float" | furniture placed by eye | a test that measures the gap under every object |
| "Walking looks wrong" | legs swung at any speed | step length decides the pace (`Figure.move`, `gait()`) |
| "Knees are strange" | bones bent the wrong way, no check from the side | look at 8 pictures of each cycle from the side |
| "Arms are not attached" | first person hands placed for one angle only | check looking up, down and while carrying |
| "Trees are paper" | flat pictures near the camera | flat pictures only beyond 40 m |
| "Always the same sentence" | one line for each event | 5 to 10 lines, shuffled, never the last one again |
| "Birds in the city at night" | sounds without a place and time | each sound has a place, a time and a distance |
| "The city is a pattern" | houses on a grid | bend streets, vary sizes, leave gaps |
| "It stutters when I turn on the torch" | graphics prepared at first use | prepare everything at the start |
| "The story cannot end" | one goal never counted, the test robot cheated | a robot without cheats must finish it |

## 11. Whose things may you use

- Safest: what you make yourself in code or Blender.
- Free to use, also in sold games: files marked **CC0** (many textures of ambientCG and Poly Haven, base people of MakeHuman). Check the licence on the page of each file and write the source into a file `CREDITS.md`.
- **CC BY**: free, but the author must be named inside the game.
- **OFL** fonts: free inside a game. Keep the licence text.
- Motion libraries such as Mixamo: their terms allow use inside a game, not passing on the raw files. Never put such files into a skill, a template or a public store of code.
- "Found on the internet" or "for personal use": leave it.
- Real people, brands, car makers and weapon makers: invent your own names and logos.

## 12. Before you hand it over

- [ ] starts, plays, can be won, can be lost, starts again, without the editor
- [ ] robot with three seeds, wild input, pictures seen, packed game clicked
- [ ] sound on, off, and after coming back from another app
- [ ] back key pauses, a phone call does not lose the game
- [ ] old saved game still opens
- [ ] text readable on a small phone, nothing under the thumbs or the camera hole
- [ ] every text read once from top to bottom: professional English, one word for one thing (section 5.4)
- [ ] own name, own icon, version number raised, same signing key
- [ ] no passwords, keys, private names or addresses in the project or the package
- [ ] `CREDITS.md` for everything that is not yours
- [ ] report: new, unfinished, untested, one question

## 13. What was not tested

Any real phone and its frame rate, touch with several real fingers, Windows, iPhone, LAN play between two devices. Tell the user so when it matters.

## 14. First run

```bash
cd <your copy of kit> && export GODOT=godot
$GODOT --headless --path . -s tools/make_icon.gd && $GODOT --headless --path . --import
tools/run.sh platformer bot 1      # TEST platformer bot seed 1: won after 13 s ...
tools/run.sh platformer pics 1     # six pictures in /tmp
```

A robot may lose with one seed and win with the next; no win in five seeds means the game is too hard or broken. To ship one game, write its name into `ONLY` at the top of `core/main.gd` and delete the other files in `games/`. The open world has its own first steps at the top of `game-maker-open-world-1`: import first, then make the world.
