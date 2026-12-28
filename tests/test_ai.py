import json, threading, unittest
from http.client import HTTPConnection
from unittest import mock
from ai import server as S
from grader import evidence, recheck, rules

KEY = "k" * 20
TEXT = "外婆的菜园在老屋后头。它不大。\n天刚亮，外婆就提着木桶出门了。露水打湿了她的裤脚。\n她从不看钟，也不用手机提醒。\n我想念那个菜园。"
TOPIC = dict(material="技术与时间", requirements="写一篇文章", genre="不限", min_chars=800, exemplars=[])


class Fake:
    """按 schema 里要的字段回答。"""
    def __init__(self, answer):
        self.answer, self.asked = answer, []

    def chat(self, messages, schema, max_tokens=0, timeout=0):
        self.asked.append((messages, schema))
        return self.answer, dict(tokens=5, seconds=0.1)


class Evidence(unittest.TestCase):
    def test_quotes_are_exact_and_overlap_is_dropped(self):
        got, _ = evidence.pick_evidence(Fake(dict(off=[1, 3, 3], on=[5, 3])), TOPIC, dict(title="", text=TEXT), {1, 2, 3})
        self.assertEqual([q["text"] for q in got["off"]], ["外婆的菜园在老屋后头。"])
        self.assertEqual(len(got["on"]), 1)
        for q in got["on"] + got["off"]:
            self.assertEqual(TEXT[q["start"]:q["end"]], q["text"])

    def test_only_read_paragraphs_can_be_cited(self):
        c = Fake(dict(off=[], on=[]))
        evidence.pick_evidence(c, TOPIC, dict(title="", text=TEXT), {2})
        ids = c.asked[0][1]["properties"]["off"]["items"]["enum"]
        self.assertEqual(ids, [3, 4])
        self.assertNotIn("想念", c.asked[0][0][1]["content"])

    def test_nothing_read_or_failed(self):
        self.assertEqual(evidence.pick_evidence(Fake(None), TOPIC, dict(title="", text=TEXT), set())[0], dict(on=[], off=[]))
        look = dict(verdict="拿不准", reason="没读完", read=[1], paragraphs=4, trace=[], calls=2, tokens=0, seconds=1)
        with mock.patch.object(evidence, "review", return_value=look) as r:
            got = evidence.second_look(Fake(None), TOPIC, dict(core="x", by="AI"), dict(title="", text=TEXT))
        self.assertFalse(got["ok"])
        self.assertEqual(got["calls"], 3)
        self.assertIsNone(r.call_args[0][2])  # AI 写的审题卡不传给复核


class Judge:
    """核对改稿用的假模型：yes 里的词出现在改动里，就回答 A。"""
    def __init__(self, solved=(), answers=()):
        self.solved, self.answers, self.asked = solved, answers, []

    def choose(self, messages, letters, timeout=0):
        far = "别的地方" in messages[0]["content"]
        said = messages[1]["content"].split("改动：")[1]
        self.asked.append((far, said))
        p = 0.9 if any(w in said for w in (self.answers if far else self.solved)) else 0.1
        return {"A": p, "B": 1 - p}, {}


