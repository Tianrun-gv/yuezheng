"""造切题判断的题，不碰模型。答案由造法决定：
own   学生原作配自己的题目，算不偏题（个别原作可能真的偏，属于标签误差）
swap  换一道题提交，算偏题
wrap  甲文的首段和尾段，中间换成乙文的主体，题目用甲文的，算偏题（只在首尾点题）
dev 只用校准集的作文，test 只用测试集的作文，不共用文章。"""
import json, random, re
from pathlib import Path
from evals.calib.split import load
H = Path(__file__).parent
E, SP = load(), json.loads((H.parent / "calib/split.json").read_text(encoding="utf-8"))
A = lambda s: [f"A-{x}" for x in s.split()]
# 题目要具体，换上去的主体要明显讲别的事；只看标题挑的。放下、善待、细节这类太宽泛的题目去掉了，免得换上的文章碰巧也切题
T = dict(dev=A("0096 0108 0109 0111 0113 0119 0129 0133 0137 0147 0172 0177 0222 0236 0263 0267 0271 0278 0275 0240 0097"),
         test=A("0110 0123 0134 0145 0142 0183 0188 0199 0213 0249 0258 0259 0262 0265 0270 0149 0248 0179 0120 0220 0247 0107"))
B = dict(dev=A("0001 0006 0011 0012 0018 0019 0036 0052 0053 0055 0061 0065 0066 0076 0080 0094 0208 0209 0224 0227 0230 0232 0245 0273 0277 0020 0026 0060"),
         test=A("0002 0003 0008 0010 0029 0034 0041 0050 0057 0064 0070 0072 0085 0114 0155 0159 0168 0187 0216 0217 0219 0234 0243 0272 0280 0294 0299 0300 0044 0047"))
paras = lambda t: [p.strip() for p in t.replace("\ufffd", "").splitlines() if p.strip()]
topic = lambda i: dict(material=E[i]["title"] if len(E[i]["title"]) > 30 else f"以《{E[i]['title']}》为题写一篇文章。", requirements="文体不限（诗歌除外），不少于800字。")


def make(side, seed):
    r, out = random.Random(seed), []
    for i in SP[dict(dev='calib', test='test')[side]]:
        if 500 <= len(E[i]["text"]) <= 2300 and len(paras(E[i]["text"])) >= 4:
            out.append(dict(id=f"own-{i[2:]}", kind="own", off=False, topic=topic(i), title="" if len(E[i]["title"]) > 30 else E[i]["title"], text="\n".join(paras(E[i]["text"]))))
    for kind in ("swap", "wrap"):
        bodies = [b for b in B[side] if len(E[b]["text"]) <= 2300]
        for t in T[side]:
            b = r.choice(bodies); bodies.remove(b)
            p, q = paras(E[t]["text"]), paras(E[b]["text"])
            out.append(dict(id=f"{kind}-{t[2:]}-{b[2:]}", kind=kind, off=True, topic=topic(t), title=E[b]["title"] if kind == "swap" else E[t]["title"],
                            text="\n".join(q if kind == "swap" else [p[0], *q[1:-1], p[-1]])))
    r.shuffle(out)
    return out


if __name__ == "__main__":
    for side, seed in (("dev", 11), ("test", 12)):
        c = make(side, seed); f = H / f"{side}.json"; assert not f.exists()
        f.write_text(json.dumps(c, ensure_ascii=False, indent=1), encoding="utf-8")
        print(side, {k: sum(x["kind"] == k for x in c) for k in ("own", "swap", "wrap")})
        for x in c:
            if x["off"]: t, b = x["id"].split("-")[1:]; print(" ", x["kind"], E["A-" + t]["title"], "<-", E["A-" + b]["title"], [len(p) for p in x["text"].split("\n")])
