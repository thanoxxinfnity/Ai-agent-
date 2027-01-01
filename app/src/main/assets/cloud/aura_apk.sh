#!/usr/bin/env bash
# aura-apk: makes an installable Android APK of a Godot project on the 3D studio, in one step.
#
#   aura-apk <project> [debug|release] [out.apk]
#
# <project> is a folder in ~/aura-studio/projects, or a path. The APK goes to ~/aura-studio/out/<project>.apk unless named.
# Steps: checks the APK kit; turns on the ETC2/ASTC textures Android needs; adds an Android export preset when the project has
# none; imports the project; runs the game for a moment to catch script errors; looks at the game (is there more on the screen
# than a box on empty ground, can it be played by touch, does it have sound); lets the test player of aura-game play it; exports (adding any Android SDK package this
# Godot asks for); then checks what is inside the APK and verifies its signature. The old APK is replaced only by a good one.
# The last line is "AURA_APK_OK path=... size=... package=... version=..." or "AURA_APK_FAILED <why>".
#
# release: signed with this studio's own release key, made once in ~/aura-studio/keys (keep that folder: every update of a
# published game must be signed with the same key), unless the project's preset names a keystore of its own.
# AURA_APK_CHECK=0 skips both game checks, AURA_APK_DRAFT=1 only the look at it (a rough draft the user asked for).
# AURA_APK_SCENE=res://level.tscn looks at that scene instead of the first one (when the first one is a plain menu).
AURA_APK_VERSION=6
set -u
S="$HOME/aura-studio"; SDK="$S/android-sdk"
export JAVA_HOME="$S/jdk17"
export PATH="$S/bin:$JAVA_HOME/bin:$PATH"
T0=$(date +%s)
say() { echo "[apk] $*"; }
fail() { echo "AURA_APK_FAILED $*"; exit 1; }
names() { unzip -Z1 "$1" 2>/dev/null || python3 -c "import sys, zipfile; print('\n'.join(zipfile.ZipFile(sys.argv[1]).namelist()))" "$1" 2>/dev/null; }

[ $# -ge 1 ] && [ -n "$1" ] || fail "usage: aura-apk <project> [debug|release] [out.apk]"
MODE="${2:-debug}"
case "$MODE" in debug|release) ;; *) fail "the second word is debug or release, not '$MODE'";; esac
case "$1" in /*|.*|*/*) P="$1";; *) P="$S/projects/$1";; esac
P="$(cd "$P" 2>/dev/null && pwd)" || fail "there is no project folder $1"
[ -f "$P/project.godot" ] || fail "$P has no project.godot"
NAME="$(basename "$P")"
OUT="${3:-$S/out/$NAME.apk}"
case "$OUT" in /*) ;; *) OUT="$S/out/$OUT";; esac
case "$OUT" in *.apk) ;; *) OUT="$OUT.apk";; esac
mkdir -p "$(dirname "$OUT")" "$S/work" || fail "cannot write to $(dirname "$OUT")"
LOG="$S/work/apk-$NAME.log"

command -v godot >/dev/null 2>&1 || fail "Godot is not installed on the studio: run the setup in Zauric (Settings > Headless Blender & Godot Studio)."
if [ ! -f "$S/.android-ready" ] || [ ! -x "$JAVA_HOME/bin/java" ] || [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  fail "the APK kit is not set up on the studio: in Zauric, Settings > Headless Blender & Godot Studio, turn on APK export and run the setup."
fi

# one heavy run at a time on the studio (Blender and Godot never together)
exec 8>"$S/.run.lock"
if command -v flock >/dev/null 2>&1 && ! flock -n 8; then
  say "waiting for the other Blender or Godot run on the studio to finish..."
  flock -w 3600 8 || fail "another Blender or Godot run kept the studio busy for an hour"
fi

# Android needs ETC2/ASTC textures
G="$P/project.godot"
if ! grep -qx 'textures/vram_compression/import_etc2_astc=true' "$G"; then
  sed -i '/^textures\/vram_compression\/import_etc2_astc=/d' "$G"
  if grep -qx '\[rendering\]' "$G"; then sed -i '/^\[rendering\]$/a textures/vram_compression/import_etc2_astc=true' "$G"
  else printf '\n[rendering]\n\ntextures/vram_compression/import_etc2_astc=true\n' >>"$G"; fi
  say "turned on ETC2/ASTC textures in project.godot (Android needs them)"
fi

# the Android preset: "<index> <name>" of the first one
PRESETS="$P/export_presets.cfg"
android_preset() {
  awk '/^\[preset\.[0-9]+\]$/ { i = $0; gsub(/[^0-9]/, "", i); n = ""; a = 0; on = 1; next }
       /^\[/ { on = 0 }
       on && /^name=/ { n = substr($0, 7, length($0) - 7) }
       on && /^platform="Android"$/ { a = 1 }
       on && a && n != "" { print i " " n; exit }' "$PRESETS" 2>/dev/null
}
if [ -z "$(android_preset)" ]; then
  n="$(grep -cE '^\[preset\.[0-9]+\]$' "$PRESETS" 2>/dev/null)"; n="${n:-0}"
  title="$(sed -n 's/^config\/name="\(.*\)"$/\1/p' "$G" | head -1)"; title="${title:-$NAME}"
  pkg="$(echo "$NAME" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9\n' '_' | sed 's/^[^a-z]*//; s/_*$//')"; pkg="com.aura.${pkg:-game}"
  cat >>"$PRESETS" <<EOF
