# The chat's task list on the sandbox, end to end against a fake model: the phone sends a list with a task the user added, the agent
# adds two tasks, starts and finishes them, asks for a task that does not exist and reads the list. Each changed task comes back with
# its step's result. Prints one JSON line. Usage: python3 window_tasks_check.py <dir with exec_server.py>
import json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p

PORT = free_port()
seen = {"tools": [], "system": ""}
SCRIPT = [
    ("task_create", {"subject": "Write the page", "description": "index.html with a title", "active_form": "Writing the page"}),
    ("task_create", {"subject": "Check the page"}),
    ("task_update", {"id": "2", "status": "in_progress"}),
    ("task_update", {"id": "3", "status": "in_progress"}),
    ("task_update", {"id": "2", "status": "done", "note": "the page has its title"}),
    ("task_update", {"id": "9", "status": "completed"}),
    ("task_update", {"id": "3", "status": "maybe"}),
    ("task_update", {"id": "1", "status": "deleted"}),
    ("task_list", {}),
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
    mine = [{"id": "1", "subject": "Buy a domain", "status": "pending", "byYou": True, "createdAt": 5, "notes": [{"at": 5, "text": "Created by you"}]}]
    tid = call("POST", "/agent/start", {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": "m", "headers": {}},
        "system": "s", "messages": [{"role": "user", "content": "make a page"}], "chat": "chat1", "tasks": mine})["task"]
    cur, evs, t0, lives = 0, [], time.time(), set()
    while time.time() - t0 < 60:
        p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]; lives.add(p["live"])
        if p["done"]: break
        time.sleep(0.05)
    results = [e for e in evs if e["t"] == "result"]
    out = {"done": p["done"], "results": [{"d": e["d"], "err": e["err"], "tasks": e.get("tasks"), "gone": e.get("task_gone")} for e in results],
           "texts": [e["d"] for e in evs if e["t"] == "text"], "tools": seen["tools"], "lives": sorted(x for x in lives if x)}
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
