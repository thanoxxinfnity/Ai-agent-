# The light browser on the sandbox, end to end against a scripted model and a small local site: a page made by JavaScript is read by
# fetch_url, browser_open uses the light browser, the user taps in the live view, and a switch to Chromium's server and back changes
# the tools. With a real Obscura as the second argument the same check runs on the real thing. Prints one JSON line.
# Usage: python3 window_light_browser_check.py <dir with exec_server.py> [obscura]
import json, os, stat, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

d = sys.argv[1]
def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p
def script(path, text):
    with open(path, "w") as f: f.write(text)
    os.chmod(path, os.stat(path).st_mode | stat.S_IEXEC)

FAKE = r'''#!%s
import json, sys
if "--version" in sys.argv: print("obscura test"); sys.exit(0)
if "--screenshot" in sys.argv:
    open(sys.argv[sys.argv.index("--screenshot") + 1], "wb").write(b"\x89PNG picture of the page"); sys.exit(0)
if "fetch" in sys.argv: print("# Shop\n\nMade by JavaScript: 42 apples\n" + "Fresh fruit every day. " * 20); sys.exit(0)
title = ["Shop"]
T = %r
for line in sys.stdin:
    m = json.loads(line)
    if "id" not in m: continue
    p = m.get("params") or {}; a = p.get("arguments") or {}; n = p.get("name")
    if m["method"] == "tools/list": res = {"tools": [{"name": x, "description": x, "inputSchema": {"type": "object", "properties": {}}} for x in T]}
    elif m["method"] == "tools/call":
        c = {"type": "text", "text": "ok " + n}
        js = a.get("expression", "") + a.get("function", "")
        if n in ("browser_screenshot", "browser_take_screenshot"): c = {"type": "image", "data": "iVBORw0KGgo=" , "mimeType": "image/png"}
        elif "elementFromPoint" in js: title[0] = "Clicked"
        elif "location.href" in js: c["text"] = json.dumps(["http://127.0.0.1/", title[0]])
        elif n == "browser_snapshot": c["text"] = "Title: " + title[0]
        res = {"content": [c]}
    else: res = {}
    print(json.dumps({"jsonrpc": "2.0", "id": m["id"], "result": res}), flush=True)
'''
LIGHT = ["browser_navigate", "browser_snapshot", "browser_screenshot", "browser_evaluate", "browser_markdown", "browser_back"]
FULL = ["browser_navigate", "browser_snapshot", "browser_take_screenshot", "browser_evaluate", "browser_file_upload"]
obscura = sys.argv[2] if len(sys.argv) > 2 else os.path.join(d, "obscura")
if len(sys.argv) < 3: script(obscura, FAKE % (sys.executable, LIGHT))
script(os.path.join(d, "full"), FAKE % (sys.executable, FULL))
os.makedirs(os.path.join(d, "bin"), exist_ok=True); script(os.path.join(d, "bin", "npx"), "#!/bin/sh\nexit 0\n")

PAGE = b"""<html><head><title>Shop</title></head><body style="margin:0"><button style="width:600px;height:600px" onclick="document.title='Clicked'">Go</button>
<div id=x></div><script>document.getElementById('x').textContent='Made by JavaScript: '+(6*7)+' apples. '+'Fresh fruit every day. '.repeat(20)</script></body></html>"""
WEB = free_port()
SCRIPT = [("fetch_url", {"url": "http://127.0.0.1:%d/" % WEB, "why": "To see the price"}), ("browser_open", {"url": "http://127.0.0.1:%d/" % WEB, "browser": "light"}),
          ("browser_handoff", {"reason": "tap Go"}), ("browser_snapshot", {"why": "To check the title"}), ("browser_open", {"url": "http://127.0.0.1:%d/" % WEB, "browser": "full"}),
          ("browser_open", {"url": "http://127.0.0.1:%d/" % WEB, "browser": "light"})]
tools, results = [], []
class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        self.send_response(200); self.send_header("Content-Type", "text/html; charset=utf-8"); self.send_header("Content-Length", str(len(PAGE))); self.end_headers(); self.wfile.write(PAGE)
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        def send(delta, fin): self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\ndata: [DONE]\n\n").encode())
        if "tools" not in b: return send({"content": "**Goal** test"}, "stop")
        done = [m for m in b["messages"] if m["role"] == "tool"]
        tools.append(sorted(t["function"]["name"] for t in b["tools"] if t["function"]["name"].startswith("browser_"))); results[:] = [str(m["content"]) for m in done]
        if len(done) == 1: time.sleep(2.5)   # the model thinks: the picture of the page that was read is made meanwhile
        if len(done) < len(SCRIPT):
            n, a = SCRIPT[len(done)]
            return send({"tool_calls": [{"index": 0, "id": "c%d" % len(done), "function": {"name": n, "arguments": json.dumps(a)}}]}, "tool_calls")
        send({"content": "Done."}, "stop")
web = ThreadingHTTPServer(("127.0.0.1", WEB), H); threading.Thread(target=web.serve_forever, daemon=True).start()
EP = free_port()
env = dict(os.environ, HOME=d, AURA_PORT=str(EP), AURA_HOST="127.0.0.1", AURA_USER="", AURA_PASS="", AURA_OBSCURA=obscura, AURA_MCP_CMD=os.path.join(d, "full"),
           PATH=os.path.join(d, "bin") + os.pathsep + os.environ["PATH"])
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, cwd=d, stdout=subprocess.DEVNULL, stderr=open(os.path.join(d, "err"), "w"))
def call(path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x: return json.loads(x.read())
try:
    for _ in range(50):
        try: call("/health"); break
        except Exception: time.sleep(0.2)
    tid = call("/agent/start", {"spec": {"url": "http://127.0.0.1:%d/v1" % WEB, "model": "m", "headers": {}}, "system": "s", "light": True,
                                "messages": [{"role": "user", "content": "look at the shop"}], "chat": "c"})["task"]
    cur, evs, t0, screen, after, p, notes, read = 0, [], time.time(), {}, {}, {}, [], {}
    while time.time() - t0 < 60:
        p = call("/agent/events?task=%s&after=%d" % (tid, cur)); evs += p["events"]; cur = p["next"]
        if p.get("web"): notes.append(p["web"])
        if not read.get("img") and p.get("web") and p["web"]["kind"] == "read": read = call("/agent/screen?task=" + tid)
        if not screen and any(e["t"] == "browser" and e.get("ask") for e in evs):
            screen = call("/agent/screen?task=" + tid); call("/agent/screen_input", {"task": tid, "kind": "click", "x": 0.1, "y": 0.1})
            after = call("/agent/screen?task=" + tid); call("/agent/handoff", {"task": tid, "on": False})
        if p["done"]: break
        time.sleep(0.05)
    names = [e["t"] for e in evs]
    print(json.dumps({"done": p.get("done"), "read": results[0][:400], "opened": results[1][:300], "img": bool(screen.get("img")), "title": screen.get("title"),
                      "after": after.get("title"), "snapshot": results[3][:200], "full": results[4][:90], "again": results[5][:120],
                      "web": notes[-1], "asked": next((w["ask"] for w in notes if w["ask"]), ""), "read_img": len(read.get("img") or ""), "read_url": read.get("url"),
                      "light_tools": tools[2], "full_tools": tools[5], "again_tools": tools[6]}))
finally:
    srv.kill(); web.shutdown()
