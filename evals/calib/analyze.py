"""python -m evals.calib.analyze calib | test   只用标准统计，不碰模型。"""
import json, random, statistics as st, sys
from pathlib import Path
from evals.calib.split import load
HERE = Path(__file__).parent; DIMS = ("内容", "表达", "发展等级")


def ranks(x):
    o = sorted(range(len(x)), key=x.__getitem__); r = [0.0] * len(x); i = 0
    while i < len(o):
        j = i
        while j + 1 < len(o) and x[o[j + 1]] == x[o[i]]: j += 1
        for k in o[i:j + 1]: r[k] = (i + j) / 2
        i = j + 1
    return r


def corr(x, y):
    a, b = st.mean(x), st.mean(y); u = sum((p - a) ** 2 for p in x) * sum((q - b) ** 2 for q in y)
    return sum((p - a) * (q - b) for p, q in zip(x, y)) / u ** 0.5 if u else 0.0


rho = lambda x, y: corr(ranks(x), ranks(y))
mae = lambda p, y: st.mean(abs(a - b) for a, b in zip(p, y))


def boot(f, x, y, n=2000):
    r, out = random.Random(1), []
    for _ in range(n):
        k = [r.randrange(len(x)) for _ in x]; out.append(f([x[i] for i in k], [y[i] for i in k]))
    out.sort(); return [round(out[int(n * .025)], 2), round(out[int(n * .975)], 2)]


def pairs(p, y, gap=6):
    ok = tot = 0
    for i in range(len(y)):
        for j in range(i):
            if abs(y[i] - y[j]) >= gap: tot += 1; ok += (p[i] - p[j]) * (y[i] - y[j]) > 0
    return round(ok / tot, 3), tot


def data(side, arm, name=None):
    E = load(); rows = [json.loads(l) for l in open(HERE / (name or f"raw-{side}.jsonl"), encoding="utf-8")]
    rows = [r for r in rows if r["arm"] == arm]; bad = [r["id"] for r in rows if not r["got"]]
    rows = [r for r in rows if r["got"]]
    return [r["id"] for r in rows], [sum(r["got"][d]["value"] for d in DIMS) for r in rows], [E[r["id"]]["score"] * .6 for r in rows], [len(E[r["id"]]["text"]) for r in rows], bad


def report(side, arm, fit=None):
    ids, x, y, n, bad = data(side, arm)
    b = min(2, max(.5, st.pstdev(y) / st.pstdev(x))); a = st.mean(y) - b * st.mean(x)
    if fit: a, b = fit["a"], fit["b"]
    c = [min(60, max(0, a + b * v)) for v in x]; m = fit["mean"] if fit else st.mean(y)
    out = dict(arm=arm, n=len(ids), failed=bad, raw_mean=round(st.mean(x), 1), raw_sd=round(st.pstdev(x), 1), raw_range=[round(min(x), 1), round(max(x), 1)], human_mean=round(st.mean(y), 1), human_sd=round(st.pstdev(y), 1),
               a=round(a, 3), b=round(b, 3), rho=round(rho(x, y), 3), rho_ci=boot(rho, x, y), rho_len=round(rho(n, y), 3),
               mae_before=round(mae(x, y), 2), mae_after=round(mae(c, y), 2), mae_after_ci=boot(mae, c, y), mae_constant=round(mae([m] * len(y), y), 2),
               bias_before=round(st.mean(x) - st.mean(y), 1), bias_after=round(st.mean(c) - st.mean(y), 1), pairs=pairs(x, y), mean=round(st.mean(y), 2))
    print(json.dumps(out, ensure_ascii=False)); return out


if __name__ == "__main__":
    if sys.argv[1] == "calib":
        R = {a: report("calib", a) for a in ("P0", "P1")}
        arm = "P1" if R["P1"]["rho"] - R["P0"]["rho"] >= .03 else "P0"
        (HERE / "fit.json").write_text(json.dumps(dict(arm=arm, a=R[arm]["a"], b=R[arm]["b"], mean=R[arm]["mean"]), ensure_ascii=False), encoding="utf-8")
        print("选用", arm)
    else:
        fit = json.loads((HERE / "fit.json").read_text(encoding="utf-8"))
        (HERE / "test-report.json").write_text(json.dumps(report("test", fit["arm"], fit), ensure_ascii=False, indent=1), encoding="utf-8")
