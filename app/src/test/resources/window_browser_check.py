# The browser on the sandbox, end to end against a fake model and a fake browser server: the agent opens the browser and hands it to
# the user for a login; the app's live view reads the page; the user taps, types and presses Enter; a key that is not allowed and input
# without the browser are refused; the user hands it back and the agent goes on to the end. Prints one JSON line.
# Usage: python3 window_browser_check.py <dir with exec_server.py>
import json, os, socket, stat, subprocess, sys, threading, time, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p

d = sys.argv[1]
LOG = os.path.join(d, "mcp-calls.jsonl")
# a tiny stand-in for the browser server: answers tools/list and tools/call over stdio and writes down every call
FAKE_MCP = r'''
import json, sys
LOG = %r
JPEG = "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP" + "A" * 40
TOOLS = ["browser_navigate", "browser_snapshot", "browser_take_screenshot", "browser_evaluate", "browser_press_key", "browser_navigate_back", "browser_click"]
for line in sys.stdin:
    m = json.loads(line)
    if "id" not in m:
        continue
    meth, p = m.get("method"), m.get("params") or {}
    if meth == "initialize":
        res = {"protocolVersion": "2024-11-05", "capabilities": {}, "serverInfo": {"name": "fake", "version": "1"}}
    elif meth == "tools/list":
        res = {"tools": [{"name": n, "description": "fake " + n, "inputSchema": {"type": "object", "properties": {}}} for n in TOOLS]}
    else:
        name, args = p.get("name"), p.get("arguments") or {}
        with open(LOG, "a") as f:
            f.write(json.dumps({"name": name, "args": args}) + "\n")
        if name == "browser_take_screenshot" and args.get("filename"):
            # as Playwright MCP does: given a file name it saves the picture there and only names it
            import os
            fn = args["filename"]
            os.makedirs(os.path.dirname(os.path.abspath(fn)), exist_ok=True)
            with open(fn, "wb") as f:
                f.write(b"\xff\xd8\xff\xe0" + b"\0" * 60)
            res = {"content": [{"type": "text", "text": "### Result\n- [Screenshot of viewport](" + os.path.relpath(fn) + ")"}]}
        elif name == "browser_take_screenshot":
            res = {"content": [{"type": "text", "text": "Took the screenshot"}, {"type": "image", "data": JPEG, "mimeType": "image/jpeg"}]}
        elif name == "browser_evaluate" and "location.href" in args.get("function", ""):
            res = {"content": [{"type": "text", "text": "### Result\n\"[\\\"https://example.com/login\\\",\\\"Sign in\\\"]\""}]}
        elif name == "browser_snapshot":
            res = {"content": [{"type": "text", "text": "- heading \"Welcome back, tester\""}]}
        else:
            res = {"content": [{"type": "text", "text": "ok " + name}]}
    sys.stdout.write(json.dumps({"jsonrpc": "2.0", "id": m["id"], "result": res}) + "\n"); sys.stdout.flush()
''' % LOG
with open(os.path.join(d, "fake_mcp.py"), "w") as f:
    f.write(FAKE_MCP)
# browser_open only checks that Node.js is there
bin_dir = os.path.join(d, "bin"); os.makedirs(bin_dir, exist_ok=True)
npx = os.path.join(bin_dir, "npx")
with open(npx, "w") as f:
    f.write("#!/bin/sh\nexit 0\n")
os.chmod(npx, os.stat(npx).st_mode | stat.S_IEXEC)

PORT = free_port()
seen = {"tools": [], "after": ""}
SCRIPT = [
    ("browser_open", {"url": "https://example.com/login"}),
    ("browser_handoff", {"reason": "Please sign in to example.com"}),
    ("browser_snapshot", {}),
]

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); self.wfile.write(b"data: [DONE]\n\n"); return
        seen["tools"] = [t["function"]["name"] for t in b.get("tools") or []]
        tools_done = [m for m in msgs if m["role"] == "tool"]
        n = len(tools_done)
        if n == 2:
            seen["after"] = tools_done[-1]["content"]
        if n < len(SCRIPT):
            name, args = SCRIPT[n]
            send({"tool_calls": [{"index": 0, "id": "c%d" % n, "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls")
        else:
            send({"content": "Signed in and done."}, "stop")
        self.wfile.write(b"data: [DONE]\n\n")

srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
env = dict(os.environ, HOME=d, AURA_PORT=str(EP), AURA_MCP_CMD="%s %s" % (sys.executable, os.path.join(d, "fake_mcp.py")),
           PATH=bin_dir + os.pathsep + os.environ.get("PATH", ""))
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, cwd=d, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(r, timeout=30) as x:
            return x.status, json.loads(x.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")

out = {}
try:
    for _ in range(50):
        try: call("GET", "/health"); break
        except Exception: time.sleep(0.2)
    _, st = call("POST", "/agent/start", {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": "m", "headers": {}},
        "system": "s", "messages": [{"role": "user", "content": "sign in to example.com"}], "chat": "chat1"})
    tid = st["task"]
    _, before = call("GET", "/agent/screen?task=%s" % tid)
    code_early, _ = call("POST", "/agent/screen_input", {"task": tid, "kind": "click", "x": 0.5, "y": 0.5})
    cur, evs, t0, lives, asked = 0, [], time.time(), set(), None
    while time.time() - t0 < 60:
        _, p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]; lives.add(p["live"])
        asked = next((e for e in evs if e["t"] == "browser" and e.get("ask")), None)
        if asked or p["done"]: break
        time.sleep(0.05)
    _, screen = call("GET", "/agent/screen?task=%s" % tid)
    inputs = [
        call("POST", "/agent/screen_input", {"task": tid, "kind": "click", "x": 0.25, "y": 0.75})[0],
        call("POST", "/agent/screen_input", {"task": tid, "kind": "type", "text": "tester@example.com"})[0],
        call("POST", "/agent/screen_input", {"task": tid, "kind": "key", "key": "Enter"})[0],
        call("POST", "/agent/screen_input", {"task": tid, "kind": "key", "key": "rm -rf"})[0],
        call("POST", "/agent/screen_input", {"task": tid, "kind": "scroll", "dy": 0.8})[0],
    ]
    time.sleep(0.5)
    _, still = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
    _, back = call("POST", "/agent/handoff", {"task": tid, "on": False})
    while time.time() - t0 < 90:
        _, p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]; lives.add(p["live"])
        if p["done"]: break
        time.sleep(0.05)
    calls = [json.loads(x) for x in open(LOG)] if os.path.exists(LOG) else []
    out = {"done": p["done"], "before": before, "early_input": code_early,
           "asked": asked.get("ask") if asked else None, "opened": any(e["t"] == "browser" and e.get("on") for e in evs),
           "screen": {k: screen.get(k) for k in ("on", "url", "title", "user", "ask")}, "img": bool(screen.get("img")),
           "inputs": inputs, "waited": not still["done"], "back": back,
           "after": seen["after"], "texts": [e["d"] for e in evs if e["t"] == "text"],
           "results": [e["d"][:200] for e in evs if e["t"] == "result"],
           "tools": seen["tools"], "lives": sorted(x for x in lives if x),
           "calls": [c["name"] + ("|" + c["args"].get("function", "")[:60] if c["name"] == "browser_evaluate" else "") + ("|" + c["args"].get("key", "") if c["name"] == "browser_press_key" else "") for c in calls]}
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
