# A task on the sandbox never ends without its work or a reason the user can see. Every case of unfinished.json, then whole tasks against a
# scripted model. Prints one JSON line. Usage: python3 no_silent_stop_check.py <exec_server.py> <unfinished.json>
import importlib.util, json, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
sp = importlib.util.spec_from_file_location("server", sys.argv[1]); m = importlib.util.module_from_spec(sp); sp.loader.exec_module(m)
bad = [c for c in json.load(open(sys.argv[2])) if m._unfinished(c["t"], c["ran"]) != c["u"]]
seq = [0]


def call(name, **a):
    seq[0] += 1
    return {"tool_calls": [{"index": 0, "id": "c%d" % seq[0], "type": "function", "function": {"name": name, "arguments": json.dumps(a)}}]}


SAY = "Google Drive link mila hai, download kar raha hoon thode der mein:"
STEPS = {   # what each model answers, one after the other; the last one repeats. A number is an HTTP error, "drop" cuts the line
    "says": [SAY, call("bash", command="echo got-it"), "Download ho gaya. Done."],
    "talker": [SAY], "good": ["All fine, done."],
    "slow": sum([[call("bash", command="echo %d" % i), SAY] for i in range(6)], []) + ["Sab ho gaya."],
    "empty": [call("bash", command="echo a"), "", "Done, here is the result."], "mute": [""],
    "job": [call("bash", command="sleep 3; echo BUILD-OK", background=True), "The build runs in the background, you get the result here.", call("job_output", id="bg1", wait_seconds=20), "The build is done."],
    "early": [call("bash", command="sleep 2.5; echo LATE-LINE", background=True), call("bash", command="sleep 2; echo x"), "All is done.", "Done, and the job said LATE-LINE."],
    "server": [call("bash", command="sleep 60", background=True), "Your site is up. Done.", "(nothing left)"],
    "todo": [call("task_create", subject="one"), call("task_create", subject="two"), call("task_update", id="1", status="completed"), "First part is done.", call("task_update", id="2", status="completed"), "Both are done."],
    "asks": [call("task_create", subject="one"), "Which colour do you want, red or blue?"],
    "offline": [call("bash", command="echo a"), "drop", "drop", "drop", "Back again, done."],
    "long": [call("bash", command="head -c 9000 /dev/zero | tr '\\0' x"), call("bash", command="echo b"), 400, "It fits now, done."],
    "loop": [call("bash", command="echo same")],
}
at, seen = {}, {}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        name = b["model"]
        if "tools" not in b:
            d = "log"
        else:
            seen.setdefault(name, []).append(b["messages"])
            i = at.get(name, 0); at[name] = i + 1
            d = STEPS[name][min(i, len(STEPS[name]) - 1)]
            if d == "drop":
                self.connection.close(); return
            if d == 400 and not any("[shortened" in str(x.get("content")) for x in b["messages"]):
                at[name] = i   # refuses until the conversation is shorter
                self.send_response(400); self.end_headers(); self.wfile.write(b'{"error":{"message":"This model\'s maximum context length is 8192 tokens"}}'); return
            if d == 400:
                at[name] = i + 2; d = STEPS[name][i + 1]
        d = {"content": d} if isinstance(d, str) else d
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        self.wfile.write(("data: " + json.dumps({"choices": [{"delta": d, "finish_reason": "stop"}]}) + "\n\ndata: [DONE]\n\n").encode())


srv = ThreadingHTTPServer(("127.0.0.1", 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
url = "http://127.0.0.1:%d/v1/chat/completions" % srv.server_address[1]


def run(key, models):
    spec = {"url": url, "model": models[0], "name": models[0], "backups": [{"url": url, "model": x, "name": x} for x in models[1:]]}
    tid = m._agent_start({"spec": spec, "system": "s", "chat": key, "messages": [{"role": "user", "content": "do it"}]})
    t, end = m.AGENTS[tid], time.time() + 80
    while not t["done"] and time.time() < end:
        time.sleep(0.05)
    ev, asked = t["events"], seen.get(models[0], [])
    return {"done": t["done"], "calls": len(asked), "tools": sum(e["t"] == "tool" for e in ev), "texts": [e["d"] for e in ev if e["t"] == "text" and e["d"]],
            "errors": [e["d"] for e in ev if e["t"] == "error"], "last": str(asked[-1][-1].get("content"))[:600] if asked else ""}


out = {"bad": bad}
out["job"] = run("job", ["job"])   # first, so its job is bg1
jobs = {k: [k] for k in STEPS if k not in ("job", "talker", "good")}
jobs["talker"], jobs["alone"] = ["talker", "good"], ["talker"]
out["talker"] = run("talker", jobs.pop("talker"))
ts = [threading.Thread(target=lambda k=k, v=v: out.__setitem__(k, run(k, v))) for k, v in jobs.items()]
[x.start() for x in ts]; [x.join() for x in ts]
for j in m.BG.values():
    if not j["done"]:
        m._bg_stop(j)
print(json.dumps(out))
