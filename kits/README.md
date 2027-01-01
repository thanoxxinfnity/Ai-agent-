# Kits for Aura's games

Small helper files that Aura's skill `realistic-graphics` puts into a 3D game. They are not part of the app: a project fetches the one file it needs, so the APK stays small. MIT licence, no images inside: every texture is computed when the game starts.

- `realkit.js` for three.js (WebGLRenderer), checked with three 0.187
- `real_look.gd` for Godot 4 (Mobile, Compatibility and Forward+ renderers), checked with Godot 4.4.1 and 4.8 in the Compatibility renderer
- `real_road.gd` for Godot 4: ten looks for vehicles, wet roads and mountains, on top of `real_look.gd`, checked with Godot 4.8 in the Mobile and Compatibility renderers

`game-maker/` holds the parts of the app's skill game-maker: starters for many kinds of games with their test robots. `python3 unpack.py` in that folder writes the code to disk.
- `real_city.gd` (Godot 4, `RealCity`): a city that goes on in every direction, with a camera that never enters a wall and a swing rope that only holds on buildings. Checked with 4.4.1 and 4.8.
