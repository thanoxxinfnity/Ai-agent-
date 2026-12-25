# Tandem on the sandbox against a fake model: a chat that may hand work over, a chat that carries handed-over work, and a chat with
# neither. A wrong call is refused, a right one comes back with its step. Prints one JSON line. Usage: python3 window_tandem_check.py <dir with exec_server.py>
import json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p

PORT = free_port()
seen = {"tools": [], "system": ""}
SCRIPTS = {
    "hand": [("hand_off", {"title": "x", "brief": ""}), ("hand_off", {"title": "Find a flight", "brief": "Delhi to Goa in March, cheapest"})],
    "report": [("report_back", {"state": "needs_you", "summary": "Two found"}),
               ("report_back", {"state": "needs_you", "summary": "Two found", "question": "Morning or evening?", "options": ["Morning", "Evening"]})],
    "change": [("report_back", {"state": "needs_you", "summary": "x", "changes": [{"what": "Price", "after": "a" * 701}]}),
               ("report_back", {"state": "needs_you", "summary": "x", "changes": [{"what": "Price", "before": "40", "after": "45"}]})],
    "none": [],
}
SCRIPT = []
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
        seen["system"] = msgs[0]["content"] if msgs and msgs[0]["role"] == "system" else ""
        n = len([m for m in msgs if m["role"] == "tool"])
        if n < len(SCRIPT):
            name, args = SCRIPT[n]
            send({"tool_calls": [{"index": 0, "id": "c%d" % n, "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls")
        else:
            send({"content": "All tasks done."}, "stop")
        self.wfile.write(b"data: [DONE]\n\n")

srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
d = sys.argv[1]
env = dict(os.environ, HOME=d, AURA_PORT=str(EP))
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x: return json.loads(x.read())
out = {}
try:
    for _ in range(50):
        try: call("GET", "/health"); break
        except Exception: time.sleep(0.2)
    for mode, tandem in (("hand", "hand_off"), ("report", "report_back"), ("change", "report_back"), ("none", "")):
        SCRIPT[:] = SCRIPTS[mode]
        tid = call("POST", "/agent/start", {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": "m", "headers": {}},
            "system": "s", "messages": [{"role": "user", "content": "go"}], "chat": mode, "tandem": tandem})["task"]
        cur, evs, t0 = 0, [], time.time()
        while time.time() - t0 < 30:
            p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
            evs += p["events"]; cur = p["next"]
            if p["done"]: break
            time.sleep(0.05)
        out[mode] = {"done": p["done"], "tools": seen["tools"], "results": [{"d": e["d"], "err": e["err"], "tandem": e.get("tandem")} for e in evs if e["t"] == "result"]}
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
