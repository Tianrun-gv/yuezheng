"""把一页手写稿读成文字。

看图模型主读，字认得准，但会顺手把错别字改对，偶尔漏一行。另一个只认字形、不懂意思的小模型再读一遍，
两边不一样、它又很有把握的地方，标出来给人对照照片核对。两个模型都在本机，照片不外传。
"""
import base64, difflib, io, re, time, unicodedata
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

OCR = Path(__file__).resolve().parent.parent / "runtime" / "ocr"
DET, REC = OCR / "ch_PP-OCRv5_det_mobile.onnx", OCR / "ch_PP-OCRv5_rec_server.onnx"
PROMPT = "请识别图片中的手写文字，按原来的行逐行输出，一行对应一行。错别字照原样保留。只输出文字。"
SURE = 0.7  # 核对模型对自己的读法至少有这么大把握，才值得让人看
SHAKY = 0.8  # 主读自己没这么大把握时，不管核对模型多没把握都标出来
LOST = 4  # 主读比核对模型少这么多字，就当作漏读
PUNCT = re.compile(r"[\W_]+")
FULL = str.maketrans(",.?!:;()", "，。？！：；（）")


def engine_ready():
    from grader import engine
    return engine.EYES.exists() and DET.exists() and REC.exists()


class Unreadable(Exception):
    pass


def open_page(jpeg):
    from PIL import Image
    try:
        img = Image.open(io.BytesIO(jpeg), formats=["JPEG"])
        if img.width * img.height > 40_000_000 or min(img.size) < 50:
            raise Unreadable("照片太大或太小，请重新拍一张")
        return img.convert("RGB")
    except (OSError, Image.DecompressionBombError) as e:
        raise Unreadable("照片打不开，请重新拍一张") from e


class Checker:
    """只认字形的小模型，给出每一行的位置、文字和每个字的把握。"""

    def __init__(self):
        from rapidocr_onnxruntime import RapidOCR
        self.run = RapidOCR(det_model_path=str(DET), rec_model_path=str(REC), text_score=0)

    def rows(self, img):
        import numpy as np
        a = np.asarray(img)[:, :, ::-1].copy()
        boxes, _ = self.run.auto_text_det(a)
        if boxes is None or not len(boxes):
            return []
        got, _ = self.run.text_rec(self.run.get_crop_img_list(a, boxes), True)
        parts = []
        for box, (text, _, info) in zip(boxes, got):
            if text.strip():
                xs, ys = [p[0] for p in box], [p[1] for p in box]
                parts.append(dict(x=float(min(xs)), y=float(sum(ys) / 4), h=float(max(ys) - min(ys)), chars=[(c, float(p)) for c, p in zip(text, info[4])]))
        rows = []
        for p in sorted(parts, key=lambda p: p["y"]):  # 同一行可能被切成几段
            if rows and p["y"] - rows[-1][0]["y"] < 0.5 * min(p["h"], rows[-1][0]["h"]):
                rows[-1].append(p)
            else:
                rows.append([p])
        return [dict(x=r[0]["x"], h=max(p["h"] for p in r), chars=[c for p in r for c in p["chars"] if not c[0].isspace()]) for r in (sorted(r, key=lambda p: p["x"]) for r in rows)]


def tidy(pairs):
    """去掉多余空格，汉字后面的半角标点换成全角。pairs 是 [(字, 把握)]，换行也算一个字。"""
    out = []
    for c, p in pairs:
        if c in "\r\t\u3000 ":
            continue
        if c in ",.?!:;()" and (c == "(" or out and (ord(out[-1][0]) > 0x2E7F or out[-1][0] in "”’》")):
            c = c.translate(FULL)
        out.append((c, p))
    return out


def same(c):
    return {"“": '"', "”": '"', "‘": "'", "’": "'", "。": ".", "—": "-", "一": "一"}.get(c) or unicodedata.normalize("NFKC", c)


