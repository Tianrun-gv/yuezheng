"""python -B -m evals.recheck.run dev|test 输出.json"""
import json, sys
from collections import Counter
from pathlib import Path
from grader import engine, recheck
from .cases import ROOT, build
from grader.recheck import STATES


def report(rows):
    table = Counter((r["want"], r["got"]) for r in rows)
    print("答案＼判断", *STATES, "没有回答", sep="\t")
    for w in STATES:
        print(w, *[table[w, g] for g in STATES], table[w, None], sep="\t")
    n = len(rows)
    print(f"一致 {sum(r['want'] == r['got'] for r in rows)}/{n}；没解决却说改好了 {sum(r['want'] != '改好了' and r['got'] == '改好了' for r in rows)}")


def main(split, out):
    rows = []
    with engine.engine(ROOT / "runs" / "engine-recheck.log") as client:
        for name, old, new, advice, want in build(split):
            r = recheck.recheck(client, old, new, advice)
            for i, (a, w, g) in enumerate(zip(advice, want, r["items"])):
                rows.append(dict(case=name, i=i, want=w, got=g["state"], sure=g.get("sure"), picked=[recheck.show((c["before"], c["after"])) for c in g["changes"]], problem=a["problem"], seconds=r["seconds"]))
    Path(out).write_text(json.dumps(rows, ensure_ascii=False, indent=1), "utf-8")
    for r in rows:
        if r["want"] != r["got"]:
            print(r["case"], r["i"], r["want"], "→", r["got"], r["sure"], r["problem"][:28], "|", [p[:60] for p in r["picked"]])
    report(rows)
    s = [r["seconds"] for r in rows]
    print("每篇秒数 平均", round(sum(s) / len(s), 1), "最长", max(s))


if __name__ == "__main__":
    main(*sys.argv[1:])
