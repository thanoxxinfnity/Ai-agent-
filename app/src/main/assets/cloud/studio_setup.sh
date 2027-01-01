#!/usr/bin/env bash
# Zauric 3D Studio: installs (or checks) headless Blender and Godot on this machine, one after the other, so a small machine
# (8 GB of memory) is never asked to do two heavy things at once. Everything goes under ~/aura-studio; commands are linked in
# ~/aura-studio/bin. Run again at any time: what is already there is only checked.
#
#   bash studio_setup.sh [all|blender|godot|android|update|check]     GODOT_VERSION=latest|4.3-stable|...   APK=1|0   UPDATE=1|0
#
# update (and UPDATE=1): a newer stable release replaces the installed one only after its checksum matched and it started here. The
# version before stays on the disk (blender-previous, godot-previous). A release that does not work here is not downloaded again.
set -u
STEP="${1:-all}"
GODOT_VERSION="${GODOT_VERSION:-latest}"
APK="${APK:-1}"
UPDATE="${UPDATE:-0}"; [ "$STEP" = update ] && UPDATE=1
BLENDER_SITE="${BLENDER_SITE:-https://download.blender.org/release}"
GODOT_SITE="${GODOT_SITE:-https://github.com/godotengine/godot/releases}"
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

# $1 is a newer version than $2
newer() { [ -n "$1" ] && [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -1)" = "$1" ]; }
# a rented machine may have a limit of its own (SERVER_DISK, in MB) that df does not show; passing it switches the machine off
free_mb() {
  local f l="${AURA_DISK_MB:-${SERVER_DISK:-$(tr '\0' '\n' 2>/dev/null </proc/1/environ | sed -n 's/^SERVER_DISK=//p' | head -1)}}" u; f="$(df -Pm "$S" 2>/dev/null | awk 'NR==2{print $4}')"
  case "$l" in ''|*[!0-9]*) ;; *) u="$(du -xsm "${AURA_DISK_ROOT:-/}" 2>/dev/null | tail -1 | cut -f1)"; [ -n "$u" ] && [ $((l - u)) -lt "${f:-999999999}" ] && f=$((l - u)) ;; esac
  echo "$f"
}
# the file $1 is the one named $2 in the checksum list at $3 (made with the tool $4). Without a list a first install goes on, an update does not
sum_ok() {
  local want; want="$(fetch -m 30 "$3" 2>/dev/null | awk -v f="$2" '{n=$2; sub(/^\*/,"",n); if (n==f) {print $1; exit}}')"
  if [ -z "$want" ]; then [ "$UPDATE" != 1 ]; return; fi
  [ "$("$4" "$1" | cut -d' ' -f1)" = "$want" ]
}
# keeps the version in use and the one before it; only folders this script made itself (it writes them down) are removed
keep_two() {
  local kind="$1" now="$2" before="$3" d list="$S/.installed"
  grep -qxF "$now" "$list" 2>/dev/null || echo "$now" >>"$list"
  grep "/$kind-" "$list" | sort -u | while read -r d; do
    case "$d" in "$S/$kind-"*) ;; *) continue ;; esac
    if [ "$d" != "$now" ] && [ "$d" != "$before" ] && [ -d "$d" ]; then
      rm -rf "$d"
      [ "$kind" = godot ] && rm -rf "$HOME/.local/share/godot/export_templates/$(basename "$d" | sed 's/^godot-//; s/-/./')"
    fi
  done
}

blender_version() { "${1:-$BIN/blender}" -b --factory-startup -noaudio --python-expr "import bpy; print('AURA_BLENDER', bpy.app.version_string)" 2>/dev/null | grep -m1 AURA_BLENDER | cut -d' ' -f2-; }
godot_version() { "${1:-$BIN/godot}" --headless --version 2>/dev/null | grep -m1 -E '^[0-9]+\.[0-9]+'; }

# the newest finished release for Linux: "Blender5.0/blender-5.0.1-linux-x64.tar.xz" (a folder may have only test builds yet)
blender_newest() {
  local rel tarf
  for rel in $(fetch -m 20 "$BLENDER_SITE/" 2>/dev/null | grep -oE 'Blender[0-9]+\.[0-9]+/' | sort -uVr | head -3); do
    tarf="$(fetch -m 20 "$BLENDER_SITE/$rel" 2>/dev/null | grep -oE 'blender-[0-9.]+-linux-x64\.tar\.xz' | sort -uV | tail -1)"
    [ -n "$tarf" ] && { echo "$rel$tarf"; return 0; }
  done
}

