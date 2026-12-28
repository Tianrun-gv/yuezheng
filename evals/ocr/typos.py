"""识别会不会把错别字悄悄改对。用字体把带错字的句子画成图（不是真人手写），看错字是照抄了、标出来了，还是漏了。

python -B -m evals.ocr.typos   要显卡，约 1 分钟
"""
import io, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from ai import ocr
# 写错的，正确的，句子
ROWS = [("己经", "已经", "天色己经暗下来，祖父还在河边等我。"), ("在说", "再说", "这件事以后在说吧，先把船修好。"), ("幸苦", "辛苦", "母亲幸苦了一辈子，从来不抱怨。"), ("既使", "即使", "既使下着大雨，他也准时来到学校。"),
        ("坚难", "艰难", "这条路走得很坚难，但我没有回头。"), ("安祥", "安详", "老人安祥地坐在院子里晒太阳。"), ("帐号", "账号", "他把自己的帐号写在了本子上。"), ("迫不急待", "迫不及待", "我迫不急待地打开了那封信。"),
        ("一如继往", "一如既往", "她一如继往地早起给我们做饭。"), ("穿流不息", "川流不息", "街上的人群穿流不息，灯火通明。"), ("渡过", "度过", "我们在乡下渡过了一个愉快的假期。"), ("克苦", "刻苦", "他学习十分克苦，终于考上了大学。"),
        ("决窍", "诀窍", "师傅把修船的决窍告诉了我。"), ("躁热", "燥热", "夏天的午后格外躁热，蝉声不断。"), ("松驰", "松弛", "考完以后，紧张的心情松驰下来。"), ("陪养", "培养", "老师陪养了我读书的习惯。")]


def main():
    from PIL import Image, ImageDraw, ImageFont
    from grader import engine
    sys.stdout.reconfigure(encoding="utf8")
    checker, got = ocr.Checker(), dict(照抄=0, 改了但标出来=0, 漏了=0)
    with engine.engine(ROOT / "runs/ocr-engine.log") as c:
        for font in ("STXINGKA.TTF", "simkai.ttf"):
            for k in (0, 8):
                im = Image.new("RGB", (1250, 960), (250, 249, 244))
                for i, r in enumerate(ROWS[k:k + 8]):
                    ImageDraw.Draw(im).text((60, 50 + i * 110), r[2], font=ImageFont.truetype("C:/Windows/Fonts/" + font, 54), fill=(30, 35, 60))
                b = io.BytesIO()
                im.save(b, "JPEG", quality=92)
                m = ocr.read(c, checker, b.getvalue())
                text = m["title"] + m["text"]
                for wrong, right, _ in ROWS[k:k + 8]:
                    at = m["text"].find(right)
                    marked = any(d["start"] < at + len(right) and d["end"] > at for d in m["doubts"])
                    how = "照抄" if wrong in text else "改了但标出来" if at >= 0 and marked else "漏了"
                    got[how] += 1
                    if how == "漏了":
                        print(font, wrong, m["doubts"])
    print(got)


if __name__ == "__main__":
    main()
