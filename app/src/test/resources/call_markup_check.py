# What the sandbox makes of calls written as text: python3 call_markup_check.py <dir with exec_server.py> <call_markup.json>
import json, sys, tempfile
sys.path.insert(0, sys.argv[1])
import exec_server as ex
fn = lambda n, **p: {"type": "function", "function": {"name": n, "parameters": {"type": "object", "properties": {k: {"type": v} for k, v in p.items()}}}}
tools = [fn("bash", command="string", timeout="integer"), fn("write_file", path="string", content="string")]
out = []
for c in json.load(open(sys.argv[2], encoding="utf-8")):
    r = ex._use_text_calls({"choices": [{"message": {"role": "assistant", "content": c["text"]}, "finish_reason": "stop"}]}, tools)["choices"][0]["message"]
    out.append({"shown": ex._split_think(c["text"])[0], "calls": [{"name": x["function"]["name"], "args": json.loads(x["function"]["arguments"])} for x in r.get("tool_calls") or []]})

# a whole task: a complete call runs and the work goes on, a cut-off one is sent back, and no markup reaches the phone
B = "<\uff5cDSML\uff5c"
E = "</\uff5cDSML\uff5c"
answers = ["Starting.\n" + B + 'calls>\n' + B + 'invoke name="bash">\n' + B + 'parameter name="command" string="true">echo made-$((40+2))' + E + "parameter>\n" + E + "invoke>\n" + E + "calls>",
           "Next.\n" + B + 'calls>\n' + B + 'invoke name="bash">\n' + B + 'parameter name="command" string="true">echo ha', "All done."]
asked = []
def fake(url, headers, payload, task):
    if "tools" not in payload:   # the summary after the task
        return json.dumps({"choices": [{"message": {"role": "assistant", "content": "**Goal** test"}}]})
    asked.append(json.loads(json.dumps(payload["messages"])))
    n = len(asked) - 1
    return "data: " + json.dumps({"choices": [{"delta": {"content": answers[n]}, "finish_reason": "length" if n == 1 else "stop"}]}) + "\n\ndata: [DONE]\n"
ex._model_post = fake
import time
tid = ex._agent_start({"spec": {"url": "http://model.test/chat/completions", "model": "m"}, "chat": "c1", "messages": [{"role": "user", "content": "go"}]})
t, t0 = ex.AGENTS[tid], time.time()
while not t["done"] and time.time() - t0 < 40:
    time.sleep(0.1)
print(json.dumps({"cases": out, "events": t["events"], "asked": asked, "done": bool(t.get("done"))}))
