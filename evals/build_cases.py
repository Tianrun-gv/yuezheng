"""由基础作文生成题集。标准答案来自“怎么造出来的”，不靠模型打标签：
删到 700 字以下，就知道该扣几分；换一道题交，就知道偏题；放进 3 个错别字，就知道有 3 个。
用法：python -m evals.build_cases dev|test"""
import json, random, sys
from pathlib import Path

from grader import rules
from grader.pipeline import split_sentences

ROOT = Path(__file__).resolve().parent.parent
load = lambda p: json.loads((ROOT / p).read_text(encoding="utf-8"))


def cut(text, limit):
    """从结尾按整句删，直到不超过 limit 字。"""
    end = 0
    for a, b in split_sentences(text):
        if rules.count_chars(text[:b]) > limit:
            break
        end = b
    return text[:end].rstrip()


def inject(text, n, pairs, rng):
    pairs, done = pairs[:], []
    rng.shuffle(pairs)
    for right, wrong in pairs:
        if len(done) == n:
            break
        at = text.find(right)
        if at >= 0 and not any(right in r or r in right for r, _ in done) and wrong not in text:
            text = text[:at] + wrong + text[at + len(right):]
            done.append((right, wrong))
    assert len(done) == n, "可替换的词不够"
    return text, [dict(right=r, wrong=w) for r, w in done]


def build(split):
    rng, base, pairs = random.Random(7), load(f"evals/base_{split}.json"), [tuple(p) for p in load("evals/typo_pairs.json")]
    topics = sorted({b["topic"] for b in base})
    get = lambda t, g: next(b for b in base if b["topic"] == t and b["target"] == g)
    cases = []

    def add(kind, b, topic=None, title=None, text=None, **truth):
        e = dict(title=b["title"] if title is None else title, text=text or b["text"])
        r = rules.inspect(load(f"data/topics/{topic or b['topic']}.json"), e)
        cases.append(dict(id=f"{b['id']}-{kind}", base=b["id"], kind=kind, topic=topic or b["topic"], essay=e, target=b["target"],
                          truth=dict(chars=r["chars"], length_title_points=r["short_points"] + r["title_points"], fragment=(r["fragment"] or {}).get("cap"),
                                     off_topic=False, typos=[]) | truth))

    for b in base:
        add("原文", b, off_topic=b["target"] == "偏题")
    for i, t in enumerate(topics):
        two, one, three = get(t, "二等"), get(t, "一等"), get(t, "三等")
        other = topics[(i + 1) % len(topics)]
        add("交错题", one, topic=other, off_topic=True)
        add("字数不足", two, text=cut(two["text"], 640 + 40 * (i % 3)))
        add("残篇", two, text=cut(two["text"], 330 if i % 2 else 170))
        add("无标题", one, title="")
        n = (3, 6)[i % 2]
        for src in (two, three):
            text, typos = inject(src["text"], n, pairs, rng)
            add("错别字", src, text=text, typos=typos)
    (ROOT / f"evals/{split}.json").write_text(json.dumps(cases, ensure_ascii=False, indent=1), encoding="utf-8")
    from collections import Counter
    print(split, len(cases), dict(Counter(c["kind"] for c in cases)))


if __name__ == "__main__":
    build(sys.argv[1])