def merge(main, rows, sure=SURE, shaky=SHAKY):
    """main 是主读的 [(字, 把握)]，rows 是核对模型的各行。返回标题、分好段的正文和疑点。"""
    a = [x for x in tidy(main) if x[0] != "\n"]
    b, begin = [], []
    for r in rows:
        begin.append(len(b))
        b += r["chars"]
    ops = difflib.SequenceMatcher(None, [same(c) for c, _ in a], [same(c) for c, _ in b], autojunk=False).get_opcodes()

    out, marks, where = "", [], {}  # where：核对模型的第几个字，对应 out 的哪里
    for tag, i1, i2, j1, j2 in ops:
        mine, other = "".join(c for c, _ in a[i1:i2]), "".join(c for c, _ in tidy(b[j1:j2]))
        at = len(out)
        if tag == "equal":
            where.update((j, at + j - j1) for j in range(j1, j2))
            out += mine
            continue
        lost = len(PUNCT.sub("", other)) - len(PUNCT.sub("", mine)) >= LOST
        if lost:  # 主读漏了一段，用核对模型读到的补上
            mine, other = other, mine
        where.update((j, min(at + j - j1, at + len(mine))) for j in range(j1, j2))
        out += mine
        if not PUNCT.sub("", mine) and not PUNCT.sub("", other):
            continue  # 只差标点，核对模型看标点不准
        p = [q for c, q in b[j1:j2] if not PUNCT.fullmatch(c)]
        if not lost and p and sum(p) / len(p) < sure and min((q for _, q in a[i1:i2]), default=1) >= shaky:
            continue
        marks.append((at, len(out), other))

    title, breaks = "", set()
    if rows:
        size, xs = sorted(r["h"] for r in rows)[len(rows) // 2], sorted(r["x"] for r in rows)
        edge = xs[len(xs) // 4]  # 多数行顶格写，取靠左的位置
        heads = [where.get(k, len(out)) for k in begin]
        breaks = {heads[k] for k in range(1, len(rows)) if rows[k]["x"] - edge > 1.1 * size}  # 空两格的是新的一段
        first = out[:heads[1]] if len(rows) > 2 else ""
        if rows[0]["x"] - edge > 2.5 * size and 0 < len(first) <= 20 and not re.search("[，。；]", first):
            title = first
    text, pos = "", []  # pos[i] 是 out 第 i 个字在正文里的位置
    for i, c in enumerate(out):
        if i > len(title) and i in breaks:
            text += "\n"
        pos.append(len(text))
        if i >= len(title):
            text += c
    pos.append(len(text))
    doubts = [dict(start=pos[s], end=pos[e - 1] + 1 if e > s else pos[s], other=o) for s, e, o in ((max(s, len(title)), e, o) for s, e, o in marks if e > len(title) or s >= len(title))]
    return dict(title=title, text=text, doubts=doubts)


def alone(rows):
    """主读没有成功，就用核对模型的结果，没把握的字全部标出来。"""
    r = merge([c for x in rows for c in x["chars"]], rows)
    flat = [c for x in rows for c in tidy(x["chars"])][len(r["title"]):]
    k, doubts = 0, []
    for i, c in enumerate(r["text"]):
        if c == "\n":
            continue
        if flat[k][1] < 0.6 and not PUNCT.fullmatch(c):
            doubts.append(dict(start=i, end=i + 1, other=""))
        k += 1
    return dict(r, doubts=doubts)


def both(client, checker, jpeg):
    img = open_page(jpeg)
    with ThreadPoolExecutor(1) as pool:
        rows = pool.submit(checker.rows, img)
        main, meta = client.read(PROMPT, "data:image/jpeg;base64," + base64.b64encode(jpeg).decode())
        return main, rows.result(), meta


def read(client, checker, jpeg):
    start = time.perf_counter()
    main, rows, _ = both(client, checker, jpeg)
    if not rows:
        raise Unreadable("没有找到文字。请拍平、拍亮一点，字朝上")  # 看图模型对着空白也可能编出字来，所以以核对模型为准
    r = merge(main, rows) if main else alone(rows)
    return dict(r, seconds=round(time.perf_counter() - start, 1))
