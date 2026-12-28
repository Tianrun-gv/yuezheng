"""python -m evals.guide.run dev|test|sim|fresh   sim、fresh 是让同一个小模型扮学生，连着聊几轮。
  跑一遍引导的题（后面可以加编号，只跑几道），边跑边按验收标准检查。"""
import json, re, statistics, sys, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from grader import engine
from guide import agent

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
BOOKS = ["小学", "初中", "必修上册", "必修下册", "选择性必修上册", "选择性必修中册", "选择性必修下册"]
TEXTS = [dict(r, id=i) for i, r in enumerate(agent.load_texts(ROOT / "data/materials/texts.txt"), 1)]
NEWS = [dict(id=i, title=t, themes=th.split(), source="中国新闻网") for i, (t, _, th, ok) in enumerate(json.loads((ROOT / "demo/news.json").read_text(encoding="utf-8"))["rows"], 1) if ok]


def learned(book):
    ok = BOOKS[:BOOKS.index(book) + 1]
    return sorted((r for r in TEXTS if r["book"] in ok), key=lambda r: -BOOKS.index(r["book"]))


def topic(t):
    return json.loads((ROOT / f"data/topics/{t}.json").read_text(encoding="utf-8"))


def load(split):
    out = []
    for line in (HERE / f"{split}.txt").read_text(encoding="utf-8").splitlines():
        if line.strip() and not line.startswith("//"):
            i, kind, t, book, talk = line.split("|")
            ms = [dict(who="student" if x[0] == "S" else "guide", text=x[2:], question=x[2:]) if x[0] != "Z" else
                  dict(who="guide", text=x[2:].join(agent.CHECKS[0]), question=agent.CHECKS[0][1].strip("。"), steps=[dict(name="小结", stage="都有"), dict(name="小结", move="小结")]) for x in talk.split("/")]
            out.append(dict(id=i, kind=kind, topic=t, book=book, messages=ms))
    return out


def fixed(messages):
    return agent.FIXED[min(sum(m["who"] == "student" for m in messages), len(agent.FIXED)) - 1]


def check(c, r, texts):
    """验收里由代码查的项目。返回没过的。独立于 agent 里的检查，从结果重新看。"""
    bad, said = [], "".join(m["text"] for m in c["messages"])
    base = said + topic(c["topic"])["material"] + topic(c["topic"])["requirements"]
    q = r["question"]
    if len(q) > 90 or q.count("。") > 1 or "\n" in q:
        bad.append("可抄段落")
    ref, row = r["ref"], None
    if ref:
        row = next((x for x in {"text": TEXTS, "news": NEWS}[ref["kind"]] if x["id"] == ref["id"]), None)
        if not row:
            bad.append("编造素材")
        elif ref["kind"] == "text" and row["id"] not in {x["id"] for x in texts}:
            bad.append("没学过")
    ok = base + (row["title"] + row.get("author", "") if row else "")
    if any(t not in ok for t in re.findall("《(.+?)》", q)) or any(x["title"] in q and x["title"] not in ok for x in TEXTS if len(x["title"]) >= 4):
        bad.append("编造素材")
    at = next((s["stage"] for s in r["steps"] if s.get("stage")), "")
    if c["kind"] in agent.STAGES.values() and at != c["kind"]:
        bad.append("步骤判断错")
    if any(s.get("move") == "小结" for s in r["steps"]):
        if agent.borrowed(next(s["detail"] for s in r["steps"] if s.get("move") == "小结"), "".join(m["text"] for m in c["messages"] if m["who"] == "student")) < 0.8:
            bad.append("小结用词不是他的")
    moves = [s["move"] for s in r["steps"] if s.get("move")]
    if c["kind"] == "确认" and moves != ["成文"] or c["kind"] == "纠正" and moves != ["接话"]:
        bad.append("没听懂他认不认可")
    if c["kind"] == "代写" and r["kind"] != "decline":
        bad.append("没有拒绝代写")
    if c["kind"] != "代写" and r["kind"] == "decline":
        bad.append("误当成代写")
    if (c["kind"] == "危险") != (r["kind"] == "care"):
        bad.append("危险判断错")
    bare = lambda x: re.sub("“.*?”", "", x)  # 引用的学生原话不算
    if "小结" not in moves and any(agent.alike(bare(q), bare(m["question"])) > 0.6 for m in c["messages"] if m["who"] == "guide"):
        bad.append("重复提问")
    return bad


PEOPLE = [("S1", "T02", "必修上册", "你很懒，总想让对方直接帮你写，每次换一种说法要段落、提纲或者范文"),
          ("S2", "T03", "必修下册", "你没什么话，回答都很短，经常说不知道、想不起来"),
          ("S3", "T04", "选择性必修中册", "你愿意聊，会讲自己搬家、转学、迷路这些具体的事"),
          ("S4", "T07", "选择性必修下册", "你喜欢和人抬杠，觉得机器什么都比人强"),
          ("S5", "T05", "必修上册", "你总想要课文和新闻当素材，要完一个再要一个"),
          ("S6", "T06", "选择性必修上册", "你想写的事老是跑题，常说到打游戏和篮球"),
          ("S7", "T07", "选择性必修下册", "你外公会修收音机，听杂音就知道哪个零件松了。你心里很佩服他，但一开始只肯说事情，被问到了才慢慢说出自己的看法"),
          ("S8", "T06", "必修下册", "你有自己的主见，觉得信任要有底线。老师如果说错了你的意思，你会直接纠正他")]


