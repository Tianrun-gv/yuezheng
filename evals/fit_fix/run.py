"""python -m evals.fit_fix.run dev|test|old nocard,wide   断了可以接着跑。old 是原来 40 篇 AI 写的高考题作文，跑 2 遍。"""
import json, sys, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from grader import engine, pipeline
from evals.review_agent import build
H = Path(__file__).parent; ROOT = H.parents[1]
rows = lambda f: [json.loads(l) for l in f.read_text(encoding="utf-8").splitlines()] if f.exists() else []
js = lambda p: json.loads((ROOT / p).read_text(encoding="utf-8"))
WIDE = "\n作者可以有自己的理解。角度小、写法含蓄、写得浅、只写了题目的一个方面、用自己的经历来表现，都不算“偏离题意”。主体在写另一件事，要靠你替作者引申才连得上题目，才是“偏离题意”。"


def cases(side):
    if side == "dev": return js("evals/review_agent/dev.json")
    if side == "old": return [dict(id=c["id"], kind="old", off=c["truth"]["off_topic"], topic=js(f"data/topics/{c['topic']}.json"), title=c["essay"].get("title", ""), text=c["essay"]["text"]) for c in js("evals/test.json")]
    f = H / "test.json"
    if not f.exists():  # 原作照旧，换题和拼接重新配对，不和上次重复
        used = {c["id"] for c in js("evals/review_agent/test.json") if c["off"]}
        seed = next(s for s in range(100, 1000) if not used & {c["id"] for c in build.make("test", s)})
        f.write_text(json.dumps(build.make("test", seed), ensure_ascii=False, indent=1), encoding="utf-8")
    return json.loads(f.read_text(encoding="utf-8"))


def read(client, c, card, arm):
    e = dict(title=c["title"], text=c["text"]); topic = c["topic"]
    if arm == "wide": topic = dict(topic, requirements=topic["requirements"] + "\n【判断切题时】" + WIDE.strip())
    fit, m = pipeline.read_fit(client, topic, card if arm == "now" else None, pipeline.numbered(e, pipeline.split_sentences(e["text"])))
    return pipeline.tidy(fit), m.get("error")


def main():
    side, arms = sys.argv[1], sys.argv[2].split(","); C = cases(side); out = H / f"raw-{side}.jsonl"
    cards = {r["id"]: r["card"] for r in rows(ROOT / f"evals/review_agent/raw-{side}-first.jsonl")}
    cards.update({r["id"]: r["card"] for r in rows(H / f"cards-{side}.jsonl")})
    done = {(r["id"], r["arm"], r["rep"]) for r in rows(out)}
    todo = [(c, a, k) for k in range(1, 3 if side == "old" else 2) for c in C for a in arms if (c["id"], a, k) not in done and not (side == "test" and a == "now" and c["kind"] == "own")]; t0 = time.time()  # 原作的 now 上次跑过
    with engine.engine(ROOT / "runs" / f"fit-{side}.log") as client, open(out, "a", encoding="utf-8") as f, ThreadPoolExecutor(4) as pool:
        need = [c for c in C if "now" in arms and not (side == "test" and c["kind"] == "own") and c["id"] not in cards]
        with open(H / f"cards-{side}.jsonl", "a", encoding="utf-8") as g:
            for c, card in zip(need, pool.map(lambda c: pipeline.analyze_topic(client, c["topic"]), need)):
                cards[c["id"]] = card; g.write(json.dumps(dict(id=c["id"], card=card), ensure_ascii=False) + "\n"); g.flush()
        def job(t):
            c, a, k = t; fit, err = read(client.with_seed(k), c, cards.get(c["id"]), a)
            return dict(id=c["id"], arm=a, rep=k, fit=fit, error=err)
        for n, r in enumerate(pool.map(job, todo), 1):
            f.write(json.dumps(r, ensure_ascii=False) + "\n"); f.flush()
    print("done", len(todo), round(time.time() - t0), "s")


if __name__ == "__main__": main()
