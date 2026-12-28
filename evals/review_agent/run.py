"""python -m evals.review_agent.run dev|test first|second [--out 名字] [--limit n]
first  对全部题跑审题和第一遍切题判断；second  只对被怀疑偏题的跑三种复核，各 2 遍。断了可以接着跑。"""
import argparse, json, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from grader import engine, pipeline, review
H = Path(__file__).parent; ROOT = H.parents[1]
rows = lambda f: [json.loads(l) for l in f.read_text(encoding="utf-8").splitlines()] if f.exists() else []
ARMS = dict(agent=review.review, once=review.ask_again, paragraph=review.by_paragraph)


def main():
    p = argparse.ArgumentParser(); p.add_argument("side"); p.add_argument("stage"); p.add_argument("--out", default=""); p.add_argument("--limit", type=int); p.add_argument("--reps", type=int, default=2); p.add_argument("--arms", default="agent,once,paragraph")
    a = p.parse_args(); C = {c["id"]: c for c in json.loads((H / f"{a.side}.json").read_text(encoding="utf-8"))}
    first = H / f"raw-{a.side}-first.jsonl"; out = first if a.stage == "first" else H / f"raw-{a.side}-second{a.out}.jsonl"
    done = {(r["id"], r.get("arm"), r.get("rep")) for r in rows(out)}
    if a.stage == "first": todo = [(i, None, None) for i in C]
    else: F = {r["id"]: r for r in rows(first) if r["fit"] and r["fit"]["fit"] == "偏离题意"}; todo = [(i, m, k) for k in range(1, a.reps + 1) for i in F for m in a.arms.split(",")]
    if a.stage != "first": todo.sort(key=lambda t: (t[2], C[t[0]]["off"]))
    todo = [t for t in todo if t not in done][:a.limit]; t0 = time.time()
    (ROOT / "runs").mkdir(exist_ok=True)
    with engine.engine(ROOT / "runs" / f"review-{a.side}.log") as client, open(out, "a", encoding="utf-8") as f, ThreadPoolExecutor(4) as pool:
        def job(t):
            i, arm, rep = t; c = C[i]; e = dict(title=c["title"], text=c["text"])
            if arm is None:
                card = pipeline.analyze_topic(client, c["topic"])
                fit, m = pipeline.read_fit(client, c["topic"], card, pipeline.numbered(e, pipeline.split_sentences(e["text"])))
                return dict(id=i, card=card, fit=pipeline.tidy(fit), error=m.get("error"))
            r = ARMS[arm](client.with_seed(rep), c["topic"], None, e)
            return dict(id=i, arm=arm, rep=rep, **r)
        for n, r in enumerate(pool.map(job, todo), 1):
            f.write(json.dumps(r, ensure_ascii=False) + "\n"); f.flush()
            if n % 40 == 0: print(n, "/", len(todo), round(time.time() - t0), "s", flush=True)
    print("done", len(todo), round(time.time() - t0), "s")


if __name__ == "__main__": main()
