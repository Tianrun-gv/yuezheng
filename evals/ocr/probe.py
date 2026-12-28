"""手写识别的准确率。数据：CASIA-HWDB2 验证集的真人手写行（抄写的文章，不是学生作文），每 10 行拼成一页。
写斜的行裁图时会带进上下行的字，标准答案却只有一行，所以按“宽高比要配得上字数”筛掉，筛的时候不看模型结果。

python -B -m evals.ocr.probe collect   两个模型各读一遍，存到 runs/ocr-reads.json，要显卡，约 6 分钟
python -B -m evals.ocr.probe           用存下来的结果算准确率，前 12 页用来定阈值，后 20 页只用来验收
"""
import io, json, re, sys, unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from ai import ocr
DATA, READS = ROOT / "data/external/hwdb2-line/validation.parquet", ROOT / "runs/ocr-reads.json"
DEV, TEST, SIZE = 12, 20, 10


def norm(s):
    """标点、全角半角、空白不算。"""
    return re.sub(r"[\W_]", "", unicodedata.normalize("NFKC", s))


def dist(a, b):
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        prev, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            prev, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, prev + (x != y))
    return row[-1]


def pages():
    """隔开取，尽量是不同的人写的。"""
    import pyarrow.parquet as pq
    from PIL import Image
    t = pq.read_table(DATA)
    step = t.num_rows // (DEV + TEST)
    for k in range(DEV + TEST):
        part, lines = [], []
        for r in t.slice(k * step, step).to_pylist():
            img, n = Image.open(io.BytesIO(r["image"]["bytes"])).convert("L"), len(norm(r["text"]))
            if n >= 8 and img.width / img.height / n >= 0.7:
                part.append(r)
                lines.append(img)
            if len(part) == SIZE:
                break
        lines = [x.resize((int(x.width * 72 / x.height), 72)) for x in lines]
        page = Image.new("L", (max(x.width for x in lines) + 120, 104 * SIZE + 100), 250)
        for i, x in enumerate(lines):
            page.paste(x, (60, 60 + i * 104))
        b = io.BytesIO()
        page.convert("RGB").save(b, "JPEG", quality=92)
        yield b.getvalue(), "".join(r["text"] for r in part)


def collect():
    import time
    from grader import engine
    checker, out = ocr.Checker(), []
    with engine.engine(ROOT / "runs/ocr-engine.log") as c:
        for jpeg, truth in pages():
            t = time.time()
            main, rows, meta = ocr.both(c, checker, jpeg)
            out.append(dict(truth=truth, main=main, rows=rows, main_seconds=meta["seconds"], seconds=round(time.time() - t, 1), error=meta.get("error")))
            READS.write_text(json.dumps(out, ensure_ascii=False), encoding="utf8")
            print(len(out), out[-1]["seconds"], meta.get("error") or "", flush=True)


def look(part, **kw):
    """错字率；人把标出来的地方都改对以后，还剩多少错；每百字要看几处。"""
    n = one = two = left = marks = 0
    for r in part:
        truth = norm(r["truth"])
        m = ocr.merge(r["main"], r["rows"], **kw) if r["main"] else ocr.alone(r["rows"])
        text, n = m["text"], n + len(truth)
        one += dist(norm(m["title"] + text), truth)
        two += dist(norm("".join(c for x in r["rows"] for c, _ in x["chars"])), truth)
        marks += len(m["doubts"])
        k = len(m["title"])
        left += rest(m["title"] + text, [(d["start"] + k, d["end"] + k, len(norm(d["other"]))) for d in m["doubts"]], truth)
    return dict(字数=n, 主读错字率=round(one / n, 4), 核对模型错字率=round(two / n, 4), 看完标记后=round(left / n, 4), 每百字标几处=round(100 * marks / n, 2))


def rest(text, spans, truth):
    """标出来的地方，人会照着照片改对，不管原来对不对；但只管标出来的那几个字，旁边漏的还是漏了。"""
    toks, i = [], 0
    for s, e, other in sorted(spans):
        toks += [(c, False) for c in norm(text[i:s])] + [(None, True)] * max(len(norm(text[s:e])), other)
        i = max(i, e)
    toks += [(c, False) for c in norm(text[i:])]
    row = list(range(len(truth) + 1))
    for c, free in toks:
        new = [row[0] + (0 if free else 1)]
        for j, y in enumerate(truth, 1):
            new.append(min(row[j] + (0 if free else 1), new[j - 1] + 1, row[j - 1] + (0 if free else c != y)))
        row = new
    return row[-1]


def main():
    sys.stdout.reconfigure(encoding="utf8")
    if sys.argv[1:] == ["collect"]:
        return collect()
    d = json.loads(READS.read_text(encoding="utf8"))
    print("定阈值", look(d[:DEV]))
    print("验收  ", look(d[DEV:]))


if __name__ == "__main__":
    main()
