"""把记录下来的模型回答喂给 grader 里的正式代码，核对它和测试时的 combo 是同一套规则。不需要显卡。"""
from grader import pipeline
from evals.fit_fix.run import H, ROOT, cases, rows
for side in ("dev", "test"):
    C = {c["id"]: c for c in cases(side)}; now, no, pr = {}, {}, {}
    for r in rows(ROOT / f"evals/review_agent/raw-{side}-first.jsonl"): now[r["id"]] = r["fit"]
    for r in rows(H / f"raw-{side}.jsonl"): (now if r["arm"] == "now" else no if r["arm"] == "nocard" else {})[r["id"]] = r["fit"]
    for r in rows(H / f"prob-{side}.jsonl"): pr[r["id"], r["sub"]] = r["p"]

    class Tape:
        def __init__(self, i): self.i = i
        def chat(self, m, schema, max_tokens=0): return dict((now if "【审题】" in m[0]["content"] else no)[self.i]), {}
        def choose(self, m, letters):
            p = pr[self.i, "这篇主体在谈" in m[1]["content"]]
            return (dict(A=p, B=1 - p) if "A. 在写另一件事" in m[0]["content"] else dict(A=1 - p, B=p)), {}
    hit = {i: pipeline.judge_fit(Tape(i), c["topic"], dict(core="", on_topic=[], off_topic=[]), dict(title=c["title"], text=c["text"]), "")[0]["off"] for i, c in C.items()}
    for short in (True, False):
        g = [i for i in C if (len(C[i]["topic"]["material"]) <= pipeline.SHORT_TOPIC) == short]
        for name, f in (("现在", lambda i: hit[i]), ("原来", lambda i: now[i]["fit"] == "偏离题意")):
            print(side, "只有标题" if short else "有材料", name, "抓出", sum(f(i) for i in g if C[i]["off"]), "/", sum(C[i]["off"] for i in g), "误报", sum(f(i) for i in g if not C[i]["off"]), "/", sum(not C[i]["off"] for i in g))
