#!/usr/bin/env bash
# studio_setup.sh against a stand-in for the two download sites: first install, update, a release with a wrong checksum, one that
# does not start, a busy studio, and a site that does not answer. Prints one "name=value" line per check.
# Usage: bash studio_update_check.sh <studio_setup.sh> <empty dir>
set -u
SETUP="$1"; T="$2"; W="$T/www"; export HOME="$T/home"; mkdir -p "$HOME" "$W/b" "$W/g"
A="$(uname -m)"; case "$A" in x86_64) GA=x86_64 ;; *) GA=arm64 ;; esac
blender() { # version, starts (1/0), good checksum (1/0)
  local d="blender-$1-linux-x64" r="$W/b/Blender${1%.*}"; mkdir -p "$r" "$T/m/$d"
  if [ "$2" = 1 ]; then printf '#!/bin/sh\necho "AURA_BLENDER %s"\n' "$1"; else printf '#!/bin/sh\nexit 1\n'; fi >"$T/m/$d/blender"; chmod +x "$T/m/$d/blender"
  tar -cJf "$r/$d.tar.xz" -C "$T/m" "$d"
  if [ "$3" = 1 ]; then (cd "$r" && sha256sum "$d.tar.xz"); else echo "0000  $d.tar.xz"; fi >"$r/blender-$1.sha256"
}
godot() {
  local n="Godot_v$1-stable_linux.$GA" r="$W/g/download/$1-stable"; mkdir -p "$r" "$T/m"
  if [ "$2" = 1 ]; then printf '#!/bin/sh\necho "%s.stable.official.abc"\n' "$1"; else printf '#!/bin/sh\nexit 1\n'; fi >"$T/m/$n"
  (cd "$T/m" && python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[2],'w').write(sys.argv[1])" "$n" "$r/$n.zip")
  if [ "$3" = 1 ]; then (cd "$r" && sha512sum "$n.zip"); else echo "0000  $n.zip"; fi >"$r/SHA512-SUMS.txt"
  echo "$1-stable" >"$W/g/newest"
}
cat >"$T/srv.py" <<'PY'
import http.server, os, sys
W = sys.argv[1]
class H(http.server.SimpleHTTPRequestHandler):
    def __init__(s, *a): super().__init__(*a, directory=W)
    def log_message(s, *a): pass
    def do_GET(s):
        if s.path == "/g/latest":
            s.send_response(302); s.send_header("Location", "/g/tag/" + open(W + "/g/newest").read().strip()); s.send_header("Content-Length", "0"); s.end_headers(); return
        open(W + "/../hits", "a").write(s.path + "\n"); super().do_GET()
h = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H); print(h.server_port, flush=True); h.serve_forever()
PY
python3 "$T/srv.py" "$W" >"$T/port" & SRV=$!; trap 'kill $SRV 2>/dev/null' EXIT
for _ in $(seq 50); do [ -s "$T/port" ] && break; sleep 0.1; done
export BLENDER_SITE="http://127.0.0.1:$(cat "$T/port")/b" GODOT_SITE="http://127.0.0.1:$(cat "$T/port")/g" APK=0
S="$HOME/aura-studio"
run() { bash "$SETUP" "$@" 2>&1 | tee "$T/last" | grep -E "STUDIO_STATUS" | sed -E 's/.*(blender=[^ ]+) (godot=[^ ]+).*/\1 \2/'; }
# system tools are not touched by this check
mkdir -p "$T/bin"; printf '#!/bin/sh\nexit 1\n' >"$T/bin/apt-get"; cp "$T/bin/apt-get" "$T/bin/sudo"; printf '#!/bin/sh\nexit 0\n' >"$T/bin/xvfb-run"; chmod +x "$T/bin/"*; export PATH="$T/bin:$PATH"
echo "nothing=$(run update)"
blender 4.9.0 1 1; godot 4.4 1 1
echo "first=$(run all)"
blender 4.10.1 1 1; godot 4.4.1 1 1; mkdir -p "$W/b/Blender5.9"
echo "plain=$(run all)"
echo "update=$(run update)"; echo "said=$(grep UPDATED "$T/last" | tr '\n' ' ')"
echo "previous=$("$S/bin/blender-previous") $("$S/bin/godot-previous")"
: >"$T/hits"; echo "again=$(run update)"; echo "downloads=$(grep -cE 'xz$|zip$' "$T/hits")"
blender 4.11.0 1 0; godot 4.5 1 0
echo "badsum=$(run update)"
blender 4.12.0 0 1; godot 4.6 0 1
echo "broken=$(run update)"; : >"$T/hits"; run update >/dev/null; echo "brokenagain=$(grep -cE 'xz$|zip$' "$T/hits")"
blender 4.13.0 1 1; godot 4.7 1 1
(exec 7>"$S/.run.lock"; flock 7; bash "$SETUP" update >/dev/null 2>&1; echo "busy=$?")
echo "third=$(run update)"; echo "folders=$(cd "$S" && ls -d blender-* godot-* | tr '\n' ' ')"
echo "left=$(ls "$S/dl" | wc -l)"
kill $SRV; echo "offline=$(run update)"