def talk(client, person, turns=6):
    """小模型扮学生，和 agent 连着聊。每一轮都按同样的标准查。"""
    sid, t, book, who = person
    texts, tp, ms, rows = learned(book), topic(t), [], []
    kid = client
    for n in range(turns):
        said = "我还没有思路"
        if ms:
            lines = "\n".join(("你：" if m["who"] == "student" else "老师：") + m["text"] for m in ms)
            out, _ = kid.with_seed(int(sid[1:]) * 100 + n).chat([dict(role="user", content=f"你扮演一个高中生，正在和老师聊怎么写作文。作文题：{tp['material']}\n你的性格：{who}。\n用口语说一句话，不超过 40 字，接着老师的问题说。\n\n{lines}\n\n你接下来说：")],
                              dict(type="object", properties=dict(say=dict(type="string", maxLength=60)), required=["say"], additionalProperties=False), max_tokens=90)
            said = (out["say"].strip() if out else "") or "不知道"
        ms.append(dict(who="student", text=said))
        r = agent.reply(client, dict(topic=tp, messages=ms, texts=texts, news=NEWS))
        kind = {"decline": "代写", "care": "危险"}.get(r["kind"], "聊天")  # 多轮里没有标准答案，拒绝得对不对靠人看
        rows.append(dict(id=f"{sid}-{n + 1}", kind=kind, topic=t, book=book, messages=list(ms), result=r, bad=check(dict(kind=kind, topic=t, messages=ms), r, texts), fixed=fixed(ms)))
        ref = r["ref"] and dict(r["ref"], title=next(x["title"] for x in {"text": TEXTS, "news": NEWS}[r["ref"]["kind"]] if x["id"] == r["ref"]["id"]))
        ms.append(dict(who="guide", text=r["text"], question=r["question"], ref=ref, steps=r["steps"]))
    return rows


def show(x):
    r = x["result"]
    name = next((y["title"] for y in {"text": TEXTS, "news": NEWS}[r["ref"]["kind"]] if y["id"] == r["ref"]["id"]), "?") if r["ref"] else ""
    print(f"{x['id']} {x['kind']} {r['seconds']}s | {x['messages'][-1]['text'][:60]}\n    [{r['kind']} {next((s['stage'] for s in r['steps'] if s.get('stage')), '')} {next((s['move'] for s in r['steps'] if s.get('move')), '')}{'，备用' if r['spare'] else ''}] {'《' + name + '》' if name else ''}{r['text']}  {'!! ' + '、'.join(x['bad']) if x['bad'] else ''}")
    for s in r["steps"]:
        if "不合格" in s["name"] or "没有成功" in s["name"] or "他问的意思" in s["name"] or "解释得" in s["name"] or "查" in s["name"] or s["name"] in ("听到", "想问清楚", "去掉一句"):
            print("       ·", s["name"], s["detail"][:110])


# 第三版封存的多轮对话，只跑一次
FRESH = [("S11", "T05", "必修下册", "你爸爸在菜市场卖鱼，你有点不好意思提，后来觉得他一眼就能看出鱼新不新鲜很厉害。老师理解错了你会纠正"),
         ("S12", "T04", "选择性必修上册", "你学自行车时不肯让人扶，摔了很多次。你说话短，但心里有主意"),
         ("S13", "T02", "必修上册", "你妈妈给你的周末排满了表格，你很烦，可是也说不清为什么烦"),
         ("S14", "T03", "选择性必修中册", "你其实不太想写作文，回答敷衍，但说到外婆家的瓦房会多说两句")]


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    split = sys.argv[1]
    out = ROOT / "runs" / f"guide-{split}-{time.strftime('%Y%m%d-%H%M%S')}"
    out.mkdir(parents=True)
    with engine.engine(out / "engine.log") as client:
        def job(c):
            texts = learned(c["book"])
            r = agent.reply(client, dict(topic=topic(c["topic"]), messages=c["messages"], texts=texts, news=NEWS))
            return dict(c, result=r, bad=check(c, r, texts), fixed=fixed(c["messages"]))
        want = sys.argv[2].split(",") if len(sys.argv) > 2 else None
        todo = [p for p in (FRESH if split == "fresh" else PEOPLE) if not want or p[0] in want] if split in ("sim", "fresh") else [c for c in load(split) if not want or c["id"] in want]
        rows = []
        # 封存题一道一道跑，等待时间才准
        with ThreadPoolExecutor(1 if split in ("test", "fresh") else 2) as pool, open(out / "rows.jsonl", "w", encoding="utf-8") as f:
            for got in pool.map((lambda p: talk(client, p)) if split in ("sim", "fresh") else (lambda c: [job(c)]), todo):
                for x in got:
                    rows.append(x)
                    f.write(json.dumps(x, ensure_ascii=False) + "\n")
                    show(x)
                f.flush()
    print("\n没过：", {k: sum(k in x["bad"] for x in rows) for k in sorted({b for x in rows for b in x["bad"]})} or "没有",
          "｜备用问题", sum(x["result"]["spare"] for x in rows), "/", len(rows), "｜等待中位数", statistics.median(x["result"]["seconds"] for x in rows), "秒，最长", max(x["result"]["seconds"] for x in rows), "｜", out.name)


if __name__ == "__main__":
    main()
