# Iris on the sandbox against fake models, end to end through the real exec_server.py. Prints one JSON line.
# Usage: python3 iris_check.py <dir with exec_server.py and iris.json (the roles and instructions as the app sends them)>
#  build:  the boss tries a tool of its own (refused), then plans: a scout on the quick model, a coder on the strong one, a tester the
#          quick model cannot do (the strong one takes the step over). Each agent sees only its task and the notes it needs.
#  fail:   a coder that only says it is done is not believed; the run stops there and the next step does not start
#  resume: without steps the same chat's checklist goes on where it stopped
#  busy:   the quick model gives no answer: the strong one does the step
#  loop:   the boss calls it done before anybody tried it: it is sent back to plan a test, and the map joins what two agents found
#  bad:    a checklist with mistakes runs nothing
import json, os, re, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


PORT, EP = free_port(), free_port()
d = sys.argv[1]
W = os.path.join(d, "aura-work")
KEY = "sk-test-0123456789abcdef"
lock = threading.Lock()
agents, boss = [], []
flags = {"fixed": False}


def call_(name, args):
    return {"tool_calls": [{"index": 0, "id": "c%d" % (int(time.time() * 1e6) % 10 ** 9), "function": {"name": name, "arguments": json.dumps(args)}}]}


def report(status, result, notes=(), files=(), found=()):
    return {"content": "Here it is:\n" + json.dumps({"status": status, "result": result, "notes": list(notes), "files": list(files), "found": list(found)})}


def agent(model, system, msgs):
    brief, n = msgs[0]["content"], len([m for m in msgs if m["role"] == "tool"])
    role = re.search(r"You are the (\w+) of", system).group(1)
    if "find the port" in brief:
        return call_("read_file", {"path": os.path.join(W, "conf.txt")}) if n == 0 else report("done", "The port is 8123", ["port 8123", "key " + KEY], ["conf.txt"])
    if "write app.py" in brief:
        if n == 0:
            return call_("iris_run", {"steps": []})
        if n == 1:
            return call_("write_file", {"path": os.path.join(W, "app.py"), "content": "PORT = 8123\n"})
        return report("done", "app.py is written", ["it is run with python3 app.py"], ["app.py"])
    if "test app.py" in brief:
        if n == 0:
            return call_("bash", {"command": "cd %s && python3 app.py && echo fine" % W})
        return report("failed", "I do not understand the output") if model == "quick-mini" else report("done", "It runs", [], [])
    if "who checks" in brief:
        return call_("list_dir", {"path": W}) if n == 0 else report("done", "ok", [], [], [{"name": "login()", "kind": "function", "about": "checks the password {twice}", "links": ["is in -> src/Auth.kt"]}])
    if "who stores" in brief:
        return call_("list_dir", {"path": W}) if n == 0 else report("done", "ok", [], ["Auth.kt"], [{"name": "TokenStore", "kind": "class", "about": "filled by login after a good password"}])
    if "fix the store" in brief:
        return call_("write_file", {"path": os.path.join(W, "fix.txt"), "content": "x"}) if n == 0 else report("done", "fixed")
    if "try the fix" in brief:
        return call_("bash", {"command": "cat %s/fix.txt" % W}) if n == 0 else report("done", "works")
    if "lazy job" in brief:
        if flags["fixed"]:
            return call_("list_dir", {"path": W}) if n == 0 else report("done", "really done now")
        return {"content": "All done, everything works!"}
    if "after the lazy" in brief:
        return call_("list_dir", {"path": W}) if n == 0 else report("done", "second step done")
    if "look around" in brief:
        if n == 0:
            return call_("bash", {"command": "touch %s/made-by-scout" % W})
        return call_("list_dir", {"path": W}) if n == 1 else report("done", "seen by " + model)
    return report("failed", "?")


