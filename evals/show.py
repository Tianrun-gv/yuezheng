"""python -m evals.show 运行目录…   逐篇打印评分，调试用"""
import json, sys
from pathlib import Path
sys.stdout.reconfigure(encoding="utf-8")
for d in sys.argv[1:]:
    for l in open(Path(d) / "rows.jsonl", encoding="utf-8"):
        r = json.loads(l); x = r["result"]
        if r["arm"] == "thesis":
            print("##", r["arm"], r["id"], x.get("scores"), x.get("deduct"), x.get("stated"), x.get("error"), x["seconds"]); continue
        print("##", r["arm"], r["id"], x["status"], x["total"], x["seconds"], [k["code"] for k in x["flags"]], [t["wrong"] + ">" + t["right"] for t in x["typos"]], "| 真错字", [t["wrong"] for t in r["truth"]["typos"]])
        if x.get("fit"): print("  切题", x["fit"]["fit"], "|", x["fit"]["subject"], "|", x["fit"]["relation"])
        for k, v in (x["items"] or {}).items(): print("  ", k, v["score"], [(m["score"], m["reason"]) for m in v["markers"]])
