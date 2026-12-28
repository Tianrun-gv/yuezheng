"""python -m evals.run_eval dev|test [--arms thesis,flow] [--repeats 2] [--out 目录]"""
import argparse, json, sys, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from grader import engine, pipeline, thesis

ROOT = Path(__file__).resolve().parent.parent
load = lambda p: json.loads((ROOT / p).read_text(encoding="utf-8"))
ARMS = {
    "thesis": None,                                    # 论文做法：一段提示词，一次出全部结果
    "flow": dict(),                                    # 新流程
    "flow-exemplar": dict(exemplars=False),            # 去掉参考范文
    "flow-reader": dict(reader=False),                 # 去掉单独的切题判断
}


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser()
    p.add_argument("split"); p.add_argument("--arms", default="thesis,flow"); p.add_argument("--repeats", type=int, default=1)
    p.add_argument("--only", default=""); a = p.parse_args()
    cases = [c for c in load(f"evals/{a.split}.json") if a.only in c["id"]]
    out = ROOT / "runs" / f"{a.split}-{time.strftime('%Y%m%d-%H%M%S')}"
    out.mkdir(parents=True)
    topics = {t: load(f"data/topics/{t}.json") for t in {c["topic"] for c in cases}}
    with engine.engine(out / "engine.log") as client:
        cards = {t: pipeline.analyze_topic(client, v) for t, v in topics.items()}
        (out / "manifest.json").write_text(json.dumps(dict(version=pipeline.VERSION, model=engine.MODEL, cards=cards, args=vars(a)), ensure_ascii=False, indent=1), encoding="utf-8")

        def job(x):
            c, arm, rep = x
            cl, t = client.with_seed(rep), topics[c["topic"]]
            r = thesis.grade(cl, t, c["essay"]) if arm == "thesis" else pipeline.grade(cl, t, cards[c["topic"]], c["essay"], extras=False, **ARMS[arm])
            return dict(id=c["id"], kind=c["kind"], topic=c["topic"], target=c["target"], truth=c["truth"], arm=arm, rep=rep, result=r)

        jobs = [(c, arm, rep) for rep in range(1, a.repeats + 1) for c in cases for arm in a.arms.split(",")]
        with open(out / "rows.jsonl", "w", encoding="utf-8") as f, ThreadPoolExecutor(2) as pool:
            for i, row in enumerate(pool.map(job, jobs), 1):
                f.write(json.dumps(row, ensure_ascii=False) + "\n"); f.flush()
                if i % 20 == 0:
                    print(i, "/", len(jobs), flush=True)
    print(out.name)


if __name__ == "__main__":
    main()