[preset.$n]

name="Android"
platform="Android"
runnable=true
export_filter="all_resources"
include_filter=""
exclude_filter=""
export_path=""

[preset.$n.options]

gradle_build/use_gradle_build=false
architectures/arm64-v8a=true
architectures/armeabi-v7a=false
package/unique_name="$pkg"
package/name="$title"
version/code=1
version/name="1.0"
screen/immersive_mode=true

EOF
  say "added an Android export preset (package $pkg; set package/unique_name in export_presets.cfg to your own before publishing)"
fi
read -r IDX PRESET <<<"$(android_preset)"
[ -n "${PRESET:-}" ] || fail "export_presets.cfg has no usable Android preset"

if [ "$MODE" = release ]; then
  opt() { awk -v s="[preset.$IDX.options]" -v k="$1=" '$0 == s { on = 1; next } /^\[/ { on = 0 } on && index($0, k) == 1 { v = substr($0, length(k) + 1); gsub(/"/, "", v); print v; exit }' "$2" 2>/dev/null; }
  own="$(opt keystore/release "$PRESETS")"; [ -z "$own" ] && own="$(opt keystore/release "$P/.godot/export_credentials.cfg")"
  if [ -n "$own" ]; then
    say "signing with the project's own release keystore ($own)"
  else
    K="$S/keys"; KS="$K/release.keystore"; KP="$K/release.pass"
    if [ ! -s "$KS" ] || [ ! -s "$KP" ]; then
      mkdir -p "$K" && chmod 700 "$K"
      (umask 077; head -c 64 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24 >"$KP")
      rm -f "$KS"
      keytool -genkeypair -keystore "$KS" -storetype PKCS12 -alias release -storepass:file "$KP" -keypass:file "$KP" \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Zauric Studio" >"$S/work/keytool.log" 2>&1 \
        || fail "the release key could not be made: $(tail -2 "$S/work/keytool.log" | tr '\n' ' ')"
      chmod 600 "$KS"; rm -f "$S/work/keytool.log"
      say "made this studio's release key in ~/aura-studio/keys. Keep that folder: every update of the game must be signed with it."
    fi
    export GODOT_ANDROID_KEYSTORE_RELEASE_PATH="$KS" GODOT_ANDROID_KEYSTORE_RELEASE_USER=release
    GODOT_ANDROID_KEYSTORE_RELEASE_PASSWORD="$(cat "$KP")"; export GODOT_ANDROID_KEYSTORE_RELEASE_PASSWORD
  fi
