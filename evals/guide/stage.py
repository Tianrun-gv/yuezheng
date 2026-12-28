"""学生想到哪一步：在练习句上拟合权重，做交叉验证，列出判错的。
  python -m evals.guide.stage"""
import hashlib, json, sys
from concurrent.futures import ThreadPoolExecutor

import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold, cross_val_predict

from evals.guide.run import HERE, ROOT, load, topic
from grader import engine
from guide import agent


def rows():
    out = [line.split("|") for line in (HERE / "stage.txt").read_text(encoding="utf-8").splitlines() if not line.startswith("//")]
    return [(k, t, s.split("/")) for k, t, s in out] + [(x["kind"], x["topic"], [m["text"] for m in x["messages"] if m["who"] == "student"]) for f in ("dev6", "dev7", "dev8") for x in load(f) if x["kind"] in agent.STAGES.values()]


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    todo = rows()
    asks = hashlib.sha256((agent._ASK_EVENT + agent._ASK_VIEW + agent._ASK_STEP).encode()).hexdigest()[:12]
    cache = ROOT / "runs" / f"stage-{asks}.json"
    got = json.loads(cache.read_text(encoding="utf-8")) if cache.exists() else {}
    name = lambda r: f"{r[1]}|{'/'.join(r[2])}"
    left = [r for r in todo if name(r) not in got]
    if left:
        with engine.engine(ROOT / "runs/stage.log") as client, ThreadPoolExecutor(4) as pool:
            got.update(zip(map(name, left), pool.map(lambda r: agent.stage_features(client, topic(r[1]), r[2])[0], left)))
        cache.write_text(json.dumps(got, ensure_ascii=False), encoding="utf-8")
    X = np.array([got[name(r)] for r in todo])
    hit, weights = [], {}
    for key, ks in (("W_EVENT", "事都有"), ("W_VIEW", "看法都有")):
        y = np.array([r[0] in ks for r in todo])
        model = LogisticRegression(C=0.1, max_iter=2000, class_weight="balanced")
        hit.append(cross_val_predict(model, X, y, cv=StratifiedKFold(10, shuffle=True, random_state=1)))
        print(key, "交叉验证判对", int((hit[-1] == y).sum()), "/", len(y))
        model.fit(X, y)
        weights[key] = tuple(round(float(v), 3) for v in (model.intercept_[0], *model.coef_[0]))
    guess = [agent.STAGES[int(a), int(b)] for a, b in zip(*hit)]
    for r, g in zip(todo, guess):
        if r[0] != g:
            print(f"  应为 {r[0]}，判成 {g}：{' / '.join(r[2])}")
    print("四类判对", sum(r[0] == g for r, g in zip(todo, guess)), "/", len(todo))
    for k, v in weights.items():
        print(k, "=", v)


if __name__ == "__main__":
    main()
