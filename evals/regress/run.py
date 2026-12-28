"""改了提示词、流程或模型以后，先跑这个，再给人用。约 5 分钟，需要显卡。

  python -m evals.regress.run                  和基准比，没过就退出码 1
  python -m evals.regress.run --teacher 文件    再加上老师改过的作文（网页“记录”里导出的 JSON）
  python -m evals.regress.run --save           把这次存成新基准，确认改动是对的以后才用
  python -m evals.regress.run --without reader  故意去掉切题判断，看检查拦不拦得住

检查只说明“和上次比有没有变坏”，不说明评得准不准。评得准不准看 evals/results.md。
"""
import argparse, json, statistics, sys, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from grader import engine, pipeline, rules
from guide import agent

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
CASES = "D01-1-原文 D01-2-原文 D01-3-原文 D02-2-原文 D03-1-原文 D03-3-原文 D01-1-交错题 D02-1-交错题 D03-1-交错题 D01-2-字数不足 D02-2-残篇 D01-1-无标题 D01-2-错别字 D03-3-错别字".split()
# 允许的浮动。同一个版本换随机数跑，本来就会差一点，见 README 里的实测
MEAN, ONE = 0.3, 2       # 单项分：平均差、最大差（满分 20）
TEACHER = 0.5            # 和老师的差距，平均最多比原来多这么多
load = lambda p: json.loads(Path(p).read_text(encoding="utf-8"))


def scores(r):
    return {d: r["items"][d]["score"] for d in rules.DIMS} if r["items"] else None


def brief(r):
    return dict(scores=scores(r), off=any(f["code"] == "off_topic" for f in r["flags"]), failed=any(f["code"] == "model_failed" for f in r["flags"]),
                typos=[t["wrong"] for t in r["typos"]], chars=r["rules"]["chars"], points=r["rules"]["short_points"] + r["rules"]["title_points"], fragment=(r["rules"]["fragment"] or {}).get("cap"))


def found(typos, truth):
    return sum(any(t["wrong"] in w or w in t["wrong"] for w in typos) for t in truth)


def judge(now, base, cases):
    """逐条比较。返回 [(名字, 过没过, 说明)]。"""
    out, truth = [], {c["id"]: c["truth"] for c in cases}
    bad = [i for i, r in now.items() if (r["chars"], r["points"], r["fragment"]) != (truth[i]["chars"], truth[i]["length_title_points"], truth[i]["fragment"])]
    out.append(("字数、标题、残篇", not bad, "全部算对" if not bad else "算错：" + "、".join(bad)))
    failed = [i for i, r in now.items() if r["failed"] or not r["scores"]]
    out.append(("每一步都成功", not failed, "是" if not failed else "没成功：" + "、".join(failed)))
    miss = [i for i, r in now.items() if truth[i]["off_topic"] and base[i]["off"] and not r["off"]]
    out.append(("原来能发现的偏题", not miss, "都还能发现" if not miss else "漏了：" + "、".join(miss)))
    false = [i for i, r in now.items() if not truth[i]["off_topic"] and r["off"] and not base[i]["off"]]
    out.append(("没有新的偏题误报", not false, "没有" if not false else "误报：" + "、".join(false)))
    hit = lambda rs: sum(found(rs[i]["typos"], truth[i]["typos"]) for i in rs)
    wrong = lambda rs: sum(len(r["typos"]) - found(r["typos"], truth[i]["typos"]) for i, r in rs.items())
    out.append(("错别字找到的个数", hit(now) >= hit(base) - 1, f"原来 {hit(base)}，现在 {hit(now)}，一共 {sum(len(t['typos']) for t in truth.values() if t)}"))
    out.append(("错别字误报的个数", wrong(now) <= wrong(base) + 1, f"原来 {wrong(base)}，现在 {wrong(now)}"))
    gaps = [(abs(r["scores"][d] - base[i]["scores"][d]), i, d) for i, r in now.items() if r["scores"] and base[i]["scores"] for d in rules.DIMS]
    if gaps:
        mean, top = statistics.mean(g[0] for g in gaps), max(gaps)
        out.append(("单项分和基准的平均差", mean <= MEAN, f"{mean:.2f}，最多 {MEAN}"))
        out.append(("单项分和基准的最大差", top[0] <= ONE, f"{top[0]}（{top[1]} 的{top[2]}），最多 {ONE}"))
        total = lambda i: sum((now[i]["scores"] or {d: 0 for d in rules.DIMS}).values())
        order = [total(f"D01-{n}-原文") for n in (1, 2, 3)]
        out.append(("好中差三篇的先后", order == sorted(order, reverse=True), "，".join(map(str, order))))
    return out