class Recheck(unittest.TestCase):
    OLD = dict(title="", text="第一句没有例子。第二句𠮷写得很好。\n第三句是套话。最后一句。")
    ADVICE = [dict(problem="没有例子", suggestion="加例子", quote="第一句没有例子。"), dict(problem="是套话", suggestion="换掉", quote="第三句是套话。")]

    def run_(self, client, text, title=""):
        return recheck.recheck(client, self.OLD, dict(title=title, text=text), self.ADVICE)["items"]

    def test_code_finds_the_place(self):
        got = self.run_(Judge(solved=["外婆"]), "第一句没有例子。外婆种过菜。第二句𠮷写得很好。\n第三句还是套话。最后一句。")
        self.assertEqual([g["state"] for g in got], ["改好了", "改了一些"])
        self.assertEqual((got[0]["changes"][0]["before"]["text"], got[0]["changes"][0]["after"]["text"]), ("", "外婆种过菜。"))
        after = got[1]["changes"][0]["after"]
        self.assertEqual("第一句没有例子。外婆种过菜。第二句𠮷写得很好。\n第三句还是套话。最后一句。"[after["start"]:after["end"]], "第三句还是套话。")

    def test_claimed_change_is_not_counted_twice(self):
        c = Judge(solved=["外婆"], answers=["外婆"])
        got = self.run_(c, "第一句没有例子。外婆种过菜。第二句𠮷写得很好。\n第三句是套话。最后一句。")
        self.assertEqual([g["state"] for g in got], ["改好了", "没改"])
        self.assertFalse([1 for far, _ in c.asked if far])

    def test_fixed_somewhere_else(self):
        got = self.run_(Judge(solved=["外婆"], answers=["外婆"]), "第一句没有例子。第二句𠮷写得很好。\n第三句是套话。最后一句说外婆。")
        self.assertEqual([g["state"] for g in got], ["改好了", "改好了"])
        self.assertEqual([g["state"] for g in self.run_(Judge(), "第一句没有例子。第二句𠮷写得很好。\n第三句是套话。最后一句说外婆。")], ["没改", "没改"])

    def test_nothing_changed_and_no_model(self):
        c = Judge()
        self.assertEqual([g["state"] for g in self.run_(c, self.OLD["text"])], ["没改", "没改"])
        self.assertFalse(c.asked)
        got = self.run_(None, "第一句有例子。第二句𠮷写得很好。\n第三句是套话。最后一句。", "菜园")
        self.assertEqual([g["state"] for g in got], [None, None])
        self.assertEqual(len(got[0]["changes"]), 1)

    def test_recordings_replay(self):
        desk = S.Replay()
        for f in S.DEMO.glob("recheck-*.json"):
            r = S.load(f)
            e = {x["id"]: x for x in S.load(S.DEMO / "history.json")["essays"]}
            new = e[r["id"]]
            old = next(x for x in e.values() if (x["topic"], x["student"], x["n"]) == (new["topic"], new["student"], 1))
            self.assertEqual(desk.recheck(dict(old=old, new=new, advice=r["advice"])), r["found"])


class Http(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.speed = mock.patch.object(S, "LIMIT", 0.05)
        cls.speed.start()
        cls.server = S.make_server(S.Replay(), 0, KEY)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.speed.stop()

    def call(self, path, body=None, key=KEY):
        c = HTTPConnection("127.0.0.1", self.server.server_address[1], timeout=10)
        c.request("POST" if body is not None else "GET", path, json.dumps(body).encode() if body is not None else None, {"X-Key": key})
        r = c.getresponse()
        return r.status, r.read().decode("utf-8")

    def test_needs_key(self):
        self.assertEqual(self.call("/meta", key="")[0], 403)
        self.assertEqual(self.call("/inspect", {}, key="x")[0], 403)

    def test_meta_inspect_settle(self):
        m = json.loads(self.call("/meta")[1])
        self.assertEqual((m["mode"], m["dims"]), ("replay", list(rules.DIMS)))
        r = json.loads(self.call("/inspect", dict(topic=dict(min_chars=800), essay=dict(title="", text="字" * 745)))[1])
        self.assertEqual((r["chars"], r["short_points"], r["title_points"]), (745, 1, 2))
        s = json.loads(self.call("/settle", dict(scores={"内容": 12, "表达": 12, "发展等级": 18}, rules=r, typo_count=2, punct=1))[1])
        self.assertEqual((s["base"], s["deduct"], s["final"], s["grades"]["发展等级"]), (39, 6, 33, "二等"))
        self.assertEqual(self.call("/settle", dict(scores={}))[0], 400)
        self.assertEqual(self.call("/nope", {"a": 1})[0], 404)

    def test_replay_streams_every_recording(self):
        for e in S.load(S.DEMO / "essays.json"):
            topic = S.load(S.TOPICS / f"{e['topic']}.json")
            status, raw = self.call("/grade", dict(topic=topic, essay=dict(title=e["title"], text=e["text"])))
            rows = [json.loads(x) for x in raw.splitlines()]
            self.assertEqual((status, rows[-1]["type"]), (200, "end"))
            draft = next(r["draft"] for r in rows if r["type"] == "draft")
            looked = [r["review"] for r in rows if r["type"] == "review"]
            self.assertEqual(bool(looked), any(f["code"] == "off_topic" for f in draft["flags"]))
            for q in [q for r in looked for side in r["evidence"].values() for q in side]:
                self.assertEqual(e["text"][q["start"]:q["end"]], q["text"])

    def test_replay_refuses_unknown_and_rerun(self):
        e = S.load(S.DEMO / "essays.json")[0]
        topic = S.load(S.TOPICS / f"{e['topic']}.json")
        self.assertEqual(self.call("/grade", dict(topic=topic, essay=dict(title="新", text="没录过")))[0], 409)
        self.assertEqual(self.call("/grade", dict(topic=topic, essay=dict(title=e["title"], text=e["text"]), seed=1))[0], 409)


if __name__ == "__main__":
    unittest.main()
