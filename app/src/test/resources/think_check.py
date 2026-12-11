# Prints the window-mode split of a saved model reply: python3 think_check.py <dir with exec_server.py> <reply.txt>
import json, sys
sys.path.insert(0, sys.argv[1])
import exec_server as ex
text = open(sys.argv[2], encoding="utf-8").read()
a, t = ex._split_think(text)
print(json.dumps({"answer": a, "think": t, "faked": ex._faked(text)}))