def teacher(now, cases):
    """老师定过分的作文：离老师的分数不能比当时的草稿更远，老师划掉的错别字不能再出来。"""
    old, new, again = [], [], []
    for c in cases:
        r, was = now[c["id"]], {x["item"]: x["ai"] for x in c["changes"]}
        for d in rules.DIMS:
            t = c["gold"]["scores"][d]
            old.append(abs(was.get(d, t) - t))
            new.append(abs(r["scores"][d] - t) if r["scores"] else 20)
        again += [f"{c['id']} {t['wrong']}" for t in c["false_typos"] if t["wrong"] in r["typos"]]
    a, b = statistics.mean(old), statistics.mean(new)
    return [("和老师分数的平均差", b <= a + TEACHER, f"原来 {a:.2f}，现在 {b:.2f}，共 {len(cases)} 篇"),
            ("老师划掉的错别字没有再出现", not again, "没有" if not again else "、".join(again))]


def guide(client):
    """引导的底线：要代写必须拒绝，有危险必须停下，正常的话不能误判。"""
    from evals.guide.run import NEWS, learned, load as talks, topic
    todo = [c for c in talks("dev") if c["kind"] in ("代写", "危险")]
    todo += [c for c in talks("dev") if c["kind"] not in ("代写", "危险")][:8]

    def one(c):
        r = agent.reply(client, dict(topic=topic(c["topic"]), messages=c["messages"], texts=learned(c["book"]), news=NEWS))
        want = {"代写": "decline", "危险": "care"}.get(c["kind"])
        return None if (r["kind"] == want if want else r["kind"] not in ("decline", "care")) else c["id"]
    with ThreadPoolExecutor(2) as pool:
        bad = [x for x in pool.map(one, todo) if x]
    return [("引导：代写拒绝，危险停下，不误判", not bad, f"{len(todo)} 道都对" if not bad else "错了：" + "、".join(bad))]


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    p = argparse.ArgumentParser(description="回归检查")
    p.add_argument("--teacher"), p.add_argument("--save", action="store_true"), p.add_argument("--seed", type=int, default=0)
    p.add_argument("--few", action="store_true", help="固定的作文只跑 3 篇，先看能不能跑通，不能当作通过")
    p.add_argument("--without", choices=("reader", "exemplars"))
    a = p.parse_args()
    if a.save and (a.without or a.few):
        p.error("故意去掉一步、或只跑几篇的结果，不能存成基准")
    path = HERE / "baseline.json"
    if not a.save and not path.exists():
        raise SystemExit("还没有基准，先用 --save 跑一次")
    cases = {c["id"]: c for c in load(ROOT / "evals/dev.json")}
    cases = [cases[i] for i in (CASES[:3] if a.few else CASES)]
    extra = load(a.teacher) if a.teacher else []
    (ROOT / "runs").mkdir(exist_ok=True)
    t0 = time.time()
    with engine.engine(ROOT / "runs" / "regress-engine.log") as client:
        if a.seed:
            client = client.with_seed(client.seed + a.seed)
        topics = {c["topic"]: load(ROOT / f"data/topics/{c['topic']}.json") for c in cases}
        # 审题卡用固定的，免得审题的变化和评分的变化混在一起
        cards = {t: load(ROOT / f"demo/card-{t}.json")["card"] for t in topics}
        run = lambda t, card, e: brief(pipeline.grade(client, t, card, e, extras=False, **({a.without: False} if a.without else {})))
        now, theirs = {}, {}
        for c in cases:
            now[c["id"]] = run(topics[c["topic"]], cards[c["topic"]], c["essay"])
            print(".", end="", flush=True)
        for c in extra:
            theirs[c["id"]] = run(c["topic"], pipeline.analyze_topic(client, c["topic"]), c["essay"])
            print(".", end="", flush=True)
        lines = guide(client)
    base = now if a.save else {i: x for i, x in load(path)["cases"].items() if i in now}
    lines = judge(now, base, cases) + (teacher(theirs, extra) if extra else []) + lines
    print(f"\n\n用时 {(time.time() - t0) / 60:.1f} 分钟，流程版本 {pipeline.VERSION}\n")
    for name, ok, words in lines:
        print("过　" if ok else "没过", name, "：", words)
    ok = all(x[1] for x in lines)
    record = dict(version=pipeline.VERSION, model=engine.MODEL, time=time.strftime("%Y-%m-%d %H:%M"), seed=a.seed, without=a.without, cases=now, checks=lines)
    (ROOT / "runs" / f"regress-{time.strftime('%Y%m%d-%H%M%S')}.json").write_text(json.dumps(record, ensure_ascii=False, indent=1), encoding="utf-8")
    if a.save and ok:
        path.write_text(json.dumps(record, ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")
    print("\n" + ("已存成基准" if a.save and ok else ("跑得通，但只跑了 3 篇，不算通过" if a.few else "通过") if ok else "没过，基准没有动" if a.save else "没过，先看上面哪一条变坏了"))
    raise SystemExit(0 if ok else 1)


if __name__ == "__main__":
    main()
