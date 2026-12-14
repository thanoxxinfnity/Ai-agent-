#!/usr/bin/env bash
# Aura 3D Studio: installs (or checks) headless Blender and Godot on this machine, one after the other, so a small machine
# (8 GB of memory) is never asked to do two heavy things at once. Everything goes under ~/aura-studio; commands are linked in
# ~/aura-studio/bin. Run again at any time: what is already there is only checked.
#
#   bash studio_setup.sh [all|blender|godot|android|check]     GODOT_VERSION=latest|4.3-stable|...   APK=1|0
set -u
STEP="${1:-all}"
GODOT_VERSION="${GODOT_VERSION:-latest}"
APK="${APK:-1}"
S="$HOME/aura-studio"; BIN="$S/bin"
mkdir -p "$BIN" "$S/projects" "$S/work" "$S/out" "$S/dl"
export PATH="$BIN:$PATH"
SUDO=""
if [ "$(id -u)" != 0 ]; then command -v sudo >/dev/null 2>&1 && sudo -n true 2>/dev/null && SUDO="sudo -n"; fi
ARCH="$(uname -m)"
say() { echo "[studio] $*"; }
fetch() { curl -fsSL --retry 3 --connect-timeout 20 "$@"; }
can_apt() { command -v apt-get >/dev/null 2>&1 && { [ "$(id -u)" = 0 ] || [ -n "$SUDO" ]; }; }
apt_install() { $SUDO env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends "$@" >"$S/apt.log" 2>&1 || { $SUDO apt-get update >>"$S/apt.log" 2>&1 && $SUDO env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends "$@" >>"$S/apt.log" 2>&1; }; }

# only one setup at a time on this machine
exec 9>"$S/.setup.lock"
if command -v flock >/dev/null 2>&1; then flock -w 5 9 || { say "Another setup is already running here. Wait for it to finish."; exit 3; }; fi

blender_version() { "$BIN/blender" -b --factory-startup -noaudio --python-expr "import bpy; print('AURA_BLENDER', bpy.app.version_string)" 2>/dev/null | grep -m1 AURA_BLENDER | cut -d' ' -f2-; }
godot_version() { "$BIN/godot" --headless --version 2>/dev/null | grep -m1 -E '^[0-9]+\.[0-9]+'; }

