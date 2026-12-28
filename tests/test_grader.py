import json, unittest
from pathlib import Path
from grader import pipeline as P, rules as R, thesis

ROOT = Path(__file__).resolve().parent.parent
T = json.loads((ROOT / "data/topics/T03.json").read_text(encoding="utf-8"))
S = lambda a, b, c: {"内容": a, "表达": b, "发展等级": c}
essay = lambda n, title="题": dict(title=title, text="雨" * (n - 1) + "。")


class Rules(unittest.TestCase):
    def final(self, e, s=S(15, 15, 15), typos=0):
        return R.settle(s, R.inspect(T, e), typos)["final"]

    def test_length(self):
        for n, want in ((800, 45), (751, 45), (750, 44), (701, 44), (700, 43), (400, 37)):
            self.assertEqual(self.final(essay(n)), want, n)

    def test_fragment_caps_and_no_length_deduction(self):
        self.assertEqual(self.final(essay(399)), 20)
        self.assertEqual(self.final(essay(199)), 10)
        self.assertEqual(self.final(essay(380, ""), S(12, 12, 12), typos=5), 13)  # 先压到 20，再扣标题和错别字
        self.assertEqual(self.final(essay(20), S(0, 0, 0)), 1)
        self.assertEqual(self.final(essay(20)), 2)
        self.assertEqual(self.final(dict(title="", text=" \n")), 0)

    def test_title_and_typos(self):
        self.assertEqual(self.final(essay(800, "")), 43)
        self.assertEqual(self.final(essay(800), typos=3), 42)
        self.assertEqual(self.final(essay(800), typos=9), 40)

    def test_development_cannot_exceed_base(self):
        r = R.settle(S(12, 13, 18), R.inspect(T, essay(800)))
        self.assertEqual((r["final"], r["dev_capped"]), (40, {"from": 18, "to": 15}))
        self.assertIsNone(R.settle(S(16, 16, 20), R.inspect(T, essay(800)))["dev_capped"])

    def test_bad_score(self):
        with self.assertRaises(ValueError):
            self.final(essay(800), S(21, 1, 1))

    def test_a_little_short(self):
        self.assertEqual(R.inspect(T, essay(745))["short_points"], 1)


class Fake:
    """按 schema 里的字段认出是哪一步。"""
    seed = 1

    def __init__(self, seen=None, **over):
        self.over, self.seen = over, seen if seen is not None else []

    def with_seed(self, seed):
        f = Fake(self.seen, **self.over); f.seed = seed
        return f

    def chat(self, messages, schema, max_tokens=0):
        self.seen.append(messages)
        k = set(schema["properties"])
        if "fit" in k:
            out = dict(summary="s", subject="别的事", relation="r", fit=self.over.get("fit", "符合题意"), genre="议论文")
        elif "内容" in k:
            out = {d: dict(reason="理由", sentences=[1, 99]) for d in R.DIMS}
        elif "typos" in k:
            out = dict(typos=[dict(sentence=1, wrong="再励", right="再厉"), dict(sentence=1, wrong="没有", right="没友"), dict(sentence=1, wrong="不在文中", right="不再文中")])
        elif "1" in k:
            out = {i: "错字" if i == "1" else "正常" for i in k}
        elif "advice" in k:
            out = dict(advice=[dict(problem="p", suggestion="s", sentence=2)])
        else:
            out = {d: dict(reason="r", sentence=1, score=5) for d in P.STEM_DIMS}
        return (None if self.over.get("fail") else out), dict(tokens=1)


    def choose(self, messages, letters):
        self.seen.append(messages)
        top = "B" if "参考范文" in messages[0]["content"] else self.over.get("second", "B")
        return (None if self.over.get("fail") else {k: float(k == top) for k in letters}), dict(tokens=1)


E = dict(title="题", text="我们要再接再励，没有退路。\n" + "雨一直下。" * 170)


