"""Runs a real exec_server with a scripted model: view_image brings the picture to the model, and Game Dev holds a game back."""
import base64, json, os, struct, sys, threading, time, urllib.request, zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
d = sys.argv[1]
os.environ.update(HOME=d, AURA_RETRY_SCALE="0.01", TMPDIR=d)
sys.path.insert(0, d)
import exec_server as x

os.makedirs(x.AGENT_WORK, exist_ok=True)
raw = b"".join(b"\0" + b"\x20\x40\x80" * 8 for _ in range(8))
ch = lambda t, b: struct.pack(">I", len(b)) + t + b + struct.pack(">I", zlib.crc32(t + b))
open(os.path.join(x.AGENT_WORK, "p.png"), "wb").write(b"\x89PNG\r\n\x1a\n" + ch(b"IHDR", struct.pack(">IIBBBBB", 8, 8, 8, 2, 0, 0, 0)) + ch(b"IDAT", zlib.compress(raw)) + ch(b"IEND", b""))
open(os.path.join(x.AGENT_WORK, "no.png"), "w").write("not a picture")

seen, plan, eyes = [], [], {"blind": False}


class Llm(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        pics = [m for m in b["messages"] if x._has_picture(m)]
        seen.append({"model": b["model"], "pics": len(pics), "last": b["messages"][-1], "effort": b.get("reasoning_effort")})
        code = 200
        if b.get("reasoning_effort") and eyes.get("refuse"):
            code, out = 400, {"error": {"message": "Unrecognized request argument supplied: reasoning_effort"}}
        elif b["model"] == "eyes":
            out = {"choices": [{"message": {"role": "assistant", "content": "A blue square."}}]}
        elif eyes["blind"] and pics:
            code, out = 400, {"error": {"message": "this model does not support image input"}}
        elif not b.get("tools"):
            out = {"choices": [{"message": {"role": "assistant", "content": "log"}}]}
        else:
            s = plan.pop(0)
            out = {"choices": [{"message": {"role": "assistant", "content": s} if isinstance(s, str) else {"role": "assistant", "content": "", "tool_calls": [
                {"id": "c%d" % len(plan), "type": "function", "function": {"name": s[0], "arguments": json.dumps(s[1])}}]}}]}
        r = json.dumps(out).encode()
        self.send_response(code)
        self.send_header("Content-Length", str(len(r)))
        self.end_headers()
        self.wfile.write(r)


srv = ThreadingHTTPServer(("127.0.0.1", 0), Llm)
threading.Thread(target=srv.serve_forever, daemon=True).start()
url = "http://127.0.0.1:%d/v1/chat/completions" % srv.server_address[1]


def run(steps, **more):
    plan[:] = steps
    del seen[:]
    t = x._agent_start(dict({"spec": {"url": url, "model": "m"}, "messages": [{"role": "user", "content": "make a game"}]}, **more))
    end = time.time() + 50
    while not x.AGENTS[t]["done"] and time.time() < end:
        time.sleep(0.05)
    ev = x.AGENTS[t]["events"]
    return {"done": x.AGENTS[t]["done"], "left": len(plan), "texts": [e["d"] for e in ev if e["t"] == "text"], "errors": [e["d"] for e in ev if e["t"] == "error"],
            "results": [e["d"] for e in ev if e["t"] == "result"],
            "notes": [s["last"]["content"] for s in seen if isinstance(s["last"].get("content"), str) and s["last"]["content"].startswith("[Game Dev")], "pics": [s["pics"] for s in seen if s["model"] == "m"]}


look, ok = ("view_image", {"path": "p.png", "question": "is it good"}), ("bash", {"command": "echo aura-game test g; echo 'AURA_GAME_OK the test player found no bug'"})
w = lambda n: ("write_file", {"path": x.AGENT_WORK + "/g/main.gd", "content": "extends Node # %d" % n})
out = {"eyes": run([look, look, look, ("read_file", {"path": "p.png"}), ("view_image", {"path": "no.png"}), "I saw it."])}
out["eyes"]["first"] = bool(out["eyes"]["pics"][1] == 1)
eyes["blind"] = True
out["helped"] = run([look, look, "I know it."], spec={"url": url, "model": "m", "backups": [{"url": url, "model": "eyes"}]})
out["alone"] = run([look, look, "I could not look."])
eyes["blind"] = False
# says it is finished at once, then does a round each time it is sent back
out["game"] = run([w(1), "Finished 1", ok, look, "Finished 2", w(2), ok, look, "Finished 3", w(3), ok, look, "Finished 4", "Finished 5"], gamedev=True)
apk = os.path.join(x.AGENT_WORK, "g.apk")
open(apk, "w").write("apk")
out["held"] = run([w(1), ("send_file", {"path": apk}), ok, ("send_file", {"path": apk}), "Which one next?\n\nA) Night\nB) Snow"], gamedev=True)
dark = ("bash", {"command": "echo '[game] six pictures from 20 seconds'; echo 'WARNING: 6 of 6 pictures are mostly black.'"})
bright = ("bash", {"command": "echo '[game] six pictures from 20 seconds'"})
out["dark"] = run([w(1), ok, dark, ("send_file", {"path": apk}), bright, ("send_file", {"path": apk}), "Which one next?\n\nA) Night\nB) Snow"], gamedev=True)
out["plain"] = run([("send_file", {"path": apk}), "Sent"])
run([("game_lesson", {"lesson": "The camera must stay behind the hero."}), "Saved"], gamedev=True)
out["lessons"] = [e["d"] for t in x.AGENTS.values() for e in t["events"] if e["t"] == "game_lesson"]
know = [{"name": n, "description": n, "content": "text of " + n} for n in ("game-maker", "godot-games", "realistic-graphics")]
ask3d = [{"role": "user", "content": "ek 3D game bana do"}]
out["first"] = run([w(1), ("use_skill", {"name": "game-maker"}), w(1), ("use_skill", {"name": "godot-games"}), ("use_skill", {"name": "realistic-graphics"}), w(1), "Which one?\n\nA) Night\nB) Snow"],
                   gamedev=True, skills=know, messages=ask3d)
os.makedirs(os.path.join(d, "bin"), exist_ok=True)
open(os.path.join(d, "bin", "godot"), "w").write("#!/bin/sh\necho 'SCRIPT ERROR: Parse Error: no'\n")
os.chmod(os.path.join(d, "bin", "godot"), 0o755)
os.environ["PATH"] = os.path.join(d, "bin") + os.pathsep + os.environ["PATH"]
out["godot"] = run([("bash", {"command": "godot --headless --quit || echo fine"}), "Done"], killer=True, corecode=True)
out["lazy"] = run([w(1)] + ["Finished"] * 9, gamedev=True)
out["mark"] = run([w(1), "I am packing the game now:", "(nothing left)", ok, look, "Which one next?\n\nA) Night\nB) Snow"], gamedev=True)
out["question"] = run(["Which one do you want?\n\nA) Racing\nB) Jumping\nC) Puzzle"], gamedev=True)
out["chat"] = run(["Hello!"], gamedev=True)
spec = {"url": url, "model": "m", "thinks": True}
run(["Hi"], spec=dict(spec), effort="high")
out["effort"] = {"first": seen[0]["effort"]}
eyes["refuse"] = True
run([look, "Hi"], spec=dict(spec), effort="high")
out["effort"]["refused"] = len([s for s in seen if s["effort"]])
day = '{"error":{"code":429,"message":"You exceeded your current quota. Requests per day, limit: 20","details":[{"quotaId":"GenerateRequestsPerDay","quotaValue":"20"},{"retryDelay":"72385s"}]}}'
minute = '{"error":{"code":429,"message":"You exceeded your current quota. Requests per minute, limit: 5. Please retry in 23.5s."}}'
out["limits"] = [x._explain(429, day), x._used_up(429, minute), x._retry_after(minute), x._used_up(429, day.replace("limit: 20", "limit: 0"))]
g = {"google": {"thought": True}}
told = x._sse_to_message("\n".join("data: " + json.dumps({"choices": [{"delta": d}]}) for d in (
    {"content": "<thought>I pl", "extra_content": g}, {"content": "an.", "extra_content": g}, {"content": "</thought>Here it is."})))["choices"][0]["message"]
out["thoughts"] = [told["reasoning_content"], told["content"]]
# a model that says nothing at all is left after a while
import socket
deaf = socket.socket(); deaf.bind(("127.0.0.1", 0)); deaf.listen(5)
x.SILENT_FOR = 1
t0 = time.time()
try:
    x._stream_post("http://127.0.0.1:%d/" % deaf.getsockname()[1], {}, {"extra_body": {}}, 30)
    out["deaf"] = "answered"
except x.ProviderHTTPError as e:
    out["deaf"] = "%d %s" % (e.code, time.time() - t0 < 10)
u = "http://127.0.0.1:%d/" % deaf.getsockname()[1]
mate = {"down": {}, "events": [], "id": "d"}
x._llm_once, keep = (lambda s, *a: {"choices": [{"message": {"content": "hi"}}]} if s["model"] == "b" else (_ for _ in ()).throw(x.ModelDown("HTTP 504: the model gave no sign of life for 1 seconds", True))), x._llm_once
x._llm_call({"url": u, "model": "a", "backups": [{"url": u, "model": "b"}]}, "", [], mate)
out["rests"] = mate["down"][(u, "a")] - time.time() > 800
x._llm_once = keep
old, new = os.path.join(d, "aura-cfg-old"), os.path.join(d, "aura-cfg-new")
for p in (old, new, os.path.join(d, "mine.txt")):
    open(p, "w").write("k")
os.utime(old, (1, 1))
os.utime(os.path.join(d, "mine.txt"), (1, 1))
x._clear_old_requests()
out["cleared"] = [os.path.exists(p) for p in (old, new, os.path.join(d, "mine.txt"))]
print(json.dumps(out))
