"""把 AES-Dataset 去重并分成校准集和测试集。同题或内容相近的作文放在同一边，避免泄露。只跑一次，结果写进 split.json。"""
import glob, hashlib, json, random, re
from collections import defaultdict
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
D = ROOT / "data/external/AES-Dataset"
norm = lambda s: re.sub(r"\W", "", s)


def load():
    rows = [l.split("\t") for l in (D / "scores.txt").read_text(encoding="gb18030").splitlines() if l.strip()]
    out = {}
    for i, title, score in rows:
        b = (D / "essays" / f"{i.strip()}.txt").read_bytes()
        try: t = b.decode("utf-8-sig")
        except UnicodeDecodeError: t = b.decode("gb18030")
        head, _, body = t.strip().partition("\n")
        out[i.strip()] = dict(title=head.strip().strip('"'), listed=title.strip().strip('"'), text=body.strip(), score=float(score))
    return out


def main():
    E = load()
    # 正文标题和评分表标题完全对不上的，分数可能配错了篇，排除
    bad = sorted(i for i, e in E.items() if norm(e["title"]) not in norm(e["listed"]) and norm(e["listed"]) not in norm(e["title"]))
    ids = sorted(set(E) - set(bad)); par = {i: i for i in ids}
    def find(x):
        while par[x] != x: x = par[x]
        return x
    sh = {i: {norm(E[i]["text"])[k:k + 6] for k in range(len(norm(E[i]["text"])) - 5)} for i in ids}
    drop, near = {}, []
    for a, i in enumerate(ids):
        for j in ids[a + 1:]:
            o = len(sh[i] & sh[j]) / max(1, min(len(sh[i]), len(sh[j])))
            if o > 0.3:
                near.append((i, j, round(o, 2), E[i]["score"], E[j]["score"]))
                par[find(j)] = find(i)
                if o > 0.8: drop.setdefault(j, i)
            elif norm(E[i]["title"]) == norm(E[j]["title"]): par[find(j)] = find(i)
    seen = {"A-0279"}  # 《雨》看过分数，只能放校准集
    groups = defaultdict(list)
    for i in ids:
        if i not in drop: groups[find(i)].append(i)
    gs = sorted(groups.values(), key=lambda g: (sum(E[i]["score"] for i in g) / len(g), g[0]))
    rnd, calib, test = random.Random(20261225), [], []
    for k in range(0, len(gs), 2):  # 按分数相邻配对，每对随机各去一边
        pair = gs[k:k + 2]; rnd.shuffle(pair)
        for g, side in zip(pair, (calib, test)): side += g
    if "A-0279" in test:
        test.remove("A-0279"); calib.append("A-0279")
    out = dict(seed=20261225, dropped=drop, mismatched=bad, calib=sorted(calib), test=sorted(test))
    p = Path(__file__).with_name("split.json"); assert not p.exists()
    p.write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
    m = lambda s: sum(E[i]["score"] for i in s) / len(s)
    print("near", near); print("title mismatch", [(i, e["title"][:20], e["listed"][:20]) for i, e in E.items() if norm(e["title"]) != norm(e["listed"])][:15])
    print(len(bad), len(drop), len(calib), len(test), round(m(calib), 1), round(m(test), 1), hashlib.sha256(p.read_bytes()).hexdigest()[:12])


if __name__ == "__main__": main()