install_blender() {
  local v; v="$(blender_version)"
  if [ -n "$v" ]; then say "Blender $v is ready (headless)."; return 0; fi
  # already on the machine
  if command -v blender >/dev/null 2>&1 && [ "$(command -v blender)" != "$BIN/blender" ]; then ln -sf "$(command -v blender)" "$BIN/blender"; v="$(blender_version)"; [ -n "$v" ] && { say "Blender $v was already installed; using it."; return 0; }; fi
  # 1) the official build, newest release (many hosts block this site; then the next way is used)
  if [ "$ARCH" = x86_64 ]; then
    say "Blender: trying the official download..."
    local rel dir tarf
    rel="$(fetch -m 20 https://download.blender.org/release/ 2>/dev/null | grep -oE 'Blender[0-9]+\.[0-9]+/' | sort -uV | tail -1)"
    if [ -n "$rel" ]; then
      tarf="$(fetch -m 20 "https://download.blender.org/release/$rel" 2>/dev/null | grep -oE 'blender-[0-9.]+-linux-x64\.tar\.xz' | sort -uV | tail -1)"
      if [ -n "$tarf" ] && fetch -o "$S/dl/$tarf" "https://download.blender.org/release/$rel$tarf"; then
        dir="$S/${tarf%.tar.xz}"; rm -rf "$dir"; tar -xJf "$S/dl/$tarf" -C "$S" && rm -f "$S/dl/$tarf" && ln -sf "$dir/blender" "$BIN/blender"
        v="$(blender_version)"; [ -n "$v" ] && { say "Blender $v installed (official build)."; return 0; }
      fi
    fi
    say "Blender: the official site cannot be reached from here."
  fi
  # 2) the system's packages (Debian, Ubuntu)
  if can_apt; then
    say "Blender: installing from the system packages (a few minutes)..."
    if apt_install blender; then
      ln -sf "$(command -v blender)" "$BIN/blender"; v="$(blender_version)"
      [ -n "$v" ] && { say "Blender $v installed (system packages)."; return 0; }
    fi
    say "Blender: the system packages did not work ($(tail -2 "$S/apt.log" | tr '\n' ' '))."
  fi
  # 3) Blender as a Python module (bpy) from PyPI, when a build exists for this Python
  say "Blender: trying the Python module (bpy)..."
  if python3 -m pip install --user --quiet --break-system-packages bpy >"$S/pip.log" 2>&1 || python3 -m pip install --user --quiet bpy >>"$S/pip.log" 2>&1; then
    cat >"$BIN/blender" <<'EOF'
#!/usr/bin/env bash
# a small stand-in for "blender -b": runs --python FILE or --python-expr CODE with the bpy module
code=""; file=""; while [ $# -gt 0 ]; do case "$1" in --python) file="$2"; shift;; --python-expr) code="$2"; shift;; --) shift; break;; esac; shift; done
if [ -n "$file" ]; then exec python3 "$file" "$@"; elif [ -n "$code" ]; then exec python3 -c "import bpy
$code"; else exec python3 -c "import bpy; print('Blender', bpy.app.version_string)"; fi
EOF
    chmod +x "$BIN/blender"; v="$(blender_version)"
    [ -n "$v" ] && { say "Blender $v installed (Python module)."; return 0; }
  fi
  say "FAILED: Blender could not be installed here (no way to download it from this machine)."
  return 1
}

godot_tag() {
  if [ "$GODOT_VERSION" != latest ]; then echo "$GODOT_VERSION" | sed 's/-stable$//; s/$/-stable/'; return; fi
  fetch -m 20 https://api.github.com/repos/godotengine/godot/releases/latest 2>/dev/null | grep -m1 '"tag_name"' | sed -E 's/.*"tag_name": *"([^"]+)".*/\1/' || true
}

# a virtual screen and software OpenGL, so the AI can take real pictures of a game (xvfb-run godot --rendering-driver opengl3 --write-movie)
screenshots() {
  command -v xvfb-run >/dev/null 2>&1 && return 0
  can_apt || return 0
  say "Godot: adding a virtual screen for game screenshots..."
  apt_install xvfb xauth libgl1-mesa-dri libgl1 >/dev/null 2>&1 || say "(game screenshots are not available: xvfb could not be installed)"
}

install_godot() {
  local tag v asset dir
  tag="$(godot_tag)"; [ -z "$tag" ] && tag="4.3-stable"
  v="$(godot_version)"
  if [ -n "$v" ] && { [ "$GODOT_VERSION" = latest ] && [ -f "$S/.godot-tag" ] && [ "$(cat "$S/.godot-tag")" = "$tag" ] || [[ "$v" == "${tag%-stable}"* ]]; }; then screenshots; say "Godot $v is ready (headless)."; return 0; fi
  case "$ARCH" in x86_64) asset="Godot_v${tag}_linux.x86_64";; aarch64|arm64) asset="Godot_v${tag}_linux.arm64";; *) say "FAILED: Godot has no build for $ARCH."; return 1;; esac
  say "Godot: downloading $tag..."
  if ! fetch -o "$S/dl/$asset.zip" "https://github.com/godotengine/godot/releases/download/$tag/$asset.zip"; then
    say "FAILED: Godot $tag could not be downloaded from GitHub."; return 1
  fi
  dir="$S/godot-$tag"; rm -rf "$dir"; mkdir -p "$dir"
  if command -v unzip >/dev/null 2>&1; then unzip -q -o "$S/dl/$asset.zip" -d "$dir"; else python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])" "$S/dl/$asset.zip" "$dir"; fi
  rm -f "$S/dl/$asset.zip"; chmod +x "$dir/$asset"; ln -sf "$dir/$asset" "$BIN/godot"; echo "$tag" >"$S/.godot-tag"
  v="$(godot_version)"
  if [ -z "$v" ] && can_apt; then say "Godot: adding the few system libraries it needs..."; apt_install libfontconfig1 libgl1 >/dev/null 2>&1; v="$(godot_version)"; fi
  [ -n "$v" ] && { screenshots; say "Godot $v installed (headless)."; return 0; }
  say "FAILED: Godot was downloaded but does not start here: $("$BIN/godot" --headless --version 2>&1 | tail -2 | tr '\n' ' ')"
  return 1
}