def plan(model, msgs):
    user, tools = msgs[0]["content"], [m for m in msgs if m["role"] == "tool"]
    if user.startswith("build"):
        if not tools:
            return call_("bash", {"command": "echo x > %s/by-boss" % W})
        if len(tools) == 1:
            return call_("iris_run", {"goal": "a small server", "steps": [
                {"id": "look", "title": "Find the port", "role": "scout", "task": "find the port in conf.txt"},
                {"id": "code", "title": "Write the app", "role": "developer", "task": "write app.py", "needs": ["look"]},
                {"title": "Try it", "role": "tester", "task": "test app.py"}]})
        return {"content": "Built and tested."}
    if user == "loop":
        if not tools:
            return call_("iris_run", {"goal": "safe login", "steps": [{"title": "Who checks", "role": "scout", "task": "who checks the password"}, {"title": "Who stores", "role": "scout", "task": "who stores the token"}]})
        if len(tools) == 1:
            return call_("iris_run", {"steps": [{"title": "Fix", "role": "coder", "task": "fix the store used by TokenStore"}]})
        if len(tools) == 2:
            return call_("iris_run", {"steps": [{"title": "Try", "role": "tester", "task": "try the fix"}]}) if "Nobody has tried" in str(msgs[-1]["content"]) else {"content": "All done."}
        return {"content": "Done and tried."}
    if tools:
        return {"content": "Stopped: " + tools[-1]["content"][:60]}
    if user == "fail":
        return call_("iris_run", {"goal": "g", "steps": [{"title": "Lazy", "role": "coder", "task": "lazy job"}, {"title": "Next", "role": "scout", "task": "after the lazy"}]})
    if user == "resume":
        return call_("iris_run", {})
    if user == "busy":
        return call_("iris_run", {"goal": "g", "steps": [{"title": "Look", "role": "scout", "task": "look around"}]})
    return call_("iris_run", {"goal": "g", "steps": [{"title": "x", "role": "pilot", "task": ""}, {"title": "y", "role": "coder", "task": "t", "needs": ["nowhere"]}]})


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs, model = b["messages"], b["model"]
        if model == "busy":
            self.send_response(429); self.send_header("Content-Type", "application/json"); self.end_headers()
            self.wfile.write(b'{"error": {"message": "rate limited, too many requests"}}'); return
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        system = msgs[0]["content"] if msgs and msgs[0]["role"] == "system" else ""
        rest = [m for m in msgs if m["role"] != "system"]
        names = sorted(t["function"]["name"] for t in b.get("tools") or [])
        if system.startswith("You are the "):
            with lock:
                agents.append({"model": model, "system": system, "first": rest[0]["content"], "roles": [m["role"] for m in rest], "tools": names,
                               "last": str(rest[-1]["content"])[:300]})
            r = agent(model, system, rest)
        elif "tools" not in b:
            r = {"content": "title"}
        else:
            with lock:
                boss.append({"model": model, "tools": names, "last": str(rest[-1]["content"])[:3000]})
            r = plan(model, rest)
        self.wfile.write(("data: " + json.dumps({"choices": [{"delta": r, "finish_reason": "tool_calls" if "tool_calls" in r else "stop"}]}) + "\n\ndata: [DONE]\n\n").encode())


mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=mock.serve_forever, daemon=True).start()
os.makedirs(W, exist_ok=True)
open(os.path.join(W, "conf.txt"), "w").write("port=8123\n")
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=dict(os.environ, HOME=d, AURA_PORT=str(EP), AURA_RETRY_SCALE="0.01"),
                       stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=d)


def http(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x:
        return json.loads(x.read())


def spec(m):
    return {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": m, "headers": {"Authorization": "Bearer " + KEY}}


def run(text, chat, quick="quick-mini"):
    del agents[:], boss[:]
    iris = dict(json.load(open(os.path.join(d, "iris.json"))), strong={"spec": spec("big-pro"), "name": "big-pro"}, quick={"spec": spec(quick), "name": quick})
    tid = http("POST", "/agent/start", {"spec": spec("big-pro"), "system": "s", "messages": [{"role": "user", "content": text}], "chat": chat, "iris": iris})["task"]
    cur, evs, t0 = 0, [], time.time()
    while time.time() - t0 < 60:
        p = http("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]
        if p["done"]:
            break
        time.sleep(0.05)
    return {"done": p["done"], "texts": [e["d"] for e in evs if e["t"] == "text"], "errors": [e["d"] for e in evs if e["t"] == "error"],
            "results": [e["d"] for e in evs if e["t"] == "result"], "live": [e["d"] for e in evs if e["t"] == "iris"], "agents": list(agents), "boss": list(boss)}


out = {}
try:
    for _ in range(50):
        try:
            http("GET", "/health"); break
        except Exception:
            time.sleep(0.2)
    out["build"] = run("build a server, and the word PINEAPPLE is only in this chat", "one")
    out["map"] = open(os.path.join(W, ".iris", "one.json")).read()
    out["by_boss"] = os.path.exists(os.path.join(W, "by-boss"))
    out["app"] = open(os.path.join(W, "app.py")).read()
    out["fail"] = run("fail", "two")
    flags["fixed"] = True
    out["resume"] = run("resume", "two")
    out["busy"] = run("busy", "three", quick="busy")
    out["by_scout"] = os.path.exists(os.path.join(W, "made-by-scout"))
    out["loop"] = run("loop", "five")
    out["loop_map"] = json.load(open(os.path.join(W, ".iris", "five.json")))
    out["bad"] = run("bad", "four")
finally:
    srv.kill(); mock.shutdown()
print(json.dumps(out))
