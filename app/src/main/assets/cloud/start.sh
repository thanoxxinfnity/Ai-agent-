#!/usr/bin/env bash
# Starts Zauric's server and its ngrok address on your own machine, and starts them again whenever one of them stops.
#   bash start.sh        asks for what it needs the first time, later just starts
#   bash start.sh new    asks again
# The answers stay on this machine only, in ~/.aura/start.env (readable by you alone).
set -u
D="$HOME/.aura"; ENVF="$D/start.env"; mkdir -p "$D/bin"; chmod 700 "$D"; export PATH="$D/bin:$PATH"
SRC="${AURA_SRC:-https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/ccr-6ed31dc0-3ir424/app/src/main/assets/cloud}"
# any answer counts: with a password set, /health asks for the login too
up() { curl -s -m 5 -o /dev/null "http://127.0.0.1:$AURA_PORT/health"; }
tunnel() { curl -s -m 5 http://127.0.0.1:4040/api/tunnels 2>/dev/null | grep -q "$AURA_DOMAIN"; }

if [ "${1:-}" = "loop" ]; then
  set -a; . "$ENVF"; set +a
  while true; do
    up || { setsid nohup python3 "$D/exec_server.py" >> "$D/server.log" 2>&1 < /dev/null & sleep 4; }
    # ngrok reconnects by itself after a network drop, so it is started only when it is not running at all
    curl -s -m 5 -o /dev/null http://127.0.0.1:4040/api/tunnels || { ngrok http --url="$AURA_DOMAIN" "$AURA_PORT" --log=stdout > "$D/ngrok.log" 2>&1 < /dev/null & sleep 4; }
    sleep "${AURA_EVERY:-20}"
  done
fi

command -v python3 >/dev/null && command -v curl >/dev/null || { echo "This machine needs python3 and curl first."; exit 1; }
if [ ! -f "$ENVF" ] || [ "${1:-}" = "new" ]; then
  IN="${AURA_ASK:-/dev/tty}"; exec 3< "$IN"
  printf 'ngrok address (like name.ngrok-free.dev): '; read -r dom <&3; dom="${dom#https://}"; dom="${dom%%/*}"
  printf 'Username for Zauric: '; read -r usr <&3
  printf 'Password for Zauric (not shown): '; read -rs pw <&3; echo
  tok=""
  [ -f "$HOME/.config/ngrok/ngrok.yml" ] || { printf 'ngrok authtoken, from dashboard.ngrok.com (not shown): '; read -rs tok <&3; echo; }
  [ -n "$dom" ] && [ -n "$usr" ] && [ -n "$pw" ] || { echo "Address, username and password are all needed: anyone could run commands here without a password."; exit 1; }
  ( umask 077; { printf 'AURA_DOMAIN=%q\nAURA_USER=%q\nAURA_PASS=%q\nAURA_PORT=%q\nAURA_HOST=127.0.0.1\n' "$dom" "$usr" "$pw" "${AURA_PORT:-8787}"
    [ -z "$tok" ] || printf 'NGROK_AUTHTOKEN=%q\n' "$tok"; } > "$ENVF" ); chmod 600 "$ENVF"
fi
set -a; . "$ENVF"; set +a
[ -f "$D/exec_server.py" ] || curl -fsSL "$SRC/exec_server.py" -o "$D/exec_server.py" || { echo "Could not download Zauric's server."; exit 1; }
if ! command -v ngrok >/dev/null; then
  case "$(uname -m)" in x86_64) a=amd64 ;; aarch64|arm64) a=arm64 ;; *) echo "Install ngrok from ngrok.com/download first."; exit 1 ;; esac
  curl -fsSL "https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-$a.tgz" | tar -xz -C "$D/bin" ngrok || { echo "Could not download ngrok."; exit 1; }
fi
[ "$(readlink -f "$0")" = "$D/start.sh" ] || cp "$0" "$D/start.sh"
if [ -f "$D/start.pid" ] && tr '\0' ' ' 2>/dev/null < "/proc/$(cat "$D/start.pid")/cmdline" | grep -q "start.sh loop"; then echo "Already looking after it."; else
  setsid nohup bash "$D/start.sh" loop > /dev/null 2>&1 < /dev/null & echo $! > "$D/start.pid"
fi
# after a reboot too: with cron where it exists, else from the login shell, which containers without cron start with
if command -v crontab >/dev/null; then
  crontab -l 2>/dev/null | grep -q "aura/start.sh" || { crontab -l 2>/dev/null; echo "@reboot bash $D/start.sh"; } | crontab - 2>/dev/null
elif ! grep -qs "aura/start.sh" "$HOME/.profile"; then
  [ ! -f "$HOME/.profile" ] || cp -p "$HOME/.profile" "$D/profile.before"
  printf '\n# starts Zauric again after a restart\n[ ! -f "$HOME/.aura/start.env" ] || (bash "$HOME/.aura/start.sh" > /dev/null 2>&1 < /dev/null &)\n' >> "$HOME/.profile"
fi
for _ in $(seq 1 30); do up && tunnel && { echo "ONLINE: https://$AURA_DOMAIN"; exit 0; }; sleep 1; done
up && echo "Zauric's server runs, but ngrok is not connected:" || echo "Zauric's server did not start:"
{ up && grep -E "lvl=(eror|crit)|ERR_NGROK" "$D/ngrok.log" || cat "$D/server.log"; } 2>/dev/null | tail -3 | cut -c1-400
exit 1