fi

say "importing $NAME..."
timeout 900 godot --headless --path "$P" --import >"$LOG" 2>&1
if grep -qE 'Parse Error:|Compile Error:|Failed to load script' "$LOG"; then
  grep -E 'Parse Error:|Compile Error:|Failed to load script' -A1 "$LOG" | head -20
  fail "the project has script errors (above): fix them, then run aura-apk again"
fi

if [ "${AURA_APK_CHECK:-1}" != 0 ]; then
  say "running the game for 5 seconds to catch script errors..."
  timeout 300 godot --headless --path "$P" --fixed-fps 60 --quit-after 300 >"$LOG.run" 2>&1
  if grep -qE 'SCRIPT ERROR|SHADER ERROR|Parse Error:|Compile Error:|Failed to load script' "$LOG.run"; then
    grep -E 'SCRIPT ERROR|SHADER ERROR|Parse Error:|Compile Error:|Failed to load script' -A2 "$LOG.run" | head -24
    fail "the game printed errors when it ran (above): fix them first (or run with AURA_APK_CHECK=0 to build it anyway)"
  fi
fi

# no APK of an older game under a new name; this one cannot be switched off
if command -v aura-game >/dev/null 2>&1 && grep -q 'aura-game fresh' "$(command -v aura-game)"; then
  aura-game fresh "$P" >"$LOG.fresh" 2>&1 || { grep '^\[game\]' "$LOG.fresh"; fail "$(sed -n 's/^AURA_GAME_FAILED //p' "$LOG.fresh")"; }
fi

# the test player of aura-game plays every game: no APK of a game with bugs
if [ "${AURA_APK_CHECK:-1}" != 0 ] && command -v aura-game >/dev/null 2>&1 && { [ -f "$P/game/test.gd" ] || grep -q AURA_ANY_GAME "$(command -v aura-game)"; }; then
  if ! aura-game test "$P" >"$LOG.test" 2>&1; then
    grep -vE '^TEST ok|^AURA_GAME' "$LOG.test" | tail -24
    fail "the test player found bugs in the game (above). Repair them, run aura-game test $NAME until it finds none, then aura-apk again."
  fi
  say "the test player pressed the buttons and played the game: no bug found"
fi

if [ "${AURA_APK_CHECK:-1}" != 0 ] && [ "${AURA_APK_DRAFT:-0}" != 1 ]; then
  HOWTO="Finish the game, then run aura-apk again. (AURA_APK_DRAFT=1 is only for a rough draft the user asked for.)"
  code() { grep -rqE --include='*.gd' --include='*.cs' --include='*.tscn' --include='*.scn' --exclude-dir=.godot -- "$1" "$P" 2>/dev/null; }
  if code 'extends|\[node' ; then
    code 'ScreenTouch|ScreenDrag|TouchScreenButton|MouseButton|MouseMotion|Joystick|Button"|Button\.new|_gui_input|ccelerometer|yroscope|SCREEN_|MOUSE_BUTTON' \
      || fail "the game cannot be played on a phone: nothing in it reacts to touch. Add on-screen controls. $HOWTO"
    code 'AudioStream' || say "note: the game has no sound at all. Add sounds (skill game-sound) unless the user wants it silent."
  fi
  if command -v xvfb-run >/dev/null 2>&1; then
    say "looking at the running game..."
    SHOTS="$S/work/look-$NAME"; mkdir -p "$SHOTS"; rm -f "$SHOTS"/look*.png "$SHOTS"/look*.wav
    # shellcheck disable=SC2086
    timeout 240 xvfb-run -a -s "-screen 0 2400x2400x24" godot --path "$P" --rendering-driver opengl3 --audio-driver Dummy \
      --write-movie "$SHOTS/look.png" --fixed-fps 10 --quit-after 50 ${AURA_APK_SCENE:-} >"$LOG.look" 2>&1
    mid="$(ls "$SHOTS"/look*.png 2>/dev/null | sed -n 25p)"; last="$(ls "$SHOTS"/look*.png 2>/dev/null | tail -1)"
    if grep -qE 'SCRIPT ERROR|SHADER ERROR' "$LOG.look"; then
      grep -E 'SCRIPT ERROR|SHADER ERROR' -A2 "$LOG.look" | head -12; fail "the game printed errors while it was drawn (above): repair them first"
    fi
    if [ -n "$last" ]; then
      seen="$(timeout 60 python3 -I - ${mid:+"$mid"} "$last" 2>/dev/null <<'PY'
