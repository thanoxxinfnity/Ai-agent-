# How the sandbox treats a menu of choices: python3 ask_menu_check.py <dir with exec_server.py> <ask_menu.json>
import json, sys, time
sys.path.insert(0, sys.argv[1])
import exec_server as ex
out = []
for c in json.load(open(sys.argv[2], encoding="utf-8")):
    m = ex._ask_menu(c["text"])
    out.append({"options": len(m["options"]), "best": m["best"].index(True) if any(m["best"]) else -1, "own": m["own"], "before": m["before"]} if m else {"options": 0})

call = lambda n, **a: {"tool_calls": [{"index": 0, "id": "c%d" % len(asked), "function": {"name": n, "arguments": json.dumps(a)}}]}
def task(answers):
    asked.clear()
    def fake(url, headers, payload, t):
        if "tools" not in payload:
            return json.dumps({"choices": [{"message": {"role": "assistant", "content": "**Goal** test"}}]})
        asked.append(json.loads(json.dumps(payload["messages"])))
        return "data: " + json.dumps({"choices": [{"delta": answers[len(asked) - 1](), "finish_reason": "stop"}]}) + "\n\ndata: [DONE]\n"
    ex._model_post = fake
    tid = ex._agent_start({"spec": {"url": "http://model.test/chat/completions", "model": "m"}, "chat": "c1", "messages": [{"role": "user", "content": "go"}]})
    t, t0 = ex.AGENTS[tid], time.time()
    while not t["done"] and time.time() - t0 < 40:
        time.sleep(0.05)
    return {"events": t["events"], "asked": list(asked), "done": bool(t.get("done"))}
asked = []
say = lambda s: (lambda: {"content": s})
menu = "The page is up.\n\nWhich one next?\nA) Check it on a phone (recommended)\nB) Stop here"
work = lambda: call("bash", command="echo made-it")
print(json.dumps({"cases": out,
    "goes_on": task([work, say(menu), work, say("Checked and finished.")]),
    "twice_at_most": task([work, say(menu), say(menu), say(menu)]),
    "no_work": task([say(menu)]),
    "theirs": task([work, say("Which?\nA) Delete the old database\nB) Keep it")]),
    "card": task([lambda: call("ask_user", question="Go on?", options=["Yes", "No"]), lambda: call("ask_user", question="Which account?", options=["Home", "Work"], why="personal")])}))
