# The 3D studio driven by the sandbox itself, end to end: a sandbox task (fake model) runs Blender, a shell command and Godot on the
# studio, gives the files in the chat and never asks the phone. The studio is reached the way it is set up:
#   http  - another Zauric server with a login (another machine)
#   ttyd  - a web terminal with a login (the sandbox opens it and types the relay in, as the app does)
#   same  - the sandbox's own machine (runs here)
#   down  - an address that does not answer: only then the phone is asked to do the step
# Usage: python3 window_studio_check.py <dir with exec_server.py and aura_relay.py> <mode> [ttyd binary]
import base64, json, os, shutil, socket, stat, subprocess, sys, threading, time, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


d, mode = sys.argv[1], sys.argv[2]
ttyd = sys.argv[3] if len(sys.argv) > 3 else ""
SB_HOME, ST_HOME = os.path.join(d, "sandbox-home"), os.path.join(d, "studio-home")
for h in (SB_HOME, ST_HOME):
    os.makedirs(h, exist_ok=True)

FAKE_BLENDER = '''#!/bin/sh
# stands in for Blender: runs the --python script with python3
f=""
while [ $# -gt 0 ]; do [ "$1" = "--python" ] && { shift; f="$1"; }; shift; done
echo "Blender 4.2.0 (stand-in) on $AURA_MACHINE_ID"
exec python3 "$f"
'''
FAKE_GODOT = r'''#!/usr/bin/env python3
import os, sys
a = sys.argv[1:]
print("Godot Engine v4.3.stable.official (stand-in) on " + os.environ.get("AURA_MACHINE_ID", ""))
print("args: " + " ".join(a))
if "--export-debug" in a:
    out = os.path.expanduser(a[a.index("--export-debug") + 2])
    os.makedirs(os.path.dirname(out), exist_ok=True)
    for i in range(8):
        print("ADDING: res://file%d" % i)
    print("[   0% ] export")
    with open(out, "wb") as f:
        f.write(b"PK\x03\x04" + b"\0" * 200)
    print("[ 100% ] export done")
if "--script" in a:
    print("SCRIPT ERROR: Parse Error: Unexpected token")
'''


def install(home):
    b = os.path.join(home, "aura-studio", "bin"); os.makedirs(b, exist_ok=True)
    for name, body in (("blender", FAKE_BLENDER), ("godot", FAKE_GODOT)):
        p = os.path.join(b, name)
        with open(p, "w") as f:
            f.write(body)
        os.chmod(p, os.stat(p).st_mode | stat.S_IEXEC)


install(SB_HOME); install(ST_HOME)

BLENDER_SCRIPT = ("import os\np = os.path.expanduser('~/aura-studio/out/robot.glb')\nos.makedirs(os.path.dirname(p), exist_ok=True)\n"
                  "open(p, 'wb').write(b'glTF' + b'\\0' * 60)\nprint('made the robot at', p)\n")
SCRIPT = [
    ("studio_blender", {"script": BLENDER_SCRIPT, "output": "~/aura-studio/out/robot.glb"}),
    ("studio_shell", {"command": "echo studio says hi from $AURA_MACHINE_ID; ls ~/aura-studio/out; aura-apk coin-runner"}),
    ("studio_godot", {"args": '--path ~/aura-studio/projects/game --export-debug "Android" ~/aura-studio/out/game.apk', "output": "~/aura-studio/out/game.apk"}),
    ("studio_godot", {"project": "game", "args": "--script res://tool.gd"}),
    ("studio_send_file", {"path": "~/aura-studio/out/robot.glb"}),
] if mode != "down" else [("studio_shell", {"command": "echo hi"})]
seen = {"tools": []}


