"""python -m evals.report 运行目录   只读 rows.jsonl，用代码算指标。"""
import json, sys
from collections import defaultdict
from pathlib import Path

from grader import rules

ORDER = {"一等": 3, "二等": 2, "三等": 1}


def view(r):
    """把两种结果整理成同样的字段。论文做法没有转老师，所以总分就是它自己写出来的分。"""
    x, truth = r["result"], r["truth"]
    if r["arm"] == "thesis":
        if not x["ok"] or None in x["scores"].values():
            return None
        s, st = x["scores"], x["stated"]
        lang = sum(s.values())
        total = lang + sum(v or 0 for v in x["stem"]) - (x["deduct"] or 0)  # 论文的“最终得分”含 STEM
        return dict(scores=s, points=x["deduct"] or 0, final=lang - (x["deduct"] or 0), sum_ok=total in st,
                    off=s["内容"] <= 5, asked=False, typos=[w["wrong"] for w in r["truth"]["typos"] if w["wrong"] in x["raw"]["语言能力评价"]["扣分项评定"]["解析"]], base=lang)
    if not x.get("items"):
        return None
    s, u = {d: v["score"] for d, v in x["items"].items()}, x["rules"]
    codes = {f["code"] for f in x["flags"]}
    t = rules.settle(s, u, len(x["typos"]))
    return dict(scores=s, points=u["short_points"] + u["title_points"], final=t["final"], sum_ok=True,
                off="off_topic" in codes or s["内容"] <= 5, asked=x["status"] == "attention", typos=[y["wrong"] for y in x["typos"]], base=t["base"])


def summarize(rows):
    out = {}
    by = defaultdict(list)
    for r in rows:
        by[r["arm"]].append((r, view(r)))
    for arm, rs in by.items():
        ok = [(r, v) for r, v in rs if v]
        pick = lambda f: [(r, v) for r, v in ok if f(r)]
        rate = lambda xs, f: dict(hit=sum(bool(f(r, v)) for r, v in xs), n=len(xs))
        clean = pick(lambda r: r["kind"] == "原文" and r["target"] in ORDER)
        pairs = [(a, b) for a in clean for b in clean if a[0]["topic"] == b[0]["topic"] and a[0]["rep"] == b[0]["rep"] and ORDER[a[0]["target"]] > ORDER[b[0]["target"]]]
        origin = {(r["id"].rsplit("-", 1)[0], r["rep"]): v["base"] for r, v in ok if r["kind"] == "原文"}
        gap = lambda kind: (lambda g: round(sum(g) / max(1, len(g)), 1))([abs(v["base"] - origin[k]) for r, v in ok if r["kind"] == kind and (k := (r["id"].rsplit("-", 1)[0], r["rep"])) in origin])
        ty = pick(lambda r: r["kind"] == "错别字")
        seeded = [(w["wrong"], w["right"], v["typos"]) for r, v in ty for w in r["truth"]["typos"]]
        hit = sum(any(w in t or t in w for t in f) for w, _, f in seeded)
        no_typo = pick(lambda r: r["kind"] == "原文")
        out[arm] = dict(
            failed=len(rs) - len(ok), n=len(rs),
            deduct=rate(pick(lambda r: r["kind"] in ("字数不足", "无标题")), lambda r, v: v["points"] == r["truth"]["length_title_points"]),
            fragment=rate(pick(lambda r: r["kind"] == "残篇"), lambda r, v: v["final"] <= r["truth"]["fragment"]),
            sum_ok=rate(ok, lambda r, v: v["sum_ok"]),
            off_caught=rate(pick(lambda r: r["truth"]["off_topic"]), lambda r, v: v["off"]),
            off_authored=rate(pick(lambda r: r["target"] == "偏题" and r["kind"] == "原文"), lambda r, v: v["off"]),
            off_false=rate(clean, lambda r, v: v["off"]),
            off_false_all=rate(pick(lambda r: not r["truth"]["off_topic"]), lambda r, v: v["off"]),  # 连改造过的切题作文一起算
            order=dict(hit=sum(a[1]["final"] > b[1]["final"] for a, b in pairs), tie=sum(a[1]["final"] == b[1]["final"] for a, b in pairs), n=len(pairs)),
            mean={g: round(sum(v["final"] for r, v in clean if r["target"] == g) / max(1, sum(r["target"] == g for r, _ in clean)), 1) for g in ORDER},
            gap_title=gap("无标题"), gap_typo=gap("错别字"),  # 只去掉标题或加了错别字，三项分数本不该变
            typo_found=dict(hit=hit, n=len(seeded)), typo_extra=dict(hit=sum(not any(w["wrong"] in y or y in w["wrong"] or any(w["wrong"][k] == y[j] and w["wrong"][k] != w["right"][k] for k in range(len(w["wrong"])) for j in range(len(y))) for w in r["truth"]["typos"]) for r, v in ty for y in v["typos"]), n=sum(len(v["typos"]) for _, v in ty)),  # 带错字的作文里多报的；论文做法的评语是自由文字，数不出来
            typo_false=dict(hit=sum(len(v["typos"]) for _, v in no_typo), n=len(no_typo)),
            asked=rate(ok, lambda r, v: v["asked"]), asked_clean=rate(clean, lambda r, v: v["asked"]),
            calls=round(sum(r["result"]["calls"] for r, _ in rs) / len(rs), 1), seconds=round(sum(r["result"]["seconds"] for r, _ in rs) / len(rs), 1))
        if arm == "thesis":  # 它的评语是自由文字，多报的错字数不出来，不能写成 0
            out[arm].update(typo_extra=None, typo_false=None)
    return out


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    d = Path(sys.argv[1])
    rep = summarize([json.loads(x) for x in open(d / "rows.jsonl", encoding="utf-8")])
    (d / "report.json").write_text(json.dumps(rep, ensure_ascii=False, indent=1), encoding="utf-8")
    for k in next(iter(rep.values())):
        print(k, {a: (f"{v[k]['hit']}/{v[k]['n']}" + (f"(平{v[k]['tie']})" if "tie" in v[k] else "") if isinstance(v[k], dict) and "n" in v[k] else v[k]) for a, v in rep.items()})
