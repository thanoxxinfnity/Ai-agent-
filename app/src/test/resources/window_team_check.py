# AI teams on the sandbox, end to end against a fake model: the lead hands work to an Auto team (a Builder on its own model that
# writes a file, a Reviewer whose own model refuses so the lead's model takes over and who cannot write, and a specialist the lead
# adds by name and puts on another of the user's models; a model name the team does not have is reported).
# Prints one JSON line. Usage: python3 window_team_check.py <dir with exec_server.py>
import json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p

PORT = free_port()
seen = {"lead_tools": [], "reviewer_tools": [], "paths": [], "builder_models": [], "busy_hits": 0, "specialist_system": "", "specialist_path": "", "helper_system": ""}
lock = threading.Lock()

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path.startswith("/busy/"):
            with lock: seen["busy_hits"] += 1
            body = b'{"error":{"message":"invalid key"}}'
            self.send_response(401); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body); return
        msgs = b["messages"]
        system = msgs[0]["content"] if msgs and msgs[0]["role"] == "system" else ""
        names = [t["function"]["name"] for t in b.get("tools") or []]
        with lock: seen["paths"].append(self.path)
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        def call(name, args, cid):
            send({"tool_calls": [{"index": 0, "id": cid, "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls")
        def done(): self.wfile.write(b"data: [DONE]\n\n")
        tools_done = [m for m in msgs if m["role"] == "tool"]
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); return done()
        if system.startswith("You are Builder"):
            with lock: seen["builder_models"].append(b["model"])
            if not tools_done:
                call("write_file", {"path": "hello.txt", "content": "hi from the builder"}, "b1"); return done()
            send({"content": "Builder report: wrote hello.txt (" + tools_done[-1]["content"][:40] + ")"}, "stop"); return done()
        if system.startswith("You are Reviewer"):
            with lock: seen["reviewer_tools"] = names
            if not tools_done:
                call("write_file", {"path": "evil.txt", "content": "x"}, "r1"); return done()
            send({"content": "Reviewer report: " + tools_done[-1]["content"][:80]}, "stop"); return done()
        if system.startswith("You are Maker"):
            with lock: seen["maker_system"] = system; seen["maker_tools"] = names
            if not tools_done:
                call("write_file", {"path": "maker.txt", "content": "made by the maker"}, "k1"); return done()
            send({"content": "Maker report: wrote maker.txt"}, "stop"); return done()
        if system.startswith("You are Helper"):
            with lock: seen["helper_system"] = system
            send({"content": "Helper report: tested hello.txt"}, "stop"); return done()
        if system.startswith("You are Security expert"):
            with lock: seen["specialist_system"] = system[:300]; seen["specialist_path"] = self.path; seen["specialist_model"] = b["model"]
            send({"content": "Specialist report: no holes found"}, "stop"); return done()
        with lock: seen["lead_tools"] = names
        if not tools_done:
            call("team_assign", {"assignments": [
                {"member": "Builder", "task": "write hello.txt in the work folder"},
                {"member": "Reviewer", "task": "check hello.txt", "model": "Imaginary 9"},
                {"member": "Security expert", "role": "security reviewer", "task": "look for security holes", "model": "BIG MODEL"},
                {"member": "Nobody", "task": "this member does not exist"},
                {"member": "Helper", "role": "Tester", "task": "test hello.txt"},
                {"member": "Maker", "role": "Coder", "task": "write maker.txt", "can_change": True},
            ]}, "lead1"); return done()
        send({"content": "Done: the team finished."}, "stop"); done()

srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
d = sys.argv[1]
env = dict(os.environ, HOME=d, AURA_PORT=str(EP))
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x: return json.loads(x.read())
roster = "- Builder: writes code [model: big-model; can change files and run commands]\n- Reviewer: checks work [model: other-model; reads and researches only]"
team = {"name": "Auto team", "auto": True,
        # the user's models the lead may put a member on (the Auto team only)
        "models": [{"name": "big-model", "id": "accounts/x/models/big-model",
                    "spec": {"url": "http://127.0.0.1:%d/member/v1/chat/completions" % PORT, "model": "accounts/x/models/big-model", "headers": {"Authorization": "Bearer sk-MEMBERKEY123456"}}}],
        "specialist": "You are {name}, a member of the AI team \"Auto team\". Your role: {role}. The whole team:\n" + roster,
        "members": [
            {"name": "Builder", "role": "Developer", "can_change": True, "model": "big-model", "system": "You are Builder, a member of the AI team. The whole team:\n" + roster,
             "spec": {"url": "http://127.0.0.1:%d/member/v1/chat/completions" % PORT, "model": "big-model", "headers": {"Authorization": "Bearer sk-MEMBERKEY123456"}}},
            {"name": "Reviewer", "role": "Reviewer", "can_change": False, "model": "other-model", "system": "You are Reviewer, a member of the AI team. The whole team:\n" + roster,
             "spec": {"url": "http://127.0.0.1:%d/busy/v1/chat/completions" % PORT, "model": "other-model", "headers": {}}},
            # no fixed role: the lead gives one with each task
            {"name": "Helper", "role": "", "can_change": True, "flex": True, "model": "the lead's model",
             "system": "You are Helper, a member of the AI team. The lead gives you your role with each task; it is in the task."},
            # the same, but the lead lets this one change things for its task
            {"name": "Maker", "role": "", "can_change": True, "flex": True, "model": "the lead's model",
             "system": "You are Maker, a member of the AI team. The lead gives you your role with each task; it is in the task."},
        ]}
out = {}
try:
    for _ in range(50):
        try: call("GET", "/health"); break
        except Exception: time.sleep(0.2)
    tid = call("POST", "/agent/start", {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": "lead-model", "headers": {"Authorization": "Bearer sk-PROVIDERKEY123456"}},
        "system": "s", "messages": [{"role": "user", "content": "build it with the team"}], "chat": "chat1", "team": team})["task"]
    cur, lives, evs, t0 = 0, set(), [], time.time()
    while time.time() - t0 < 60:
        p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]; lives.add(p["live"])
        if p["done"]: break
        time.sleep(0.05)
    res = {e["id"]: e["d"] for e in evs if e["t"] == "result"}
    work = os.path.join(d, "aura-work")
    out = {"done": p["done"], "result": res.get("lead1", ""), "texts": [e["d"] for e in evs if e["t"] == "text"],
           "lives": sorted(x for x in lives if x), "leak": "PROVIDERKEY" in json.dumps(evs) or "MEMBERKEY" in json.dumps(evs),
           "maker": open(os.path.join(d, "maker.txt")).read() if os.path.exists(os.path.join(d, "maker.txt")) else "",
           "hello": open(os.path.join(d, "hello.txt")).read() if os.path.exists(os.path.join(d, "hello.txt")) else "",
           "evil": os.path.exists(os.path.join(d, "evil.txt")) or os.path.exists(os.path.join(work, "evil.txt")), "seen": seen}
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
