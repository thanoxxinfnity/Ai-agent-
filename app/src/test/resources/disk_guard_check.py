# The disk guard of a real exec_server on a "machine" with a limit of 400 MB (a folder of its own): a harmless command runs, one that
# would pass the limit is stopped before it does (also as a background job), package caches go, the user's files stay.
# Prints one JSON line. Usage: python3 disk_guard_check.py <dir with exec_server.py>
import json, os, subprocess, sys, time, urllib.request, socket
d = sys.argv[1]; home = os.path.join(d, "home"); os.makedirs(home)
s = socket.socket(); s.bind(("127.0.0.1", 0)); port = s.getsockname()[1]; s.close()
def big(path, mb):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        for _ in range(mb): f.write(b"\1" * 1048576)
big(home + "/.npm/_cacache/a", 60); big(home + "/my/holiday.zip", 60)
env = dict(os.environ, HOME=home, AURA_PORT=str(port), AURA_HOST="127.0.0.1", AURA_DISK_ENV=os.path.join(d, "environ"), AURA_DISK_ROOT=home, AURA_DISK_LOW="200", AURA_DISK_STOP="60", AURA_DISK_EVERY="0.2")
# the limit is known only to the machine's first process, as on a real rented one
open(os.path.join(d, "environ"), "wb").write(b"TERM=x\0SERVER_DISK=400\0A=b")
for k in ("AURA_USER", "AURA_PASS", "AURA_DISK_MB", "SERVER_DISK"): env.pop(k, None)
p = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, cwd=d, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
def call(path, data=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (port, path), None if data is None else json.dumps(data).encode(), {"Content-Type": "application/json"})
    return json.load(urllib.request.urlopen(r, timeout=30))
def job(cmd):
    j = call("/exec_start", {"cmd": cmd, "timeout": 60})["job_id"]
    for _ in range(300):
        r = call("/exec_poll?job=%s&offset=0" % j)
        if r["done"]: return r
        time.sleep(0.1)
out = {}
try:
    for _ in range(100):
        try:
            if call("/health").get("disk"): break
        except Exception: pass
        time.sleep(0.1)
    out["health"] = call("/health")["disk"]
    out["small"] = job("echo fine")["output"].strip()
    r = job("mkdir -p ~/w; for i in $(seq 100); do head -c 10485760 /dev/urandom > ~/w/f$i; sync ~/w/f$i; sleep 0.05; done; echo finished")
    out["exit"], out["said"] = r["exit"], r["output"]
    out["used_after"] = int(subprocess.check_output(["du", "-sm", home]).split()[0])
    out["cache"] = os.path.exists(home + "/.npm/_cacache"); out["mine"] = os.path.exists(home + "/my/holiday.zip")
    out["alive"] = bool(call("/health")["ok"])
finally:
    p.kill()
# the texts for the AI, with space low and with none of it known
os.environ.update(env); os.environ["HOME"] = home; sys.path.insert(0, d); sys.argv = ["x"]
import exec_server as e
e._disk_measure()
out["start"], out["after"] = e._disk_note(True), e._disk_note()
print(json.dumps(out))
