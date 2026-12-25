# Game sound made in code

Every game gets sound: a silent hit feels like nothing. **earshot** (github.com/Leonxlnx/earshot, MIT) computes sound effects, room and nature sounds and button sounds from a request in words, on the CPU, with no AI model to load. What it makes is free to use, also in games that are sold.

## 1. Set it up once (sandbox)
Needs Python 3.10 or newer and about 400 MB. It was tried at this version; keep the commit:

```
python3 -m venv ~/.earshot && ~/.earshot/bin/pip install -q "earshot @ git+https://github.com/Leonxlnx/earshot@613c86743cc912c1dbbbf7a8c54ac472184b5b05"
E=~/.earshot/bin/earshot; $E make "a footstep on gravel" -o /tmp/t.wav
```
`No module named venv`: use `pip install --user` instead. Do not install its extras (`listen`): they bring large AI models and are not needed.

No sandbox, or no room for it? Then a browser game makes its sounds itself with Web Audio: short noise through a filter for steps, wind and hits, a falling sine for a jump, two rising notes for a coin. Tell the user these are simple synth sounds.

## 2. All sounds in one call
List what the game does, then make one family, so that the loudness fits together:

```
cat > sounds.json <<'J'
{"sounds": [
 {"name": "step", "want": "a footstep on gravel", "n": 6},
 {"name": "hit", "want": "a punch", "n": 4},
 {"name": "coin", "want": "coin pickup", "n": 3},
 {"name": "menu", "want": "a soft tap"},
 {"name": "win", "want": "a win fanfare"},
 {"name": "wind", "want": "a seamless loop of wind, 12 seconds"}]}
J
$E make --spec sounds.json -o audio --format ogg
```
Ready families: `$E make --set game -o audio` (22 sounds: menus, rewards, actions), `--set arcade` (16 chip sounds), `--set ui`.

- English words, the thing first, then how it is: "a wooden door closing", "rain on wood", "coin pickup, 8-bit".
- What the player does again and again needs 4 to 8 takes (`n`), played in random order.
- Formats: ogg for Godot, `--format webm,mp3` for browsers (`--sprite sprite` for one file). mp3 leaves a gap in a loop: loops as ogg, webm or wav.

**Read the answer.** Each line ends with `clean`: usable. Anything else: make it again with another `seed`. `earshot makes no X`: the file is only something similar. Try `$E sounds --search WORDS`, then `$E make "WORDS" --sound ID`; if nothing fits, say so. `the pick is a guess`: choose from the names it lists. You cannot hear: never tell the user how a sound sounds, only what it was made as, and ask them to listen once.

It makes no songs and no voices, only three short music loops (`bed/warm`, `bed/playful`, `bed/8bit`).

## 3. Mix
| Bus | Start value | Holds |
|---|---|---|
| Music | -12 dB | 1 track |
| Ambience | -18 dB | 1 or 2 loops |
| Effects | -6 dB | steps, hits, things; at most 12 at once, 3 of the same kind |
| UI | -9 dB | buttons, rewards |
| Master | limiter at -1 dB | everything |

- Vary the pitch by 5 % and the volume by 2 dB for repeated sounds. The player's own hit is louder than one far away.
- Pull the music down by 6 dB for a second on a big moment, and bring it back slowly.
- The loudest moment of a file can come later than its start: the line says `peak at`. Start the sound that much earlier when it has to meet a picture.
- 3D: a sound comes from its place (`AudioStreamPlayer3D`, `PositionalAudio`); menus and music do not.
- Browsers and phones only allow sound after the first touch: start or `resume()` the audio there. Pause everything when the game goes to the background.
- Settings need separate sliders for music and effects, and a switch for silence.

Load `audio-design` for the plan behind the sounds, `godot-audio` for Godot's buses, `earshot` for everything the tool can do (building a sound it does not have, sound for a film).