# downloads, checks and tries the release $1; only then "blender" points to it
blender_official() {
  local path="$1" tarf ver dir v before
  tarf="$(basename "$path")"; ver="$(echo "$tarf" | sed -E 's/blender-([0-9.]+)-linux.*/\1/')"; dir="$S/${tarf%.tar.xz}"
  before="$(readlink -f "$BIN/blender" 2>/dev/null)"
  [ "$(free_mb)" -ge 3000 ] 2>/dev/null || { say "Blender $ver needs 3 GB of free disk; there is not enough."; return 1; }
  fetch -o "$S/dl/$tarf" "$BLENDER_SITE/$path" || { rm -f "$S/dl/$tarf"; return 1; }
  if ! sum_ok "$S/dl/$tarf" "$tarf" "$BLENDER_SITE/${path%/*}/blender-$ver.sha256" sha256sum; then rm -f "$S/dl/$tarf"; say "Blender $ver: the download did not match its checksum; it was not used."; return 1; fi
  rm -rf "$S/dl/blender-new"; mkdir -p "$S/dl/blender-new"
  # small machines often have no xz program; Python unpacks it then
  if command -v xz >/dev/null 2>&1; then tar -xJf "$S/dl/$tarf" -C "$S/dl/blender-new" --strip-components=1
  else mkdir -p "$S/dl/blender-x" && python3 -c "import tarfile,sys; tarfile.open(sys.argv[1],'r:xz').extractall(sys.argv[2])" "$S/dl/$tarf" "$S/dl/blender-x" 2>"$S/dl/unpack.log" && rmdir "$S/dl/blender-new" && mv "$S/dl/blender-x"/blender-* "$S/dl/blender-new"; fi
  local ok=$?; rm -rf "$S/dl/$tarf" "$S/dl/blender-x" "$S/dl/unpack.log"
  if [ "$ok" != 0 ]; then rm -rf "$S/dl/blender-new"; say "Blender $ver could not be unpacked."; return 1; fi
  v="$(blender_version "$S/dl/blender-new/blender")"
  # a small machine lacks a few libraries it needs even without a screen
  if [ -z "$v" ] && can_apt; then apt_install libx11-6 libxrender1 libxxf86vm1 libxfixes3 libxi6 libxkbcommon0 libsm6 libice6 libgl1 libegl1 >/dev/null 2>&1; v="$(blender_version "$S/dl/blender-new/blender")"; fi
  if [ -z "$v" ]; then rm -rf "$S/dl/blender-new"; echo "$ver" >"$S/.blender-skip"; return 1; fi
  rm -rf "$dir"; mv "$S/dl/blender-new" "$dir"
  # what was in use stays reachable: a folder of an earlier release, or the small stand-in for the Python module
  if [ -n "$before" ] && [ -x "$before" ] && [ "$before" != "$dir/blender" ]; then
    if [ -L "$BIN/blender" ]; then ln -sfn "$before" "$BIN/blender-previous"; else mv -f "$BIN/blender" "$BIN/blender-previous"; fi
  fi
  ln -sfn "$dir/blender" "$BIN/blender"
  keep_two blender "$dir" "$(dirname "$before")"
}

