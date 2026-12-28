"""python -m evals.fit_fix.report dev|test|old"""
import sys
from evals.fit_fix.run import H, ROOT, cases, rows
side = sys.argv[1]; C = {c["id"]: c for c in cases(side)}; V = {}
if side != "old":  # 上次已经跑过的 now
    for r in rows(ROOT / f"evals/review_agent/raw-{side}-first.jsonl"):
        if r["id"] in C: V[r["id"], "now", 1] = r["fit"]
for r in rows(H / f"raw-{side}.jsonl"): V[r["id"], r["arm"], r["rep"]] = r["fit"]
bad = {k: bool(v) and v["fit"] == "偏离题意" for k, v in V.items()}
for i, a, k in list(bad):
    if a == "wide" and (i, "now", k) in bad: bad[i, "both", k] = bad[i, a, k] and bad[i, "now", k]
L = {"符合题意": 0, "基本符合题意": 1, "偏离题意": 2}
got = {}
for r in rows(H / f"prob-{side}.jsonl"): got.setdefault((r["id"], r["rep"]), []).append(r["p"])
prob = {k: sum(v) / 2 for k, v in got.items() if len(v) == 2 and None not in v}
for (i, a, k) in list(bad):
    if a == "nocard" and (i, k) in prob and V.get((i, "now", k)) and V[i, a, k]:
        bad[i, "combo", k] = L[V[i, a, k]["fit"]] + L[V[i, "now", k]["fit"]] >= 3 and prob[i, k] > .55
for a in ("now", "nocard", "wide", "both", "combo"):
    ks = [k for k in bad if k[1] == a]
    if ks: print(a, {kind: f"{sum(bad[k] for k in g)}/{len(g)}" for kind in ("own", "swap", "wrap") if (g := [k for k in ks if C[k[0]]["kind"] == kind])}, "真偏", f"{sum(bad[k] for k in ks if C[k[0]]['off'])}/{sum(C[k[0]]['off'] for k in ks)}", "误报", f"{sum(bad[k] for k in ks if not C[k[0]]['off'])}/{sum(not C[k[0]]['off'] for k in ks)}", "失败", sum(V.get(k, 1) is None for k in ks))