import sys, zlib, struct
def png(path):
    d = open(path, "rb").read(); i, z = 8, b""
    while i < len(d):
        n, t = struct.unpack(">I4s", d[i:i + 8]); c = d[i + 8:i + 8 + n]; i += 12 + n
        if t == b"IHDR": w, h, bits, kind = struct.unpack(">IIBB", c[:10])
        if t == b"IDAT": z += c
    b = {2: 3, 6: 4}[kind]; raw = zlib.decompress(z); s = w * b; up = bytearray(s); rows = []
    assert bits == 8
    for y in range(h):
        f = raw[y * (s + 1)]; r = bytearray(raw[y * (s + 1) + 1:(y + 1) * (s + 1)])
        if f == 1:
            for x in range(b, s): r[x] = (r[x] + r[x - b]) & 255
        elif f == 2:
            for x in range(s): r[x] = (r[x] + up[x]) & 255
        elif f == 3:
            for x in range(s): r[x] = (r[x] + (((r[x - b] if x >= b else 0) + up[x]) >> 1)) & 255
        elif f == 4:
            for x in range(s):
                p, q, o = r[x - b] if x >= b else 0, up[x], up[x - b] if x >= b else 0
                e = p + q - o; pa, pb, pc = abs(e - p), abs(e - q), abs(e - o)
                r[x] = (r[x] + (p if pa <= pb and pa <= pc else q if pb <= pc else o)) & 255
        rows.append(r); up = r
    return w, h, b, rows
def detail(path):
    w, h, b, rows = png(path); step = max(2, min(w, h) // 120); n = hit = 0
    px = lambda x, y: rows[y][x * b:x * b + 3]
    for y in range(0, h - step, step):
        for x in range(0, w - step, step):
            a = px(x, y); n += 1
            hit += any(max(abs(a[k] - c[k]) for k in range(3)) > 7 for c in (px(x + step, y), px(x, y + step)))
    return 100.0 * hit / max(1, n)
print("%d" % max(detail(p) for p in sys.argv[1:]))
PY
)"
      cp -f "$last" "$S/out/$NAME-look.png"; rm -f "$SHOTS"/look*.png "$SHOTS"/look*.wav
      case "$seen" in
        ""|*[!0-9]*) say "the picture could not be measured; it is $S/out/$NAME-look.png";;
        *) say "detail in the picture: $seen of 100 (a box on empty ground has 1, a furnished level 15 and more). Picture: $S/out/$NAME-look.png"
           [ "$seen" -ge 3 ] || fail "the game is not finished: after 5 seconds the screen is almost empty (detail $seen of 100): plain shapes on plain ground. Give the player and the things around it real models with several parts, a textured ground, scenery, a goal, a score and buttons on the screen. If only the first scene is plain, name the level with AURA_APK_SCENE=res://level.tscn. $HOWTO";;
      esac
    else
      say "no picture could be taken here: $(grep -m1 -iE 'error' "$LOG.look" | cut -c1-160)"
    fi
  fi
fi