class Pipeline(unittest.TestCase):
    def test_no_sentence_numbers_for_readers(self):
        self.assertEqual(P.plain("第 14 句堂哥的话，和第21-26段、第 2、3 句"), "这一句堂哥的话，和这几句、这几句")
        self.assertEqual(P.plain("第 [1] 句开头，第 [3]-[5] 句"), "这一句开头，这几句")
        self.assertEqual(len(P.usable([dict(problem=":", suggestion="把这一处写得再具体一些"), dict(problem="结尾太空，没有落到事情上", suggestion="把这一处写得再具体一些")])), 1)
        self.assertEqual(P.plain("第一段写得好，第 3 次修改"), "第一段写得好，第 3 次修改")

    def test_teacher_scale(self):
        """换算只整体上移：先后不变，两头不动，平常的作文（每项 8 分）三项合计到 40 分。"""
        got = [P.rescale(v / 10) for v in range(201)]
        self.assertEqual(got, sorted(set(got)))
        self.assertEqual((got[0], got[200], got[80] * 3), (0, 20, 40.5))

    def test_shallow_is_not_off_topic(self):
        card = lambda: dict(core="c", on_topic=["甲"], off_topic=["通篇写景，没有升华", "主体写足球，只在首尾提到雨"], limits=["l"])
        self.assertEqual(P.fair(T, card())["off_topic"], ["主体写足球，只在首尾提到雨"])
        self.assertEqual(len(P.fair(dict(T, material="材料" * 40), card())["off_topic"]), 2)
        self.assertNotIn("跑题的写法", P.card_text(card(), scoring=True))
        self.assertIn("跑题的写法", P.card_text(dict(card(), by="老师"), scoring=True))

    def test_ready(self):
        c = Fake(); r = P.grade(c, T, None, E)
        self.assertEqual(r["status"], "ready")
        self.assertEqual([t["wrong"] for t in r["typos"]], ["再励"])
        self.assertEqual(r["total"]["final"], r["total"]["base"] - 1)
        q = r["items"]["内容"]["quotes"][0]
        self.assertEqual(E["text"][q["start"]:q["end"]], q["text"])
        self.assertEqual(r["calls"], len(c.seen))

    def test_essay_never_in_system_message(self):
        c = Fake(); P.grade(c, T, None, E)
        for msgs in c.seen:
            self.assertNotIn("雨一直下", msgs[0]["content"])

    def test_handoff(self):
        for over, code in ((dict(fit="偏离题意"), "off_topic"), (dict(second="D"), "markers_differ"), (dict(fail=True), "model_failed")):
            r = P.grade(Fake(**over), T, None, E)
            self.assertEqual((r["status"], r["total"]["final"]), ("attention", None))
            self.assertIn(code, [f["code"] for f in r["flags"]])

    def test_title_only_topic_needs_more_than_the_ai_card(self):
        card = dict(core="c", on_topic=["甲"], off_topic=["乙"], limits=[])

        class Two(Fake):
            """看 AI 审题卡时说偏离；不看时说 blind；对“在写另一件事”的把握是 sure。"""
            def chat(self, messages, schema, max_tokens=0):
                out, m = super().chat(messages, schema, max_tokens)
                if "fit" in schema["properties"]:
                    out["fit"] = "偏离题意" if "【审题】" in messages[0]["content"] else self.over["blind"]
                return out, m

            def choose(self, messages, letters):
                if letters == "AB":
                    self.seen.append(messages)
                    p = self.over["sure"]
                    flip = "A. 在写另一件事" in messages[0]["content"]
                    return dict(A=p if flip else 1 - p, B=1 - p if flip else p), {}
                return super().choose(messages, letters)
        full = dict(T, material="材料" * 40)
        for topic, c, blind, sure, want in ((T, card, "符合题意", .9, False), (T, card, "基本符合题意", .5, False), (T, card, "基本符合题意", .6, True),
                                            (T, dict(card, by="老师"), "符合题意", 0, True), (full, card, "符合题意", 0, True)):
            r = P.grade(Two(blind=blind, sure=sure), topic, c, E)
            self.assertEqual("off_topic" in [f["code"] for f in r["flags"]], want, (blind, sure))
            self.assertEqual(r["fit"]["off"], want)

    def test_note_reaches_every_reader(self):
        c = Fake()
        P.grade(c, T, None, E, note="重点看切题")
        self.assertTrue(any("专门把关切题" in m[0]["content"] and "重点看切题" in m[0]["content"] for m in c.seen))

    def test_score_is_weighted(self):
        class Half(Fake):
            def choose(self, messages, letters):
                return dict(A=0.5, B=0.5, C=0.0, D=0.0), {}
        r = P.grade(Half(), T, None, E)
        self.assertEqual((r["items"]["内容"]["score"], r["items"]["内容"]["grade"]), (17, "一等"))

    def test_sentences_cover_text(self):
        got = "".join(E["text"][a:b] for a, b in P.split_sentences(E["text"]))
        self.assertEqual(got, E["text"].replace("\n", ""))

    def test_thesis_prompt_filled(self):
        self.assertIn("<<TOPIC>>", thesis.PROMPT); self.assertIn("<<ESSAY>>", thesis.PROMPT)


if __name__ == "__main__":
    unittest.main()