class M(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()

        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); self.wfile.write(b"data: [DONE]\n\n"); return
        seen["tools"] = [t["function"]["name"] for t in b.get("tools") or []]
        n = len([m for m in b["messages"] if m["role"] == "tool"])
        if n < len(SCRIPT):
            name, args = SCRIPT[n]
            send({"tool_calls": [{"index": 0, "id": "c%d" % n, "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls")
        else:
            send({"content": "Made the robot and the game."}, "stop")
        self.wfile.write(b"data: [DONE]\n\n")


model = ThreadingHTTPServer(("127.0.0.1", free_port()), M)
threading.Thread(target=model.serve_forever, daemon=True).start()
procs = []
auth = "Basic " + base64.b64encode(b"studio-user:studio-pass-123").decode()
studio = None
if mode == "http":
    SP = free_port()
    procs.append(subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], cwd=ST_HOME, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                  env=dict(os.environ, HOME=ST_HOME, AURA_PORT=str(SP), AURA_USER="studio-user", AURA_PASS="studio-pass-123", AURA_MACHINE_ID="studio-box")))
    studio = {"base": "http://127.0.0.1:%d" % SP, "auth": auth, "safe": True, "same": False}
elif mode == "ttyd":
    SP = free_port()
    env = {k: v for k, v in os.environ.items() if not k.startswith("AURA_")}
    env.update(HOME=ST_HOME, AURA_MACHINE_ID="studio-box", PS1="$ ")
    procs.append(subprocess.Popen([ttyd, "-W", "-i", "lo", "-p", str(SP), "-c", "studio-user:studio-pass-123", "bash"],
                                  cwd=ST_HOME, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
    studio = {"base": "http://127.0.0.1:%d" % SP, "auth": auth, "safe": True, "same": False}
elif mode == "same":
    studio = {"base": "https://my-sandbox.example.com", "safe": False, "same": True}
else:
    studio = {"base": "http://127.0.0.1:%d" % free_port(), "safe": True, "same": False}
with open(os.path.join(d, "aura_relay.py")) as f:
    studio["relay"] = f.read()
# the studio's own commands the app sends: put in ~/aura-studio/bin on the studio (a name that is not aura-* is dropped)
studio["helpers"] = {"aura-apk": "#!/usr/bin/env bash\necho AURA_APK_STANDIN \"$@\" on $AURA_MACHINE_ID\n", "rm": "#!/bin/sh\necho no\n"}

EP = free_port()
procs.append(subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], cwd=SB_HOME, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                              env=dict({k: v for k, v in os.environ.items() if not k.startswith("AURA_")}, HOME=SB_HOME, AURA_PORT=str(EP), AURA_MACHINE_ID="sandbox-box")))


def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method,
                               headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(r, timeout=30) as x:
            return x.status, json.loads(x.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


PHONE_TOOLS = [{"type": "function", "function": {"name": n, "description": "studio tool", "parameters": {"type": "object", "properties": {}}}}
               for n in ("studio_blender", "studio_godot", "studio_shell", "studio_send_file")]
out = {}
try:
    for _ in range(60):
        try:
            call("GET", "/health"); break
        except Exception:
            time.sleep(0.2)
    if mode in ("http", "ttyd"):   # the studio is up before the task starts
        for _ in range(60):
            try:
                socket.create_connection(("127.0.0.1", SP), 1).close(); break
            except OSError:
                time.sleep(0.2)
    time.sleep(0.5)
    _, st = call("POST", "/agent/start", {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % model.server_address[1], "model": "m", "headers": {}},
                                          "system": "s", "messages": [{"role": "user", "content": "make a robot and a game"}], "chat": "chat1",
                                          "relay": True, "phone_tools": PHONE_TOOLS, "studio": studio})
    tid = st["task"]
    cur, evs, t0, lives, asks = 0, [], time.time(), set(), []
    while time.time() - t0 < 150:
        _, p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]; lives.add(p["live"])
        for a in p.get("asks") or []:
            if a["id"] not in [x["id"] for x in asks]:
                asks.append(a)
                # the phone does the step (only expected when the studio cannot be reached from the sandbox)
                call("POST", "/agent/llm_answer", {"task": tid, "id": a["id"], "code": 200, "text": "exit 0\nphone did it", "err": False})
        if p["done"]:
            break
        time.sleep(0.1)
    files = []
    for e in evs:
        f = e.get("file")
        if e["t"] == "result" and f:
            data = open(f["path"], "rb").read(4) if f.get("path") and os.path.exists(f["path"]) else b""
            files.append({"name": f.get("name"), "size": f.get("size"), "head": data.decode("latin-1"), "kept": (f.get("path") or "").startswith(SB_HOME)})
    out = {"done": p["done"], "results": [e["d"] for e in evs if e["t"] == "result"], "errs": [e.get("err") for e in evs if e["t"] == "result"],
           "texts": [e["d"] for e in evs if e["t"] == "text"], "files": files, "asks": [(a.get("kind"), a.get("name")) for a in asks],
           "lives": sorted(x for x in lives if x), "tools": seen["tools"],
           "relay_typed": os.path.exists(os.path.join(ST_HOME, ".aura", "studio-relay.py")),
           "bad_helper": any(os.path.exists(os.path.join(x, "aura-studio", "bin", "rm")) for x in (ST_HOME, SB_HOME)),
           "studio_out": sorted(os.listdir(os.path.join(ST_HOME, "aura-studio", "out"))) if os.path.isdir(os.path.join(ST_HOME, "aura-studio", "out")) else [],
           "sandbox_out": sorted(os.listdir(os.path.join(SB_HOME, "aura-studio", "out"))) if os.path.isdir(os.path.join(SB_HOME, "aura-studio", "out")) else []}
finally:
    for pr in procs:
        pr.kill()
    model.shutdown()
    # the studio's own server that the relay started in the web terminal
    subprocess.run(["pkill", "-f", os.path.join(ST_HOME, ".aura", "exec_server.py")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
print(json.dumps(out))
