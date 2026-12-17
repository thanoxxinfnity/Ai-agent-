# Code Forge on the sandbox against a fake model: with "forge" the agent goes past the usual 60 steps (no step limit) and, after it
# changed a file and says it is done, it is asked once to review its own changes; without it the usual limit stops the run.
# Prints one JSON line. Usage: python3 forge_check.py <dir with exec_server.py>
import json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p

PORT = free_port()
REVIEW = "[Code Forge review]"
seen = {"reviews": {}}
lock = threading.Lock()

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        def done(): self.wfile.write(b"data: [DONE]\n\n")
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); return done()
        run = b["model"]
        tools = len([m for m in msgs if m["role"] == "tool"])
        reviews = len([m for m in msgs if m["role"] == "user" and str(m.get("content") or "").startswith(REVIEW)])
        with lock: seen["reviews"][run] = reviews
        if reviews:
            send({"content": "Reviewed every change: all good."}, "stop"); return done()
        if tools < 64:
            send({"tool_calls": [{"index": 0, "id": "l%d" % tools, "function": {"name": "list_dir", "arguments": json.dumps({"path": "."})}}]}, "tool_calls"); return done()
        if tools == 64:
            send({"tool_calls": [{"index": 0, "id": "w1", "function": {"name": "write_file", "arguments": json.dumps({"path": "forge_out.txt", "content": "made by the forge"})}}]}, "tool_calls"); return done()
        send({"content": "Done: wrote forge_out.txt"}, "stop"); done()

srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
d = sys.argv[1]
env = dict(os.environ, HOME=d, AURA_PORT=str(EP))
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=d)
def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x: return json.loads(x.read())

def run(model, forge):
    body = {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": model, "headers": {}},
            "system": "s", "messages": [{"role": "user", "content": "write forge_out.txt"}], "chat": model}
    if forge:
        body["forge"] = True
    tid = call("POST", "/agent/start", body)["task"]
    cur, evs, t0 = 0, [], time.time()
    while time.time() - t0 < 90:
        p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]
        if p["done"]: break
        time.sleep(0.05)
    return {"done": p["done"], "texts": [e["d"] for e in evs if e["t"] == "text"], "errors": [e["d"] for e in evs if e["t"] == "error"],
            "tools": len([e for e in evs if e["t"] == "tool"])}

out = {}
try:
    for _ in range(50):
        try: call("GET", "/health"); break
        except Exception: time.sleep(0.2)
    out = {"forge": run("forge-model", True), "plain": run("plain-model", False), "seen": seen,
           "file": open(os.path.join(d, "forge_out.txt")).read() if os.path.exists(os.path.join(d, "forge_out.txt")) else ""}
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
