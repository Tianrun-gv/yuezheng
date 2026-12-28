"""python -m evals.review_agent.report dev|test [后缀]"""
import json, sys
from collections import Counter
from evals.review_agent.run import H, rows
side, suf = sys.argv[1], (sys.argv[2] if len(sys.argv) > 2 else "")
C = {c["id"]: c for c in json.loads((H / f"{side}.json").read_text(encoding="utf-8"))}
F = rows(H / f"raw-{side}-first.jsonl")
print("第一遍", {k: dict(Counter((r["fit"] or {}).get("fit", "失败") for r in F if C[r["id"]]["kind"] == k)) for k in ("own", "swap", "wrap")})
S, R = {}, {}
for r in rows(H / f"raw-{side}-second{suf}.jsonl"): S.setdefault(r["arm"], []).append(r)
flagged = [r["id"] for r in F if r["fit"] and r["fit"]["fit"] == "偏离题意"]
print("被怀疑", len(flagged), "其中真偏", sum(C[i]["off"] for i in flagged))
for arm, rs in S.items():
    off, own = [r for r in rs if C[r["id"]]["off"]], [r for r in rs if not C[r["id"]]["off"]]
    want = lambda r: r["verdict"] == ("偏题" if C[r["id"]]["off"] else "不偏题")
    by = {}
    for r in rs: by.setdefault(r["id"], []).append(r["verdict"])
    R[arm] = dict(n=len(rs), right=sum(map(want, rs)), missed=[sum(r["verdict"] == "不偏题" for r in off), len(off)], cleared=[sum(r["verdict"] == "不偏题" for r in own), len(own)],
                  unsure=sum(r["verdict"] == "拿不准" for r in rs), stable=[sum(len(set(v)) == 1 for v in by.values()), len(by)], calls=round(sum(r["calls"] for r in rs) / len(rs), 1), seconds=round(sum(r["seconds"] for r in rs) / len(rs), 1))
    print(arm, R[arm])
if side == "test": (H / "test-report.json").write_text(json.dumps(R, ensure_ascii=False, indent=1), encoding="utf-8")
