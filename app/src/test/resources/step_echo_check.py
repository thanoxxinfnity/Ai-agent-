# The sandbox side of the step-log filter: every case of step_echo.json, then a whole task in which the first model keeps writing a step
# log instead of calling the tool. Prints one JSON line. Usage: python3 step_echo_check.py <exec_server.py> <step_echo.json>
import importlib.util, json, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
sp = importlib.util.spec_from_file_location("server", sys.argv[1]); m = importlib.util.module_from_spec(sp); sp.loader.exec_module(m)
bad = [c for c in json.load(open(sys.argv[2])) if m._strip_steps(c["in"]) != c["out"] or m._split_think(c["in"])[0] != c["out"].strip()]
LOG = 'Steps I already took (results shortened):\n- bash {"command":"cd ~/game && find . -name'
asked, bodies = [], []


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        name, msgs = b["model"], b["messages"]
        pics = any(isinstance(x.get("content"), list) and any(p.get("type") == "image_url" for p in x["content"]) for x in msgs)
        if "tools" in b:
            asked.append(name); bodies.append(b)
        code, d = 200, {"content": "All fine."}
        if name == "copycat":
            d = {"content": LOG}
        elif name == "gone":
            code = 404
        elif name == "limited":
            code = 429
        elif name == "words" and pics:
            code = 404
        err = {"gone": "404 page not found", "limited": '{"error":{"message":"Rate limited"}}', "words": '{"error":{"message":"No endpoints found that support image input","code":404}}'}
        self.send_response(code); self.send_header("Content-Type", "text/event-stream" if code == 200 else "application/json"); self.end_headers()
        self.wfile.write(("data: " + json.dumps({"choices": [{"delta": d, "finish_reason": "stop"}]}) + "\n\ndata: [DONE]\n\n").encode() if code == 200 else err[name].encode())


srv = ThreadingHTTPServer(("127.0.0.1", 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
url = "http://127.0.0.1:%d/v1/chat/completions" % srv.server_address[1]
PIC = [{"type": "text", "text": "what is here?"}, {"type": "image_url", "image_url": {"url": "data:image/png;base64,AA=="}}]


def run(models, messages=None):
    del asked[:], bodies[:]
    spec = {"url": url, "model": models[0], "name": models[0], "backups": [{"url": url, "model": x, "name": x} for x in models[1:]]}
    tid = m._agent_start({"spec": spec, "system": "s", "chat": "c", "messages": messages or [{"role": "user", "content": "add sounds"}]})
    t, end = m.AGENTS[tid], time.time() + 60
    while not t["done"] and time.time() < end:
        time.sleep(0.05)
    ev = t["events"]
    return {"asked": list(asked), "texts": [e["d"] for e in ev if e["t"] == "text"], "switch": [e["d"] for e in ev if e["t"] == "switch"], "errors": [e["d"] for e in ev if e["t"] == "error"],
            "pictures": [any(isinstance(x.get("content"), list) for x in b["messages"]) for b in bodies]}


out = {"bad": bad, "copycat": run(["copycat", "good"]), "alone": run(["copycat"]), "chain": run(["limited", "gone", "good"]), "again": run(["limited", "gone", "good"]),
       "old_picture": run(["words", "good"], [{"role": "user", "content": PIC}, {"role": "assistant", "content": "A cat."}, {"role": "user", "content": "thanks"}]),
       "new_picture": run(["words", "good"], [{"role": "user", "content": PIC}]), "blind": run(["words", "gone"], [{"role": "user", "content": PIC}])}
print(json.dumps(out))