TMP="$S/work/apk-$NAME-$$.apk"
for i in 1 2 3 4; do
  rm -f "$TMP" "$TMP.idsig"
  say "exporting the $MODE APK with preset \"$PRESET\" (a minute or two)..."
  timeout 1800 godot --headless --path "$P" "--export-$MODE" "$PRESET" "$TMP" >"$LOG" 2>&1
  [ -s "$TMP" ] && break
  # e.g. "Unable to find Android SDK package 'build-tools/36.1.0'" -> sdkmanager "build-tools;36.1.0"
  pkgs="$(grep -oE "Android SDK package '[^']+'" "$LOG" | sed -E "s/.*'([^']+)'/\1/; s#/#;#g" | sort -u)"
  [ -z "$pkgs" ] && break
  say "adding what this Godot asks for from the Android SDK: $(echo $pkgs)..."
  # shellcheck disable=SC2086
  yes 2>/dev/null | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" $pkgs >>"$S/sdk.log" 2>&1 \
    || fail "the Android SDK could not add $(echo $pkgs): $(tail -3 "$S/sdk.log" | tr '\n' ' ')"
done
if [ ! -s "$TMP" ]; then
  grep -E 'ERROR|Error|error:' "$LOG" | grep -vE 'include_filter|exclude_filter|daemon' | tail -12 | sed 's/^/  /'
  rm -f "$TMP" "$TMP.idsig"
  fail "the export did not make an APK (errors above; the whole log is $LOG)"
fi

# what is inside, and the signature
list="$(names "$TMP")"
for f in AndroidManifest.xml classes.dex; do
  echo "$list" | grep -qx "$f" || { rm -f "$TMP" "$TMP.idsig"; fail "the APK has no $f"; }
done
abis="$(echo "$list" | grep -E '^lib/[^/]+/libgodot_android\.so$' | cut -d/ -f2 | sort -u | paste -sd, -)"
[ -n "$abis" ] || { rm -f "$TMP" "$TMP.idsig"; fail "the APK has no Godot engine (lib/*/libgodot_android.so)"; }
echo "$list" | grep -q '^assets/' || { rm -f "$TMP" "$TMP.idsig"; fail "the APK has no game files (assets/)"; }
BT="$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1)"
signer="unchecked"
if [ -x "${BT}apksigner" ]; then
  v="$("${BT}apksigner" verify --print-certs "$TMP" 2>&1)"
  echo "$v" | grep -q 'certificate DN' || { rm -f "$TMP" "$TMP.idsig"; fail "the APK's signature does not verify: $(echo "$v" | tail -3 | tr '\n' ' ')"; }
  signer="$(echo "$v" | grep -m1 'certificate DN' | sed 's/.*DN: //; s/ /_/g')"
fi
pkg="" vcode="" vname="" minsdk="" tsdk=""
if [ -x "${BT}aapt2" ]; then
  b="$("${BT}aapt2" dump badging "$TMP" 2>/dev/null)"
  pkg="$(echo "$b" | grep -m1 -oE "^package: name='[^']*'" | cut -d"'" -f2)"
  vcode="$(echo "$b" | grep -m1 -oE "versionCode='[^']*'" | cut -d"'" -f2)"
  vname="$(echo "$b" | grep -m1 -oE " versionName='[^']*'" | cut -d"'" -f2)"
  minsdk="$(echo "$b" | grep -m1 -oE "^(minSdkVersion|sdkVersion):'[^']*'" | cut -d"'" -f2)"
  tsdk="$(echo "$b" | grep -m1 -oE "^targetSdkVersion:'[^']*'" | cut -d"'" -f2)"
fi

mv -f "$TMP" "$OUT" || fail "could not write $OUT"
rm -f "$TMP.idsig" "$OUT.idsig"
size="$(du -h "$OUT" | cut -f1)"
case "$minsdk" in 21|22) av=5;; 23) av=6;; 24|25) av=7;; 26|27) av=8;; 28) av=9;; 29) av=10;; 30) av=11;; 31|32) av=12;; 33) av=13;; 34) av=14;; 35) av=15;; 36) av=16;; *) av="";; esac
say "done in $(( $(date +%s) - T0 ))s. It installs on ${av:+Android $av or newer, on }phones that allow \"install unknown apps\"."
echo "AURA_APK_OK path=$OUT size=$size package=${pkg:-?} version=${vname:-?}(${vcode:-?}) mode=$MODE abis=$abis min_sdk=${minsdk:-?} target_sdk=${tsdk:-?} signer=$signer"
