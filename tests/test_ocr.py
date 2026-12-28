import io, unittest
from unittest import mock
from ai import ocr


def rows(*lines, conf=0.95, size=50):
    """每行 (左边空几格, 文字)。"""
    return [dict(x=100 + ind * size, h=size, chars=[(c, conf) for c in t]) for ind, t in lines]


def main(t):
    return [(c, 0.99) for c in t]


class Merge(unittest.TestCase):
    def test_typo_is_flagged_when_the_reader_fixed_it(self):
        m = ocr.merge(main("天色已经暗了，\n我回家。"), rows((0, "天色己经暗了，"), (0, "我回家。")))
        self.assertEqual(m["text"], "天色已经暗了，我回家。")
        self.assertEqual(m["doubts"], [dict(start=2, end=3, other="己")])

    def test_missing_line_is_put_back(self):
        m = ocr.merge(main("第一行的字\n第三行的字"), rows((0, "第一行的字"), (0, "中间漏了"), (0, "第三行的字")))
        self.assertEqual(m["text"], "第一行的字中间漏了第三行的字")
        self.assertEqual(m["doubts"], [dict(start=5, end=9, other="")])
        self.assertEqual(ocr.merge(main("旧船停河里"), rows((0, "旧船停在河里")))["doubts"], [dict(start=3, end=3, other="在")])

    def test_unsure_checker_and_punctuation_stay_quiet(self):
        self.assertEqual(ocr.merge(main("天气很好。"), rows((0, "天汽很好"), conf=0.2))["doubts"], [])
        self.assertEqual(ocr.merge(main("天气,很好."), rows((0, "天气，很好")))["doubts"], [])

    def test_reader_unsure_is_flagged(self):
        a = main("副立任说")
        a[1] = ("立", 0.3)
        self.assertEqual(ocr.merge(a, rows((0, "副主任说"), conf=0.3))["doubts"], [dict(start=1, end=2, other="主")])

    def test_title_and_paragraphs(self):
        m = ocr.merge(main("修船\n祖父有一条旧船停在\n河湾里。\n去年他说要修好它，\n我们修了半个月。\n后来下水了，\n不漏。"),
                      rows((8, "修船"), (2, "祖父有一条旧船停在"), (0, "河湾里。"), (2, "去年他说要修好它，"), (0, "我们修了半个月。"), (2, "后来下水了，"), (0, "不漏。")))
        self.assertEqual(m["title"], "修船")
        self.assertEqual(m["text"], "祖父有一条旧船停在河湾里。\n去年他说要修好它，我们修了半个月。\n后来下水了，不漏。")
        self.assertEqual(m["doubts"], [])

    def test_positions_after_title_and_breaks(self):
        m = ocr.merge(main("修船\n旧船停在\n湾里。\n他己经老了\n还来。"), rows((8, "修船"), (2, "旧船停在"), (0, "湾里。"), (2, "他已经老了"), (0, "还来。")))
        d, = m["doubts"]
        self.assertEqual(m["text"][d["start"]:d["end"]], "己")

    def test_half_width_punctuation(self):
        self.assertEqual("".join(c for c, _ in ocr.tidy(main("好,走. 3.5米"))), "好，走。3.5米")


class Read(unittest.TestCase):
    def jpeg(self):
        from PIL import Image
        b = io.BytesIO()
        Image.new("RGB", (200, 200), "white").save(b, "JPEG")
        return b.getvalue()

    def test_blank_page_never_invents_text(self):
        client, checker = mock.Mock(), mock.Mock()
        client.read.return_value = (main("春天来了"), {})
        checker.rows.return_value = []
        with self.assertRaises(ocr.Unreadable):
            ocr.read(client, checker, self.jpeg())

    def test_falls_back_when_reader_fails(self):
        client, checker = mock.Mock(), mock.Mock()
        client.read.return_value = (None, dict(error="x"))
        checker.rows.return_value = [dict(x=0, h=20, chars=[("春", 0.9), ("天", 0.3)])]
        r = ocr.read(client, checker, self.jpeg())
        self.assertEqual((r["text"], r["doubts"]), ("春天", [dict(start=1, end=2, other="")]))

    def test_not_a_photo(self):
        with self.assertRaises(ocr.Unreadable):
            ocr.open_page(b"\xff\xd8" + b"0" * 200)
