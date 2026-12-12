# The user's keys on their sandbox, end to end against the real exec_server.py, a fake model and a fake GitHub:
# - keys the app sends reach every command of a window task as environment variables, and their values never show
# - a token the user exported in ~/.bashrc (after the "not interactive: return" guard) is found and used too, also by the
#   github_* tools when the app has no GitHub token; PATH gets the folders the user added there
# - an empty GH_TOKEN from the app never blanks the one set on the machine (/exec), and git's helper settings pass through
# - the model is told the variable names, never a value; this server's own password is not in the agent's environment
# Prints one JSON line. Usage: python3 window_keys_check.py <dir with exec_server.py>
import base64, hashlib, json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p

PORT = free_port()
seen = {"systems": [], "tools": [], "gh_auth": [], "tool_results": []}
APP_KEY = "ow-APPKEY-1234567890"
APP_GH = "ghs_APPTOKEN_123456"
MACHINE_GH = "ghp_MACHINETOKEN_654321"
MACHINE_SECRET = "mach-SECRET-987654321"
SRV_PASS = "srv-pass-24680-xyz"
def md5(v): return hashlib.md5(v.encode()).hexdigest()[:12]

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def j(self, code, obj):
        b = json.dumps(obj).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b)))
        self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        if self.path.startswith("/gh/repos/o/r/releases"):
            seen["gh_auth"].append(self.headers.get("Authorization"))
            return self.j(200, [{"tag_name": "build-1", "html_url": "https://github.com/o/r/releases/tag/build-1", "assets": []}])
        self.j(404, {"message": "nope"})
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        def done(): self.wfile.write(b"data: [DONE]\n\n")
        if "tools" not in b:
            send({"content": "**Goal** keys"}, "stop"); return done()
        sysmsg = next((m["content"] for m in msgs if m["role"] == "system"), "")
        seen["systems"].append(sysmsg)
        seen["tools"].append([t["function"]["name"] for t in b["tools"]])
        results = [m["content"] for m in msgs if m["role"] == "tool"]
        seen["tool_results"] += results
        task = "A" if "TASK-A" in json.dumps(msgs) else "B"
        script = [
            # compared by hash: the command itself never holds a value
            ("bash", {"command": 'test "$(printf %%s "$OPENWEATHER_API_KEY" | md5sum | cut -c1-12)" = %s && echo app-key-ok; '
                                 'test "$(printf %%s "$MACHINE_SECRET_TOKEN" | md5sum | cut -c1-12)" = %s && echo machine-key-ok; '
                                 'echo "show $OPENWEATHER_API_KEY $MACHINE_SECRET_TOKEN $GITHUB_TOKEN"; echo pass=${AURA_PASS:-none}; '
                                 'echo first=$(echo $PATH | cut -d: -f1); git config --get-all credential.https://github.com.helper | tail -1 | cut -c1-5'
                                 % (md5(APP_KEY), md5(MACHINE_SECRET))}),
            ("github_latest_release", {"repo": "o/r"}),
        ] if task == "A" else [("github_latest_release", {"repo": "o/r"})]
        n = len(results)
        if n < len(script):
            name, args = script[n]
            send({"tool_calls": [{"index": 0, "id": "c%d" % n, "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls"); return done()
        send({"content": "Done " + task}, "stop"); done()

srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
d = sys.argv[1]
home = os.path.join(d, "home"); os.makedirs(os.path.join(home, "mybin"), exist_ok=True)
with open(os.path.join(home, ".bashrc"), "w") as f:
    f.write("# ~/.bashrc\ncase $- in\n    *i*) ;;\n      *) return;;\nesac\nalias ll='ls -l'\n"
            "export MACHINE_SECRET_TOKEN=\"%s\"\nexport PATH=\"$HOME/mybin:$PATH\"\nexport BROKEN=\"unterminated\nGITHUB_TOKEN=%s\n" % (MACHINE_SECRET, MACHINE_GH))
env = dict(os.environ, HOME=home, AURA_PORT=str(EP), AURA_USER="u", AURA_PASS=SRV_PASS, AURA_GITHUB_API="http://127.0.0.1:%d/gh" % PORT)
for k in ("GITHUB_TOKEN", "GH_TOKEN", "MACHINE_SECRET_TOKEN"):
    env.pop(k, None)
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
AUTH = "Basic " + base64.b64encode(("u:" + SRV_PASS).encode()).decode()
def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method,
                               headers={"Content-Type": "application/json", "Authorization": AUTH})
    with urllib.request.urlopen(r, timeout=30) as x: return json.loads(x.read())
def run(body):
    tid = call("POST", "/agent/start", body)["task"]
    cur, evs, t0 = 0, [], time.time()
    while time.time() - t0 < 40:
        p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]
        if p["done"]: break
        time.sleep(0.2)
    return evs
out = {}
try:
    for _ in range(50):
        try: call("GET", "/health"); break
        except Exception: time.sleep(0.2)
    spec = {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": "m", "headers": {"Authorization": "Bearer sk-PROVIDERKEY123456"}}
    a = run({"spec": spec, "system": "s", "messages": [{"role": "user", "content": "TASK-A"}], "chat": "c1",
             "env": {"OPENWEATHER_API_KEY": APP_KEY, "GITHUB_TOKEN": APP_GH, "GH_TOKEN": APP_GH, "BAD NAME": "x", "EMPTY_KEY": ""},
             "keys": [{"name": "OPENWEATHER_API_KEY", "about": "the user's 'openweather' key for https://api.openweathermap.org"},
                      {"name": "GITHUB_TOKEN", "about": "GitHub"}]})
    sys_a = seen["systems"][0]
    tools_a = seen["tools"][0]
    n_sys = len(seen["systems"])
    b = run({"spec": spec, "system": "s", "messages": [{"role": "user", "content": "TASK-B"}], "chat": "c2"})
    sys_b = seen["systems"][n_sys]
    tools_b = seen["tools"][n_sys]
    ex = call("POST", "/exec", {"cmd": "echo gh=$GITHUB_TOKEN; echo v0=[$GIT_CONFIG_VALUE_0] n=$GIT_CONFIG_COUNT; echo m=$MACHINE_SECRET_TOKEN",
                                "env": {"GH_TOKEN": "", "GITHUB_TOKEN": "", "GIT_CONFIG_COUNT": "1", "GIT_CONFIG_KEY_0": "x.y", "GIT_CONFIG_VALUE_0": ""}})
    env_names = call("GET", "/env/names").get("names", [])
    res_a = {e["id"]: e["d"] for e in a if e["t"] == "result"}
    res_b = {e["id"]: e["d"] for e in b if e["t"] == "result"}
    everything = json.dumps(env_names) + json.dumps(a) + json.dumps(b) + json.dumps(seen["tool_results"]) + json.dumps(seen["systems"])
    out = {"a_bash": res_a.get("c0", ""), "a_release": res_a.get("c1", ""), "b_release": res_b.get("c0", ""),
           "a_text": [e["d"] for e in a if e["t"] == "text"], "b_text": [e["d"] for e in b if e["t"] == "text"],
           "sys_a": sys_a, "sys_b": sys_b, "gh_tools_a": "github_latest_release" in tools_a, "gh_tools_b": "github_latest_release" in tools_b,
           "gh_auth": seen["gh_auth"], "exec": ex.get("stdout", ""), "home": home, "env_names": env_names,
           "leak": any(v in everything for v in (APP_KEY, APP_GH, MACHINE_GH, MACHINE_SECRET, SRV_PASS, "PROVIDERKEY"))}
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
