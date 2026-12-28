"""做一张示例照片：用行楷字体排在稿纸上，加上倾斜和光影。不是真人手写，只用来演示。

python -B tools/sample_photo.py            重画照片（之后要重录）
python -B tools/sample_photo.py --record   用本机模型识别并录下来，要显卡
"""
import hashlib, json, random, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))
PHOTO, RECORD = ROOT / "frontend" / "public" / "sample-handwriting.jpg", ROOT / "demo" / "photo-sample.json"
TITLE = "修船"
# 自己编的一小段，故意写错三个词：己经、幸苦、迫不急待
TEXT = """祖父有一条旧木船，停在屋后的河湾里，己经三年没有下水了。
去年暑假，他说要把船修好。我以为换几块木板就行，他却先让我用手去摸船底，一寸一寸地摸，找出每一道看不见的裂缝。
太阳很晒，我蹲得腿都麻了，想说差不多就可以了。祖父没有抬头，只说：“水比人仔细，你漏掉的地方，它都会找到。”
我们幸苦了整整半个月。下水那天，我迫不急待地跳上船，低头去看，船底干干净净，一滴水也没有。
后来做题想偷懒的时候，我总会想起那句话。"""


def draw():
    import cv2
    import numpy as np
    from PIL import Image, ImageDraw, ImageFont
    rnd, cols, cell, gap = random.Random(7), 20, 66, 22
    rows = [["", ""] + [""] * 7 + list(TITLE)] + [r[i:i + cols] for p in TEXT.split("\n") for r in [["", ""] + list(p)] for i in range(0, len(r), cols)]
    w, h = cols * cell + 160, len(rows) * (cell + gap) + 200
    page = Image.new("RGB", (w, h), (251, 249, 242))
    d = ImageDraw.Draw(page)
    for y in range(len(rows)):
        for x in range(cols):
            d.rectangle([80 + x * cell, 100 + y * (cell + gap), 80 + (x + 1) * cell, 100 + y * (cell + gap) + cell], outline=(196, 219, 205))
        for x, c in enumerate(rows[y]):
            if c:
                f = ImageFont.truetype("C:/Windows/Fonts/STXINGKA.TTF", rnd.randint(50, 57))
                t = Image.new("RGBA", (cell + 24, cell + 24))
                ImageDraw.Draw(t).text((14, 12), c, font=f, fill=(32, 38, 70, 235))
                t = t.rotate(rnd.uniform(-5, 5), resample=Image.BICUBIC)
                page.paste(t, (80 + x * cell - 10 + rnd.randint(-2, 2), 100 + y * (cell + gap) - 10 + rnd.randint(-3, 3)), t)
    a = np.asarray(page)[:, :, ::-1]
    m = cv2.getPerspectiveTransform(np.float32([[0, 0], [w, 0], [w, h], [0, h]]), np.float32([[70, 60], [w + 20, 40], [w + 50, h + 40], [40, h + 65]]))
    a = cv2.warpPerspective(a, m, (w + 100, h + 110), borderValue=(92, 112, 128)).astype("float32")
    yy, xx = np.mgrid[0:a.shape[0], 0:a.shape[1]]
    a *= (1.0 - 0.22 * (xx / a.shape[1]) * (yy / a.shape[0]))[..., None]
    a += np.random.default_rng(7).normal(0, 3, a.shape)
    cv2.imencode(".jpg", a.clip(0, 255).astype("uint8"), [cv2.IMWRITE_JPEG_QUALITY, 82])[1].tofile(str(PHOTO))


def record():
    from ai import ocr
    from grader import engine
    jpeg = PHOTO.read_bytes()
    with engine.engine(ROOT / "runs" / "engine.log") as client:
        found = ocr.read(client, ocr.Checker(), jpeg)
    RECORD.write_text(json.dumps(dict(image_hash=hashlib.sha256(jpeg).hexdigest(), found=found, model=engine.MODEL + " + PP-OCRv5", recorded_at=time.strftime("%Y-%m-%dT%H:%M:%S%z")), ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")
    print(json.dumps(found, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    record() if "--record" in sys.argv else draw()
