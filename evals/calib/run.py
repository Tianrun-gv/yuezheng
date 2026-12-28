"""python -m evals.calib.run calib|test P0[,P1]   只跑打分这一步，存下概率。"""
import json, sys, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from grader import engine, pipeline
from evals.calib.split import load
HERE = Path(__file__).parent; ROOT = HERE.parents[1]


def lenient():
    """P1：同一份代码，只去掉从严的那句。"""
    import types
    src = Path(pipeline.__file__).read_text(encoding="utf-8")
    line = '"空泛、罗列事例不分析、结构松散的是 C。观点清楚但论述平常的是 B。明显出色的才是 A。"'
    assert src.count(line) == 1
    m = types.ModuleType("grader.pipeline_p1"); m.__file__ = pipeline.__file__; m.__package__ = "grader"
    exec(compile(src.replace(line, '""'), "p1", "exec"), m.__dict__)
    return m


def main():
    side, arms = sys.argv[1], sys.argv[2].split(",")
    E, ids = load(), json.loads((HERE / "split.json").read_text(encoding="utf-8"))[side]
    out = HERE / f"raw-{side}.jsonl"
    done = {(r["id"], r["arm"]) for r in map(json.loads, out.read_text(encoding="utf-8").splitlines())} if out.exists() else set()
    mods = dict(P0=pipeline, P1=lenient() if "P1" in arms else None)
    todo = [(i, a) for i in ids for a in arms if (i, a) not in done]
    if len(sys.argv) > 3: todo = todo[:int(sys.argv[3])]
    t0 = time.time()
    with engine.engine(ROOT / "runs" / f"calib-{side}.log") as client, open(out, "a", encoding="utf-8") as f, ThreadPoolExecutor(2) as pool:
        def job(x):
            i, a = x; e = E[i]
            topic = dict(material=f"以《{e['title']}》为题写一篇文章。", requirements="文体不限（诗歌除外），不少于800字。")
            got, metas = mods[a].mark(client, topic, None, dict(title=e["title"], text=e["text"]), False)
            return dict(id=i, arm=a, got=got, errors=[m["error"] for m in metas if "error" in m], version=pipeline.VERSION)
        for n, r in enumerate(pool.map(job, todo), 1):
            f.write(json.dumps(r, ensure_ascii=False) + "\n"); f.flush()
            if n % 40 == 0 or r["errors"]: print(n, "/", len(todo), round(time.time() - t0), "s", r["errors"], flush=True)
    print("done", len(todo), round(time.time() - t0), "s")


if __name__ == "__main__": main()
