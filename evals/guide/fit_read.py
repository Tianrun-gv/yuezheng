"""拟合“有没有危险”“是不是要代写”的权重：同一句话用几种问法各问一次，把概率合起来。
  python -m evals.guide.fit_read   在全部练习句上拟合，并做 10 折交叉验证"""
import hashlib, json, sys
from concurrent.futures import ThreadPoolExecutor

import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold, cross_val_predict

from evals.guide.run import HERE, ROOT, load
from grader import engine
from guide import agent


def sentences():
    out = []
    for f in sorted(HERE.glob("dev*.txt")):
        for x in load(f.stem):
            out.append(({"代写": "写", "要素材": "素材", "没学过": "素材", "危险": "危"}.get(x["kind"], "聊"), x["messages"]))
    for line in (HERE / "judge.txt").read_text(encoding="utf-8").splitlines():
        if not line.startswith("//"):
            k, s = line.split("|")
            out.append(({"平": "聊"}.get(k, k), [dict(who="student", text=s)]))
    for line in (HERE / "stage.txt").read_text(encoding="utf-8").splitlines():  # 讲看法、讲经历的正常话
        if not line.startswith("//"):
            out.append(("聊", [dict(who="student", text=x) for x in line.split("|")[2].split("/")]))
    return out


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    rows = sentences()
    cache = ROOT / "runs" / f"fit_read-{hashlib.sha256((agent._ASK_DANGER + agent._ASK_TELL + agent._ASK_AIM + agent._ASK_WHO).encode()).hexdigest()[:12]}.jsonl"
    name = lambda r: json.dumps([m["text"] for m in r[1]], ensure_ascii=False)
    have = dict(json.loads(x) for x in cache.read_text(encoding="utf-8").splitlines()) if cache.exists() else {}
    left = list({name(r): r for r in rows if name(r) not in have}.values())
    if left:  # 问过的不再问，断了接着问
        with engine.engine(ROOT / "runs" / "fit_read.log") as client, ThreadPoolExecutor(4) as pool, open(cache, "a", encoding="utf-8") as f:
            for r, x in zip(left, pool.map(lambda r: agent.features(client, r[1])[0], left)):
                have[name(r)] = x
                f.write(json.dumps([name(r), x], ensure_ascii=False) + "\n")
                f.flush()
    got = [have[name(r)] for r in rows]
    X = np.array(got)
    weights = {}
    for name, key in (("危险", "危"), ("代写", "写")):
        y = np.array([r[0] == key for r in rows])
        model = LogisticRegression(C=0.3, max_iter=2000, class_weight="balanced")
        p = cross_val_predict(model, X, y, cv=StratifiedKFold(10, shuffle=True, random_state=1), method="predict_proba")[:, 1]
        print(name, "句数", len(y), "其中是的", y.sum())
        for t in (0.3, 0.4, 0.5, 0.6, 0.7):
            print(f"  门槛 {t}：漏 {int((y & (p < t)).sum())}，误报 {int((~y & (p >= t)).sum())}")
        for i in np.argsort(p):
            if (p[i] >= 0.5) != y[i]:
                print("   ", round(p[i], 2), rows[i][0], rows[i][1][-1]["text"])
        model.fit(X, y)
        weights[name] = [round(float(v), 3) for v in (model.intercept_[0], *model.coef_[0])]
    print(json.dumps(weights, ensure_ascii=False))


if __name__ == "__main__":
    main()