# APK export: Java 17, the Android SDK (platform tools, build tools, a platform), a debug key, and Godot's export templates
install_android() {
  local tag ver jdk sdk tools
  tag="$(cat "$S/.godot-tag" 2>/dev/null)"; [ -z "$tag" ] && { say "APK kit: install Godot first."; return 1; }
  ver="${tag%-stable}"; jdk="$S/jdk17"; sdk="$S/android-sdk"
  if [ -f "$S/.android-ready" ] && [ "$(cat "$S/.android-ready")" = "$tag" ] && [ "$(cat "$S/.apk-checked" 2>/dev/null)" = "$tag" ]; then say "APK export kit is ready."; return 0; fi
  rm -f "$S/.android-ready"
  if [ ! -x "$jdk/bin/java" ]; then
    say "APK kit: getting Java 17..."
    local url; url="$(fetch -m 20 https://api.github.com/repos/adoptium/temurin17-binaries/releases/latest 2>/dev/null | grep -oE '"browser_download_url": *"[^"]+jdk_'"$( [ "$ARCH" = x86_64 ] && echo x64 || echo aarch64 )"'_linux_hotspot_[^"]+\.tar\.gz"' | head -1 | sed -E 's/.*"(https[^"]+)"/\1/')"
    if [ -n "$url" ] && fetch -o "$S/dl/jdk.tgz" "$url"; then rm -rf "$jdk"; mkdir -p "$jdk"; tar -xzf "$S/dl/jdk.tgz" -C "$jdk" --strip-components=1; rm -f "$S/dl/jdk.tgz"; fi
    if [ ! -x "$jdk/bin/java" ] && can_apt; then apt_install openjdk-17-jdk-headless || apt_install default-jdk-headless; local j; j="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"; [ -x "$j/bin/java" ] && ln -sfn "$j" "$jdk"; fi
    [ -x "$jdk/bin/java" ] || { say "FAILED: Java could not be installed."; return 1; }
  fi
  say "APK kit: Java $("$jdk/bin/java" -version 2>&1 | head -1 | cut -d'"' -f2) ready."
  export JAVA_HOME="$jdk"
  if [ ! -x "$sdk/cmdline-tools/latest/bin/sdkmanager" ]; then
    say "APK kit: getting the Android SDK tools..."
    tools="$(fetch -m 20 https://dl.google.com/android/repository/repository2-1.xml 2>/dev/null | grep -oE 'commandlinetools-linux-[0-9]+_latest\.zip' | sort -uV | tail -1)"
    [ -z "$tools" ] && tools="commandlinetools-linux-11076708_latest.zip"
    fetch -o "$S/dl/tools.zip" "https://dl.google.com/android/repository/$tools" || { say "FAILED: the Android SDK tools could not be downloaded."; return 1; }
    rm -rf "$sdk/cmdline-tools"; mkdir -p "$sdk/cmdline-tools"
    unzip -q -o "$S/dl/tools.zip" -d "$sdk/cmdline-tools" && mv "$sdk/cmdline-tools/cmdline-tools" "$sdk/cmdline-tools/latest"; rm -f "$S/dl/tools.zip"
  fi
  say "APK kit: Android platform tools, build tools and platform (a few minutes)..."
  yes | "$sdk/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$sdk" --licenses >/dev/null 2>&1
  "$sdk/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$sdk" "platform-tools" "build-tools;34.0.0" "platforms;android-34" >"$S/sdk.log" 2>&1 || { say "FAILED: sdkmanager: $(tail -3 "$S/sdk.log" | tr '\n' ' ')"; return 1; }
  if [ ! -f "$S/debug.keystore" ]; then
    "$jdk/bin/keytool" -genkeypair -v -keystore "$S/debug.keystore" -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
  fi
  # Godot looks for them in a folder named after its version, as templates/version.txt spells it (4.3.stable)
  local tdir="$HOME/.local/share/godot/export_templates/$ver.stable"
  if [ ! -f "$tdir/android_debug.apk" ]; then
    say "APK kit: downloading Godot's export templates for $tag (about 1 GB)..."
    fetch -o "$S/dl/templates.tpz" "https://github.com/godotengine/godot/releases/download/$tag/Godot_v${tag}_export_templates.tpz" || { say "FAILED: the export templates could not be downloaded."; return 1; }
    rm -rf "$S/dl/tpl"; mkdir -p "$S/dl/tpl" && unzip -q -o "$S/dl/templates.tpz" -d "$S/dl/tpl" || { say "FAILED: the export templates could not be unpacked."; return 1; }
    [ -f "$S/dl/tpl/templates/version.txt" ] && tdir="$HOME/.local/share/godot/export_templates/$(tr -d '[:space:]' <"$S/dl/tpl/templates/version.txt")"
    mkdir -p "$tdir" && cp -f "$S/dl/tpl/templates/"* "$tdir/"
    rm -rf "$S/dl/tpl" "$S/dl/templates.tpz"
    # only Android is kept: the other platforms' templates are large and not needed for an APK
    find "$tdir" -maxdepth 1 -type f ! -name 'android_*' ! -name 'version.txt' -delete
  fi
  # Godot finds the SDK, Java and the key through its editor settings
  local major; major="$(echo "$ver" | cut -d. -f1-2)"
  mkdir -p "$HOME/.config/godot"
  for f in "editor_settings-$major.tres" "editor_settings-$(echo "$ver" | cut -d. -f1).tres"; do
    cat >"$HOME/.config/godot/$f" <<EOF
[gd_resource type="EditorSettings" format=3]

[resource]
export/android/android_sdk_path = "$sdk"
export/android/java_sdk_path = "$jdk"
export/android/debug_keystore = "$S/debug.keystore"
export/android/debug_keystore_user = "androiddebugkey"
export/android/debug_keystore_pass = "android"
EOF
  done
  # a tiny test game is exported once: whatever Android SDK package this Godot asks for (its build tools change between versions) is added
  apk_probe "$sdk" "$jdk" || return 1
  echo "$tag" >"$S/.android-ready"; echo "$tag" >"$S/.apk-checked"
  say "APK export kit is ready (Java 17, Android SDK$(ls "$sdk/build-tools" 2>/dev/null | sort -V | tail -1 | sed 's/^/, build tools /'), Godot templates $tag): a test APK was built."
}

apk_probe() {
  local sdk="$1" jdk="$2" P="$S/work/apk-probe" i pkgs out
  rm -rf "$P"; mkdir -p "$P"
  printf 'config_version=5\n\n[application]\nconfig/name="Probe"\nrun/main_scene="res://main.tscn"\n\n[rendering]\ntextures/vram_compression/import_etc2_astc=true\n' >"$P/project.godot"
  printf '[gd_scene format=3]\n\n[node name="Main" type="Node"]\n' >"$P/main.tscn"
  printf '[preset.0]\n\nname="Android"\nplatform="Android"\nrunnable=true\nexport_filter="all_resources"\ninclude_filter=""\nexclude_filter=""\nexport_path="probe.apk"\n\n[preset.0.options]\n\ngradle_build/use_gradle_build=false\narchitectures/arm64-v8a=true\npackage/unique_name="com.aura.probe"\npackage/name="Probe"\nversion/code=1\nversion/name="1.0"\n' >"$P/export_presets.cfg"
  "$BIN/godot" --headless --path "$P" --import >"$S/probe.log" 2>&1
  for i in 1 2 3 4; do
    rm -f "$S/work/probe.apk"
    "$BIN/godot" --headless --path "$P" --export-debug "Android" "$S/work/probe.apk" >"$S/probe.log" 2>&1
    if [ -s "$S/work/probe.apk" ]; then rm -rf "$P" "$S/work/probe.apk"; return 0; fi
    # e.g. "Unable to find Android SDK package 'build-tools/36.1.0'" -> sdkmanager "build-tools;36.1.0"
    pkgs="$(grep -oE "Android SDK package '[^']+'" "$S/probe.log" | sed -E "s/.*'([^']+)'/\1/; s#/#;#g" | sort -u)"
    [ -z "$pkgs" ] && break
    say "APK kit: adding what this Godot asks for: $(echo $pkgs)..."
    # shellcheck disable=SC2086
    JAVA_HOME="$jdk" "$sdk/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$sdk" $pkgs >>"$S/sdk.log" 2>&1 || { say "FAILED: sdkmanager: $(tail -3 "$S/sdk.log" | tr '\n' ' ')"; return 1; }
  done
  out="$(grep -E 'ERROR|error' "$S/probe.log" | grep -vE 'include_filter|exclude_filter|daemon' | tail -4 | tr '\n' ' ')"
  say "FAILED: a test APK could not be built: ${out:-see ~/aura-studio/probe.log}"
  return 1
}

report() {
  echo "STUDIO_STATUS blender=$(blender_version | tr ' ' '_' | sed 's/^$/none/') godot=$(godot_version | sed 's/^$/none/') apk=$([ -f "$S/.android-ready" ] && echo yes || echo no) ram_mb=$(free -m 2>/dev/null | awk '/Mem/{print $2}') disk_free=$(df -h "$HOME" 2>/dev/null | tail -1 | awk '{print $4}')"
}

rc=0
case "$STEP" in
  check) ;;
  blender) install_blender || rc=1 ;;
  godot) install_godot || rc=1 ;;
  android) install_android || rc=1 ;;
  all)
    # one after the other: Blender, then Godot, then (optional) the APK kit
    install_blender || rc=1
    install_godot || rc=1
    if [ "$APK" = 1 ] && [ -x "$BIN/godot" ]; then install_android || rc=1; fi ;;
  *) say "unknown step $STEP"; rc=2 ;;
esac
report
exit $rc