install_blender() {
  local v path new; v="$(blender_version)"
  if [ -n "$v" ] && [ "$UPDATE" != 1 ]; then say "Blender $v is ready (headless)."; return 0; fi
  # already on the machine
  if [ -z "$v" ] && command -v blender >/dev/null 2>&1 && [ "$(command -v blender)" != "$BIN/blender" ]; then ln -sf "$(command -v blender)" "$BIN/blender"; v="$(blender_version)"; [ -n "$v" ] && [ "$UPDATE" != 1 ] && { say "Blender $v was already installed; using it."; return 0; }; fi
  # 1) the official build, newest release (many hosts block this site; then the next way is used)
  if [ "$ARCH" = x86_64 ]; then
    [ -n "$v" ] || say "Blender: trying the official download..."
    path="$(blender_newest)"; new="$(echo "$path" | sed -E 's/.*blender-([0-9.]+)-linux.*/\1/')"
    if [ -n "$path" ]; then
      if [ -n "$v" ] && ! newer "$new" "${v%% *}"; then say "Blender $v is the newest."; return 0; fi
      if [ -n "$v" ] && [ "$(cat "$S/.blender-skip" 2>/dev/null)" = "$new" ]; then say "Blender $v stays: $new does not start on this machine."; return 0; fi
      [ -z "$v" ] || say "Blender: updating $v to $new..."
      if blender_official "$path"; then
        if [ -n "$v" ]; then say "UPDATED: Blender $v to $(blender_version)"; else say "Blender $(blender_version) installed (official build)."; fi
        return 0
      fi
      [ -z "$v" ] || { say "Blender $v stays: $new could not be installed here."; return 0; }
    fi
    [ -n "$v" ] || say "Blender: the official build cannot be used here."
  fi
  if [ -n "$v" ]; then
    # the site is blocked, and Blender is the Python module: its newest build for this Python comes from PyPI
    if [ ! -L "$BIN/blender" ] && grep -q "import bpy" "$BIN/blender" 2>/dev/null; then
      python3 -m pip install --user --quiet --upgrade --break-system-packages bpy >"$S/pip.log" 2>&1 || python3 -m pip install --user --quiet --upgrade bpy >>"$S/pip.log" 2>&1
      new="$(blender_version)"; [ -n "$new" ] && [ "$new" != "$v" ] && { say "UPDATED: Blender $v to $new"; return 0; }
    fi
    say "Blender $v is ready; no newer one could be found from here."; return 0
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

# the newest stable tag; the plain release page answers with it, so GitHub's hourly API limit does not matter. Empty when GitHub cannot be reached
godot_tag() {
  if [ "$GODOT_VERSION" != latest ]; then echo "$GODOT_VERSION" | sed 's/-stable$//; s/$/-stable/'; return; fi
  curl -sS -o /dev/null -m 20 --retry 2 -w '%{redirect_url}' "$GODOT_SITE/latest" 2>/dev/null | grep -oE '[0-9]+(\.[0-9]+)+-stable$' || true
}

# a virtual screen and software OpenGL, so the AI can take real pictures of a game (xvfb-run godot --rendering-driver opengl3 --write-movie)
screenshots() {
  command -v xvfb-run >/dev/null 2>&1 && return 0
  can_apt || return 0
  say "Godot: adding a virtual screen for game screenshots..."
  apt_install xvfb xauth libgl1-mesa-dri libgl1 >/dev/null 2>&1 || say "(game screenshots are not available: xvfb could not be installed)"
}

install_godot() {
  local tag v have asset dir before
  tag="$(godot_tag)"; v="$(godot_version)"; have="$(echo "$v" | grep -oE '^[0-9]+(\.[0-9]+)+')"
  if [ -n "$v" ]; then
    if [ -z "$tag" ]; then screenshots; say "Godot $v is ready; no newer one could be found from here."; return 0; fi
    # a version asked for by name is installed as asked; otherwise only a newer one, and only when updates are wanted
    if [ "$have" = "${tag%-stable}" ] || { [ "$GODOT_VERSION" = latest ] && { [ "$UPDATE" != 1 ] || ! newer "${tag%-stable}" "$have" || [ "$(cat "$S/.godot-skip" 2>/dev/null)" = "$tag" ]; }; }; then
      screenshots; [ -f "$S/.godot-tag" ] || echo "$have-stable" >"$S/.godot-tag"; say "Godot $v is ready (headless)."; return 0
    fi
    say "Godot: changing $have to ${tag%-stable}..."
  fi
  [ -z "$tag" ] && tag="4.3-stable"
  case "$ARCH" in x86_64) asset="Godot_v${tag}_linux.x86_64";; aarch64|arm64) asset="Godot_v${tag}_linux.arm64";; *) say "FAILED: Godot has no build for $ARCH."; return 1;; esac
  say "Godot: downloading $tag..."
  if ! fetch -o "$S/dl/$asset.zip" "$GODOT_SITE/download/$tag/$asset.zip"; then
    rm -f "$S/dl/$asset.zip"; [ -n "$v" ] && { say "Godot $v stays: $tag could not be downloaded."; return 0; }
    say "FAILED: Godot $tag could not be downloaded from GitHub."; return 1
  fi
  if ! sum_ok "$S/dl/$asset.zip" "$asset.zip" "$GODOT_SITE/download/$tag/SHA512-SUMS.txt" sha512sum; then
    rm -f "$S/dl/$asset.zip"; [ -n "$v" ] && { say "Godot $v stays: the download of $tag did not match its checksum."; return 0; }
    say "FAILED: the download of Godot $tag did not match its checksum."; return 1
  fi
  dir="$S/godot-$tag"; before="$(readlink -f "$BIN/godot" 2>/dev/null)"
  [ "$before" = "$dir/$asset" ] && [ -n "$v" ] || rm -rf "$dir"; mkdir -p "$dir"
  if command -v unzip >/dev/null 2>&1; then unzip -q -o "$S/dl/$asset.zip" -d "$dir"; else python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])" "$S/dl/$asset.zip" "$dir"; fi
  rm -f "$S/dl/$asset.zip"; chmod +x "$dir/$asset"
  local new; new="$(godot_version "$dir/$asset")"
  if [ -z "$new" ] && can_apt; then say "Godot: adding the few system libraries it needs..."; apt_install libfontconfig1 libgl1 >/dev/null 2>&1; new="$(godot_version "$dir/$asset")"; fi
  if [ -z "$new" ]; then
    if [ -n "$v" ]; then rm -rf "$dir"; echo "$tag" >"$S/.godot-skip"; say "Godot $v stays: $tag does not start on this machine."; return 0; fi
    say "FAILED: Godot was downloaded but does not start here: $("$dir/$asset" --headless --version 2>&1 | tail -2 | tr '\n' ' ')"; return 1
  fi
  local oldtag; oldtag="$(cat "$S/.godot-tag" 2>/dev/null)"
  [ -n "$v" ] && [ -x "$before" ] && ln -sfn "$before" "$BIN/godot-previous"
  ln -sfn "$dir/$asset" "$BIN/godot"; echo "$tag" >"$S/.godot-tag"
  # a machine that builds APKs goes on building them: the kit of the new version comes too, or the old version comes back
  if [ -n "$v" ] && [ -f "$S/.apk-checked" ] && ! install_android; then
    ln -sfn "$before" "$BIN/godot"; echo "${oldtag:-$have-stable}" >"$S/.godot-tag"; cp -f "$S/.apk-checked" "$S/.android-ready"
    rm -rf "$dir"; echo "$tag" >"$S/.godot-skip"; say "Godot $v stays: the APK kit for $tag could not be set up."; return 0
  fi
  keep_two godot "$dir" "$(dirname "${before:-/none/x}")"
  screenshots
  if [ -n "$v" ]; then say "UPDATED: Godot $have to ${tag%-stable}"; else say "Godot $new installed (headless)."; fi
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
    [ "$(free_mb)" -ge 2000 ] 2>/dev/null || { say "FAILED: the export templates need 2 GB of free disk; there is not enough."; return 1; }
    fetch -o "$S/dl/templates.tpz" "$GODOT_SITE/download/$tag/Godot_v${tag}_export_templates.tpz" || { say "FAILED: the export templates could not be downloaded."; return 1; }
    rm -rf "$S/dl/tpl"; mkdir -p "$S/dl/tpl" && unzip -q -o "$S/dl/templates.tpz" 'templates/android_*' templates/version.txt -d "$S/dl/tpl" || { say "FAILED: the export templates could not be unpacked."; return 1; }
    [ -f "$S/dl/tpl/templates/version.txt" ] && tdir="$HOME/.local/share/godot/export_templates/$(tr -d '[:space:]' <"$S/dl/tpl/templates/version.txt")"
    mkdir -p "$tdir" && mv -f "$S/dl/tpl/templates/"* "$tdir/"
    rm -rf "$S/dl/tpl" "$S/dl/templates.tpz"
    # only Android's are unpacked and kept: the other platforms' templates are large and not needed for an APK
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
  echo "STUDIO_STATUS blender=$(blender_version | tr ' ' '_' | sed 's/^$/none/') godot=$(godot_version | sed 's/^$/none/') apk=$([ -f "$S/.android-ready" ] && echo yes || echo no) ram_mb=$(free -m 2>/dev/null | awk '/Mem/{print $2}') disk_free=$(free_mb | awk '{printf "%dG", $1/1024}')"
}

rc=0
case "$STEP" in
  check) ;;
  update)
    # only what is installed is updated, and never while Blender or Godot is working for the user
    if command -v flock >/dev/null 2>&1; then exec 8>"$S/.run.lock"; flock -n 8 || { say "Busy: the update waits until the work here is done."; exit 4; }; flock -u 8; exec 8>&-; fi
    [ -x "$BIN/blender" ] && { install_blender || rc=1; }
    [ -x "$BIN/godot" ] && { install_godot || rc=1; } ;;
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
