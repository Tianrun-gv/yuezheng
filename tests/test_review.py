"""疑难复核 agent 的护栏。用排好剧本的假模型，不需要显卡。"""
import json, unittest

from grader import review as V

T = dict(material="以《诚信》为题写一篇文章。", requirements="不少于800字。")
E = dict(title="诚信", text="诚信很重要。\n外婆做糖醋排骨。香味很浓。\n我帮外婆洗菜。\n外婆笑了。锅盖响了。\n所以要讲诚信。")


class Script:
    def __init__(self, *acts):
        self.acts, self.seen, self.schemas = list(acts), [], []

    def chat(self, messages, schema, max_tokens=0):
        self.seen.append([dict(m) for m in messages]); self.schemas.append(schema)
        a = self.acts.pop(0) if self.acts else None
        return (dict(thought="想", **a) if a else None), dict(tokens=1)


read = lambda *n: dict(action="read", paragraphs=list(n))
end = lambda *s, v="偏题": dict(action="finish", on_topic="没有", reason="主体在写外婆做菜，和诚信无关", sentences=list(s), verdict=v)


class Review(unittest.TestCase):
    def go(self, *acts, **kw):
        c = Script(*acts)
        return V.review(c, T, None, E, **kw), c

    def test_reads_then_finishes_with_real_quotes(self):
        r, c = self.go(read(2, 3), end(2))
        self.assertEqual((r["verdict"], r["read"], r["calls"]), ("偏题", [2, 3], 2))
        q = r["quotes"][0]
        self.assertEqual((q["text"], E["text"][q["start"]:q["end"]]), ("外婆做糖醋排骨。", q["text"]))

    def test_cannot_finish_before_reading(self):
        r, c = self.go(end(2), read(2, 3), end(2))
        self.assertEqual(r["calls"], 3)
        self.assertIn("还没读够", c.seen[1][-1]["content"])

    def test_evidence_must_be_read(self):
        r, c = self.go(read(2, 3), end(1), end(2))
        self.assertIn("没读过的句子", c.seen[2][-1]["content"])
        self.assertEqual([q["text"] for q in r["quotes"]], ["外婆做糖醋排骨。"])

    def test_repeat_is_refused(self):
        _, c = self.go(read(2), read(2), end(2))
        self.assertIn("做过了", c.seen[2][-1]["content"])

    def test_always_stops(self):
        r, c = self.go(*[dict(action="search", word="甲乙丙丁戊己庚辛"[i]) for i in range(8)])
        self.assertEqual((r["verdict"], r["calls"]), ("拿不准", V.MAX_STEPS))
        r, c = self.go()
        self.assertEqual((r["verdict"], r["calls"]), ("拿不准", V.MAX_FAILS))

    def test_essay_stays_out_of_system_message(self):
        _, c = self.go(read(2, 3), end(2))
        for m in c.seen[-1]:
            if m["role"] == "system":
                self.assertNotIn("外婆", m["content"])
        self.assertNotIn("香味很浓", c.seen[0][1]["content"])  # 没读之前看不到

    def test_past_only_when_there_is_any(self):
        names = lambda s: [x["properties"]["action"]["enum"][0] for x in s["anyOf"]]
        _, c = self.go(read(2, 3), end(2))
        self.assertNotIn("past", names(c.schemas[0]))
        self.assertEqual(names(c.schemas[0]), ["search", "read", "sort"])  # 没读够，finish 不在可选动作里
        self.assertIn("finish", names(c.schemas[1]))
        f = next(x for x in c.schemas[1]["anyOf"] if x["properties"]["action"]["enum"] == ["finish"])
        self.assertEqual(f["properties"]["sentences"]["items"]["enum"], [2, 3, 4])  # 只能填读过的句子
        _, c = self.go(dict(action="past"), read(2, 3), end(2), past=[dict(subject="捡钱包", verdict="不偏题")])
        self.assertIn("past", names(c.schemas[0]))
        self.assertIn("捡钱包", c.seen[1][-1]["content"])

    def test_sort_is_a_tool_and_counts_as_a_call(self):
        class S(Script):
            def chat(self, messages, schema, max_tokens=0):
                if "properties" in schema:  # 逐段标注那次调用
                    return {k: "无关" for k in schema["properties"]}, dict(tokens=1)
                return super().chat(messages, schema)
        c = S(dict(action="sort"), read(2, 3), end(2))
        r = V.review(c, T, None, E)
        self.assertEqual(r["calls"], 4)
        self.assertIn("第2段无关，第3段无关，第4段无关", c.seen[1][-1]["content"])
        b = V.by_paragraph(S(), T, None, E)
        self.assertEqual((b["verdict"], b["off"]), ("偏题", ["第2段", "第3段", "第4段"]))

    def test_search_counts(self):
        _, c = self.go(dict(action="search", word="外婆"), read(2, 3), end(2))
        self.assertIn("第2段 1 次，第3段 1 次，第4段 1 次", c.seen[1][-1]["content"])

    def test_sentence_numbers_match_grader(self):
        from grader.pipeline import split_sentences
        got = [(a, b) for _, p in V.paragraphs(E["text"]) for _, a, b in p]
        self.assertEqual(got, split_sentences(E["text"]))


if __name__ == "__main__":
    unittest.main()
